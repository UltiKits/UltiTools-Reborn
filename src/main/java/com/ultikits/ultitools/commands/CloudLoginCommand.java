package com.ultikits.ultitools.commands;

import java.util.List;
import java.util.logging.Level;

import static com.ultikits.ultitools.commands.CoreCommandKeys.*;

import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.RemoteConsoleCommandSender;
import org.bukkit.entity.Player;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.annotations.command.CmdSender;
import com.ultikits.ultitools.annotations.command.CmdTarget;
import com.ultikits.ultitools.manager.CommandExecutionManager;
import com.ultikits.ultitools.utils.CloudAuthManager;

/**
 * Links this server to UltiCloud with a device code (protocol v2).
 *
 * Usage:
 *   /ulticloud login  — Link this server to UltiCloud
 *   /ulticloud login &lt;code&gt; — Reattach this server with the re-pair code from the panel (as of 6.4.0)
 *   /ulticloud logout — Unlink this server and revoke its credential
 *   /ulticloud status — Show link and connection status
 *   /ulticloud reconnect — Retry the UltiCloud connection now
 */
@CmdExecutor(description = "UltiCloud Authentication Commands", alias = "ulticloud", requireOp = true)
@CmdTarget(CmdTarget.CmdTargetType.CONSOLE)
public class CloudLoginCommand extends BaseCommandExecutor {

    /**
     * Starts the device login. Deliberately <b>not</b> {@code @RunAsync} (#740): since 6.3.0 a
     * synchronous body on the primary thread runs inside the dispatch ({@code BaseCommandExecutor},
     * #541), so the first line reaches the sender before the dispatch returns -- the moment RCON sends
     * its reply. The network work runs on the login session's own executor (inside
     * {@link CloudAuthManager#login(CloudAuthManager.DeviceLoginListener)}), so this body never
     * blocks the server thread.
     *
     * @param sender the console, RCON, or another console-class sender
     */
    @CmdMapping(format = "login")
    public void login(@CmdSender CommandSender sender) {
        if (refusePanelAuthentication(sender)) {
            return;
        }
        CloudAuthManager.login(new LoginOutput(sender, false));
    }

    /**
     * Reattaches this server with the single-use code the panel's "Revoke and re-pair" action shows (issue #869).
     * The code is exchanged through the same device-token poll a plain {@code /ulticloud login} uses, and the
     * credential is stored the same way; the server keeps its UltiCloud id, name and history. Like the plain form,
     * this body is not {@code @RunAsync}: the exchange runs on the login session's executor. The code is a secret
     * and is never echoed or logged; text that cannot be a code is refused here and never sent.
     *
     * @param sender the console, RCON, or another console-class sender
     * @param code   the re-pair code
     * @since 6.4.0
     */
    @CmdMapping(format = "login <code>")
    public void login(@CmdSender CommandSender sender, @CmdParam("code") String code) {
        if (refusePanelAuthentication(sender)) {
            return;
        }
        if (!CloudAuthManager.isWellFormedRepairCode(code)) {
            say(sender, ULTICLOUD_LOGIN_INVALID_CODE);
            return;
        }
        CloudAuthManager.loginWithCode(code, new LoginOutput(sender, true));
    }

    @CmdMapping(format = "logout")
    public void logout(@CmdSender CommandSender sender) {
        if (refusePanelAuthentication(sender)) {
            return;
        }
        say(sender, ULTICLOUD_LOGOUT_UNLINKING);
        CloudAuthManager.logoutReporting(outcome -> {
            switch (outcome) {
                case REVOKED:
                    say(sender, ULTICLOUD_LOGOUT_REVOKED);
                    say(sender, ULTICLOUD_LOGOUT_LINK_AGAIN);
                    break;
                case DELETED_LOCALLY_REVOKE_FAILED:
                    say(sender, ULTICLOUD_LOGOUT_REVOKE_FAILED);
                    say(sender, ULTICLOUD_LOGOUT_REVOKE_IN_PANEL);
                    say(sender, ULTICLOUD_LOGOUT_LINK_AGAIN);
                    break;
                case CANCELLED_PENDING:
                    say(sender, ULTICLOUD_LOGOUT_CANCELLED);
                    break;
                case LOCAL_DELETE_FAILED:
                    say(sender, ULTICLOUD_LOGOUT_LOCAL_DELETE_FAILED);
                    say(sender, ULTICLOUD_LOGOUT_STOPPED);
                    break;
                case NOT_LINKED:
                default:
                    say(sender, ULTICLOUD_LOGOUT_NOT_LINKED);
                    say(sender, ULTICLOUD_LOGOUT_STOPPED);
            }
        });
    }

