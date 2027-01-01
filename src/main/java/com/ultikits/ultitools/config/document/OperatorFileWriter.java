package com.ultikits.ultitools.config.document;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.logging.Logger;

import com.ultikits.ultitools.config.OperatorFiles;
import com.ultikits.ultitools.config.document.OperatorWriteVerification.Changes;
import com.ultikits.ultitools.config.document.OperatorWriteVerification.EmptySections;
import com.ultikits.ultitools.utils.SecretNames;
import org.jetbrains.annotations.ApiStatus;

/**
 * The write gate for operator-editable config files: the one way the framework changes such a file
 * automatically (maintainer decisions of 2026-10-04: "operator-written configuration is never overwritten
 * automatically" and "what code may write, by file type").
 * <p>
 * <b>Why it cannot overwrite operator content.</b> Every call declares the paths it owns ({@link OwnedPaths}).
 * The gate reads the file at write time through {@link ConfigDocument#load(Path)}, applies the caller's edit
 * to that fresh document, splices the changed lines into the original when other lines would drift, and then <em>verifies the result instead of trusting
 * the renderer</em>:
 * <ol>
 *   <li>the rendered text parses back to exactly the edited values, and outside the owned value paths the
 *       edited values equal the file's;</li>
 *   <li>owned spans are computed on both sides from SnakeYAML node marks: a value path's span runs from its
 *       key's line to the last line of its value, plus the comment lines directly above the key when the key
 *       is inserted or removed or its comment is owned. A block comment before a list item is not value-owned
 *       while that list keeps its length. An owned comment's span is those comment lines - or,
 *       for a framework comment run ({@link OwnedPaths.Builder#frameworkComment(List, int)}), only the run's last
 *       lines, so the comment lines above the run are unowned and must come out unchanged (#604); an inserted key
 *       whose nearest key in the file is a section the operator left with no value ({@code messages:}, nothing after
 *       the colon but a comment) also owns that section's one line, and the section's value may change only from
 *       nothing to a mapping holding exactly the inserted keys - the line keeps the key as written, the comment text and
 *       its line terminator, and only its whitespace may be normalized: a space before the colon, the spaces before the
 *       comment, and trailing spaces after the comment or at the end of a line without one (#620; owned-span rule
 *       revision 3, maintainer decision 2026-10-06). A section written as an empty
 *       value ({@code ~}, {@code null}, {@code {}}) is the operator's value and is never owned this way;</li>
 *   <li>the lines outside the owned spans - each compared as text including its line terminator - are the
 *       same sequence on both sides (the line diff restricted to unowned lines; stricter than a plain
 *       longest-common-subsequence diff, which could match an unowned line against an owned one);</li>
 *   <li>byte-order mark and final line break are unchanged;</li>
 *   <li>no owned span shares a line with a node of a path it does not own (a flow collection holding an
 *       owned and an unowned key on one line is refused, not partially rewritten).</li>
 * </ol>
 * A file using YAML anchors, aliases or merge keys is refused before the edit is applied: the renderer
 * cannot write one back without expanding or moving shared content. A runtime failure of the YAML library while the
 * edit is applied, while the document is rendered or while the rendering is parsed back (an {@code EmitterException}
 * for a layout it cannot emit, for example) is refused the same way (#624). If any check fails nothing is written,
 * one WARNING names the absolute file, the keys the write would have changed (a key below a secret-shaped key
 * is redacted) and the reason - never a value - and the caller keeps its in-memory value. Layout is never
 * normalized and no operator value, key or comment is repaired to make a write pass.
 * <p>
 * When the caller passes the fingerprint of the bytes it last read and the file no longer holds them, the
 * outcome is {@link Outcome#FILE_CHANGED}. Immediately before publishing, after rendering and verifying, the
 * gate reads the target again - after the new content is staged, under the lock every load and write holds - and
 * abandons the write when the bytes moved; the residual window between that read and the atomic rename cannot be
 * closed between an editor and the JVM. Publication goes through
 * {@link AtomicConfigWriter}; a file the gate read absent is created exclusively (a hard link of the staged file,
 * or a re-check and a move that does not replace where links are refused), so a file that appeared meanwhile
 * is never replaced. Files that are unreadable or unparseable are never written.
 *
 * @since 6.3.0
 */
@ApiStatus.Internal
public final class OperatorFileWriter {

    /** The expected fingerprint of a file that was absent when the caller read it. */
    public static final String ABSENT = "absent";

    private static final Logger LOGGER = Logger.getLogger(OperatorFileWriter.class.getName());
    private static final String ANCHORED = "the file uses YAML anchors, aliases or merge keys; expand them into separate settings before saving";
    private static final String READING = "reading the file";
    private static final String EDITING = "editing the document";
    private static final String RENDERING = "rendering the document";
    private static final String CHECKING = "checking the rendered document";
    /** Files already named in an anchored-file warning this server run (canonical paths). */
    private static final Set<Path> WARNED_ANCHORED = ConcurrentHashMap.newKeySet();
    /**
     * Test seam: called with each {@link Step} of every gated write, so a test can throw a runtime failure there as the
     * YAML library would; empty in production.
     */
    static final AtomicReference<Consumer<Step>> FAULT = new AtomicReference<>();

