package com.ultikits.ultitools.abstracts.command;

import com.ultikits.ultitools.text.MessageKey;
import org.jetbrains.annotations.ApiStatus;

/** Framework-owned command feedback; rendered only when its recipient is known. */
@ApiStatus.Internal
public final class CommandKeys {
    public static final MessageKey OP_REQUIRED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "command.error.op_required");
    public static final MessageKey NO_PERMISSION = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "command.error.no_permission");
    public static final MessageKey PLAYER_ONLY = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "command.error.player_only");
    public static final MessageKey CONSOLE_ONLY = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "command.error.console_only");
    public static final MessageKey SENDER_LOCKED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "command.error.sender_locked");
    public static final MessageKey SERVER_LOCKED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "command.error.server_locked");
    static final MessageKey FEATURE_OFF = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "command.error.feature_off");
    public static final MessageKey COOLDOWN = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "command.error.cooldown");
    static final MessageKey PLAYER_LOOKUP_BUSY = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "command.error.player_lookup_busy");
    static final MessageKey PLAYER_LOOKUP_FAILED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "command.error.player_lookup_failed");
    static final MessageKey PLAYER_NOT_FOUND = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "command.error.player_not_found");
    public static final MessageKey WORLD_NOT_FOUND = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "command.error.world_not_found");
    public static final MessageKey EXECUTION_FAILED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "command.error.execution_failed");
    /** Refusal of an enum argument. @since 7.10.0 */
    public static final MessageKey INVALID_CHOICE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "command.error.invalid_choice");
    /** Refusal of an argument whose parser returned null. @since 7.10.1 */
    public static final MessageKey ARGUMENT_INVALID = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "command.argument.invalid");
    public static final MessageKey PROCESSING = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "command.async.processing");
    public static final MessageKey TIMEOUT = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "command.async.timeout");
    static final MessageKey CONFIRM_TITLE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "command.confirm.title");
    static final MessageKey CONFIRM_QUESTION = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "command.confirm.question");
    static final MessageKey CONFIRM_REPEAT = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "command.confirm.repeat");
    static final MessageKey CONFIRM_NOT_RUN = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "command.confirm.not_run");
    static final MessageKey CONFIRM_UNSUPPORTED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "command.confirm.unsupported");
    public static final MessageKey UNKNOWN = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "command.reply.unknown");
    public static final MessageKey USAGE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "command.reply.usage");
    public static final MessageKey ARGUMENT_ERROR = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "command.reply.argument_error");
    public static final MessageKey HELP_TITLE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "command.help.title");
    public static final MessageKey HELP_EMPTY = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "command.help.empty");
    public static final MessageKey HELP_ENTRY = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "command.help.entry");
    public static final MessageKey HELP_ENTRY_DESCRIBED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "command.help.entry_described");

    public static final MessageKey DURATION_INVALID = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "command.argument.duration.invalid");
    public static final MessageKey DURATION_TOO_LONG = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "command.argument.duration.too_long");

    private CommandKeys() {
        // Static keys only.
    }
}
