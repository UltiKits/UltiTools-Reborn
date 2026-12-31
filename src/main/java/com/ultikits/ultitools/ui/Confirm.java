package com.ultikits.ultitools.ui;

import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.layout.Theme;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * A yes/no question. Completes with {@code true} for yes. A backend that cannot tell "no" from dismissal
 * reports {@code false}. Only {@code Completed(true)} confirms the action. As of 7.16.0, a standalone Paper
 * dialog with Yes first has two buttons and Escape answers No. With No first it adds Leave.
 * Inside {@link UiPage}, both orders include Leave. Whenever Leave is present, it and Escape
 * close the session with {@link CloseReason#PLAYER} without answering.
 */
public final class Confirm implements UiIntent<Boolean> {
    private final @Nullable Theme theme;
    private final @Nullable UiIcon icon;
    private final @Nullable Text summary;
    private final @Nullable Text status;
    private final Tone yesTone;
    private final boolean cancelFirst;
    private final Text title;
    private final List<Text> body;
    private final Text yes;
    private final Text no;

    private Confirm(Builder builder) {
        theme = builder.theme;
        icon = builder.icon;
        summary = builder.summary;
        status = builder.status;
        yesTone = builder.yesTone;
        cancelFirst = builder.cancelFirst != null ? builder.cancelFirst : yesTone == Tone.DANGER;
        title = builder.title;
        body = List.copyOf(builder.body);
        yes = builder.yes;
        no = builder.no;
    }

    /** Maps Yes and No to a common page action type. Supply a pure, non-blocking function.
     * A failure or null result interrupts the session. Ordinary failures log the exception type
     * and stack frames and show the page error. Virtual machine errors propagate after closing.
     * Leaving a page never invokes the function.
     * @since 7.16.0 */
    @ApiStatus.Experimental
    public <A> UiIntent<A> mapAnswer(Function<? super Boolean, ? extends A> mapper) {
        return new Mapped<>(this, Objects.requireNonNull(mapper, "mapper"));
    }

    /** The original confirmation and its answer conversion.
     * @since 7.16.0 */
    @ApiStatus.Experimental
    public static final class Mapped<A> implements UiIntent<A> {
        private final Confirm question;
        private final Function<? super Boolean, ? extends A> mapper;

        private Mapped(Confirm question, Function<? super Boolean, ? extends A> mapper) {
            this.question = question;
            this.mapper = mapper;
        }

        /** @since 7.16.0 */
        @ApiStatus.Experimental public Confirm question() { return question; }
        /** @since 7.16.0 */
        @ApiStatus.Experimental public A answer(boolean yes) {
            return Objects.requireNonNull(mapper.apply(yes), "Confirm.mapAnswer result");
        }
        /** @since 7.16.0 */
        @Override @ApiStatus.Experimental public Text title() { return question.title(); }
        /** @since 7.16.0 */
        @Override @ApiStatus.Experimental public @Nullable Theme explicitTheme() { return question.explicitTheme(); }
        /** @since 7.16.0 */
        @Override @ApiStatus.Experimental public @Nullable UiIcon icon() { return question.icon(); }
        /** @since 7.16.0 */
        @Override @ApiStatus.Experimental public @Nullable Text summary() { return question.summary(); }
        /** @since 7.16.0 */
        @Override @ApiStatus.Experimental public @Nullable Text status() { return question.status(); }
    }

    /** Starts a question description. */
    public static Builder builder(Text title) { return new Builder(Objects.requireNonNull(title, "title")); }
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
    public Tone yesTone() { return yesTone; }

    /** Whether the negative answer appears first.
     * @since 7.16.0 */
    @ApiStatus.Experimental
    public boolean cancelFirst() { return cancelFirst; }

    @Override public Text title() { return title; }
    /** Body lines in display order; unmodifiable. */
    public List<Text> body() { return body; }
    /** Defaults to {@code ultitools:ui.yes}. */
    public Text yes() { return yes; }
    /** Defaults to {@code ultitools:ui.no}. */
    public Text no() { return no; }

    @Override
    public boolean equals(@Nullable Object o) {
        return this == o || o instanceof Confirm other && title.equals(other.title)
                && body.equals(other.body) && yes.equals(other.yes) && no.equals(other.no)
                && Objects.equals(theme, other.theme)
                && Objects.equals(icon, other.icon)
                && Objects.equals(summary, other.summary)
                && Objects.equals(status, other.status)
                && yesTone == other.yesTone && cancelFirst == other.cancelFirst;
    }

    @Override public int hashCode() { return Objects.hash(title, body, yes, no, theme, icon, summary, status, yesTone, cancelFirst); }
    @Override public String toString() { return "Confirm[title=" + title + ", body=" + body + ", yes=" + yes + ", no=" + no
            + ", theme=" + theme
            + ", icon=" + icon
            + ", summary=" + summary
            + ", status=" + status
            + ", yesTone=" + yesTone + ", cancelFirst=" + cancelFirst + ']'; }

    /** A reusable, non-thread-safe builder. */
    public static final class Builder {
        private @Nullable Theme theme;
        private @Nullable UiIcon icon;
        private @Nullable Text summary;
        private @Nullable Text status;
        private Tone yesTone = Tone.PRIMARY;
        private @Nullable Boolean cancelFirst;
        private final Text title;
        private final List<Text> body = new ArrayList<>();
        private Text yes = Text.of(MessageKey.of("ultitools", "ui.yes"));
        private Text no = Text.of(MessageKey.of("ultitools", "ui.no"));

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
        /** Sets the tone of the yes button, which defaults to {@link Tone#PRIMARY}.
         * As of 7.16.0, {@link Tone#DANGER} puts No first unless overridden by {@link #cancelFirst(boolean)}.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder yesTone(Tone value) { yesTone = Objects.requireNonNull(value, "yesTone"); return this; }

        /** Puts No first, keeping its answer {@code false}.
         * @since 7.16.0 */
        @ApiStatus.Experimental
        public Builder cancelFirst() { return cancelFirst(true); }

        /** Sets the order regardless of the yes tone. Pass {@code false} to keep Yes first
         * even for a dangerous action. In standalone Paper dialogs, Escape then answers No.
         * @since 7.16.0 */
        @ApiStatus.Experimental
        public Builder cancelFirst(boolean value) { cancelFirst = value; return this; }

        /** Replaces the body with a defensive copy. */
        public Builder body(List<? extends Text> lines) {
            List<Text> copy = Form.copyBody(lines);
            body.clear();
            body.addAll(copy);
            return this;
        }

        /** Appends one line. */
        public Builder addBody(Text line) { body.add(Objects.requireNonNull(line, "line")); return this; }
        /** Sets the affirmative label. */
        public Builder yes(Text label) { yes = Objects.requireNonNull(label, "label"); return this; }
        /** Sets the negative label. */
        public Builder no(Text label) { no = Objects.requireNonNull(label, "label"); return this; }
        /** Builds an immutable snapshot. */
        public Confirm build() { return new Confirm(this); }
    }
}