    /** The steps of a gated write that call into the YAML library, as the fault seam names them. */
    enum Step {
        /** Applying the caller's edit to the freshly read document. */
        EDIT,
        /** Rendering the edited document. */
        RENDER,
        /** Parsing the rendered text back for the self-check. */
        SELF_CHECK
    }

    private final Logger logger;
    private final Set<Path> warnedAnchored;

    OperatorFileWriter(Logger logger, Set<Path> warnedAnchored) {
        this.logger = logger;
        this.warnedAnchored = warnedAnchored;
    }

    /** What a write did. */
    public enum Outcome {
        /** The edited file was published. */
        WRITTEN,
        /** The edit changed nothing; the file was not touched. */
        UNCHANGED,
        /** The file was not what the caller read, or it moved before publishing; nothing was written. */
        FILE_CHANGED,
        /** The write would have changed bytes it does not own, or the file cannot be written safely. */
        REFUSED
    }

    /** The outcome of one write, its one-phrase reason, and the document now on disk when there is one. */
    public static final class Result {

        private final Outcome outcome;
        private final String reason;
        private final ConfigDocument document;
        private final String fingerprint;
        private final String readFingerprint;
        private final String writtenText;
        private final OperatorFiles.Refusal refusal;

        /** Nothing was applied: {@code refusal} is {@code null} for a file that changed. */
        private Result(Outcome outcome, String reason, OperatorFiles.Refusal refusal) {
            this.outcome = outcome;
            this.reason = reason;
            this.document = null;
            this.fingerprint = null;
            this.readFingerprint = null;
            this.writtenText = null;
            this.refusal = refusal;
        }

        private Result(Outcome outcome, ConfigDocument document, String fingerprint, String readFingerprint, String writtenText) {
            this.outcome = outcome;
            this.reason = "";
            this.document = document;
            this.fingerprint = fingerprint;
            this.readFingerprint = readFingerprint;
            this.writtenText = writtenText;
            this.refusal = null;
        }

        /**
         * What happened.
         *
         * @return the outcome
         */
        public Outcome outcome() {
            return outcome;
        }

        /**
         * Why nothing was written, as a phrase without any value; empty when written or unchanged.
         *
         * @return the reason
         */
        public String reason() {
            return reason;
        }

        /**
         * The edited document, which is what the file now holds, for {@link Outcome#WRITTEN} and
         * {@link Outcome#UNCHANGED}; {@code null} otherwise.
         *
         * @return the document or {@code null}
         */
        public ConfigDocument document() {
            return document;
        }

        /**
         * The SHA-256 (lower-case hex, as {@link ConfigLoadResult#fingerprint()}) of the bytes the gate wrote, or of
         * the bytes it read when nothing needed writing; {@code null} when it did not apply the edit. A caller records
         * this, never a fresh read of the file, as the bytes it last saw, so an edit made after them stays visible.
         *
         * @return the fingerprint or {@code null}
         */
        public String fingerprint() {
            return fingerprint;
        }

        /**
         * The SHA-256 (lower-case hex, or {@link OperatorFileWriter#ABSENT}) of the bytes the gate read and verified the edit against -
         * for {@link Outcome#WRITTEN}, the bytes the file held immediately before it was replaced; {@code null} when
         * it did not apply the edit. A caller that compares this with the bytes it last bound can tell whether the
         * file it wrote still held only what the caller had read, or also an edit made since.
         *
         * @return the fingerprint of the bytes read, or {@code null}
         */
        public String readFingerprint() {
            return readFingerprint;
        }

        /**
         * The text the gate wrote, whose bytes {@link #fingerprint()} identifies.
         *
         * @return the text for {@link Outcome#WRITTEN}, otherwise {@code null}
         */
        public String writtenText() {
            return writtenText;
        }

        /**
         * What kind of refusal this is.
         *
         * @return the kind for {@link Outcome#REFUSED}, otherwise {@code null}
         */
        public OperatorFiles.Refusal refusal() {
            return refusal;
        }

        /**
         * Whether the file's YAML anchors refused the write. The gate names such a file only once per server run.
         *
         * @return whether the file uses anchors, aliases or merge keys
         */
        @ApiStatus.Internal
        public boolean isAnchored() {
            return ANCHORED.equals(reason);
        }

        /**
         * Whether the file now holds the edited document.
         *
         * @return whether the outcome is written or unchanged
         */
        public boolean applied() {
            return outcome == Outcome.WRITTEN || outcome == Outcome.UNCHANGED;
        }
    }

