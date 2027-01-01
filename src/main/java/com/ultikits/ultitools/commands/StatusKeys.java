package com.ultikits.ultitools.commands;

import com.ultikits.ultitools.text.MessageKey;

/** Messages of the server status page. */
final class StatusKeys {
    static final MessageKey TITLE = of("title");
    static final MessageKey LOADING = of("loading");
    static final MessageKey SUMMARY = of("summary");
    static final MessageKey MODULE = of("module");
    static final MessageKey PLUGIN = of("plugin");
    static final MessageKey CHANGE = of("change");
    static final MessageKey STATE_FAILED = of("state.failed");
    static final MessageKey STATE_UNCONNECTED = of("state.unconnected");
    static final MessageKey STATE_UNAPPLIED = of("state.unapplied");
    static final MessageKey STATE_RUNNING = of("state.running");
    static final MessageKey HOVER = of("hover");
    static final MessageKey VERSION = of("version");
    static final MessageKey FILE = of("file");
    static final MessageKey CHANGE_HINT = of("change_hint");
    static final MessageKey EMPTY_TITLE = of("empty.title");
    static final MessageKey EMPTY_DETAIL = of("empty.detail");
    static final MessageKey REFRESH = of("refresh");
    static final MessageKey RELOAD = of("reload.button");
    static final MessageKey RELOAD_AGAIN = of("reload.again");
    static final MessageKey RELOAD_ALL = of("reload.all");
    static final MessageKey RELOADING = of("reload.running");
    static final MessageKey STILL_RELOADING = of("reload.still_running");
    static final MessageKey RELOAD_HINT = of("reload.hint");
    static final MessageKey CONFIRM_ALL = of("reload.confirm");
    static final MessageKey CONFIRM_PAUSE = of("reload.confirm_pause");
    static final MessageKey RESULT_DONE = of("result.done");
    static final MessageKey RESULT_PARTIAL = of("result.partial");
    static final MessageKey RESULT_FAILED = of("result.failed");
    static final MessageKey RESULT_ALL = of("result.all");
    static final MessageKey CLOUD_TITLE = of("cloud.title");
    static final MessageKey CLOUD_BUTTON = of("cloud.button");
    static final MessageKey CLOUD_CONNECTED = of("cloud.connected");
    static final MessageKey CLOUD_DISCONNECTED = of("cloud.disconnected");
    static final MessageKey CLOUD_UNLINKED = of("cloud.unlinked");
    static final MessageKey CLOUD_RECONNECT = of("cloud.reconnect");
    static final MessageKey STILL_CONNECTING = of("cloud.still_connecting");
    static final MessageKey CLOUD_LINK_HINT = of("cloud.link_hint");
    static final MessageKey CLOUD_UNLINK_HINT = of("cloud.unlink_hint");
    static final MessageKey PROBLEM_TITLE = of("problem.title");
    static final MessageKey PROBLEM_LATE = of("problem.late");
    static final MessageKey PROBLEM_FAILED = of("problem.failed");
    static final MessageKey CHANGED_TITLE = of("changed.title");
    static final MessageKey CHANGED_ONE = of("changed.one");
    static final MessageKey CHANGED_ALL = of("changed.all");
    static final MessageKey CHANGED_CLOUD = of("changed.cloud");

    private StatusKeys() {
    }

    private static MessageKey of(String path) {
        return MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "status." + path);
    }
}
