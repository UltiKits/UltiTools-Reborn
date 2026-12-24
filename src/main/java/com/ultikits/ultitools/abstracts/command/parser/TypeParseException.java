package com.ultikits.ultitools.abstracts.command.parser;

import com.ultikits.ultitools.text.Text;
import java.util.Objects;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.jetbrains.annotations.Nullable;

/**
 * Exception thrown when type parsing fails.
 *
 * @author wisdomme
 * @version 2.0.0
 * @since 6.2.0
 */
public class TypeParseException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final String inputValue;
    private final Class<?> targetType;
    // Text is not serializable; a deserialized exception keeps the plain message.
    private final transient Text text;

    /**
     * Constructs a new TypeParseException with just a message.
     *
     * @param message the detail message
     */
    public TypeParseException(String message) {
        super(message);
        this.inputValue = null;
        this.targetType = null;
        this.text = null;
    }

    /**
     * Constructs a new TypeParseException with a message and cause.
     *
     * @param message the detail message
     * @param cause   the cause of the exception
     */
    public TypeParseException(String message, Throwable cause) {
        super(message, cause);
        this.inputValue = null;
        this.targetType = null;
        this.text = null;
    }

    /**
     * Constructs a new TypeParseException.
     *
     * @param inputValue the input value that failed to parse
     * @param targetType the target type that was expected
     * @param message    the detail message
     */
    public TypeParseException(String inputValue, Class<?> targetType, String message) {
        super(message);
        this.inputValue = inputValue;
        this.targetType = targetType;
        this.text = null;
    }

    /**
     * Constructs a new TypeParseException with a cause.
     *
     * @param inputValue the input value that failed to parse
     * @param targetType the target type that was expected
     * @param message    the detail message
     * @param cause      the cause of the exception
     */
    public TypeParseException(String inputValue, Class<?> targetType, String message, Throwable cause) {
        super(message, cause);
        this.inputValue = inputValue;
        this.targetType = targetType;
        this.text = null;
    }

    private TypeParseException(Text text) {
        super(text instanceof Text.Literal literal
                ? PlainTextComponentSerializer.plainText().serialize(literal.component())
                : ((Text.Translated) text).key().toString());
        this.inputValue = null;
        this.targetType = null;
        this.text = text;
    }

    /**
     * Creates a TypeParseException whose text is rendered in the locale of the sender who typed the
     * argument. A translated {@link Text} may use a key of any published catalogue, for example
     * {@code TypeParseException.localized(messages.text("currency.not_found", Arg.string("name", value)))}
     * with an injected {@link com.ultikits.ultitools.text.Messages}.
     * {@link #getMessage()} returns the plain text of a literal, or the key of a translated text.
     *
     * @param text the reply shown to the sender
     * @return a new TypeParseException
     * @since 7.10.0
     */
    public static TypeParseException localized(Text text) {
        return new TypeParseException(Objects.requireNonNull(text, "text"));
    }

    /**
     * Gets the text rendered for the sender.
     *
     * @return the text, or null if this exception carries only a plain message
     * @since 7.10.0
     */
    @Nullable
    public Text getText() {
        return text;
    }

    /**
     * Gets the input value that failed to parse.
     *
     * @return the input value
     */
    public String getInputValue() {
        return inputValue;
    }

    /**
     * Gets the target type that was expected.
     *
     * @return the target type
     */
    public Class<?> getTargetType() {
        return targetType;
    }

    /**
     * Creates a TypeParseException for an invalid format.
     *
     * @param value      the invalid value
     * @param targetType the expected type
     * @return a new TypeParseException
     */
    public static TypeParseException invalidFormat(String value, Class<?> targetType) {
        return new TypeParseException(value, targetType,
                String.format("Cannot parse '%s' as %s: invalid format", value, targetType.getSimpleName()));
    }

    /**
     * Creates a TypeParseException for a null value.
     *
     * @param targetType the expected type
     * @return a new TypeParseException
     */
    public static TypeParseException nullValue(Class<?> targetType) {
        return new TypeParseException(null, targetType,
                String.format("Cannot parse null as %s", targetType.getSimpleName()));
    }
}