    /**
     * Backstop for synchronous aliases and nested panel commands. The dispatcher refuses direct
     * forms with command_blocked; here the console-only refusal is normal command output. Player
     * eligibility remains the existing command validator's responsibility.
     */
    private static boolean refusePanelAuthentication(CommandSender sender) {
        if (sender instanceof Player || !CommandExecutionManager.isPanelDispatch()) {
            return false;
        }
        say(sender, ULTICLOUD_PANEL_REFUSED);
        return true;
    }

    private static Arg serverName(String argument, String name) {
        return name == null ? Arg.text(argument, Text.of(ULTICLOUD_STATUS_UNNAMED)) : Arg.string(argument, name);
    }

    @CmdMapping(format = "status")
    public void status(@CmdSender CommandSender sender) {
        CloudAuthManager.CloudStatus status = CloudAuthManager.status();
        describe(status).forEach(line -> CommandRuntime.messages().send(sender, line));
        if (!status.isLinked()) {
            CommandRuntime.messages().send(sender, ULTICLOUD_STATUS_LOGIN_HINT);
        }
    }

    /** The link and the connection, one line each. */
    static List<Text> describe(CloudAuthManager.CloudStatus status) {
        return status.isLinked()
                ? List.of(Text.of(ULTICLOUD_STATUS_LINKED, serverName("name", status.getServerName()),
                        Arg.string("server_id", String.valueOf(status.getServerId()))),
                        Text.of(ULTICLOUD_STATUS_CONNECTION, Arg.text("connection", status.connectionText())))
                : List.of(Text.of(ULTICLOUD_STATUS_NOT_LINKED));
    }

    @CmdMapping(format = "reconnect")
    public void reconnect(@CmdSender CommandSender sender) {
        CloudAuthManager.ReconnectResult result = CloudAuthManager.reconnect();
        say(sender, answer(result));
        if (result.getKind() == CloudAuthManager.ReconnectResult.Kind.STARTED) {
            say(sender, ULTICLOUD_RECONNECT_STATUS_HINT);
        }
    }

    /** What a reconnect request led to, in one sentence. Can read the credentials file. */
    static Text answer(CloudAuthManager.ReconnectResult result) {
        return switch (result.getKind()) {
            case STARTED -> Text.of(ULTICLOUD_RECONNECT_STARTED);
            case ALREADY_CONNECTED -> Text.of(ULTICLOUD_RECONNECT_ALREADY_CONNECTED);
            case ALREADY_CONNECTING -> Text.of(ULTICLOUD_RECONNECT_ALREADY_CONNECTING);
            case UPGRADE_REQUIRED -> Text.of(ULTICLOUD_RECONNECT_UPGRADE_REQUIRED);
            case RATE_LIMITED -> Text.of(ULTICLOUD_RATE_LIMITED, Arg.number("seconds", result.getRemainingSeconds()));
            case NOT_LINKED -> Text.of(whyNotLinked(CloudAuthManager.status()));
        };
    }

    private static MessageKey whyNotLinked(CloudAuthManager.CloudStatus status) {
        if (status == null || !status.isLinked()) {
            return ULTICLOUD_RECONNECT_NOT_LINKED;
        } else if (status.serverIdMismatch()) {
            return ULTICLOUD_RECONNECT_SERVER_ID_MISMATCH;
        } else if (status.credentialRejected()) {
            return status.hasReplacementCredential() ? ULTICLOUD_RECONNECT_REJECTED : ULTICLOUD_RECONNECT_CHECK_FILE;
        }
        return ULTICLOUD_RECONNECT_RESTART;
    }

    @Override
    protected void handleHelp(CommandSender sender) {
        CommandRuntime.messages().send(sender, ULTICLOUD_HELP_HEADER);
        CommandRuntime.messages().send(sender, ULTICLOUD_HELP_LOGIN);
        CommandRuntime.messages().send(sender, ULTICLOUD_HELP_LOGIN_CODE);
        CommandRuntime.messages().send(sender, ULTICLOUD_HELP_LOGOUT);
        CommandRuntime.messages().send(sender, ULTICLOUD_HELP_STATUS);
        CommandRuntime.messages().send(sender, ULTICLOUD_HELP_RECONNECT);
    }

