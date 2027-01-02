package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class ServerMonitorTpsTest {
    private final ServerMonitorManager monitor = new ServerMonitorManager();

    @Test
    void averagesCompletedTicksOverElapsedTime() {
        for (int i = 0; i < 9; i++) {
            monitor.recordTpsInterval(1_000);
        }
        monitor.recordTpsInterval(10_000);
        assertThat(monitor.getCurrentTPS()).isEqualTo(10.53);
    }

    @Test
    void steadyTicksStayAtTwenty() {
        for (int i = 0; i < 60; i++) {
            monitor.recordTpsInterval(1_000);
        }
        assertThat(monitor.getCurrentTPS()).isEqualTo(20.0);
    }

    @Test
    void expiresStallsAfterOneMinuteOfHealthyTicks() {
        monitor.recordTpsInterval(10_000);
        for (int i = 0; i < 55; i++) {
            monitor.recordTpsInterval(1_000);
        }
        assertThat(monitor.getCurrentTPS()).isEqualTo(18.5);
        for (int i = 0; i < 5; i++) {
            monitor.recordTpsInterval(1_000);
        }
        assertThat(monitor.getCurrentTPS()).isEqualTo(20.0);
    }

    /** The example of #2440. The sprint must not make up for the lag after it. */
    @Test
    void lagAfterASprintLowersTheAverageAsMuchAsWithoutTheSprint() {
        record(30, 1_000);
        record(30, 5);
        assertThat(monitor.getCurrentTPS()).as("after the sprint").isEqualTo(20.0);
        record(15, 2_600);
        assertThat(monitor.getCurrentTPS()).isEqualTo(12.0);

        var withoutSprint = new ServerMonitorManager();
        for (int i = 0; i < 45; i++) {
            withoutSprint.recordTpsInterval(i < 30 ? 1_000 : 2_600);
        }
        assertThat(withoutSprint.getCurrentTPS()).isEqualTo(12.0);
    }

    /** Wherever the sprint falls, also when lag came first. */
    @ParameterizedTest
    @ValueSource(ints = {0, 1, 7, 15, 29, 30, 44, 59})
    void aSprintNeverHidesLag(int healthyBefore) {
        record(60 + healthyBefore, 1_000);
        record(10, 2_000);
        record(600, 5);
        assertThat(monitor.getCurrentTPS()).as("lag before the sprint").isBetween(16.5, 16.84);
        record(10, 2_000);
        assertThat(monitor.getCurrentTPS()).as("lag on both sides of the sprint").isBetween(13.3, 13.5);
    }

    /** 24,000 ticks in six seconds are more samples than the history has entries. */
    @Test
    void aLongSprintKeepsTheLagBeforeItInTheWindow() {
        record(60, 1_000);
        record(10, 2_000);
        record(1_200, 5);
        assertThat(monitor.getCurrentTPS()).isBetween(16.5, 16.84);
    }

    @Test
    void runningSprintReadsTwenty() {
        record(1_200, 5);
        assertThat(monitor.getCurrentTPS()).isEqualTo(20.0);
    }

    @ParameterizedTest
    @CsvSource({"500, 20.0", "800, 20.0", "1333, 15.0", "2000, 10.0", "20000, 1.0"})
    void otherTickRatesReadAtMostTwenty(long interval, double expected) {
        record(200, interval);
        assertThat(monitor.getCurrentTPS()).isEqualTo(expected);
    }

    @Test
    void lagAfterAHigherTickRateIsVisible() {
        record(200, 500);
        record(10, 2_000);
        // 20 of 60 seconds at 10 TPS are 16.67. At most 2% of the faster seconds can count as jitter.
        assertThat(monitor.getCurrentTPS()).isBetween(16.66, 16.85);
    }

    /** The server thread wakes up a few milliseconds early or late. Every length of the history must read 20. */
    @Test
    void jitterOfAHealthyServerStillReadsTwenty() {
        for (int i = 0; i < 1_000; i++) {
            monitor.recordTpsInterval(i % 2 == 0 ? 990 : 1_010);
            assertThat(monitor.getCurrentTPS()).as("after %s samples", i + 1).isEqualTo(20.0);
        }
        var random = new Random(2440);
        int last = 0;
        for (int i = 0; i < 1_000; i++) {
            int late = random.nextInt(11) - 5;
            monitor.recordTpsInterval(1_000 + late - last);
            last = late;
            assertThat(monitor.getCurrentTPS()).as("random sample %s", i + 1).isGreaterThanOrEqualTo(19.99);
        }
    }

    @Test
    void firstSamplesAfterTheStart() {
        assertThat(monitor.getCurrentTPS()).as("nothing measured yet").isEqualTo(20.0);
        monitor.recordTpsInterval(5);
        assertThat(monitor.getCurrentTPS()).as("one fast sample").isEqualTo(20.0);
        monitor.recordTpsInterval(2_000);
        assertThat(monitor.getCurrentTPS()).as("then one slow sample").isBetween(10.0, 10.1);
    }

    private void record(int samples, long interval) {
        for (int i = 0; i < samples; i++) {
            monitor.recordTpsInterval(interval);
        }
    }
}
