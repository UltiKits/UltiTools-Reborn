package com.ultikits.ultitools.utils;

import com.ultikits.ultitools.scheduling.internal.FrameworkScheduling;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;

import java.io.IOException;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Server;
import org.bukkit.plugin.PluginDescriptionFile;
import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.UltiTools;

/**
 * The three command-facing entry points behind {@code /ulticloud login|logout|status}.
 * <p>
 * As of plan 16-09 (D-17) this class owns no state of its own and exposes no generation-shaped or
 * {@code TokenEntity}-shaped public surface -- everything that used to be a fine-grained public
 * static (the generation triple, {@code saveToken}/{@code clearToken}/{@code refreshToken}/
 * {@code loadSavedToken}, the start/stop pairs for polling and refresh) is gone outright, not
 * deprecated: {@link CloudSession} instance methods now carry that behaviour, reached only through
 * {@link #login(DeviceLoginListener)}, {@link #logout()} and
 * {@link #status()} below. Keeping a delegating shim for any of them would leave the generation
 * convention callable, which is exactly what issue #298's second acceptance criterion requires to
 * stop being true (see plan 16-08's {@link CloudSession} javadoc for the mechanism this replaced).
 * <p>
 * {@code CredentialStaticSurfaceInvariantTest} enforces this structurally: no public static method
 * anywhere in this package may accept or return a {@code TokenEntity} or a generation (D-18), so a
 * static bypass of the session's credential commit cannot be reintroduced unnoticed. As of 6.3.1 the
 * 6.3.0 user token is neither stored nor sent (plan 22-24 removed its store); the server credential is
 * committed only through {@link CloudSession#commitCredential(ServerCredential)}.
 * <p>
 * Marked {@link ApiStatus.Internal} -- this class exists to serve {@code CloudLoginCommand}'s three
 * {@code @CmdMapping} methods and is not part of the framework's public API.
 */
@ApiStatus.Internal
public class CloudAuthManager {

    /** The longest {@code suggestedName} UltiCloud accepts, in code points (contract answer 13). */
    static final int MAX_SUGGESTED_NAME_CODE_POINTS = 64;
    /** The message a login reports when an overlapping login already replaced its session. */
    static final String LOGIN_IN_PROGRESS = "Another login attempt is already in progress; please try again";
    /** The reason {@link #loginWithCode} reports for a code that does not have the contract's shape. */
    static final String INVALID_REPAIR_CODE = "the code is not a valid UltiCloud re-pair code";
    private static final long RECONNECT_COOLDOWN_MS = 10_000L;

    private CloudAuthManager() {
    }

    /**
     * Links this server to UltiCloud with the RFC 8628 device authorization grant (protocol v2).
     * <p>
     * Runs the already-linked check (a credential held by the current session or stored in
     * {@code credentials.json}), the rate-limit check, then replaces the current session and returns.
     * The device-code request and the polling run on the new session's own poll executor, so a
     * caller on the server's primary thread is never blocked on the network; their outcome reaches
     * {@code listener} on that executor's thread.
     * <p>
     * The lock structure is the one the 6.3.0 magic-link login used, unchanged: {@code CloudSession.class},
     * then the captured session's monitor, the re-check, the
     * {@code sessionAtCheck != CloudSession.current()} guard, {@code disableCloud(sessionAtCheck)},
     * {@code startNew()} -- the documented lock order of {@link CloudSession}'s class javadoc.
     *
     * @param listener receives every outcome; must not be {@code null}
     * @since 6.3.1
     */
    public static void login(DeviceLoginListener listener) {
        Objects.requireNonNull(listener, "listener");
        start(listener, session -> session.beginDeviceLogin(listener));
    }

    /**
     * Links this server with a device code UltiCloud has already approved: the single-use code the panel's
     * "Revoke and re-pair" action shows, typed as {@code /ulticloud login <code>} (issue #869). No new device code
     * is requested; the code is exchanged through the same {@code POST /v1/device/token} poll a normal login uses,
     * and a grant is stored, and the connection started, exactly as for a normal login. The credential it yields
     * belongs to the server record the code was bound to, so the server keeps its id, name and history.
     * <p>
     * The already-linked check, the rate limit and the session replacement are those of
     * {@link #login(DeviceLoginListener)}; {@link DeviceLoginListener#onCode} is never called. A code that does not
     * have the contract's shape is refused through {@link DeviceLoginListener#onRequestFailed} before anything else,
     * and never sent. A used, unknown or expired code ends in {@link DeviceLoginListener#onExpired}. The code is a
     * bearer secret: it is never logged or echoed.
     *
     * @param deviceCode the code from the panel
     * @param listener   receives every outcome; must not be {@code null}
     * @since 6.4.0
     */
    public static void loginWithCode(String deviceCode, DeviceLoginListener listener) {
        Objects.requireNonNull(listener, "listener");
        if (!isWellFormedRepairCode(deviceCode)) {
            listener.onRequestFailed(INVALID_REPAIR_CODE);
            return;
        }
        start(listener, session -> session.beginCodeLogin(deviceCode, listener));
    }

