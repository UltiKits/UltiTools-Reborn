package com.ultikits.ultitools.text.internal;

import com.ultikits.ultitools.text.MessageKey;
import org.jetbrains.annotations.ApiStatus;

/** Framework message keys; literal references elsewhere are checked against the same catalogues. */
@ApiStatus.Internal
public final class FrameworkKeys {
    public static final MessageKey UI_FORM_BOTH_HEIGHTS = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ui.form_both_heights");
    public static final MessageKey UI_FORM_HEIGHT = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ui.form_height");
    public static final MessageKey UI_PANEL_FIRST_USE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ui.panel_first_use");
    public static final MessageKey UI_PANEL_MERGED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ui.panel_merged");
    public static final MessageKey UI_OK = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ui.ok");
    public static final MessageKey UI_YES = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ui.yes");
    public static final MessageKey UI_NO = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ui.no");
    public static final MessageKey UI_SUBMIT = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ui.submit");

    public static final MessageKey FALLBACK_TIME_ZONE = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE,
            "text.fallback.time_zone");
    public static final MessageKey FALLBACK_CONFIGURED = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE,
            "text.fallback.configured");

    public static final MessageKey DURATION_DAYS = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "text.duration.days");
    public static final MessageKey DURATION_HOURS = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "text.duration.hours");
    public static final MessageKey DURATION_MINUTES = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "text.duration.minutes");
    public static final MessageKey DURATION_SECONDS = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "text.duration.seconds");

    private FrameworkKeys() {
        // Constants only; add keys and both bundled translations together.
    }
}
