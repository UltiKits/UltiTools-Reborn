package com.ultikits.ultitools.ui;

import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.layout.Theme;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** A message with one acknowledge button. Completes with {@link Ack#ACK} when acknowledged. */
public final class Notice implements UiIntent<Ack> {
    private final @Nullable Theme theme;
    private final @Nullable UiIcon icon;
    private final @Nullable Text summary;
    private final @Nullable Text status;
    private final Text title;
    private final List<Text> body;
    private final Text button;

    private Notice(Builder builder) {
        theme = builder.theme;
        icon = builder.icon;
        summary = builder.summary;
        status = builder.status;
        title = builder.title;
        body = List.copyOf(builder.body);
        button = builder.button;
    }

    /** Starts an immutable message description. */
    public static Builder builder(Text title) {
        return new Builder(Objects.requireNonNull(title, "title"));
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    @Override public @Nullable Theme explicitTheme() { return theme; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    @Override public @Nullable UiIcon icon() { return icon; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    @Override public @Nullable Text summary() { return summary; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    @Override public @Nullable Text status() { return status; }

    @Override public Text title() { return title; }
    /** Body lines, unmodifiable and in display order. */
    public List<Text> body() { return body; }
    /** Button label; defaults to the framework message {@code ultitools:ui.ok}. */
    public Text button() { return button; }

    @Override
    public boolean equals(@Nullable Object o) {
        return this == o || o instanceof Notice other && title.equals(other.title)
                && body.equals(other.body) && button.equals(other.button)
                && Objects.equals(theme, other.theme)
                && Objects.equals(icon, other.icon)
                && Objects.equals(summary, other.summary)
                && Objects.equals(status, other.status);
    }

    @Override public int hashCode() { return Objects.hash(title, body, button, theme, icon, summary, status); }
    @Override public String toString() { return "Notice[title=" + title + ", body=" + body + ", button=" + button
            + ", theme=" + theme
            + ", icon=" + icon
            + ", summary=" + summary
            + ", status=" + status + ']'; }

    /** A reusable, non-thread-safe builder; builds are independent snapshots. */
    public static final class Builder {
        private @Nullable Theme theme;
        private @Nullable UiIcon icon;
        private @Nullable Text summary;
        private @Nullable Text status;
        private final Text title;
        private final List<Text> body = new ArrayList<>();
        private Text button = Text.of(MessageKey.of("ultitools", "ui.ok"));

        private Builder(Text title) { this.title = title; }

        /** Overrides the inherited theme and server colors for this dialog.
         * Packed dialogs apply title, plate, button and exit parts before display.
         * Requires the panel pack. Example: {@code builder.theme(Theme.LIGHT)}.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder theme(Theme value) { theme = Objects.requireNonNull(value, "theme"); return this; }

        /** Sets a decorative icon. Plain dialogs and form choice inputs omit it.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder icon(UiIcon value) { icon = Objects.requireNonNull(value, "icon"); return this; }
        /** Adds a title summary. Plain dialogs show it after the status and before the body.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder summary(Text value) { summary = Objects.requireNonNull(value, "summary"); return this; }
        /** Reports the previous action. Plain dialogs show this line first, before the summary.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder status(Text value) { status = Objects.requireNonNull(value, "status"); return this; }


        /** Replaces the body with a defensive copy. */
        public Builder body(List<? extends Text> lines) {
            List<Text> copy = Form.copyBody(lines);
            body.clear();
            body.addAll(copy);
            return this;
        }

        /** Appends one line. */
        public Builder addBody(Text line) {
            body.add(Objects.requireNonNull(line, "line"));
            return this;
        }

        /** Sets the acknowledge button label. */
        public Builder button(Text label) {
            button = Objects.requireNonNull(label, "label");
            return this;
        }

        /** Builds an immutable snapshot. */
        public Notice build() { return new Notice(this); }
    }
}