    /**
     * Applies {@code edit} to the file as it is now and publishes the result only when every byte outside
     * {@code owned} stays as it is (see the class description for why this cannot overwrite operator content).
     *
     * @param file                the config file
     * @param owned               what this write may change
     * @param expectedFingerprint the SHA-256 (lower-case hex) of the bytes the caller last read, as
     *                            {@link ConfigLoadResult#fingerprint()} reports it, {@link #ABSENT} for a file
     *                            that was absent, or {@code null} for no expectation
     * @param edit                the change, applied to a freshly read document; it must change only owned paths
     * @return the outcome; a refusal or a changed file has already been logged once
     * @throws IOException if staging or publishing the verified text fails (the target is then as
     *                     {@link AtomicConfigWriter} leaves it)
     */
    public static Result write(Path file, OwnedPaths owned, String expectedFingerprint, Consumer<ConfigDocument> edit)
            throws IOException {
        return write(file, owned, expectedFingerprint, edit, null);
    }

    /**
     * Internal bridge for the opt-in module YAML API; the same ownership verifier with strict publication only.
     * Unowned bytes cannot change: all normal gate checks apply. No parent creation or load maintenance is performed.
     * Legacy entry points do not select this strategy. The whole read/verify/stage/commit is serialized with config
     * loads and commits, not merely the last replacement.
     *
     * @param file trusted destination on the default local POSIX filesystem
     * @param owned named keys, or whole-file ownership solely for absent-file creation
     * @param expectedFingerprint required snapshot fingerprint, or ABSENT for creation
     * @param edit plain-data edit of the fresh document, limited to owned paths
     * @return gate result, with a value-free reason logged on refusal/conflict
     * @throws IOException if staging, metadata or strict publication fails
     * @since 6.4.0
     */
    @ApiStatus.Internal
    public static Result writeCrashSafe(Path file, OwnedPaths owned, String expectedFingerprint, Consumer<ConfigDocument> edit)
            throws IOException {
        return new OperatorFileWriter(LOGGER, WARNED_ANCHORED)
                .writeStrict(file, owned, expectedFingerprint, edit, OperatorFileWriter::fault);
    }

    Result writeStrict(Path file, OwnedPaths owned, String expectedFingerprint, Consumer<ConfigDocument> edit,
            Consumer<Step> fault) throws IOException {
        synchronized (AtomicConfigWriter.WRITE_LOAD_LOCK) {
            try {
                StrictYamlPublication.Target target = StrictYamlPublication.prepare(file, ABSENT.equals(expectedFingerprint));
                return stageVerified(target.path, owned, expectedFingerprint, edit, null, target, fault).commit();
            } catch (StrictYamlPublication.Refused refusal) {
                warn(logger, file.toAbsolutePath(), owned, Collections.emptyList(), refusal.getMessage());
                return new Result(Outcome.REFUSED, refusal.getMessage(), refusal.refusal());
            } catch (StrictYamlPublication.Changed conflict) {
                return changed(logger, file.toAbsolutePath(), owned, Collections.emptyList(), conflict.getMessage());
            }
        }
    }

    /** As {@link #write(Path, OwnedPaths, String, Consumer)}, with the publication steps as a test seam ({@code null}: real). */
    static Result write(Path file, OwnedPaths owned, String expectedFingerprint, Consumer<ConfigDocument> edit,
            AtomicConfigWriter.FileOperations files) throws IOException {
        return stage(file, owned, expectedFingerprint, edit, files).commit();
    }

    /**
     * As {@link #write(Path, OwnedPaths, String, Consumer)}, but stops once the verified content is staged (written and
     * forced to a temporary file beside the target), so several files can be prepared before any of them is replaced.
     * {@link Staged#commit()} then performs the last-moment check - the target must still hold exactly the bytes the
     * write was verified against, read again under the lock every load and write holds - and the replacement or the
     * exclusive creation; {@link Staged#discard()} releases a staged file that will not be committed. Every check of the
     * class description applies unchanged, so a staged write cannot overwrite operator content either: a file saved
     * between staging and commit is kept and the commit reports {@link Outcome#FILE_CHANGED}.
     *
     * @param file                the config file
     * @param owned               what this write may change
     * @param expectedFingerprint as for {@link #write(Path, OwnedPaths, String, Consumer)}
     * @param edit                the change, applied to a freshly read document; it must change only owned paths
     * @return the staged write; when nothing needed staging, it already holds its result ({@link Staged#isPending()} is
     *         {@code false}) - a refusal or a changed file has then already been logged once
     * @throws IOException if staging the verified text fails
     */
    public static Staged stage(Path file, OwnedPaths owned, String expectedFingerprint, Consumer<ConfigDocument> edit)
            throws IOException {
        return stage(file, owned, expectedFingerprint, edit, null);
    }

    static Staged stage(Path file, OwnedPaths owned, String expectedFingerprint, Consumer<ConfigDocument> edit,
            AtomicConfigWriter.FileOperations files) throws IOException {
        return new OperatorFileWriter(LOGGER, WARNED_ANCHORED)
                .stageVerified(file, owned, expectedFingerprint, edit, files, null, OperatorFileWriter::fault);
    }

