package com.ultikits.ultitools.ui;

import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.layout.Theme;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * A form with one or more inputs, submitted at once. Completes with the submitted values.
 * With rules, submission keeps the window open until validation succeeds. The form adds a
 * Cancel exit button that also handles Escape. The first error replaces the status on retry, retaining non-sensitive inputs and restarting
 * the idle timeout. Rules run in registration order on the viewer thread. Keep them fast and pure.
 * A drawn form allows 540 pixels through the last field, including up to 162 pixels of heading,
 * and 512 KiB of component JSON. Ten choices with ten short options each use about 288 KiB
 * and seventeen with five each about 277 KiB. Exceeding either budget opens native controls.
 * There is no masked (password) input: Paper 26.3's dialog text input has no such option.
 */
public final class Form implements UiIntent<FormResponse> {
    private final @Nullable Theme theme;
    private final @Nullable UiIcon icon;
    private final @Nullable Text summary;
    private final @Nullable Text status;
    private final Text title;
    private final List<Text> body;
    private final List<FormInput<?>> inputs;
    private final Text submit;
    private record Rule(@Nullable FormInput<?> input, Predicate<? super FormResponse> valid, Text error) {}
    private final List<Rule> rules;
    private final boolean sensitive;

    /** @since 7.16.0 */
    @ApiStatus.Internal @ApiStatus.Experimental
    public boolean hasSensitiveInputs() { return sensitive; }

    /** @since 7.15.0 */
    @ApiStatus.Internal @ApiStatus.Experimental
    public boolean hasRules() { return !rules.isEmpty(); }

    /** @since 7.15.0 */
    @ApiStatus.Internal @ApiStatus.Experimental
    public @Nullable Text firstError(FormResponse response) {
        for (var input : inputs) {
            if (input instanceof TextInput text && response.get(text).chars().filter(c -> c=='\n').count() >= text.maxLines())
                return Text.of(MessageKey.of("ultitools", "ui.max_lines"),
                        Arg.text("label", text.label()), Arg.number("n", text.maxLines()));
        }
        for (Rule rule : rules) {
            if (!rule.valid.test(response)) { return rule.error; }
        }
        return null;
    }

    private Form(Builder builder) {
        theme = builder.theme;
        icon = builder.icon;
        summary = builder.summary;
        status = builder.status;
        title = builder.title;
        body = List.copyOf(builder.body);
        inputs = List.copyOf(builder.inputs);
        sensitive = inputs.stream().anyMatch(input -> input instanceof TextInput text && text.sensitive());
        submit = builder.submit;
        rules = List.copyOf(builder.rules);
    }

    /** See {@link Builder#build()} for what a form may not contain. */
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

    @Override public Text title() { return title; }
    /** Body lines; unmodifiable. */
    public List<Text> body() { return body; }
    /** Typed handles in display order; unmodifiable. */
    public List<FormInput<?>> inputs() { return inputs; }
    /** Defaults to {@code ultitools:ui.submit}. */
    public Text submit() { return submit; }

    static String validateKey(String key) {
        Objects.requireNonNull(key, "key");
        if (key.length() > 32 || !key.matches("[a-z0-9_]+")) {
            throw new IllegalArgumentException("key must match [a-z0-9_]+ and be at most 32 characters");
        }
        return key;
    }

    static List<Text> copyBody(List<? extends Text> lines) {
        Objects.requireNonNull(lines, "lines");
        for (Text line : lines) {
            Objects.requireNonNull(line, "line");
        }
        return List.copyOf(lines);
    }

    static <T> List<ChoiceOption<T>> copyOptions(List<ChoiceOption<T>> options) {
        Objects.requireNonNull(options, "options");
        if (options.isEmpty()) {
            throw new IllegalArgumentException("options must not be empty");
        }
        Set<T> values = new HashSet<>();
        for (ChoiceOption<T> option : options) {
            Objects.requireNonNull(option, "option");
            if (!values.add(option.value())) {
                throw new IllegalArgumentException("Duplicate option value: " + option.value());
            }
        }
        return List.copyOf(options);
    }

    @Override
    public boolean equals(@Nullable Object o) {
        return this == o || o instanceof Form other && title.equals(other.title)
                && body.equals(other.body) && inputs.equals(other.inputs) && submit.equals(other.submit)
                && Objects.equals(theme, other.theme)
                && Objects.equals(icon, other.icon)
                && Objects.equals(summary, other.summary)
                && Objects.equals(status, other.status) && rules.equals(other.rules);
    }

    @Override public int hashCode() { return Objects.hash(title, body, inputs, submit, theme, icon, summary, status, rules); }
    @Override public String toString() { return "Form[title=" + title + ", body=" + body + ", inputs=" + inputs + ", submit=" + submit
            + ", theme=" + theme
            + ", icon=" + icon
            + ", summary=" + summary
            + ", status=" + status + ']'; }

