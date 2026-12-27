package com.ultikits.ultitools.scheduling.internal;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jetbrains.annotations.ApiStatus;

/**
 * Reads and writes lengths of time such as {@code 1d12h30m}, for command arguments and settings alike. The message of
 * every exception states a rule and never repeats the text, so it can be shown wherever the text itself must not be.
 */
@ApiStatus.Internal
public final class DurationText {
    // Half the long range, so adding an accepted value to the current epoch milliseconds cannot wrap.
    private static final long MAX_MILLIS = Long.MAX_VALUE / 2;
    private static final Pattern SYNTAX = Pattern.compile("(?=.)(?:([0-9]++)w)?(?:([0-9]++)d)?(?:([0-9]++)h)?(?:([0-9]++)m)?"
            + "(?:([0-9]++)s)?(?:([0-9]++)ms)?");
    private static final long[] UNIT_MILLIS = {604_800_000, 86_400_000, 3_600_000, 60_000, 1_000, 1};

    private DurationText() { }

    /**
     * @param text   units from largest to smallest, each at most once
     * @param millis whether {@code ms} is a unit; command arguments do not take it
     * @return the length
     * @throws IllegalArgumentException if the text is not written that way
     * @throws ArithmeticException      if the length is too long
     */
    public static Duration parse(String text, boolean millis) {
        Matcher matcher = SYNTAX.matcher(text);
        if (!matcher.matches() || !millis && matcher.group(UNIT_MILLIS.length) != null) {
            throw new IllegalArgumentException("write a number before each unit, largest unit first, such as 30s, 5m or 1h30m"
                    + " (units: w, d, h, m, s" + (millis ? ", ms)" : ")"));
        }
        long total = 0;
        try {
            for (int i = 0; i < UNIT_MILLIS.length; i++) {
                String amount = matcher.group(i + 1);
                if (amount != null) { total = Math.addExact(total, Math.multiplyExact(Long.parseLong(amount), UNIT_MILLIS[i])); }
            }
        } catch (NumberFormatException | ArithmeticException overflow) {
            throw tooLong();
        }
        if (total > MAX_MILLIS) { throw tooLong(); }
        return Duration.ofMillis(total);
    }

    /**
     * @param number a number written without a unit
     * @param unit   the unit it counts
     * @return the length
     * @throws IllegalArgumentException if it is negative or not a whole number of milliseconds
     * @throws ArithmeticException      if the length is too long
     */
    public static Duration of(BigDecimal number, Duration unit) {
        if (number.signum() < 0) { throw negative(); }
        BigDecimal millis = number.multiply(BigDecimal.valueOf(unit.toMillis()));
        if (millis.compareTo(BigDecimal.valueOf(MAX_MILLIS)) > 0) { throw tooLong(); }
        // Unlike toBigIntegerExact, this refuses an exponent such as 1e-999999999 without expanding it.
        try { return Duration.ofMillis(millis.longValueExact()); }
        catch (ArithmeticException fraction) { throw tooFine(); }
    }

    /**
     * @param value a length
     * @return its text, in days and smaller units, which {@link #parse} reads back as the same length
     * @throws IllegalArgumentException if it is negative or not a whole number of milliseconds
     * @throws ArithmeticException      if it is too long
     */
    public static String format(Duration value) {
        if (value.isNegative()) { throw negative(); }
        if (value.getNano() % 1_000_000 != 0) { throw tooFine(); }
        if (value.compareTo(Duration.ofMillis(MAX_MILLIS)) > 0) { throw tooLong(); }
        if (value.isZero()) { return "0s"; }
        StringBuilder text = new StringBuilder();
        append(text, value.toDays(), "d");
        append(text, value.toHoursPart(), "h");
        append(text, value.toMinutesPart(), "m");
        append(text, value.toSecondsPart(), "s");
        append(text, value.toMillisPart(), "ms");
        return text.toString();
    }

    private static void append(StringBuilder text, long amount, String unit) {
        if (amount != 0) { text.append(amount).append(unit); }
    }

    private static IllegalArgumentException negative() { return new IllegalArgumentException("a duration cannot be negative"); }

    private static IllegalArgumentException tooFine() { return new IllegalArgumentException("a duration cannot be finer than 1ms"); }

    private static ArithmeticException tooLong() { return new ArithmeticException("the duration is too long"); }

    /**
     * The number a config binding compares with its range: the seconds of a {@link Duration}, or an integral field's own
     * number. Every step that checks a bound value uses this, so that load, reload and panel edits agree.
     * @param value the value of a bound field
     * @return the number, or {@code null} for no value and for a length that is not a whole number of seconds
     */
    public static Long boundNumber(Object value) {
        if (value instanceof Duration length) { return length.getNano() == 0 ? length.getSeconds() : null; }
        return value instanceof Number number ? number.longValue() : null;
    }

    /**
     * @param value the value of a bound field
     * @return the value as a diagnostic shows it: a length the way it is written in a file, where possible
     */
    public static String describe(Object value) {
        if (value instanceof Duration length) {
            try { return format(length); }
            catch (IllegalArgumentException | ArithmeticException notWritable) { return length.toString(); }
        }
        return String.valueOf(value);
    }
}
