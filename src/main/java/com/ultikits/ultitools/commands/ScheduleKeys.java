package com.ultikits.ultitools.commands;

import com.ultikits.ultitools.text.MessageKey;

/** Messages of the page of scheduled tasks. */
final class ScheduleKeys {
    static final MessageKey TITLE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "schedule_page.title");
    static final MessageKey TOTAL = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "schedule_page.total");
    static final MessageKey DISABLED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "schedule_page.disabled");
    static final MessageKey OPTION_DISABLED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "schedule_page.option_disabled");
    static final MessageKey NEXT = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "schedule_page.next");
    static final MessageKey NEXT_NONE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "schedule_page.next_none");
    static final MessageKey LAST = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "schedule_page.last");
    static final MessageKey PLAIN_ROW = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "schedule_page.plain_row");
    static final MessageKey EDIT_HINT = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "schedule_page.edit_hint");
    static final MessageKey DISABLE_ALL = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "schedule_page.disable_all");
    static final MessageKey CONFIRM_TITLE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "schedule_page.confirm_title");
    static final MessageKey CONFIRM_EFFECT = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "schedule_page.confirm_effect");
    static final MessageKey CONFIRM_UNDO = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "schedule_page.confirm_undo");
    static final MessageKey CHANGED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "schedule_page.changed");
    static final MessageKey SAVING = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "schedule_page.saving");
    static final MessageKey STILL_SAVING = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "schedule_page.still_saving");
    static final MessageKey DONE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "schedule_page.done");
    static final MessageKey NOT_DONE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "schedule_page.not_done");
    static final MessageKey EMPTY_TITLE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "schedule_page.empty.title");
    static final MessageKey EMPTY_DETAIL = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "schedule_page.empty.detail");
    static final MessageKey UNREADABLE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "schedule_page.unreadable");

    private ScheduleKeys() {
    }
}