    /**
     * @return {@code true} for RCON -- checked explicitly, because {@link RemoteConsoleCommandSender}
     *         is not a {@link ConsoleCommandSender} -- and for any other sender that is neither the
     *         console nor a player
     */
    private static boolean isRemoteSender(CommandSender sender) {
        return sender instanceof RemoteConsoleCommandSender
            || !(sender instanceof ConsoleCommandSender) && !(sender instanceof Player);
    }

    private static void say(CommandSender sender, MessageKey key, Arg... args) {
        say(sender, Text.of(key, args));
    }

    private static void say(CommandSender sender, Text text) {
        Component line = CommandRuntime.messages().render(text, sender);
        sender.sendMessage(line);
        UltiTools instance = UltiTools.getInstance();
        if (instance != null && isRemoteSender(sender)) {
            instance.getLogger().log(Level.INFO, PlainTextComponentSerializer.plainText().serialize(line));
        }
    }

    /**
     * Renders the device login's outcomes to the sender that ran {@code /ulticloud login}. For a
     * remote sender every line is also logged to the server console, colour codes stripped, because
     * an RCON reply is closed when its dispatch returns and the code arrives later from the login
     * session's executor; the console and players see each line once.
     */
    private static final class LoginOutput implements CloudAuthManager.DeviceLoginListener {

        private final CommandSender sender;
        private final boolean remote;
        /** {@code true} for {@code /ulticloud login <code>}. */
        private final boolean withCode;

        LoginOutput(CommandSender sender, boolean withCode) {
            this.sender = sender;
            this.remote = isRemoteSender(sender);
            this.withCode = withCode;
        }

        /** Sends a catalogue message; remote replies are also logged as plain text. */
        private void say(MessageKey key, Arg... args) {
            CloudLoginCommand.say(sender, key, args);
        }

        @Override
        public void onAlreadyLinked(String serverName) {
            say(ULTICLOUD_LOGIN_ALREADY_LINKED, serverName("server", serverName));
        }

        @Override
        public void onRateLimited(long seconds) {
            say(ULTICLOUD_RATE_LIMITED, Arg.number("seconds", seconds));
        }

        @Override
        public void onRequesting() {
            // Only actual requests tell remote senders to look for the result in the console.
            MessageKey local = withCode ? ULTICLOUD_LOGIN_REDEEMING : ULTICLOUD_LOGIN_REQUESTING;
            if (remote) {
                CommandRuntime.messages().send(sender,
                        withCode ? ULTICLOUD_LOGIN_REDEEMING_REMOTE : ULTICLOUD_LOGIN_REQUESTING_REMOTE);
                UltiTools.getInstance().getLogger().log(Level.INFO,
                        PlainTextComponentSerializer.plainText().serialize(CommandRuntime.messages().render(local, sender)));
            } else {
                CommandRuntime.messages().send(sender, local);
            }
        }

        @Override
        public void onCode(String verificationUri, String userCode, String verificationUriComplete,
                long expiresInSeconds) {
            say(ULTICLOUD_LOGIN_SEPARATOR);
            say(ULTICLOUD_LOGIN_OPEN);
            say(ULTICLOUD_LOGIN_URI, Arg.string("uri", String.valueOf(verificationUri)));
            say(ULTICLOUD_LOGIN_ENTER_CODE);
            say(ULTICLOUD_LOGIN_CODE, Arg.string("code", String.valueOf(userCode)));
            say(ULTICLOUD_LOGIN_DIRECT_LINK, Arg.string("uri", String.valueOf(verificationUriComplete)));
            say(ULTICLOUD_LOGIN_SEPARATOR);
            say(ULTICLOUD_LOGIN_EXPIRES, Arg.number("minutes", minutes(expiresInSeconds)));
        }

        @Override
        public void onRequestFailed(String reason) {
            say(withCode ? ULTICLOUD_LOGIN_CODE_FAILED : ULTICLOUD_LOGIN_REQUEST_FAILED,
                    Arg.string("reason", String.valueOf(reason)));
        }

        private static long minutes(long seconds) {
            return Math.max(1L, (seconds + 59L) / 60L);
        }
    }
}
