package com.ultikits.ultitools.ui;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.layout.Theme;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * Pick one of a list of text options. Completes with the value.
 * @param <T> answer type; values must be immutable
 */
public final class Choice<T> implements UiIntent<T> {
    private final @Nullable Theme theme;
    private final @Nullable UiIcon icon;
    private final @Nullable Text summary;
    private final @Nullable Text status;
    private final @Nullable Text emptyMessage;
    private final boolean detailLines;
    private final int columns;
    private final @Nullable Text cancel;
    private final Text title;
    private final List<Text> body;
    private final List<ChoiceOption<T>> options;

    private Choice(Builder<T> builder, List<ChoiceOption<T>> options) {
        theme = builder.theme;
        icon = builder.icon;
        summary = builder.summary;
        status = builder.status;
        emptyMessage = builder.emptyMessage;
        detailLines = builder.detailLines;
        columns = builder.columns;
        cancel = builder.cancel;
        title = builder.title;
        body = List.copyOf(builder.body);
        this.options = options;
    }

    /** Starts a choice. See {@link Builder#build()} for option validation. */
    public static <T> Builder<T> builder(Text title) { return new Builder<>(Objects.requireNonNull(title, "title")); }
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
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public int columns() { return columns; }
    /** Whether plain buttons move their details to the body.
     * @since 7.16.0 */
    @ApiStatus.Experimental
    public boolean detailLines() { return detailLines; }
    /** Returns the custom cancel label, or {@code null} to use the framework default.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public @Nullable Text cancel() { return cancel; }

    @Override public Text title() { return title; }
    /** Body lines in display order; unmodifiable. */
    public List<Text> body() { return body; }
    /** Returns the configured message, displayed only when there are no options.
     * @since 7.16.0 */
    @ApiStatus.Experimental
    public @Nullable Text emptyMessage() { return emptyMessage; }
    /** Unmodifiable options in display order. Empty only when an empty message was configured. */
    public List<ChoiceOption<T>> options() { return options; }

    @Override
    public boolean equals(@Nullable Object o) {
        return this == o || o instanceof Choice<?> other && title.equals(other.title)
                && body.equals(other.body) && options.equals(other.options)
                && Objects.equals(theme, other.theme)
                && Objects.equals(icon, other.icon)
                && Objects.equals(summary, other.summary)
                && Objects.equals(status, other.status)
                && Objects.equals(emptyMessage, other.emptyMessage)
                && detailLines == other.detailLines
                && columns == other.columns
                && Objects.equals(cancel, other.cancel);
    }

    @Override public int hashCode() { return Objects.hash(title, body, options, theme, icon, summary, status, columns, cancel, detailLines, emptyMessage); }
    @Override public String toString() { return "Choice[title=" + title + ", body=" + body + ", options=" + options
            + ", theme=" + theme
            + ", icon=" + icon
            + ", summary=" + summary
            + ", status=" + status
            + ", emptyMessage=" + emptyMessage
            + ", detailLines=" + detailLines
            + ", columns=" + columns
            + ", cancel=" + cancel + ']'; }

    /**
     * A reusable, non-thread-safe builder.
     * @param <T> answer type
     */
    public static final class Builder<T> {
        private @Nullable Theme theme;
        private @Nullable UiIcon icon;
        private @Nullable Text summary;
        private @Nullable Text status;
        private @Nullable Text emptyMessage;
        private boolean detailLines;
        private int columns = 1;
        private @Nullable Text cancel;
        private final Text title;
        private final List<Text> body = new ArrayList<>();
        private final List<ChoiceOption<T>> options = new ArrayList<>();

        private Builder(Text title) { this.title = title; }

        /** Overrides the inherited theme and server colors for this dialog.
         * Packed dialogs apply title, plate, button and exit parts before display.
         * Requires the panel pack. Example: {@code builder.theme(Theme.LIGHT)}.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<T> theme(Theme value) { theme = Objects.requireNonNull(value, "theme"); return this; }

        /** Sets a decorative icon. Plain dialogs and form choice inputs omit it.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<T> icon(UiIcon value) { icon = Objects.requireNonNull(value, "icon"); return this; }
        /** Adds a title summary. Plain dialogs show it after the status and before the body.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<T> summary(Text value) { summary = Objects.requireNonNull(value, "summary"); return this; }
        /** Reports the previous action. Plain dialogs show this line first, before the summary.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<T> status(Text value) { status = Objects.requireNonNull(value, "status"); return this; }
        /** In plain dialogs, append one label and detail line below the body for each
         * option with a detail on the current page. Buttons keep just the label because
         * native buttons scroll on one line. Packed panels already show details and
         * keep their usual layout. By default native buttons include the detail.
         * @since 7.16.0 */
        @ApiStatus.Experimental
        public Builder<T> detailLines() { detailLines = true; return this; }

        /** Sets the number of columns (1 to 3, default 1).
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<T> columns(int value) {
            if (value < 1 || value > 3) {
                throw new IllegalArgumentException("columns must be between 1 and 3");
            }
            columns = value;
            return this;
        }
        /** Overrides the default cancel label without changing the close result.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<T> cancel(Text value) { cancel = Objects.requireNonNull(value, "cancel"); return this; }


        /** Replaces the body with a defensive copy. */
        public Builder<T> body(List<? extends Text> lines) {
            List<Text> copy = Form.copyBody(lines);
            body.clear();
            body.addAll(copy);
            return this;
        }

        /** Appends one line. */
        public Builder<T> addBody(Text line) { body.add(Objects.requireNonNull(line, "line")); return this; }
        /** Appends an option without a tooltip. */
        public Builder<T> option(T value, Text label) { return option(ChoiceOption.of(value, label)); }
        /** Appends an option. */
        public Builder<T> option(ChoiceOption<T> option) { options.add(Objects.requireNonNull(option, "option")); return this; }

        /** Allows an empty choice and appends this message after the body only when empty.
         * The sole button uses this choice's {@link #cancel(Text)} label when set.
         * Otherwise it uses the page's cancel label in a {@link UiPage}, or localized OK when shown alone.
         * Clicking it or pressing Escape closes with {@link CloseReason#PLAYER} without
         * selecting a value or invoking the page action.
         * @since 7.16.0 */
        @ApiStatus.Experimental
        public Builder<T> emptyMessage(Text message) {
            emptyMessage = Objects.requireNonNull(message, "emptyMessage");
            return this;
        }

        /** @throws IllegalArgumentException if values repeat or an empty list lacks an empty message */
        public Choice<T> build() {
            if (!options.isEmpty()) return new Choice<>(this, Form.copyOptions(options));
            if (emptyMessage == null) {
                throw new IllegalArgumentException("options must not be empty. Add an option or set emptyMessage(Text).");
            }
            return new Choice<>(this, List.of());
        }
    }
}
