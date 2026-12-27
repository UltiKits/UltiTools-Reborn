package com.ultikits.ultitools.config;

import com.ultikits.ultitools.annotations.ConfigEntry;

/**
 * What a number without a unit means in a {@link java.time.Duration} setting ({@link ConfigEntry#bareNumber()}). Declare
 * the unit the setting had while it was an {@code int} or a {@code long}, so that files written then keep their meaning.
 *
 * @since 7.13.0
 */
public enum BareNumber {
    /** It is not accepted: the setting runs on its declared default, and one warning says how to write the value. */
    REFUSED,
    /** Milliseconds. */
    MILLISECONDS,
    /** Server ticks, always counted as 50 milliseconds each. */
    TICKS,
    /** Seconds. */
    SECONDS,
    /** Minutes. */
    MINUTES,
    /** Hours. */
    HOURS,
    /** Days. */
    DAYS
}
