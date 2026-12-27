package com.ultikits.ultitools.config.convert.builtin;

import com.ultikits.ultitools.config.BareNumber;
import com.ultikits.ultitools.scheduling.internal.DurationText;
import java.math.BigDecimal;
import java.time.Duration;
import org.jetbrains.annotations.ApiStatus;

/** Stores a length of time as text such as {@code 1h30m}; a number without a unit follows {@link BareNumber}. */
@ApiStatus.Internal
public final class DurationConverter extends TextConverter<Duration> {
    /** The only instance; it has no state. */
    public static final DurationConverter INSTANCE = new DurationConverter();

    private DurationConverter() { }

    @Override
    protected Duration parse(String text, BareNumber bareNumber) {
        BigDecimal number;
        try { number = new BigDecimal(text); }
        catch (NumberFormatException notANumber) { return DurationText.parse(text, true); }
        if (number.signum() == 0) { return Duration.ZERO; }
        if (bareNumber == BareNumber.REFUSED && number.signum() > 0) {
            throw new IllegalArgumentException("a number needs a unit, such as " + example());
        }
        return DurationText.of(number, switch (bareNumber) {
            // Refused: only a negative number is left here, which no unit makes usable.
            case REFUSED, SECONDS -> Duration.ofSeconds(1);
            case MILLISECONDS -> Duration.ofMillis(1);
            case TICKS -> Duration.ofMillis(50);
            case MINUTES -> Duration.ofMinutes(1);
            case HOURS -> Duration.ofHours(1);
            case DAYS -> Duration.ofDays(1);
        });
    }

    @Override
    protected String format(Duration value) { return DurationText.format(value); }

    @Override
    public String example() { return "30s or 5m"; }
}
