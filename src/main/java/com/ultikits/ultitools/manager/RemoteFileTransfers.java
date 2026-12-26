package com.ultikits.ultitools.manager;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.logging.Logger;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.ultikits.ultitools.entities.Capability;
import com.ultikits.ultitools.manager.RemoteFileChanges.Refusal;
import com.ultikits.ultitools.utils.ContractPrimitives;
import com.ultikits.ultitools.utils.PayloadReader;
import com.ultikits.ultitools.websocket.CloudChannel;
import com.ultikits.ultitools.websocket.CloudRequest;
import com.ultikits.ultitools.websocket.CloudRequestHandler;
import org.jetbrains.annotations.ApiStatus;

/**
 * Answers {@code files.download.*}, {@code files.upload.*} and {@code files.transfer.abort} (contract 2.5.0) for one
 * connection; internal, not for module use.
 *
 * <p><b>State.</b> A transfer exists exactly while it is in {@link #open}, which is also what counts the places: taking
 * it out of that table is the only way it ends, frees its place and lets go of its content. A commit takes it out first
 * and decides afterwards, so it ends the transfer however it is answered. The content is held in memory only; nothing
 * is on disk before the commit.</p>
 *
 * <p><b>Threads.</b> {@link #handle} runs on the file worker thread, one request at a time in the order of arrival, and
 * is the only one to touch a transfer's content. {@link #arrived} and {@link #expire} run on the agent thread,
 * {@link #close} on whichever thread closes the connection; they share only the concurrent table with the worker.
 * Whoever takes a transfer out of the table owns its end; everyone else finds nothing.</p>
 *
 * <p><b>Files.</b> Paths, protected names and the step that gives a new file its name without replacing another are those
 * of {@link RemoteFileChanges}.</p>
 */
@ApiStatus.Internal
public final class RemoteFileTransfers implements CloudRequestHandler {

    static final String DOWNLOAD_OPEN = "files.download.open";
    static final String DOWNLOAD_CHUNK = "files.download.chunk";
    static final String UPLOAD_OPEN = "files.upload.open";
    static final String UPLOAD_CHUNK = "files.upload.chunk";
    static final String UPLOAD_COMMIT = "files.upload.commit";
    static final String ABORT = "files.transfer.abort";
    static final List<String> TYPES =
            List.of(DOWNLOAD_OPEN, DOWNLOAD_CHUNK, UPLOAD_OPEN, UPLOAD_CHUNK, UPLOAD_COMMIT, ABORT);

    /** The contract's {@code fileTransfer} limits. */
    private static final int MAX_FILE_BYTES = 10_485_760;
    private static final int CHUNK_BYTES = 262_144;
    private static final int MAX_OPEN = 2;
    private static final long IDLE_MS = 60_000L;
    private static final int MAX_INDEX = 39;
    private static final int MAX_CHUNK_CHARS = 349_528;
    private static final int MAX_PATH_LENGTH = 512;

    private static final Logger LOGGER = Logger.getLogger(RemoteFileTransfers.class.getName());
    private static final String INVALID_MESSAGE = "invalid_message";
    private static final String TRANSFER_ID = "transferId";

    private final RemoteFileChanges changes;
    private final LongSupplier clock;
    private final Map<String, Transfer> open = new ConcurrentHashMap<>();
    private volatile boolean closed;

    /**
     * @param changes judges the paths, puts an uploaded file in its place and records the commits
     * @param clock   milliseconds that only move forward
     */
    RemoteFileTransfers(RemoteFileChanges changes, LongSupplier clock) {
        this.changes = changes;
        this.clock = clock;
    }