    /** A reusable, non-thread-safe builder. */
    public static final class Builder {
        private @Nullable Theme theme;
        private @Nullable UiIcon icon;
        private @Nullable Text summary;
        private @Nullable Text status;
        private final Text title;
        private final List<Text> body = new ArrayList<>();
        private final List<FormInput<?>> inputs = new ArrayList<>();
        private Text submit = Text.of(MessageKey.of("ultitools", "ui.submit"));

        private final List<Rule> rules = new ArrayList<>();

        /** Requires non-blank text without trimming the answer.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder required(TextInput input, Text error) {
            return check(input, value -> !value.isBlank(), error);
        }

        /** Checks a single input handle belonging to this form.
         * If the predicate throws, the player is notified and the owner is logged. A standalone form
         * closes with {@link CloseReason#UNSUPPORTED} and no cause. A {@link UiPage} closes with
         * {@link CloseReason#INTERRUPTED}.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public <T> Builder check(FormInput<T> input, Predicate<? super T> valid, Text error) {
            Objects.requireNonNull(valid);
            rules.add(new Rule(Objects.requireNonNull(input), r -> valid.test(r.get(input)), Objects.requireNonNull(error)));
            return this;
        }

        /** Checks a combination of submitted values.
         * If the predicate throws, the player is notified and the owner is logged. A standalone form
         * closes with {@link CloseReason#UNSUPPORTED} and no cause. A {@link UiPage} closes with
         * {@link CloseReason#INTERRUPTED}.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder check(Predicate<? super FormResponse> valid, Text error) {
            rules.add(new Rule(null, Objects.requireNonNull(valid), Objects.requireNonNull(error)));
            return this;
        }

        /** Checks the snapped slider value against an inclusive finite range, allowing for rounding in min + k * step.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder range(SliderInput input, double min, double max, Text error) {
            if (!Double.isFinite(min) || !Double.isFinite(max) || min > max) {
                throw new IllegalArgumentException("Expected finite min <= max");
            }
            return check(input, value -> {
                double rounding = 2 * Math.ulp(Math.max(Math.abs(input.min()), Math.abs(value)));
                double tolerance = Math.min(rounding, input.step() * 1e-6);
                return value >= min - tolerance && value <= max + tolerance;
            }, error);
        }

        private Builder(Text title) { this.title = title; }

        /** Overrides the previous component page and server colors for this dialog.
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
            List<Text> copy = copyBody(lines);
            body.clear();
            body.addAll(copy);
            return this;
        }

        /** Appends one line. */
        public Builder addBody(Text line) { body.add(Objects.requireNonNull(line, "line")); return this; }
        /** Appends a typed input handle. Keys must be unique at build time. */
        public Builder input(FormInput<?> input) { inputs.add(Objects.requireNonNull(input, "input")); return this; }
        /** Sets the submit label. */
        public Builder submit(Text label) { submit = Objects.requireNonNull(label, "label"); return this; }

        /**
         * Builds an immutable form.
         * @throws IllegalArgumentException if there are no inputs, two inputs share a key, or a text input allows more
         * than 256 characters while all text inputs together allow more than {@link TextInput#MAX_LENGTH}
         */
        public Form build() {
            if (inputs.isEmpty()) {
                throw new IllegalArgumentException("A form needs at least one input");
            }
            Set<String> keys = new HashSet<>();
            for (FormInput<?> input : inputs) {
                if (!keys.add(input.key())) {
                    throw new IllegalArgumentException("Duplicate input key: " + input.key());
                }
            }
            for (Rule rule : rules) {
                if (rule.input != null && inputs.stream().noneMatch(input -> input == rule.input)) {
                    throw new IllegalArgumentException("Rule refers to another input: " + rule.input.key());
                }
            }
            checkTextLength();
            return new Form(this);
        }

        /** An answer too large for the server's packet limit would disconnect the player who submits it. */
        private void checkTextLength() {
            List<Integer> lengths = inputs.stream().filter(TextInput.class::isInstance)
                    .map(input -> ((TextInput) input).maxLength()).toList();
            long total = lengths.stream().mapToLong(Integer::longValue).sum();
            if (total > TextInput.MAX_LENGTH && lengths.stream().anyMatch(length -> length > TextInput.UNRESTRICTED_LENGTH)) {
                throw new IllegalArgumentException("The text inputs of a form with an input longer than "
                        + TextInput.UNRESTRICTED_LENGTH + " characters may allow at most " + TextInput.MAX_LENGTH
                        + " characters together, not " + total);
            }
        }
    }
}