    private Staged stageVerified(Path file, OwnedPaths owned, String expectedFingerprint, Consumer<ConfigDocument> edit,
            AtomicConfigWriter.FileOperations files, StrictYamlPublication.Target strict, Consumer<Step> fault)
            throws IOException {
        Staged verified = verifyWrite(file, owned, expectedFingerprint, edit, strict != null, false, null, fault);
        if (verified.isPending()) { verified.stagePublication(files, strict); }
        return verified;
    }

    /** Runs the normal byte gate without creating a temporary file; publishes only on a later commit. */
    @ApiStatus.Internal
    public static Result prepareStartupWrite(Path file, OwnedPaths owned, String expectedFingerprint,
            Consumer<ConfigDocument> edit, byte[] projected, BiConsumer<byte[], Staged> retain) {
        Staged verified = new OperatorFileWriter(LOGGER, WARNED_ANCHORED)
                .verifyWrite(file, owned, expectedFingerprint, edit, false, true, projected, OperatorFileWriter::fault);
        if (!verified.isPending()) { return verified.settledResult(); }
        retain.accept(verified.rendered.getBytes(StandardCharsets.UTF_8), verified);
        return written(verified.rendered, verified.candidate, verified.read);
    }

    @SuppressWarnings("PMD.NPathComplexity")
    private Staged verifyWrite(Path file, OwnedPaths owned, String expectedFingerprint,
            Consumer<ConfigDocument> edit, boolean strict, boolean startup, byte[] projected, Consumer<Step> fault) {
        Path absolute = file.toAbsolutePath();
        Snapshot snapshot;
        ConfigDocument candidate;
        List<String> keys;
        String rendered;
        // What the gate is doing, so a runtime failure's refusal names the step that failed (gate-1 F7, 17-74).
        String step = READING;
        try {
            snapshot = Snapshot.read(file, owned, expectedFingerprint, strict, startup, projected);
            if (snapshot.failure != null) {
                if (ANCHORED.equals(snapshot.reason)) {
                    return Staged.settled(refuseAnchored(absolute, owned));
                }
                return Staged.settled(fail(snapshot.failure, absolute, owned, wouldChange(snapshot, owned, edit),
                        snapshot.reason));
            }
            candidate = snapshot.candidate;
            step = EDITING;
            fault.accept(Step.EDIT);
            edit.accept(candidate);
            Changes changes = Changes.of(snapshot.original, candidate, owned);
            keys = describe(changes.values, changes.comments);
            if (!owned.isWholeFile() && changes.isEmpty()) {
                return Staged.settled(PlainData.plainEquals(snapshot.original.toPlain(), candidate.toPlain())
                        ? new Result(Outcome.UNCHANGED, candidate, snapshot.fingerprint, snapshot.fingerprint, null)
                        : refuse(logger, absolute, owned, keys, "the write would change keys it does not own"));
            }
            EmptySections sections = owned.isWholeFile() ? EmptySections.NONE
                    : EmptySections.of(snapshot.text, snapshot.original, candidate, changes);
            if (sections.refusal != null) {
                return Staged.settled(refuse(logger, absolute, owned, keys, sections.refusal));
            }
            step = RENDERING;
            fault.accept(Step.RENDER);
            rendered = candidate.render();
            if (!owned.isWholeFile()) {
                rendered = OperatorWriteVerification.splice(snapshot.text, rendered, snapshot.original,
                        candidate, changes, owned);
            }
            if (owned.isWholeFile() && rendered.equals(snapshot.text) && !(strict && ABSENT.equals(snapshot.fingerprint))) {
                return Staged.settled(new Result(Outcome.UNCHANGED, candidate, snapshot.fingerprint, snapshot.fingerprint, null));
            }
            step = CHECKING;
            OperatorWriteVerification verification = new OperatorWriteVerification(fault);
            String failure = owned.isWholeFile()
                    ? verification.verifyValues(snapshot.original, candidate, rendered,
                            Collections.<List<String>>emptyList(), Collections.<List<String>>emptyList(), true)
                    : verification.verify(snapshot.text, rendered, snapshot.original,
                            candidate, changes, owned, sections.expanded);
            if (failure != null) {
                String advice = keys.isEmpty() ? "" : ". Edit " + String.join(", ", keys)
                        + " by hand or put each setting on its own line and move item comments above the list";
                return Staged.settled(refuse(logger, absolute, owned, keys, failure + advice));
            }
        } catch (RuntimeException failure) {
            // A runtime failure while the file is read, the edit applied, the document rendered or the rendering checked -
            // an EmitterException for a layout the YAML library cannot emit, a YAMLException, a ClassCastException from
            // its composer, or any other unchecked failure there - is the gate's refusal like every other layout it
            // cannot keep (#624): nothing is written and the reason names the keys, the step and the failure's class,
            // never its message, which may quote the file.
            return Staged.settled(refuse(logger, absolute, owned, Collections.<String>emptyList(),
                    runtimeFailure(owned, step, failure)));
        }
        return new Staged(file, absolute, owned, keys, rendered, candidate, snapshot.fingerprint,
                ABSENT.equals(snapshot.fingerprint) ? null : snapshot.text, logger);
    }

