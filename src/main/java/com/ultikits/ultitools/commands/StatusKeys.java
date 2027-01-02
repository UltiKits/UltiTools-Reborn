package com.ultikits.ultitools.commands;

import com.ultikits.ultitools.text.MessageKey;

/** Messages of the server status page. */
final class StatusKeys {
    static final MessageKey TITLE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.title");
    static final MessageKey LOADING = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.loading");
    static final MessageKey SUMMARY = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.summary");
    static final MessageKey MODULE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.module");
    static final MessageKey PLUGIN = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.plugin");
    static final MessageKey CHANGE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.change");
    static final MessageKey STATE_FAILED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.state.failed");
    static final MessageKey STATE_UNCONNECTED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.state.unconnected");
    static final MessageKey STATE_FAILED_SHORT = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.state.failed_short");
    static final MessageKey STATE_UNCONNECTED_SHORT = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.state.unconnected_short");
    static final MessageKey STATE_UNAPPLIED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.state.unapplied");
    static final MessageKey STATE_RUNNING = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.state.running");
    static final MessageKey HOVER = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.hover");
    static final MessageKey VERSION = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.version");
    static final MessageKey FILE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.file");
    static final MessageKey CHANGE_HINT = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.change_hint");
    static final MessageKey EMPTY_TITLE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.empty.title");
    static final MessageKey EMPTY_DETAIL = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.empty.detail");
    static final MessageKey REFRESH = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.refresh");
    static final MessageKey RELOAD = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.reload.button");
    static final MessageKey RELOAD_AGAIN = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.reload.again");
    static final MessageKey RELOAD_ALL = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.reload.all");
    static final MessageKey RELOADING = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.reload.running");
    static final MessageKey STILL_RELOADING = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.reload.still_running");
    static final MessageKey IN_PLUGINS = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.in_plugins");
    static final MessageKey RELOAD_HINT = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.reload.hint");
    static final MessageKey CONFIRM_ALL = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.reload.confirm");
    static final MessageKey CONFIRM_PAUSE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.reload.confirm_pause");
    static final MessageKey RESULT_DONE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.result.done");
    static final MessageKey RESULT_PARTIAL = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.result.partial");
    static final MessageKey RESULT_FAILED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.result.failed");
    static final MessageKey RESULT_ALL = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.result.all");
    static final MessageKey CLOUD_TITLE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.cloud.title");
    static final MessageKey CLOUD_BUTTON = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.cloud.button");
    static final MessageKey CLOUD_CONNECTED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.cloud.connected");
    static final MessageKey CLOUD_DISCONNECTED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.cloud.disconnected");
    static final MessageKey CLOUD_UNLINKED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.cloud.unlinked");
    static final MessageKey CLOUD_RECONNECT = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.cloud.reconnect");
    static final MessageKey STILL_CONNECTING = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.cloud.still_connecting");
    static final MessageKey CLOUD_LINK_HINT = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.cloud.link_hint");
    static final MessageKey CLOUD_UNLINK_HINT = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.cloud.unlink_hint");
    static final MessageKey PROBLEM_TITLE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.problem.title");
    static final MessageKey PROBLEM_LATE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.problem.late");
    static final MessageKey PROBLEM_FAILED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.problem.failed");
    static final MessageKey CHANGED_TITLE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.changed.title");
    static final MessageKey CHANGED_ONE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.changed.one");
    static final MessageKey CHANGED_ALL = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.changed.all");
    static final MessageKey CHANGED_CLOUD = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status.changed.cloud");

    private StatusKeys() {
    }
}
