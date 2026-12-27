package com.ultikits.ultitools.text.internal;

import com.ultikits.ultitools.text.Text;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.jetbrains.annotations.ApiStatus;

/** Turns the {@link Text} an exception carries into its detail message. */
@ApiStatus.Internal
public final class ExceptionTexts {
    private ExceptionTexts() { /* Static helper only. */ }

    /** The plain text of a literal, the key of a translated text, the string form of any kind added later. */
    public static String message(Text text) {
        if (text instanceof Text.Literal literal) {
            return PlainTextComponentSerializer.plainText().serialize(literal.component());
        }
        return text instanceof Text.Translated translated ? translated.key().toString() : text.toString();
    }
}