    /**
     * @param code the text an operator typed after {@code /ulticloud login}, or {@code null}
     * @return {@code true} when it has the shape of an UltiCloud device code ({@code ^[A-Za-z0-9_-]{43,128}$})
     * @since 6.4.0
     */
    public static boolean isWellFormedRepairCode(String code) {
        return DeviceAuthorizationClient.isWellFormedDeviceCode(code);
    }

    /**
     * The checks and the session replacement shared by both logins; {@code begin} then starts the network part on
     * the new session.
     */
    private static void start(DeviceLoginListener listener, Consumer<CloudSession> begin) {
        CloudSession sessionAtCheck = CloudSession.current();
        ServerCredential linked = linkedCredential(sessionAtCheck);
        if (linked != null) {
            listener.onAlreadyLinked(linked.getServerName());
            return;
        }
        if (!ApiRateLimiter.isLoginAllowed()) {
            listener.onRateLimited(ApiRateLimiter.getRemainingCooldown("login", 60_000));
            return;
        }
        // Issue #466: everything from the re-check through replacing the session is one atomic
        // region against CloudSession#commitCredential, acquiring CloudSession.class BEFORE
        // sessionAtCheck's own monitor -- the same order CloudSession#startNew() uses. Synchronizing
        // on sessionAtCheck alone and letting disableCloud()'s own synchronized(CloudSession.class)
        // block run inside it would invert that order: an AB-BA deadlock against a concurrent
        // startNew(). Holding both here means a grant from an earlier login attempt either commits
        // before this region (and the re-check sees it) or cannot enter commitCredential() until
        // disableCloud() has invalidated the session, so it is discarded instead of orphaned.
        CloudSession newSession;
        synchronized (CloudSession.class) {
            synchronized (sessionAtCheck) {
                // A grant from an earlier login attempt can still commit onto sessionAtCheck between
                // the check above and this line; it is reported as already linked, not replaced.
                linked = linkedCredential(sessionAtCheck);
                if (linked != null) {
                    listener.onAlreadyLinked(linked.getServerName());
                    return;
                }
                // Round-14 review (PR #464): ApiRateLimiter#isAllowed's check-then-set is not atomic,
                // so two overlapping logins can both pass it against the same sessionAtCheck. The
                // second must not call startNew() -- that would invalidate the FIRST login's fresh
                // session, whose code is already on its way to the operator. This read is stable:
                // only startNew() changes current(), and it also holds CloudSession.class.
                if (sessionAtCheck != CloudSession.current()) {
                    listener.onRequestFailed(LOGIN_IN_PROGRESS);
                    return;
                }
                listener.onRequesting();
                // Round-1 review (PR #464): startNew() tears down only the session's own resources;
                // the global server monitor and player-event manager are stopped only by
                // disableCloud(session). Tearing the stale session down completely first means a
                // failed or abandoned device login never leaves them wired to a closed socket.
                PluginInitiationUtils.disableCloud(sessionAtCheck);
                newSession = CloudSession.startNew();
            }
        }
        // The device-code request (or the code exchange) is a network call: it stays outside both
        // locks and off the caller's thread, on the new session's own executor.
        begin.accept(newSession);
    }

    /**
     * The current credential for status, login and logout. The session is its one owner (plan 22-21 fix): every
     * change to the stored entry -- device login, rotation, logout, rejection -- updates the session's copy in the
     * same step, so the two never diverge. The file is read only when the session holds no credential (it has not
     * adopted one yet, for example while cloud features are off at startup), so logout still revokes and deletes a
     * stored credential the running session never loaded.
     *
     * @return the credential {@code session} holds, else the one stored in
     *         {@code credentials.json}, else {@code null}
     */
    static ServerCredential linkedCredential(CloudSession session) {
        ServerCredential held = session.getCredential();
        return held != null ? held : ServerCredentialStore.load();
    }