    /**
     * For a write that cannot start because the file changed: what it would have changed in the file as it is now, to
     * name in the warning; empty when that cannot be told. Nothing is written. A newer file using anchors is never
     * edited, not even in memory (review round 2 IN-R2-01), and an edit the YAML library cannot apply names the owned keys
     * instead (#624).
     */
    private static List<String> wouldChange(Snapshot snapshot, OwnedPaths owned, Consumer<ConfigDocument> edit) {
        if (!snapshot.parsed || snapshot.failure != Outcome.FILE_CHANGED || owned.isWholeFile()
                || OperatorWriteVerification.usesAnchors(OperatorWriteVerification.compose(snapshot.text))) {
            return Collections.emptyList();
        }
        try {
            edit.accept(snapshot.candidate);
            Changes changes = Changes.of(snapshot.original, snapshot.candidate, owned);
            return describe(changes.values, changes.comments);
        } catch (RuntimeException failure) {
            return Collections.emptyList();
        }
    }

    /**
     * The refusal reason for a runtime failure inside a gated write (#624): the keys, the step that failed and the
     * failure's class, never a value.
     */
    private static String runtimeFailure(OwnedPaths owned, String step, RuntimeException failure) {
        String keys = owned.isWholeFile() ? "the whole file" : String.join(", ", describe(owned.values(), owned.comments()));
        return "the file cannot be written at " + keys + ": " + step + " failed (" + failure.getClass().getSimpleName() + ")";
    }

    /**
     * A verified write whose content is staged and not yet published - or, when nothing needed staging, the write's
     * settled result. Publishing re-reads the target under the lock every load and write holds, immediately before the
     * replacement, and replaces it only while it still holds exactly the bytes the write was verified against (an edit
     * saved while the content was being staged or while other files were being prepared is seen and kept: review round
     * 1 IN-01, plan 17-65); a file the gate read absent is created exclusively, never replacing one that appeared.
     * <p>
     * A commit ends in one of three states, and {@link #restore()} acts only on bytes the write still owns in that state
     * (#673: a failed commit grants no permission to bypass the file-ownership check):
     * <ul>
     *   <li><b>published</b> - the target was replaced or created; the file holds this write's bytes until someone else
     *       writes it.</li>
     *   <li><b>unpublished</b> - nothing was replaced: the file changed or appeared before the commit, or the commit failed
     *       with any failure other than {@link AtomicConfigWriter.RestoreFailedException}. {@link AtomicConfigWriter}
     *       then leaves the target holding exactly what it held (a failed move, a failure before the target was opened,
     *       a failed in-place write that was put back from its backup) and a failed creation creates nothing, so no byte
     *       of this write is on disk and the file belongs to whoever writes it next - an operator's save included.</li>
     *   <li><b>not put back</b> - the in-place write failed after the target was opened and putting it back failed too
     *       ({@link AtomicConfigWriter.RestoreFailedException}): the target may hold part of this write, its backup is
     *       kept and one SEVERE names both. Only the operator decides what the file should hold; nothing here writes or
     *       deletes it again.</li>
     * </ul>
     */
    public static final class Staged {

        private final Result settled;
        private final Path file;
        private final Path absolute;
        private final OwnedPaths owned;
        private final List<String> keys;
        private final String rendered;
        private final ConfigDocument candidate;
        private final String read;
        private final String readText;
        private final Logger logger;
        private Publication temporary;
        private boolean finished;
        /** Whether this write replaced or created the target (the published state). */
        private boolean published;
        /**
         * Whether the commit failed with {@link AtomicConfigWriter.RestoreFailedException}: the target may hold part of
         * this write and its backup is kept (the not-put-back state). Set only from that exception; every other failure
         * leaves the write unpublished with no byte of it on disk.
         */
        private boolean notPutBack;

        private Staged(Path file, Path absolute, OwnedPaths owned, List<String> keys, String rendered,
                ConfigDocument candidate, String read, String readText, Logger logger) {
            this.settled = null;
            this.file = file;
            this.absolute = absolute;
            this.owned = owned;
            this.keys = keys;
            this.rendered = rendered;
            this.candidate = candidate;
            this.read = read;
            this.readText = readText;
            this.logger = logger;
        }

        private Staged(Result settled) {
            this.settled = settled;
            this.file = null;
            this.absolute = null;
            this.owned = null;
            this.keys = null;
            this.rendered = null;
            this.candidate = null;
            this.read = null;
            this.readText = null;
            this.logger = null;
            this.temporary = null;
            this.finished = true;
        }

        static Staged settled(Result result) {
            return new Staged(result);
        }

        private void stagePublication(AtomicConfigWriter.FileOperations files, StrictYamlPublication.Target strict)
                throws IOException {
            if (strict == null && ABSENT.equals(read) && absolute.getParent() != null) {
                Files.createDirectories(absolute.getParent());
            }
            temporary = strict != null ? new StrictPublication(strict.stage(rendered))
                    : new LegacyPublication(files == null ? AtomicConfigWriter.stage(file, rendered)
                            : AtomicConfigWriter.stage(file, rendered, files));
        }

