package com.ultikits.ultitools.command.engine;

import com.mojang.brigadier.Message;
import com.ultikits.ultitools.abstracts.command.CommandKeys;
import com.ultikits.ultitools.abstracts.command.parser.TypeParseException;
import com.ultikits.ultitools.abstracts.command.parser.TypeParser;
import com.ultikits.ultitools.scheduling.internal.DurationText;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import java.time.Duration;
import java.util.List;

/** The built-in {@code 1d12h30m} syntax, used only when no other parser serves {@link Duration}. */
final class DurationTypeParser implements TypeParser<Duration> {
    static final DurationTypeParser INSTANCE = new DurationTypeParser();

    private DurationTypeParser() { /* Stateless. */ }

    @Override public Class<Duration> getPrimaryType() { return Duration.class; }

    @Override public List<Class<?>> getSupportedTypes() { return List.of(Duration.class); }

    @Override public Duration parse(String value) throws TypeParseException {
        try {
            return DurationText.parse(value, false);
        } catch (IllegalArgumentException malformed) {
            throw new Rejected(value, CommandKeys.DURATION_INVALID);
        } catch (ArithmeticException tooLong) {
            throw new Rejected(value, CommandKeys.DURATION_TOO_LONG);
        }
    }

    /** A rejection whose text waits for its recipient's language. */
    static final class Rejected extends TypeParseException {
        private static final long serialVersionUID = 1L;
        private final transient LocalizedMessage reply;

        Rejected(String value, MessageKey key) {
            super(value, Duration.class, key.toString());
            reply = new LocalizedMessage(key, value);
        }

        LocalizedMessage reply() { return reply; }
    }

    /** Framework replies render {@link #text()} per recipient; any other reader gets the fallback language. */
    record LocalizedMessage(MessageKey key, String value) implements Message {
        Text text() { return Text.of(key, Arg.string("value", value)); }
        @Override public String getString() { return FrameworkMessages.plain(key, Arg.string("value", value)); }
    }
}