    /**
     * @return the running framework version, sent verbatim (a {@code -SNAPSHOT} suffix included):
     *         the plugin description's version, else {@code env.yml}'s, else {@code unknown}
     */
    // UltiTools.getEnv() throws an unchecked ConfigurationException when env.yml is missing; the
    // version is then simply unknown.
    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    static String runningFrameworkVersion() {
        UltiTools plugin = UltiTools.getInstance();
        PluginDescriptionFile description = plugin == null ? null : plugin.getDescription();
        if (description != null && description.getVersion() != null && !description.getVersion().trim().isEmpty()) {
            return description.getVersion();
        }
        try {
            String version = UltiTools.getEnv().getString("version");
            if (version != null && !version.trim().isEmpty()) {
                return version;
            }
        } catch (RuntimeException e) {
            // Fall through to "unknown".
        }
        return "unknown";
    }

    /**
     * @return the server's MOTD as plain text, at most {@value #MAX_SUGGESTED_NAME_CODE_POINTS} code
     *         points, or {@code null} when there is no server or the MOTD is blank (the field is then
     *         omitted; the owner names the server on the confirmation page either way)
     */
    @SuppressWarnings("deprecation") // Server#getMotd(): the legacy-text form is what is wanted here
    static String suggestedServerName() {
        Server server = Bukkit.getServer();
        return server == null ? null : normaliseSuggestedName(server.getMotd());
    }

    /**
     * @param motd a legacy-formatted MOTD, or {@code null}
     * @return the MOTD without colour codes, with every run of whitespace or control characters
     *         collapsed to one space, trimmed and cut to {@value #MAX_SUGGESTED_NAME_CODE_POINTS}
     *         code points without splitting a surrogate pair; {@code null} when nothing remains
     */
    static String normaliseSuggestedName(String motd) {
        if (motd == null) {
            return null;
        }
        String plain = ChatColor.stripColor(motd);
        StringBuilder builder = new StringBuilder(plain.length());
        boolean pendingSpace = false;
        int index = 0;
        while (index < plain.length()) {
            int codePoint = plain.codePointAt(index);
            index += Character.charCount(codePoint);
            if (Character.isWhitespace(codePoint) || Character.isISOControl(codePoint)
                    || Character.isSpaceChar(codePoint)) {
                pendingSpace = builder.length() > 0;
                continue;
            }
            if (pendingSpace) {
                builder.append(' ');
                pendingSpace = false;
            }
            builder.appendCodePoint(codePoint);
        }
        String name = builder.toString();
        if (name.isEmpty()) {
            return null;
        }
        if (name.codePointCount(0, name.length()) > MAX_SUGGESTED_NAME_CODE_POINTS) {
            name = name.substring(0, name.offsetByCodePoints(0, MAX_SUGGESTED_NAME_CODE_POINTS)).trim();
        }
        return name;
    }

    /**
     * @return this server's stored install id ({@code uuid} in {@code credentials.json}) normalised by
     *         {@link LegacyServerId#canonical(String)}, or {@code null}; reads only, never writes
     */
    static String storedLegacyServerUuid() {
        CredentialStore.ReadResult result = CredentialStore.read();
        if (!result.isParsed()) {
            return null;
        }
        Object uuid = result.data().get("uuid");
        return uuid instanceof String ? LegacyServerId.canonical((String) uuid) : null;
    }