        /**
         * Whether verified content is staged and waits for {@link #commit()}.
         *
         * @return {@code false} when the write was settled without staging (refused, file changed, or unchanged)
         */
        public boolean isPending() {
            return settled == null;
        }

        /**
         * The text the staged content was verified against - exactly what the file held when the gate read it - so a
         * caller undoing a published write can put back precisely those bytes.
         *
         * @return the text read, or {@code null} when the file was absent or nothing is staged
         */
        public String readText() {
            return readText;
        }

        /**
         * The settled result of a write that needed no staging, or {@code null} while content is staged.
         *
         * @return the result or {@code null}
         */
        public Result settledResult() {
            return settled;
        }

        /**
         * Publishes the staged content when the target still holds exactly the bytes the write was verified against
         * (or, for a file the gate read absent, while no file exists there); otherwise the staged file is released and
         * the result is {@link Outcome#FILE_CHANGED}, logged once. A write that needed no staging returns its settled
         * result. A staged write is committed at most once.
         * <p>
         * The exception {@link AtomicConfigWriter} throws decides the state a failed commit leaves (class description):
         * a {@link AtomicConfigWriter.RestoreFailedException} records that the target was not put back; any other failure
         * leaves the write unpublished. The failure is rethrown unchanged either way.
         *
         * @return the outcome: {@link Outcome#WRITTEN} when published
         * @throws IOException if the replacement or the creation fails (the target is then as
         *                     {@link AtomicConfigWriter} leaves it)
         */
        public Result commit() throws IOException {
            if (settled != null) {
                return settled;
            }
            if (finished) {
                throw new IllegalStateException("A staged config write is committed or discarded only once");
            }
            finished = true;
            if (temporary == null) { stagePublication(null, null); }
            boolean creating = ABSENT.equals(read);
            synchronized (AtomicConfigWriter.WRITE_LOAD_LOCK) {
                Throwable primary = null;
                try {
                    publishIfCurrent(creating);
                } catch (FileAlreadyExistsException appeared) {
                    if (temporary.strict() && !creating) {
                        primary = appeared;
                        throw appeared; // A provider refusing atomic replacement is an I/O failure, not create conflict.
                    }
                    // A file appeared at the target after the re-read: it is left as it is, and this is reported below.
                    logger.fine("Config creation lost the race to an existing file at " + absolute);
                } catch (AtomicConfigWriter.RestoreFailedException failedPutBack) {
                    // The only failure after which bytes of this write may remain in the target (#622).
                    notPutBack = true;
                    primary = failedPutBack;
                    throw failedPutBack;
                } catch (IOException | RuntimeException | Error failure) {
                    primary = failure;
                    throw failure;
                } finally {
                    if (!published) {
                        temporary.discard(primary);
                    }
                }
            }
            if (published) {
                return written(rendered, candidate, read);
            }
            return changed(logger, absolute, owned, keys, creating ? "a file appeared while the new content was being prepared"
                    : "the file changed while the new content was being prepared");
        }

        /** Called under WRITE_LOAD_LOCK; the same final check and commit points for each publication strategy. */
        private void publishIfCurrent(boolean creating) throws IOException {
            if (temporary.matchesTarget()) {
                byte[] now = readOrNull(file, temporary.strict());
                if (creating && now == null) {
                    temporary.commitAsNewFile();
                    published = true;
                } else if (!creating && now != null && ConfigDocument.sha256(now).equals(read)) {
                    published = temporary.commit(now);
                }
            }
        }

        /**
         * Undoes this write after its batch failed, acting only on bytes the write still owns (class description, #673):
         * <ul>
         *   <li>unpublished - nothing is read, written or deleted: no byte of this write is on disk, so whatever the file
         *       holds now, an operator's save made while the batch was failing included, is kept;</li>
         *   <li>not put back - the file is read under the lock and never written or deleted: the SEVERE the failed
         *       put-back logged, the kept backup and the entity's "changed since it was read" protection until a reload
         *       stand, and the operator decides what the file holds;</li>
         *   <li>published - the text the write was verified against is put back (or the file it created removed) through
         *       the same last-moment check as the commit, only while the file still holds exactly what this write put
         *       there. A file that changed after this write replaced it - an operator's save - is kept as it is, and one
         *       WARNING names it (17-65 review round 1 R65-I3).</li>
         * </ul>
         *
         * @return whether the file now holds what it held before this write (also when nothing needed undoing); after a
         *         failed put-back, {@code true} only when the file holds exactly those bytes again
         * @throws IOException if reading the file or putting the text back fails
         */
        public boolean restore() throws IOException {
            if (!published && !notPutBack) {
                return true;
            }
            synchronized (AtomicConfigWriter.WRITE_LOAD_LOCK) {
                byte[] now = readOrNull(file);
                String nowFingerprint = now == null ? ABSENT : ConfigDocument.sha256(now);
                boolean holdsRead = nowFingerprint.equals(read);
                if (holdsRead || notPutBack) {
                    // After a failed put-back nothing is written or deleted again; the result only reports what it holds.
                    return holdsRead;
                }
                String writtenFingerprint = ConfigDocument.sha256(rendered.getBytes(StandardCharsets.UTF_8));
                if (!nowFingerprint.equals(writtenFingerprint)) {
                    logger.warning("Configuration file " + absolute + " was not restored after a failed write: it changed"
                            + " after this write replaced it, so it is kept as it is now. Keys this write had changed: "
                            + String.join(", ", keys.isEmpty() ? describe(owned.values(), owned.comments()) : keys) + ".");
                    return false;
                }
                if (readText == null) {
                    Files.deleteIfExists(file);
                } else {
                    if (!AtomicConfigWriter.stage(file, readText.getBytes(StandardCharsets.UTF_8)).commitIfUnchanged(now)) { return false; }
                }
                published = false;
                return true;
            }
        }