    @Override
    public void handle(CloudRequest request, CloudChannel channel) {
        String type = request.type();
        PayloadReader payload = new PayloadReader(request.id(), request.payload());
        try {
            JsonObject data = switch (type) {
                case DOWNLOAD_OPEN -> openDownload(path(payload.keys(new String[] {"path"})));
                case UPLOAD_OPEN -> openUpload(path(payload.keys(new String[] {"path", "sizeBytes", "sha256"})),
                        (int) payload.integer("sizeBytes", 0, MAX_FILE_BYTES),
                        payload.string("sha256", 64, 64, ContractPrimitives.SHA256_HEX));
                case DOWNLOAD_CHUNK -> sendChunk(id(payload.keys(new String[] {TRANSFER_ID, "index"})),
                        (int) payload.integer("index", 0, MAX_INDEX));
                case UPLOAD_CHUNK -> takeChunk(id(payload.keys(new String[] {TRANSFER_ID, "index", "data"})),
                        (int) payload.integer("index", 0, MAX_INDEX), payload.string("data", 4, MAX_CHUNK_CHARS, null));
                case UPLOAD_COMMIT -> commit(id(payload.keys(new String[] {TRANSFER_ID})),
                        channel.limits().fileMaxBytes());
                default -> {
                    open.remove(id(payload.keys(new String[] {TRANSFER_ID})));
                    yield new JsonObject();
                }
            };
            channel.replyOk(request.id(), type + ".result", data);
        } catch (IOException failure) {
            Refusal refusal = RemoteFileChanges.refusalOf(failure);
            channel.replyError(request.id(), type + ".result", refusal.code, refusal.getMessage(), refusal.details);
        }
    }

    /**
     * A request arrived, before it waits for the worker: the transfer it names is not idle.
     *
     * @param request a request of {@link #TYPES}, not validated yet
     */
    public void arrived(CloudRequest request) {
        JsonElement id = request.payload().get(TRANSFER_ID);
        Transfer transfer = id == null || !id.isJsonPrimitive() ? null : open.get(id.getAsString());
        if (transfer != null) {
            transfer.lastRequest = clock.getAsLong();
        }
    }

    /** Ends every transfer without a request for 60 seconds. */
    public void expire() {
        long now = clock.getAsLong();
        open.values().removeIf(transfer -> now - transfer.lastRequest >= IDLE_MS);
    }

    /** The connection is gone: ends every transfer, one that is being opened included. */
    public void close() {
        closed = true;
        open.clear();
    }

    private JsonObject openDownload(String path) throws IOException {
        RemoteFileChanges.requireEnabled(Capability.FILE_READ);
        Path file = changes.source(path, "downloaded", "path_not_allowed");
        requirePlace();
        byte[] content;
        try (InputStream in = Files.newInputStream(file)) {
            // One byte more than allowed tells a file that is too large; a growing one is never read any further.
            content = in.readNBytes(MAX_FILE_BYTES + 1);
        } catch (NoSuchFileException gone) {
            throw gone;
        } catch (IOException unreadable) {
            LOGGER.warning("UltiCloud: a file to download could not be read (" + unreadable.getClass().getSimpleName()
                    + ").");
            throw new Refusal("internal_error", "The requested file could not be read.");
        }
        if (content.length > MAX_FILE_BYTES) {
            JsonObject details = new JsonObject();
            details.addProperty("maxBytes", MAX_FILE_BYTES);
            throw new Refusal("file_too_large", "The file is larger than " + MAX_FILE_BYTES
                    + " bytes, the most that can be downloaded.", details);
        }
        String sha256 = RemoteFileOperations.sha256Hex(content);
        JsonObject data = opened(new Transfer(false, path, content, sha256, clock.getAsLong()));
        data.addProperty("sizeBytes", content.length);
        data.addProperty("sha256", sha256);
        return data;
    }

    private JsonObject openUpload(String path, int size, String sha256) throws IOException {
        RemoteFileChanges.requireEnabled(Capability.FILE_WRITE);
        changes.destination(path);
        requirePlace();
        return opened(new Transfer(true, path, new byte[size], sha256, clock.getAsLong()));
    }

    /** Only the worker opens transfers, so the place is still free when the transfer takes it. */
    private void requirePlace() throws Refusal {
        if (open.size() >= MAX_OPEN) {
            throw new Refusal("rate_limited", "Only " + MAX_OPEN + " files can be transferred at the same time.");
        }
    }

    private JsonObject opened(Transfer transfer) {
        String id = UUID.randomUUID().toString();
        open.put(id, transfer);
        if (closed) {
            open.clear();
        }
        JsonObject data = new JsonObject();
        data.addProperty(TRANSFER_ID, id);
        return data;
    }

    private JsonObject sendChunk(String id, int index) throws Refusal {
        RemoteFileChanges.requireEnabled(Capability.FILE_READ);
        byte[] content = existing(id, false).content;
        int length = chunkLength(content.length, index);
        int start = index * CHUNK_BYTES;
        JsonObject data = new JsonObject();
        data.addProperty("data", Base64.getEncoder().encodeToString(Arrays.copyOfRange(content, start, start + length)));
        return data;
    }