    /**
     * Tears down cloud features unconditionally, then asynchronously revokes and deletes the
     * protocol v2 credential. The revoke and delete finish after this method returns; use
     * {@link #logoutReporting(Consumer)} to observe their outcome. In both forms teardown must run
     * even when there is nothing to clear (an expired-but-still-connected session is the case that
     * most needs logout to take effect), and the credential is read only <b>after</b> teardown so an
     * in-flight login that commits mid-teardown is still caught and cleared -- see
     * {@code CloudLoginCommand.logout(CommandSender)}'s own comments for why that order matters.
     * <p>
     * This method captures {@link CloudSession#current()} exactly
     * once -- in the statement below, immediately before teardown begins -- and passes that captured
     * reference to {@link PluginInitiationUtils#disableCloud(CloudSession)}, which acts on and
     * returns that exact instance. The revoke-and-delete decision then acts on the returned reference,
     * never on a second, independent call to {@link CloudSession#current()} taken after teardown
     * returns. Reading {@code current()} a second time, afterward, used to be exactly the bug: a
     * concurrent {@code login()} (unsynchronized, and reachable from a different thread via
     * {@code @RunAsync}) can install a brand-new session with {@link CloudSession#startNew()}
     * in the gap while teardown is running, and that second read would then see the NEW session's
     * (always {@code null}) credential instead of the one actually being logged out of -- concluding
     * "nothing to clear" and leaving the real credential on disk. Acting on the one reference this
     * method already holds makes that race structurally impossible: there is no second read left to
     * disagree with the first. This method deliberately does <b>not</b> call
     * {@link CloudSession#startNew()} itself any more either; clearing the torn-down session in
     * place is sufficient, and the next real login installs a fresh session via its own
     * {@code CloudSession.startNew()} call, exactly as it always has.
     * <p>
     * <b>Round-1 external review finding:</b> the paragraph above establishes WHICH session this
     * method acts on, but not what its delete is safe to remove. A concurrent {@code login()} can
     * write a fresh credential to the same shared document while this session's teardown is in
     * flight, so the delete is a compare-and-delete keyed on the retiring credential's id
     * ({@link ServerCredentialStore#deleteIfMatches(String)}): it never removes a credential the
     * torn-down session did not hold. A {@code login()} that installs its new session <b>after</b>
     * this method's single read of {@link CloudSession#current()} has lost the session race
     * regardless -- {@link CloudSession#startNew()} invalidates whatever session it replaces.
     *
     * @return {@code true} if a credential existed and cleanup was started, or a pending authentication
     *         attempt was cancelled (real-machine UAT fix, plan 16-08 -- see
     *         {@link CloudSession#hasAnythingToClear()}); {@code false} if there was nothing to
     *         clear and nothing pending (teardown still ran regardless)
     * @throws IOException never as of 6.3.1 (a failed local delete is reported by the asynchronous
     *         task); kept in the 6.3.0 signature
     */
    public static synchronized boolean logout() throws IOException {
        return beginLogout(outcome -> { });
    }

    /**
     * Stops the captured session synchronously, then revokes and deletes its credential on a framework
     * asynchronous task. The callback runs on that task, or inline when no credential is held.
     * A local storage failure is reported as {@link LogoutOutcome#LOCAL_DELETE_FAILED}, never as deletion.
     *
     * @param onDone receives the completed outcome
     * @since 6.3.1
     */
    public static synchronized void logoutReporting(Consumer<LogoutOutcome> onDone) {
        Objects.requireNonNull(onDone, "onDone");
        beginLogout(onDone);
    }

    private static boolean beginLogout(Consumer<LogoutOutcome> onDone) {
        CloudSession tornDown;
        ServerCredential retiring;
        boolean hadAnything;
        boolean cancelled;
        synchronized (CloudSession.class) {
            CloudSession session = CloudSession.current();
            // S-32: the buffered state goes BEFORE the teardown, so the flush inside
            // invalidate() finds the store detached and writes nothing.
            session.discardCloudState();
            tornDown = PluginInitiationUtils.disableCloud(session);
            retiring = linkedCredential(tornDown);
            hadAnything = tornDown.hasAnythingToClear() || retiring != null;
            cancelled = tornDown.consumePendingCancellation();
        }
        if (retiring == null) {
            onDone.accept(cancelled ? LogoutOutcome.CANCELLED_PENDING : LogoutOutcome.NOT_LINKED);
        } else {
            final CloudSession owner = tornDown;
            final ServerCredential credential = retiring;
            FrameworkScheduling.scheduler().async().run(() -> {
                CloudHttp.Response response = CloudHttp.postJson("/v1/agent/credential/revoke", null,
                        credential.bearerValue());
                if (!deleteLocally(owner, credential)) {
                    onDone.accept(LogoutOutcome.LOCAL_DELETE_FAILED);
                    return;
                }
                onDone.accept(response.outcome() == CloudHttp.Outcome.OK
                        && (response.status() == 200 || response.status() == 401)
                        ? LogoutOutcome.REVOKED : LogoutOutcome.DELETED_LOCALLY_REVOKE_FAILED);
            });
        }
        return hadAnything;
    }

