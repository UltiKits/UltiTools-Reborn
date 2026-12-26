package com.ultikits.ultitools;

import com.ultikits.ultitools.text.MessageKey;
import org.jetbrains.annotations.ApiStatus;

/** Framework-owned ultitools messages; both bundled catalogues define every key. */
@ApiStatus.Internal
public final class UltiToolsKeys {
    public static final MessageKey STARTUP_DATA_STORE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "startup.data_store");
    public static final MessageKey STARTUP_ENABLED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "startup.enabled");
    // Unused at startup; retain the public field and shipped translations for 7.x compatibility.
    public static final MessageKey STARTUP_SERVER_UUID = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "startup.server_uuid");
    public static final MessageKey STARTUP_SERVER_UUID_FAILED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "startup.server_uuid_failed");
    public static final MessageKey STARTUP_LEGACY_LANG_FOLDERS = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "startup.legacy_lang_folders");
    public static final MessageKey STARTUP_LEGACY_LANG_FOLDERS_MORE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "startup.legacy_lang_folders_more");
    public static final MessageKey RELOAD_FRAMEWORK_OVERRIDES_FAILED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "reload.framework_overrides_failed");
    static final MessageKey STARTUP_CONFIG_DEFAULTS = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "startup.config_defaults");
    static final MessageKey STARTUP_CONFIG_REFUSED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "startup.config_refused");
    static final MessageKey STARTUP_CONFIG_REFUSED_FIX = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "startup.config_refused_fix");
    static final MessageKey STARTUP_REFUSED_EFFECT = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "datastore.startup_refused_effect");
    static final MessageKey CONFIG_PROBLEM_POSITION = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "startup.config_problem.position");
    static final MessageKey CONFIG_PROBLEM_NOT_SETTINGS = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "startup.config_problem.not_settings");
    static final MessageKey CONFIG_PROBLEM_EMPTY = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "startup.config_problem.empty");
    static final MessageKey CONFIG_PROBLEM_NOT_OPENED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "startup.config_problem.not_opened");
    static final MessageKey RELOAD_CONFIG_UNREADABLE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "reload.config_unreadable");

    private UltiToolsKeys() {
        // Static keys only.
    }
}
