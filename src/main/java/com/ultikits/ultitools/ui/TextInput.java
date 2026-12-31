package com.ultikits.ultitools.ui;

import com.ultikits.ultitools.text.Text;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** Free text. Value: the entered string (possibly empty). */
public final class TextInput implements FormInput<String> {
    /**
     * Maximum supported text length, 8192 as of 7.10.0 (256 before). The server disconnects a player whose submitted
     * form holds more than about 16,000 characters, so a form with an input longer than 256 also may not have text
     * inputs that together allow more than this; see {@link Form.Builder#build()}. Use this constant only for the
     * single text input of a form, and a number if there are others. Typing a long text takes time: a form closes
     * after 10 minutes unless {@link ShowOptions#timeout()} says otherwise.
     */
    public static final int MAX_LENGTH = 8192;
    /** Inputs up to this length never limit the other inputs of their form. */
    static final int UNRESTRICTED_LENGTH = 256;
    private final String key;
    private final Text label;
    private final String initial;
    private final boolean sensitive;
    private final int maxLength;
    private final int maxLines;

    private TextInput(Builder builder) {
        key = builder.key;
        label = builder.label;
        initial = builder.initial;
        sensitive = builder.sensitive;
        maxLength = builder.maxLength;
        maxLines = builder.maxLines;
    }

    /** Starts an input with an empty initial string, maximum length 32 and one line. */
    public static Builder builder(String key, Text label) {
        return new Builder(Form.validateKey(key), Objects.requireNonNull(label, "label"));
    }

    @Override public String key() { return key; }
    @Override public Text label() { return label; }
    /** The initial text. */
    public String initial() { return initial; }
    /** Whether only submission may read the entered text. Vanilla still displays it while typing.
     * Exceptions in later steps are not redacted.
     * @since 7.16.0 */
    @ApiStatus.Experimental
    public boolean sensitive() { return sensitive; }
    /** Maximum length, 1..{@value #MAX_LENGTH}; default 32. */
    public int maxLength() { return maxLength; }
    /**
     * One for single-line input. For multiline input, the client counts wrapped lines too.
     * To preserve prefilled text at any font or width, the client limit may increase to the
     * initial length plus one. Extra explicit line breaks prompt a correction on submission.
     */
    public int maxLines() { return maxLines; }

    @Override
    public boolean equals(@Nullable Object o) {
        return this == o || o instanceof TextInput other && key.equals(other.key) && label.equals(other.label)
                && sensitive == other.sensitive && initial.equals(other.initial) && maxLength == other.maxLength && maxLines == other.maxLines;
    }

    @Override public int hashCode() { return Objects.hash(key, label, initial, maxLength, maxLines, sensitive); }
    @Override public String toString() { return "TextInput[key=" + key + ']'; }

    /** A reusable, non-thread-safe builder. */
    public static final class Builder {
        private final String key;
        private final Text label;
        private String initial = "";
        private boolean initialSet;
        private boolean sensitive;
        private int maxLength = 32;
        private int maxLines = 1;

        private Builder(String key, Text label) { this.key = key; this.label = label; }
        /** Sets the initial text. */
        public Builder initial(String value) { initial = Objects.requireNonNull(value, "value"); initialSet = true; return this; }

        /**
         * Keeps the field empty in drafts and after validation errors. Only submission
         * (including its validation rules) reads the text. Do not log or retain submitted values.
         * Page submission failures are logged with exception types and stack traces only, without messages.
         * Exceptions in later steps are not redacted.
         * The vanilla 26.3 client displays the characters as typed and may send them with other clicks.
         * Omit {@link #initial(String)}, even for an empty string.
         * @since 7.16.0
         */
        @ApiStatus.Experimental
        public Builder sensitive() { sensitive = true; return this; }

        /** @throws IllegalArgumentException outside 1..{@value TextInput#MAX_LENGTH} */
        public Builder maxLength(int maxLength) {
            if (maxLength < 1 || maxLength > MAX_LENGTH) {
                throw new IllegalArgumentException("maxLength must be in 1.." + MAX_LENGTH);
            }
            this.maxLength = maxLength;
            return this;
        }

        /**
         * Sets the number of displayed lines, wrapped lines included; see {@link TextInput#maxLines()}.
         * @throws IllegalArgumentException if less than one
         */
        public Builder maxLines(int maxLines) {
            if (maxLines < 1) {
                throw new IllegalArgumentException("maxLines must be at least one");
            }
            this.maxLines = maxLines;
            return this;
        }

        /**
         * Builds an immutable input.
         * @throws IllegalArgumentException if initial is longer than maxLength (String#length) or has more
         * than maxLines - 1 line feeds, or if both initial and sensitive were set
         */
        public TextInput build() {
            if (sensitive && initialSet) {
                throw new IllegalArgumentException("sensitive inputs must start blank. Remove initial() or omit sensitive()");
            }
            if (initial.length() > maxLength || initial.chars().filter(c -> c == '\n').count() > maxLines - 1) {
                throw new IllegalArgumentException("initial exceeds the text length or line limit");
            }
            return new TextInput(this);
        }
    }
}