    /**
     * Deletes the retired credential from the local store. A storage failure is logged with its
     * cause class only and reported as {@link LogoutOutcome#LOCAL_DELETE_FAILED}; the session no
     * longer holds the credential either way, so running logout again retries the delete.
     */
    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    private static boolean deleteLocally(CloudSession owner, ServerCredential credential) {
        try {
            owner.completeCredentialLogout(credential);
            return true;
        } catch (RuntimeException failure) {
            UltiTools framework = UltiTools.getInstance();
            Logger logger = framework == null ? Logger.getLogger("UltiTools") : framework.getLogger();
            logger.log(Level.WARNING, "UltiCloud: the server credential could not be "
                    + "deleted from the local credentials file (" + failure.getClass().getSimpleName() + ").");
            return false;
        }
    }

    /**
     * Completed unlink outcomes; none contains a credential.
     * {@link #LOCAL_DELETE_FAILED} (since 6.4.0): the local credentials file could not be updated, so
     * the credential is still on disk; whether the revoke reached UltiCloud is not reported.
     * @since 6.3.1
     */
    public enum LogoutOutcome {
        NOT_LINKED, REVOKED, DELETED_LOCALLY_REVOKE_FAILED, CANCELLED_PENDING, LOCAL_DELETE_FAILED
    }

    /**
     * Requests an immediate connection attempt without waiting for the network. The ten-second
     * cooldown applies to every invocation, including one refused by the current connection state.
     *
     * @return whether an attempt was queued, or why the request was refused
     * @since 6.3.1
     */
    public static synchronized ReconnectResult reconnect() {
        if (!ApiRateLimiter.isAllowed("reconnect", RECONNECT_COOLDOWN_MS)) {
            return new ReconnectResult(ReconnectResult.Kind.RATE_LIMITED,
                    Math.max(1L, ApiRateLimiter.getRemainingCooldown("reconnect", RECONNECT_COOLDOWN_MS)));
        }
        return new ReconnectResult(CloudSession.current().reconnectNow(), 0L);
    }

    /**
     * Immutable result of a manual reconnect request; an accepted attempt runs asynchronously.
     *
     * @since 6.3.1
     */
    public static final class ReconnectResult {
        /**
         * Whether a retry was accepted, or the reason no retry was queued.
         *
         * @since 6.3.1
         */
        public enum Kind {
            STARTED, ALREADY_CONNECTED, ALREADY_CONNECTING, UPGRADE_REQUIRED, NOT_LINKED, RATE_LIMITED
        }

        private final Kind kind;
        private final long remainingSeconds;

        ReconnectResult(Kind kind, long remainingSeconds) {
            this.kind = kind;
            this.remainingSeconds = remainingSeconds;
        }

        /** @return the result of this request */
        public Kind getKind() {
            return kind;
        }

        /** @return remaining cooldown seconds when rate-limited, otherwise zero */
        public long getRemainingSeconds() {
            return remainingSeconds;
        }
    }

    /**
     * @return an immutable snapshot of the current session's connection state, for
     *         {@code /ulticloud status} to render -- never the token itself (D-18)
     */
    public static CloudStatus status() {
        CloudSession session = CloudSession.current();
        synchronized (session) {
            ServerCredential linked = linkedCredential(session);
            String serverName = linked == null ? null : linked.getServerName();
            String serverId = linked == null ? null : linked.getServerId();
            return new CloudStatus(linked != null, serverName, serverId, session.connectionSnapshot(linked));
        }
    }

    /**
     * An immutable view of {@link #status()}'s result. Deliberately carries only the fields
     * {@code /ulticloud status} actually prints -- never a {@code TokenEntity} reference -- so this
     * type cannot become a second way to leak the token past the D-18 guard.
     */
    public static final class CloudStatus {

        private static final MessageKey CONNECTED =
                MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.connection.connected");
        private static final MessageKey CONNECTING =
                MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.connection.connecting");
        private static final MessageKey BACKOFF =
                MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.connection.backoff");
        private static final MessageKey PLAN_LIMITED =
                MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.connection.plan_limited");
        private static final MessageKey UPGRADE_REQUIRED =
                MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.connection.upgrade_required");
        private static final MessageKey SUPERSEDED =
                MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.connection.superseded");
        private static final MessageKey SERVER_ID_MISMATCH =
                MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.connection.server_id_mismatch");
        private static final MessageKey NOT_CONNECTED =
                MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.connection.not_connected");

        private final boolean linked;
        private final String serverName;
        private final String serverId;
        private final CloudSession.ConnectionSnapshot connection;

