package com.ultikits.ultitools.command.engine;

import com.mojang.brigadier.Message;
import com.ultikits.ultitools.abstracts.command.CommandKeys;
import com.ultikits.ultitools.abstracts.command.parser.TypeParseException;
import com.ultikits.ultitools.abstracts.command.parser.TypeParser;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import java.time.Duration;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The built-in {@code 1d12h30m} syntax, used only when no custom {@link Duration} parser is registered. */
final class DurationTypeParser implements TypeParser<Duration> {
    static final DurationTypeParser INSTANCE = new DurationTypeParser();

    // Half the long range, so adding an accepted value to the current epoch milliseconds cannot wrap.
    static final Duration MAX = Duration.ofMillis(Long.MAX_VALUE / 2);

    private static final Pattern SYNTAX = Pattern.compile(
            "(?=.)(?:([0-9]++)w)?(?:([0-9]++)d)?(?:([0-9]++)h)?(?:([0-9]++)m)?(?:([0-9]++)s)?");
    private static final long[] UNIT_SECONDS = {604_800, 86_400, 3_600, 60, 1};

    private DurationTypeParser() { /* Stateless. */ }

    @Override public Class<Duration> getPrimaryType() { return Duration.class; }

    @Override public List<Class<?>> getSupportedTypes() { return List.of(Duration.class); }

    @Override public Duration parse(String value) throws TypeParseException {
        Matcher matcher = SYNTAX.matcher(value);
        if (!matcher.matches()) throw new Rejected(value, CommandKeys.DURATION_INVALID);
        try {
            long seconds = 0;
            for (int i = 0; i < UNIT_SECONDS.length; i++) {
                String amount = matcher.group(i + 1);
                if (amount == null) continue;
                seconds = Math.addExact(seconds, Math.multiplyExact(Long.parseLong(amount), UNIT_SECONDS[i]));
            }
            Duration duration = Duration.ofSeconds(seconds);
            if (duration.compareTo(MAX) <= 0) return duration;
        } catch (NumberFormatException | ArithmeticException tooLarge) {
            throw new Rejected(value, CommandKeys.DURATION_TOO_LONG);
        }
        throw new Rejected(value, CommandKeys.DURATION_TOO_LONG);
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
