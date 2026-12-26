package com.ultikits.ultitools.commands;

import com.ultikits.ultitools.text.MessageKey;
import org.jetbrains.annotations.ApiStatus;

/** Framework-owned corecommand messages; both bundled catalogues define every key. */
@ApiStatus.Internal
public final class CoreCommandKeys {
    public static final MessageKey UL_RELOAD_FAILED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.reload.failed");
    public static final MessageKey UL_RELOAD_DONE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.reload.done");
    public static final MessageKey UL_RELOAD_NOT_FOUND = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.reload.not_found");
    static final MessageKey UL_RELOAD_EXTERNAL_FAILED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.reload.external_failed");
    static final MessageKey UL_RELOAD_EXTERNAL_DONE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.reload.external_done");
    static final MessageKey UL_RELOAD_EXTERNAL_PARTIAL = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "reload.external.partial");
    public static final MessageKey UL_HELP = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.help");
    static final MessageKey UL_OWED_NONE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.owed.none");
    static final MessageKey UL_OWED_ENTRY = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.owed.entry");
    static final MessageKey UL_OWED_NEXT = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.owed.next");
    static final MessageKey UL_OWED_RUNNING = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.owed.running");
    static final MessageKey UL_OWED_CONFIRM_REDELIVER = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.owed.confirm_redeliver");
    static final MessageKey UL_OWED_CONFIRM_VOID = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.owed.confirm_void");
    static final MessageKey UL_OWED_REDELIVERED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.owed.redelivered");
    static final MessageKey UL_OWED_VOIDED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.owed.voided");
    static final MessageKey UL_OWED_UNCHANGED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.owed.unchanged");
    static final MessageKey UL_OWED_FAILED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.owed.failed");
    static final MessageKey UL_OWED_UNCONFIRMED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.owed.unconfirmed");
    static final MessageKey UL_OWED_SUBMITTED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.owed.submitted");
    static final MessageKey UL_SCHEDULE_NONE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.schedule.none");
    static final MessageKey UL_SCHEDULE_ENTRY = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.schedule.entry");
    static final MessageKey UL_SCHEDULE_DETAIL = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.schedule.detail");
    static final MessageKey UL_SCHEDULE_DISABLED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.schedule.disabled");
    static final MessageKey UL_SCHEDULE_NEVER = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.schedule.never");
    static final MessageKey UL_SCHEDULE_RESULT = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.schedule.result");
    static final MessageKey UL_SCHEDULE_RESULT_REASON = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.schedule.result_reason");
    static final MessageKey UL_SCHEDULE_ALL_DISABLED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.schedule.all_disabled");
    static final MessageKey UL_SCHEDULE_NOT_STORED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.schedule.not_stored");
    static final MessageKey UL_SCHEDULE_UNREADABLE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.schedule.unreadable");
    static final MessageKey UL_SCHEDULE_OUTCOME_SUCCEEDED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.schedule.outcome.succeeded");
    static final MessageKey UL_SCHEDULE_OUTCOME_SKIPPED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.schedule.outcome.skipped");
    static final MessageKey UL_SCHEDULE_OUTCOME_FAILED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.schedule.outcome.failed");
    static final MessageKey UL_SCHEDULE_REASON_PLAYERS_ONLINE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.schedule.reason.players_online");
    static final MessageKey UL_SCHEDULE_REASON_COMMANDS_DISABLED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.schedule.reason.commands_disabled");
    static final MessageKey UL_SCHEDULE_REASON_POWER_DISABLED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.schedule.reason.power_disabled");
    static final MessageKey UL_SCHEDULE_REASON_POWER_UNSUPPORTED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.schedule.reason.power_unsupported");
    static final MessageKey UL_SCHEDULE_REASON_COMMAND_BLOCKED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.schedule.reason.command_blocked");
    static final MessageKey UL_SCHEDULE_REASON_STILL_RUNNING = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.schedule.reason.still_running");
    static final MessageKey UL_SCHEDULE_REASON_ERROR = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.schedule.reason.error");
    static final MessageKey UL_SCHEDULE_REASON_CANCELLED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ul.schedule.reason.cancelled");
    public static final MessageKey ULTICLOUD_LOGOUT_UNLINKING = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.logout.unlinking");
    public static final MessageKey ULTICLOUD_LOGOUT_REVOKED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.logout.revoked");
    public static final MessageKey ULTICLOUD_LOGOUT_LINK_AGAIN = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.logout.link_again");
    public static final MessageKey ULTICLOUD_LOGOUT_REVOKE_FAILED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.logout.revoke_failed");
    public static final MessageKey ULTICLOUD_LOGOUT_REVOKE_IN_PANEL = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.logout.revoke_in_panel");
    public static final MessageKey ULTICLOUD_LOGOUT_CANCELLED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.logout.cancelled");
    public static final MessageKey ULTICLOUD_LOGOUT_LOCAL_DELETE_FAILED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.logout.local_delete_failed");
    public static final MessageKey ULTICLOUD_LOGOUT_STOPPED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.logout.stopped");
    public static final MessageKey ULTICLOUD_LOGOUT_NOT_LINKED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.logout.not_linked");
    public static final MessageKey ULTICLOUD_LOGIN_INVALID_CODE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.login.invalid_code");
    static final MessageKey ULTICLOUD_RECONNECT_CHECK_FILE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.reconnect.check_file");
    static final MessageKey ULTICLOUD_RECONNECT_RESTART = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.reconnect.restart");
    static final MessageKey ULTICLOUD_RECONNECT_REJECTED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.reconnect.rejected");
    public static final MessageKey ULTICLOUD_RECONNECT_STARTED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.reconnect.started");
    public static final MessageKey ULTICLOUD_RECONNECT_STATUS_HINT = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.reconnect.status_hint");
    public static final MessageKey ULTICLOUD_RECONNECT_ALREADY_CONNECTED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.reconnect.already_connected");
    public static final MessageKey ULTICLOUD_RECONNECT_ALREADY_CONNECTING = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.reconnect.already_connecting");
    public static final MessageKey ULTICLOUD_RECONNECT_UPGRADE_REQUIRED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.reconnect.upgrade_required");
    public static final MessageKey ULTICLOUD_RATE_LIMITED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.rate_limited");
    public static final MessageKey ULTICLOUD_RECONNECT_NOT_LINKED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.reconnect.not_linked");
    public static final MessageKey ULTICLOUD_RECONNECT_SERVER_ID_MISMATCH = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.reconnect.server_id_mismatch");
    public static final MessageKey ULTICLOUD_PANEL_REFUSED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.panel_refused");
    public static final MessageKey ULTICLOUD_STATUS_LINKED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.status.linked");
    public static final MessageKey ULTICLOUD_STATUS_UNNAMED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.status.unnamed");
    public static final MessageKey ULTICLOUD_STATUS_CONNECTION = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.status.connection");
    public static final MessageKey ULTICLOUD_STATUS_NOT_LINKED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.status.not_linked");
    public static final MessageKey ULTICLOUD_STATUS_LOGIN_HINT = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.status.login_hint");
    public static final MessageKey ULTICLOUD_HELP_HEADER = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.help.header");
    public static final MessageKey ULTICLOUD_HELP_LOGIN = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.help.login");
    public static final MessageKey ULTICLOUD_HELP_LOGIN_CODE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.help.login_code");
    public static final MessageKey ULTICLOUD_HELP_LOGOUT = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.help.logout");
    public static final MessageKey ULTICLOUD_HELP_STATUS = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.help.status");
    public static final MessageKey ULTICLOUD_HELP_RECONNECT = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.help.reconnect");
    public static final MessageKey ULTICLOUD_LOGIN_REQUESTING = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.login.requesting");
    public static final MessageKey ULTICLOUD_LOGIN_REQUESTING_REMOTE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.login.requesting_remote");
    public static final MessageKey ULTICLOUD_LOGIN_REDEEMING = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.login.redeeming");
    public static final MessageKey ULTICLOUD_LOGIN_REDEEMING_REMOTE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.login.redeeming_remote");
    public static final MessageKey ULTICLOUD_LOGIN_ALREADY_LINKED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.login.already_linked");
    public static final MessageKey ULTICLOUD_LOGIN_SEPARATOR = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.login.separator");
    public static final MessageKey ULTICLOUD_LOGIN_OPEN = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.login.open");
    public static final MessageKey ULTICLOUD_LOGIN_URI = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.login.uri");
    public static final MessageKey ULTICLOUD_LOGIN_ENTER_CODE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.login.enter_code");
    public static final MessageKey ULTICLOUD_LOGIN_CODE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.login.code");
    public static final MessageKey ULTICLOUD_LOGIN_DIRECT_LINK = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.login.direct_link");
    public static final MessageKey ULTICLOUD_LOGIN_EXPIRES = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.login.expires");
    public static final MessageKey ULTICLOUD_LOGIN_CODE_FAILED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.login.code_failed");
    public static final MessageKey ULTICLOUD_LOGIN_REQUEST_FAILED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ulticloud.login.request_failed");

    private CoreCommandKeys() {
        // Static keys only.
    }
}