    private JsonObject takeChunk(String id, int index, String data) throws Refusal {
        RemoteFileChanges.requireEnabled(Capability.FILE_WRITE);
        Transfer upload = existing(id, true);
        byte[] chunk = decode(data);
        if (chunk.length != chunkLength(upload.content.length, index)) {
            throw new Refusal(INVALID_MESSAGE, "The chunk does not have the length its place in the file needs.");
        }
        int start = index * CHUNK_BYTES;
        if (index == upload.received) {
            System.arraycopy(chunk, 0, upload.content, start, chunk.length);
            upload.received++;
        } else if (index != upload.received - 1
                || !Arrays.equals(upload.content, start, start + chunk.length, chunk, 0, chunk.length)) {
            throw new Refusal(INVALID_MESSAGE,
                    "Chunks are taken in order; only the last one may be sent again, with the same content.");
        }
        return new JsonObject();
    }

    private JsonObject commit(String id, int fileMaxBytes) throws Refusal {
        Transfer upload = find(id, true);
        if (upload != null && !open.remove(id, upload)) {
            upload = null;
        }
        String target = upload == null ? UPLOAD_COMMIT : upload.path;
        try {
            RemoteFileChanges.requireEnabled(Capability.FILE_WRITE);
            if (upload == null) {
                throw unknown();
            }
            byte[] content = upload.content;
            if ((long) upload.received * CHUNK_BYTES < content.length) {
                throw new Refusal("checksum_mismatch", "The file has not arrived completely; it was not created.");
            }
            if (!RemoteFileOperations.sha256Hex(content).equals(upload.sha256)) {
                throw new Refusal("checksum_mismatch",
                        "The content does not have the announced SHA-256; the file was not created.");
            }
            changes.write(upload.path, content);
            changes.record(UPLOAD_COMMIT, target, null);
            JsonObject data = new JsonObject();
            data.addProperty("path", upload.path);
            data.addProperty("sizeBytes", content.length);
            data.addProperty("version", content.length <= fileMaxBytes ? upload.sha256 : null);
            return data;
        } catch (IOException failure) {
            Refusal refusal = RemoteFileChanges.refusalOf(failure);
            changes.record(UPLOAD_COMMIT, target, refusal.getMessage());
            throw refusal;
        }
    }

    private Transfer existing(String id, boolean upload) throws Refusal {
        Transfer transfer = find(id, upload);
        if (transfer == null) {
            throw unknown();
        }
        return transfer;
    }

    /** The open transfer of this id and direction, or {@code null}: an id used the wrong way round is unknown. */
    private Transfer find(String id, boolean upload) {
        Transfer transfer = open.get(id);
        return transfer != null && transfer.upload == upload ? transfer : null;
    }

    private static Refusal unknown() {
        return new Refusal("transfer_not_found",
                "This transfer has ended, was aborted, or had no request for 60 seconds; start it again.");
    }

    /** The bytes chunk {@code index} of a file of {@code size} bytes must have. */
    private static int chunkLength(long size, int index) throws Refusal {
        long left = size - (long) index * CHUNK_BYTES;
        if (left <= 0) {
            throw new Refusal(INVALID_MESSAGE, "The file has no chunk with this index.");
        }
        return (int) Math.min(left, CHUNK_BYTES);
    }

    private static byte[] decode(String data) throws Refusal {
        try {
            if (data.length() % 4 == 0) { // the JDK's decoder accepts missing padding
                return Base64.getDecoder().decode(data);
            }
        } catch (IllegalArgumentException notBase64) {
            LOGGER.fine("UltiCloud: an uploaded chunk is not base64.");
        }
        throw new Refusal(INVALID_MESSAGE, "The chunk is not padded standard base64.");
    }

    private static String path(PayloadReader payload) {
        return payload.string("path", 1, MAX_PATH_LENGTH, ContractPrimitives.SERVER_PATH);
    }

    private static String id(PayloadReader payload) {
        return payload.string(TRANSFER_ID, 36, 36, ContractPrimitives.MC_UUID);
    }

    /** One transfer. Its content and {@link #received} belong to the worker thread. */
    private static final class Transfer {
        private final boolean upload;
        private final String path;
        private final byte[] content;
        private final String sha256;
        private int received;
        private volatile long lastRequest;

        Transfer(boolean upload, String path, byte[] content, String sha256, long now) {
            this.upload = upload;
            this.path = path;
            this.content = content;
            this.sha256 = sha256;
            this.lastRequest = now;
        }
    }
}
