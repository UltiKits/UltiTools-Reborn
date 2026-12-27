package com.ultikits.ultitools.scheduling.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** One syntax serves command arguments and settings; only settings know {@code ms}. */
class DurationTextTest {
    private static final Duration LONGEST = Duration.ofMillis(Long.MAX_VALUE / 2);

    @ParameterizedTest
    @CsvSource({"1d12h30m, PT36H30M, 1d12h30m", "2w, PT336H, 14d", "90m, PT1H30M, 1h30m", "0s, PT0S, 0s", "007m, PT7M, 7m",
        "4611686018427387s, PT4611686018427387S, 53375995583d15h36m27s"})
    void bothSidesReadTheSameTextAndItIsWrittenInDaysAndSmallerUnits(String text, Duration expected, String written) {
        assertThat(DurationText.parse(text, false)).isEqualTo(expected);
        assertThat(DurationText.parse(text, true)).isEqualTo(expected);
        assertThat(DurationText.format(expected)).isEqualTo(written);
        assertThat(DurationText.parse(written, true)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({"500ms, 500", "1s500ms, 1500", "1m1ms, 60001", "0ms, 0", "4611686018427387903ms, 4611686018427387903"})
    void onlySettingsReadMilliseconds(String text, long millis) {
        assertThat(DurationText.parse(text, true)).isEqualTo(Duration.ofMillis(millis));
        assertThatThrownBy(() -> DurationText.parse(text, false)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageEndingWith("(units: w, d, h, m, s)");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "30", "1h30", "d", "1m1h", "1h1h", "1D", "1M", "1mo", "-1h", "1.5h", "5 minutes", "5m ", "5m\n",
        "1ms1s", "PT1H"})
    void bothSidesRefuseTheSameTextWithoutRepeatingIt(String text) {
        for (boolean millis : new boolean[] {false, true}) {
            assertThatThrownBy(() -> DurationText.parse(text, millis)).isInstanceOf(IllegalArgumentException.class)
                    .hasMessageStartingWith("write a number before each unit, largest unit first, such as 30s, 5m or 1h30m (units: ");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"99999999999999999999s", "9223372036854775807w", "4611686018427388s", "4611686018427387s904ms",
        "15250284452471w4611686018427387s"})
    void aLengthThatCouldOverflowIsTooLong(String text) {
        assertThatThrownBy(() -> DurationText.parse(text, true)).isInstanceOf(ArithmeticException.class)
                .hasMessage("the duration is too long");
    }

    @Test
    void lengthsNoTextCanHoldAreNotWritten() {
        assertThat(DurationText.parse(DurationText.format(LONGEST), true)).isEqualTo(LONGEST);
        assertThatThrownBy(() -> DurationText.format(LONGEST.plusMillis(1))).hasMessage("the duration is too long");
        assertThatThrownBy(() -> DurationText.format(Duration.ofMillis(-1))).hasMessage("a duration cannot be negative");
        assertThatThrownBy(() -> DurationText.format(Duration.ofNanos(1))).hasMessage("a duration cannot be finer than 1ms");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"-1 | a duration cannot be negative", "0.0001 | a duration cannot be finer than 1ms",
        "4611686018427388 | the duration is too long", "1e999999999 | the duration is too long",
        "1e-999999999 | a duration cannot be finer than 1ms"})
    void aNumberOutsideTheLimitsIsRefusedWithoutExpandingItsExponent(String number, String reason) {
        assertThatThrownBy(() -> DurationText.of(new BigDecimal(number), Duration.ofSeconds(1))).hasMessage(reason);
    }

    @Test
    void aBoundLengthCountsOnlyInWholeSeconds() {
        assertThat(DurationText.boundNumber(Duration.ofMinutes(2))).isEqualTo(120L);
        assertThat(DurationText.boundNumber(Duration.ofMillis(1500))).isNull();
        assertThat(DurationText.boundNumber(7)).isEqualTo(7L);
        assertThat(DurationText.boundNumber(null)).isNull();
        assertThat(DurationText.describe(Duration.ofMillis(1500))).isEqualTo("1s500ms");
        assertThat(DurationText.describe(Duration.ofSeconds(-1))).isEqualTo("PT-1S");
        assertThat(DurationText.describe(null)).isEqualTo("null");
    }
}
