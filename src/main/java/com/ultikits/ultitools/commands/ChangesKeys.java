package com.ultikits.ultitools.commands;

import com.ultikits.ultitools.text.MessageKey;

/** Messages of the pages for updates, pending changes and the removal of a module. */
final class ChangesKeys {
    static final MessageKey LOADING = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.loading");
    static final MessageKey WAITING_MODULE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.waiting_module");
    static final MessageKey FAILED_MODULE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.failed_module");
    static final MessageKey STOPPED_MODULE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.stopped_module");
    static final MessageKey OPEN_PAGE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.open_page");
    static final MessageKey UPDATES_TITLE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.updates.title");
    static final MessageKey UPDATES_BUTTON = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.updates.button");
    static final MessageKey FRAMEWORK = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.updates.framework");
    static final MessageKey FRAMEWORK_HOW = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.updates.framework_how");
    static final MessageKey STEP = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.updates.step");
    static final MessageKey UPDATE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.updates.update");
    static final MessageKey UPDATE_MODULE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.updates.update_module");
    static final MessageKey UPDATE_ALL = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.updates.all");
    static final MessageKey UPDATE_ALL_TITLE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.updates.all_title");
    static final MessageKey UPDATE_ALL_DETAIL = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.updates.all_detail");
    static final MessageKey UPDATE_ALL_ENTRY = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.updates.all_entry");
    static final MessageKey UPDATING_ALL = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.updates.updating_all");
    static final MessageKey PENDING_TITLE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.pending.title");
    static final MessageKey PENDING_BUTTON = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.pending.button");
    static final MessageKey EMPTY_TITLE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.pending.empty");
    static final MessageKey EMPTY_DETAIL = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.pending.empty_detail");
    static final MessageKey INSTALL = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.pending.install");
    static final MessageKey UPDATE_TO = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.pending.update");
    static final MessageKey REMOVE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.pending.remove");
    static final MessageKey ENTRY = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.pending.entry");
    static final MessageKey REQUESTED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.pending.requested");
    static final MessageKey FILES = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.pending.files");
    static final MessageKey DOWNLOADING = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.pending.downloading");
    static final MessageKey FAILED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.pending.failed");
    static final MessageKey NEEDS_OPERATOR = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.pending.needs_operator");
    static final MessageKey IN_PROGRESS = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.pending.in_progress");
    static final MessageKey UNDO = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.pending.undo");
    static final MessageKey UNDO_MODULE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.pending.undo_module");
    static final MessageKey UNDOING = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.pending.undoing");
    static final MessageKey UNINSTALL = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.uninstall.button");
    static final MessageKey UNINSTALL_TITLE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.uninstall.title");
    static final MessageKey UNINSTALL_DETAIL = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.uninstall.detail");
    static final MessageKey UNINSTALLING = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.uninstall.working");
    static final MessageKey UNCLEAR = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.uninstall.unclear");
    static final MessageKey CHANGED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.changed");
    static final MessageKey CHANGED_MODULE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "changes.changed_module");

    private ChangesKeys() {
    }
}
