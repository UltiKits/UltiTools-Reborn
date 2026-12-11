package com.ultikits.ultitools.utils;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.exceptions.DataAccessException;

/**
 * The only reader and writer of the {@code cloud_credential} entry of
 * {@code <server root>/.ultikits/credentials.json}, always through {@link CredentialStore}.
 * <p>
 * The entry is {@code {credential, credentialId, serverId, userId, serverName, linkedAt}}. Saving it
 * removes the 6.3.0 user token ({@code cloud_token}) in the same atomic write, because a server holds
 * only its server credential from protocol v2 on. Every other key -- the 32-hex {@code uuid} install
 * id among them -- is carried through unchanged.
 * <p>
 * <b>Why these writes cannot overwrite operator content.</b> {@code credentials.json} is
 * framework-owned state, not operator configuration: {@link CredentialStore} is its sole owner, it is
 * created and maintained by the framework alone (owner-only file mode), and no operator workflow
 * edits it. Both write paths here change only the two framework keys named above inside one
 * {@link CredentialStore#update} call, and {@link CredentialStore#update} refuses to write over a
 * file it cannot parse, so a hand-damaged file is never replaced.
 *
 * @since 6.3.1
 */
final class ServerCredentialStore {

    /** The document key of the server credential. */
    static final String KEY = "cloud_credential";
    /** The document key of the 6.3.0 user OAuth token, which a successful link removes. */
    static final String LEGACY_TOKEN_KEY = "cloud_token";

    /** Whether the current malformed entry was already reported, so one bad file warns once. */
    private static final AtomicBoolean REPORTED_MALFORMED = new AtomicBoolean();

    private ServerCredentialStore() {
    }

    /**
     * @return the stored credential, or {@code null} when the file is absent or unreadable, the key is
     *         missing, or the entry is malformed (reported once with a WARNING that names the file,
     *         never the content)
     */
    static ServerCredential load() {
        CredentialStore.ReadResult result = CredentialStore.read();
        if (!result.isParsed()) {
            // Absent: nothing linked. Unreadable: CredentialStore reports the file itself.
            return null;
        }
        Object entry = result.data().get(KEY);
        if (entry == null) {
            return null;
        }
        ServerCredential credential = ServerCredential.fromDocument(entry);
        if (credential == null) {
            if (REPORTED_MALFORMED.compareAndSet(false, true)) {
                UltiTools framework = UltiTools.getInstance();
                Logger logger = framework == null ? Logger.getLogger("UltiTools") : framework.getLogger();
                logger.log(Level.WARNING,
                    "UltiCloud: the " + KEY + " entry in " + CredentialStore.CREDENTIAL_FILE_NAME
                        + " is not a valid server credential and was ignored. Run /ulticloud login to "
                        + "link this server again.");
            }
            return null;
        }
        REPORTED_MALFORMED.set(false);
        return credential;
    }

    /** Reads only the current file; the ordinary credential load still owns migration and diagnostics. */
    static ServerCredential peekCurrent() {
        try {
            CredentialStore.ReadResult result = CredentialStore.peekCurrent();
            return result.isParsed() ? ServerCredential.fromDocument(result.data().get(KEY)) : null;
        } catch (DataAccessException | SecurityException unreadable) {
            return null;
        }
    }

    /**
     * Writes {@code credential} under {@link #KEY} and removes {@link #LEGACY_TOKEN_KEY}, in one
     * atomic write. Framework-owned state only; see the class javadoc for why this cannot overwrite
     * operator content.
     *
     * @param credential the credential to persist
     * @throws com.ultikits.ultitools.exceptions.DataAccessException if the write fails or the
     *         current file cannot be parsed
     */
    static void save(ServerCredential credential) {
        CredentialStore.update(document -> {
            document.put(KEY, credential.toDocument());
            document.remove(LEGACY_TOKEN_KEY);
            return document;
        });
        REPORTED_MALFORMED.set(false);
    }

