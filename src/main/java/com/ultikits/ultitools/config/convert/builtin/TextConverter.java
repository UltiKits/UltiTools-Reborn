package com.ultikits.ultitools.config.convert.builtin;

import com.ultikits.ultitools.config.BareNumber;
import com.ultikits.ultitools.config.convert.ConfigConverter;
import com.ultikits.ultitools.config.convert.ConversionContext;
import com.ultikits.ultitools.config.convert.ConversionException;
import com.ultikits.ultitools.config.convert.ConverterRegistry.Context;
import org.jetbrains.annotations.ApiStatus;

/**
 * A value the file holds as one text. Registering a subclass is enough for the panel to list and edit settings of its
 * type: the panel shows the text in the file, also when it is invalid, or for a number the text the value is written as,
 * and refuses an edit with the reason {@link #parse} gives. Text with line breaks is not listed, because the panel edits
 * one line.
 * <p>
 * A key without a value does not reach {@link #parse}. It is {@link #whenEmpty} where the type has such a value. Otherwise
 * the setting runs on its declared default with a warning that gives {@link #example}, or is {@code null} where the
 * declared default is.
 * <p>
 * A number or a boolean in the file reaches {@link #parse} as its text, because YAML decides which plain texts are
 * numbers ({@code 30}, {@code 0.5}) and the operator cannot see the difference.
 *
 * @param <T> the Java value type
 */
@ApiStatus.Internal
public abstract class TextConverter<T> implements ConfigConverter<T> {

    /**
     * @param text       the text in the file, never null
     * @param bareNumber what the setting declares for a number without a unit; other types ignore it
     * @return the value
     * @throws RuntimeException if the text is not a value of this type. Its message is shown to the operator in the
     *                          server log and in the panel: it states the rule, and never repeats the text, which may
     *                          belong to a secret setting
     */
    protected abstract T parse(String text, BareNumber bareNumber);

    /**
     * @param value a value of this type
     * @return text that {@link #parse} reads back as an equal value
     * @throws RuntimeException if there is none, under the same rule for its message
     */
    protected abstract String format(T value);

    /** @return what a valid text looks like, to follow "such as" in a diagnostic */
    public abstract String example();

    /** @return the value of a key, list item, map entry or component without a value, or null when this type has none */
    public T whenEmpty() { return null; }

    @Override
    public final Object toPlain(T value, ConversionContext context) { return format(value); }

    @Override
    public final T fromPlain(Object plain, ConversionContext context) throws ConversionException {
        Context ctx = (Context) context;
        if (!(plain instanceof String || plain instanceof Number || plain instanceof Boolean)) {
            throw ctx.failure("expected one text, such as " + example(), null);
        }
        return parse(plain.toString(), ctx.bareNumber());
    }
}