        /**
         * Releases staged content that will not be committed; nothing on disk other than the staged temporary file is
         * touched. Does nothing after {@link #commit()} or for a settled write.
         *
         * @return whether no staged temporary file is left behind
         */
        public boolean discard() {
            if (finished) {
                return true;
            }
            finished = true;
            return temporary == null || temporary.discard();
        }
    }

    /** Publication is selected explicitly; AtomicConfigWriter itself keeps its API and fallback algorithm. */
    private interface Publication {
        boolean commit(byte[] expected) throws IOException;
        void commitAsNewFile() throws IOException;
        boolean discard();
        default void discard(Throwable primary) {
            discard();
        }
        default boolean matchesTarget() throws IOException {
            return true;
        }
        default boolean strict() {
            return false;
        }
    }

    private static final class LegacyPublication implements Publication {
        private final AtomicConfigWriter.StagedWrite staged;
        LegacyPublication(AtomicConfigWriter.StagedWrite staged) {
            this.staged = staged;
        }
        @Override
        public boolean commit(byte[] expected) throws IOException {
            return staged.commitIfUnchanged(expected);
        }
        @Override
        public void commitAsNewFile() throws IOException {
            staged.commitAsNewFile();
        }
        @Override
        public boolean discard() {
            return staged.discard();
        }
    }

    private static final class StrictPublication implements Publication {
        private final StrictYamlPublication staged;
        StrictPublication(StrictYamlPublication staged) {
            this.staged = staged;
        }
        @Override
        public boolean commit(byte[] expected) throws IOException {
            staged.commit();
            return true;
        }
        @Override
        public void commitAsNewFile() throws IOException {
            staged.commitAsNewFile();
        }
        @Override
        public boolean discard() {
            return staged.discard(null);
        }
        @Override
        public void discard(Throwable primary) {
            staged.discard(primary);
        }
        @Override
        public boolean matchesTarget() throws IOException {
            return staged.matchesTarget();
        }
        @Override
        public boolean strict() {
            return true;
        }
    }

    static void fault(Step step) {
        Consumer<Step> fault = FAULT.get();
        if (fault != null) {
            fault.accept(step);
        }
    }

    private static Result written(String rendered, ConfigDocument candidate, String read) {
        return new Result(Outcome.WRITTEN, candidate, ConfigDocument.sha256(rendered.getBytes(StandardCharsets.UTF_8)), read,
                rendered);
    }

    private Result fail(Outcome outcome, Path absolute, OwnedPaths owned, List<String> keys, String reason) {
        return outcome == Outcome.FILE_CHANGED ? changed(logger, absolute, owned, keys, reason)
                : refuse(logger, absolute, owned, keys, reason);
    }

    /** An anchored file is refused on every write but named once per file per server run. */
    Result refuseAnchored(Path absolute, OwnedPaths owned) {
        Path canonical = absolute.normalize();
        try {
            canonical = absolute.toRealPath();
        } catch (IOException | SecurityException e) {
            logger.fine("Using the normalized path of " + absolute + " for its anchored-file warning");
        }
        if (warnedAnchored.add(canonical)) {
            warn(logger, absolute, owned, Collections.<String>emptyList(), ANCHORED
                    + " (named once per server run; the declared defaults are used for keys the file lacks)");
        }
        return new Result(Outcome.REFUSED, ANCHORED, OperatorFiles.Refusal.UNEDITABLE_CONTENT);
    }

    /** Forgets which anchored files were named, for tests that start a fresh "server run". */
    static void resetAnchorWarnings() {
        WARNED_ANCHORED.clear();
    }

    private static Result refuse(Logger logger, Path absolute, OwnedPaths owned, List<String> keys, String reason) {
        warn(logger, absolute, owned, keys, reason);
        return new Result(Outcome.REFUSED, reason, OperatorFiles.Refusal.UNEDITABLE_CONTENT);
    }

    private static Result changed(Logger logger, Path absolute, OwnedPaths owned, List<String> keys, String reason) {
        warn(logger, absolute, owned, keys, reason);
        return new Result(Outcome.FILE_CHANGED, reason, null);
    }