    /**
     * Replaces the secret and its public id of the stored credential with a rotated pair (plan 22-21, D-10), in one
     * {@link CredentialStore#update} -- one atomic, owner-only write. Every other field of the entry (the server id
     * among them) and every other key of the file is kept. Nothing is written when no valid credential is stored, or
     * when the stored one belongs to another server identity, because a rotation can only replace the credential the
     * rotating session holds. Called only by {@link CloudSession#rotateCredential}, which updates its in-memory
     * credential in the same monitor region (the session is the one owner of the current credential). Framework-owned
     * state only; see the class javadoc for why this cannot overwrite operator content. The secret is never logged.
     *
     * @param serverId     the server id of the credential being rotated
     * @param credential   the new {@code ucs_} secret
     * @param credentialId the new credential's public id
     * @return {@code true} when the new credential is stored
     * @throws com.ultikits.ultitools.exceptions.DataAccessException if the write fails or the current file cannot be
     *         parsed
     */
    static boolean replace(String serverId, String credential, String credentialId) {
        if (serverId == null || !ServerCredential.isWellFormedSecret(credential) || credentialId == null
                || credentialId.isEmpty()) {
            return false;
        }
        // Like delete(): no matching entry means no update, preserving the file's exact bytes. The check is
        // repeated inside the update, under the store's lock, for a change in between.
        CredentialStore.ReadResult current = CredentialStore.read();
        ServerCredential present = current.isParsed() ? ServerCredential.fromDocument(current.data().get(KEY)) : null;
        if (present == null || !serverId.equals(present.getServerId())) {
            return false;
        }
        AtomicBoolean replaced = new AtomicBoolean();
        CredentialStore.update(document -> {
            Object entry = document.get(KEY);
            ServerCredential stored = ServerCredential.fromDocument(entry);
            if (stored != null && serverId.equals(stored.getServerId())) {
                java.util.Map<String, Object> updated = new java.util.LinkedHashMap<>();
                for (java.util.Map.Entry<?, ?> field : ((java.util.Map<?, ?>) entry).entrySet()) {
                    updated.put(String.valueOf(field.getKey()), field.getValue());
                }
                updated.put(ServerCredential.FIELD_CREDENTIAL, credential);
                updated.put(ServerCredential.FIELD_CREDENTIAL_ID, credentialId);
                document.put(KEY, updated);
                replaced.set(true);
            }
            return document;
        });
        REPORTED_MALFORMED.set(false);
        return replaced.get();
    }

    /**
     * Removes the credential only if its public id still matches the rejected connection's id.
     * The comparison and removal share one CredentialStore lock acquisition, so a newer login or
     * rotation cannot be erased by a late rejection. Framework-owned state only; see the class
     * javadoc for why this cannot overwrite operator content.
     *
     * @param credentialId the id used by the rejected connection
     * @return whether that entry was removed
     */
    static boolean deleteIfMatches(String credentialId) {
        if (credentialId == null) {
            return false;
        }
        AtomicBoolean removed = new AtomicBoolean();
        CredentialStore.update(document -> {
            ServerCredential stored = ServerCredential.fromDocument(document.get(KEY));
            if (stored != null && credentialId.equals(stored.getCredentialId())) {
                document.remove(KEY);
                document.remove(LEGACY_TOKEN_KEY);
                removed.set(true);
            }
            return document;
        });
        return removed.get();
    }

    /**
     * Removes the unusable pre-v2 token only when it exists. CredentialStore is the sole owner of
     * this framework state, not operator configuration; the hard cut retained no old signing key
     * and supports no token exchange. No token means no update, preserving the file's exact bytes.
     *
     * @return whether the token was removed and a server credential was present beside it
     */
    static LegacyTokenRemoval removeLegacyToken() {
        CredentialStore.ReadResult result = CredentialStore.read();
        if (!result.isParsed() || !result.data().containsKey(LEGACY_TOKEN_KEY)) {
            return LegacyTokenRemoval.NONE;
        }
        java.util.concurrent.atomic.AtomicReference<LegacyTokenRemoval> removal =
                new java.util.concurrent.atomic.AtomicReference<>(LegacyTokenRemoval.NONE);
        CredentialStore.update(document -> {
            if (document.containsKey(LEGACY_TOKEN_KEY)) {
                removal.set(document.containsKey(KEY) ? LegacyTokenRemoval.REMOVED_BESIDE_CREDENTIAL
                        : LegacyTokenRemoval.REMOVED_UNLINKED);
                document.remove(LEGACY_TOKEN_KEY);
            }
            return document;
        });
        return removal.get();
    }

    enum LegacyTokenRemoval {
        NONE, REMOVED_UNLINKED, REMOVED_BESIDE_CREDENTIAL
    }

    /**
     * Removes only the {@link #KEY} entry. The file is not rewritten when the entry is absent.
     * Framework-owned state only; see the class javadoc.
     *
     * @return {@code true} if an entry existed and was removed
     */
    static boolean delete() {
        CredentialStore.ReadResult result = CredentialStore.read();
        if (!result.isParsed() || !result.data().containsKey(KEY)) {
            return false;
        }
        AtomicBoolean existed = new AtomicBoolean();
        CredentialStore.update(document -> {
            existed.set(document.remove(KEY) != null);
            return document;
        });
        return existed.get();
    }
}