        private CloudStatus(boolean linked, String serverName, String serverId,
                CloudSession.ConnectionSnapshot connection) {
            this.linked = linked;
            this.serverName = serverName;
            this.serverId = serverId;
            this.connection = connection;
        }

        /** @return a description of the current connection for the operator
         * @since 6.3.1
         */
        public String getConnectionDescription() {
            return connection.description();
        }

        /** Command rendering defers locale selection to the sender. */
        @ApiStatus.Internal
        public Text connectionText() {
            return switch (connection.state()) {
                case OPEN -> Text.of(connection.connected() ? CONNECTED : CONNECTING);
                case CONNECTING -> Text.of(CONNECTING);
                case BACKOFF -> Text.of(BACKOFF, Arg.number("seconds", connection.delay()),
                        Arg.number("attempt", connection.attempt()));
                case PLAN_LIMITED -> Text.of(PLAN_LIMITED, Arg.number("minutes", connection.delay()));
                case UPGRADE_REQUIRED -> Text.of(UPGRADE_REQUIRED);
                case SUPERSEDED -> Text.of(SUPERSEDED);
                case SERVER_ID_MISMATCH -> Text.of(SERVER_ID_MISMATCH);
                default -> Text.of(NOT_CONNECTED);
            };
        }

        /** Diagnose the stopped connection independently of the credential now on disk. */
        @ApiStatus.Internal
        public boolean credentialRejected() {
            return connection.state() == AgentConnection.State.CREDENTIAL_REJECTED;
        }

        @ApiStatus.Internal
        public boolean serverIdMismatch() {
            return connection.state() == AgentConnection.State.SERVER_ID_MISMATCH;
        }

        @ApiStatus.Internal
        public boolean hasReplacementCredential() {
            return connection.replacement();
        }

        /** @return {@code true} only while the current agent connection is open */
        public boolean isConnected() {
            return connection.connected();
        }

        /**
         * @return {@code true} if this server holds a protocol v2 server credential
         * @since 6.3.1
         */
        public boolean isLinked() {
            return linked;
        }

        /**
         * @return the linked server's name as chosen on the confirmation page, or {@code null} if not
         *         linked or no name was returned
         * @since 6.3.1
         */
        public String getServerName() {
            return serverName;
        }

        /**
         * @return the linked server's public id, or {@code null} if not linked
         * @since 6.3.1
         */
        public String getServerId() {
            return serverId;
        }
    }

    /**
     * The outcomes of {@link #login(DeviceLoginListener)}. {@link #onAlreadyLinked},
     * {@link #onRateLimited}, {@link #onRequesting} and an overlapping-login
     * {@link #onRequestFailed} are called on the caller's thread before {@code login} returns; every
     * other callback arrives later on the login session's poll executor thread.
     *
     * @since 6.3.1
     */
    public interface DeviceLoginListener {

        /** @param serverName the name this server is linked under, or {@code null} */
        void onAlreadyLinked(String serverName);

        /** @param seconds the remaining cooldown before another login attempt is allowed */
        void onRateLimited(long seconds);

        /**
         * The device-code request is about to be made -- or, for {@link #loginWithCode}, the exchange of the
         * supplied code.
         */
        void onRequesting();

        /**
         * A device code was issued; show it to the operator.
         *
         * @param verificationUri         the page where the owner enters the code
         * @param userCode                the {@code XXXX-XXXX} code
         * @param verificationUriComplete the page with the code filled in
         * @param expiresInSeconds        how long the code stays valid
         */
        void onCode(String verificationUri, String userCode, String verificationUriComplete, long expiresInSeconds);

        /** @param reason why no device code could be obtained */
        void onRequestFailed(String reason);

        /**
         * The owner confirmed and the credential was saved.
         *
         * @param serverName the name chosen on the confirmation page, or {@code null}
         * @param serverId   the server's public id
         */
        default void onLinked(String serverName, String serverId) {
            // The session logs the linked line itself.
        }

        /** The owner refused on the confirmation page. */
        default void onDenied() {
            // The session logs the denied line itself.
        }

        /** The code expired before it was confirmed. */
        default void onExpired() {
            // The session logs the expired line itself.
        }

        /**
         * UltiCloud rejected the request.
         *
         * @param code    the backend error code
         * @param message the backend message, sanitised
         */
        default void onRejected(String code, String message) {
            // The session logs the rejected line itself.
        }
    }
}