    private static void warn(Logger logger, Path absolute, OwnedPaths owned, List<String> keys, String reason) {
        List<String> named = keys;
        if (named.isEmpty()) {
            named = owned.isWholeFile() ? Collections.singletonList("the whole file")
                    : describe(owned.values(), owned.comments());
        }
        // Before an edit/render succeeds only ownership is known, not which keys would change.
        String label = keys.isEmpty() ? ". Keys this write owns: " : ". Keys this write would have changed: ";
        // Values are deliberately omitted: any key may hold a credential.
        logger.warning("Configuration file " + absolute + " was not written: " + reason
                + label + String.join(", ", named)
                + ". The values in memory are used; the file is unchanged.");
    }

    /** The file as the gate read it at write time, or why the write cannot start. */
    private static final class Snapshot {

        private static final String UNREADABLE = "the file cannot be read or parsed";

        private String text = "";
        private String fingerprint = ABSENT;
        private ConfigDocument original = ConfigDocument.empty();
        private ConfigDocument candidate = ConfigDocument.empty();
        private boolean absent = true;
        /** Whether the file was read and parsed (original and candidate are the file's, not empty placeholders). */
        private boolean parsed;
        private Outcome failure;
        private String reason;

        static Snapshot read(Path file, OwnedPaths owned, String expectedFingerprint, boolean strict,
                boolean startup, byte[] projected) {
            Snapshot snapshot = new Snapshot();
            ConfigLoadResult loaded = startup ? ConfigDocument.loadForStartup(file, projected)
                    : strict ? ConfigDocument.loadForStrictWrite(file) : ConfigDocument.load(file);
            if (loaded.state() == ConfigLoadResult.State.LOADED) {
                snapshot.readLoaded(file, loaded, strict, projected);
            } else if (loaded.state() != ConfigLoadResult.State.ABSENT) {
                snapshot.fail(Outcome.REFUSED, UNREADABLE);
            }
            if (snapshot.failure == null) {
                snapshot.checkPreconditions(owned, expectedFingerprint);
            }
            return snapshot;
        }

        /** Reads the bytes the load parsed; a second read that differs means the file moved in between. */
        private void readLoaded(Path file, ConfigLoadResult loaded, boolean strict, byte[] projected) {
            absent = false;
            byte[] bytes;
            try {
                bytes = projected != null ? projected : readOrNull(file, strict);
            } catch (IOException e) {
                fail(Outcome.REFUSED, UNREADABLE);
                return;
            }
            fingerprint = bytes == null ? ABSENT : ConfigDocument.sha256(bytes);
            if (!fingerprint.equals(loaded.fingerprint())) {
                fail(Outcome.FILE_CHANGED, "the file changed while it was being read");
                return;
            }
            text = decode(bytes);
            candidate = text == null ? null : OperatorWriteVerification.parseOrNull(text);
            if (candidate == null) {
                fail(Outcome.REFUSED, UNREADABLE);
                return;
            }
            original = loaded.document();
            parsed = true;
        }

        private void checkPreconditions(OwnedPaths owned, String expectedFingerprint) {
            if (expectedFingerprint != null && !expectedFingerprint.equals(fingerprint)) {
                fail(Outcome.FILE_CHANGED, "the file changed after it was read");
            } else if (owned.isWholeFile() && !absent) {
                fail(Outcome.REFUSED, "the whole file may be written only when it does not exist");
            } else if (!absent && OperatorWriteVerification.usesAnchors(OperatorWriteVerification.compose(text))) {
                fail(Outcome.REFUSED, ANCHORED);
            }
        }

        private void fail(Outcome outcome, String why) {
            failure = outcome;
            reason = why;
        }
    }

    static List<String> lines(String text) {
        return OperatorWriteVerification.lines(text);
    }

    private static byte[] readOrNull(Path file) throws IOException {
        return readOrNull(file, false);
    }

    private static byte[] readOrNull(Path file, boolean strict) throws IOException {
        try {
            return strict ? ConfigDocument.readForStrictWrite(file) : Files.readAllBytes(AtomicConfigWriter.resolve(file));
        } catch (NoSuchFileException e) {
            return null;
        }
    }

    private static String decode(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    /** Key names for a warning: a key below a secret-shaped key is redacted; comment paths are marked. */
    private static List<String> describe(List<List<String>> values, List<List<String>> comments) {
        List<String> result = new ArrayList<>();
        for (List<String> path : values) {
            result.add(redacted(path));
        }
        for (List<String> path : comments) {
            if (!values.contains(path)) {
                result.add(redacted(path) + " (comment)");
            }
        }
        return result;
    }

    static String redacted(List<String> path) {
        StringBuilder text = new StringBuilder();
        boolean secret = false;
        for (String key : path) {
            if (text.length() > 0) {
                text.append('.');
            }
            text.append(secret ? "<redacted>" : key);
            secret |= SecretNames.matches(key);
        }
        return text.toString();
    }
}
