package com.ultikits.ultitools.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.LogRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Timeout(10)
class CountdownTest {
    private final ManualScheduler.Engine engine = new ManualScheduler.Engine();
    private final Scheduler scheduler = engine.scheduler("Cleaner");
    private final List<String> events = new ArrayList<>();

    @AfterEach
    void close() {
        engine.close();
    }

    private Countdown start(long interval, long... reminders) {
        return Countdown.start(scheduler.global(), Duration.ofSeconds(interval),
                Arrays.stream(reminders).mapToObj(Duration::ofSeconds).toList(),
                left -> events.add("warn " + left.toSeconds()), () -> events.add("run"));
    }

    private void seconds(long seconds) {
        engine.advanceTicks(seconds * 20);
    }

    @Test
    void remindsThenRunsAtZeroAndStartsOver() {
        Countdown countdown = start(600, 10, 60, 30);
        assertThat(countdown.remaining()).isEqualTo(Duration.ofMinutes(10));
        seconds(539);
        assertThat(events).isEmpty();
        seconds(1);
        assertThat(events).containsExactly("warn 60");
        assertThat(countdown.remaining()).isEqualTo(Duration.ofSeconds(60));
        seconds(59);
        assertThat(events).containsExactly("warn 60", "warn 30", "warn 10");
        seconds(1);
        assertThat(events).containsExactly("warn 60", "warn 30", "warn 10", "run");
        assertThat(countdown.remaining()).isEqualTo(Duration.ofMinutes(10));
        seconds(600);
        assertThat(events).hasSize(8).endsWith("warn 60", "warn 30", "warn 10", "run");
        assertThat(countdown.isRunning()).isTrue();
    }

    @Test
    void restartBeginsTheFullIntervalAgainWithItsReminders() {
        Countdown countdown = start(20, 5);
        seconds(16);
        assertThat(events).containsExactly("warn 5");
        countdown.restart();
        assertThat(countdown.remaining()).isEqualTo(Duration.ofSeconds(20));
        seconds(14);
        assertThat(events).containsExactly("warn 5");
        seconds(6);
        assertThat(events).containsExactly("warn 5", "warn 5", "run");
    }

    @Test
    void skipsRemindersThatAreNotShorterThanTheInterval() {
        start(15, 60, 30, 15, 10, 1);
        seconds(15);
        assertThat(events).containsExactly("warn 10", "warn 1", "run");
    }

    @Test
    void aOneSecondIntervalRunsEverySecond() {
        start(1, 1);
        seconds(3);
        assertThat(events).containsExactly("run", "run", "run");
    }

    @Test
    void failingCallbacksAreLoggedAndTheCountdownGoesOn() {
        Countdown.start(scheduler.global(), Duration.ofSeconds(3), List.of(Duration.ofSeconds(1)), left -> {
            throw new IllegalStateException("reminder");
        }, () -> {
            events.add("run");
            throw new IllegalStateException("zero");
        });
        seconds(6);
        assertThat(events).containsExactly("run", "run");
        assertThat(engine.warnings()).extracting(LogRecord::getThrown).extracting(Throwable::getMessage)
                .containsExactly("reminder", "zero", "reminder", "zero");
    }

    @Test
    void cancelFromTheTaskEndsItForGood() {
        AtomicReference<Countdown> countdown = new AtomicReference<>();
        countdown.set(Countdown.start(scheduler.global(), Duration.ofSeconds(2), List.of(), left -> { }, () -> {
            events.add("run");
            assertThat(countdown.get().cancel()).isTrue();
        }));
        seconds(10);
        countdown.get().restart();
        seconds(10);
        assertThat(events).containsExactly("run");
        assertThat(countdown.get().isRunning()).isFalse();
        assertThat(countdown.get().cancel()).isFalse();
    }

    @Test
    void unloadEndsItAndRefusesANewOne() {
        Countdown countdown = start(5, 2);
        seconds(2);
        engine.unload("Cleaner");
        seconds(10);
        assertThat(events).isEmpty();
        assertThat(countdown.isRunning()).isFalse();
        assertThat(countdown.remaining()).isEqualTo(Duration.ofSeconds(3));
        assertThatThrownBy(() -> start(5)).isInstanceOf(RejectedExecutionException.class);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1000, 500, 1500})
    void refusesTimesThatAreNotPositiveWholeSeconds(long millis) {
        Duration refused = Duration.ofMillis(millis);
        assertThatThrownBy(() -> Countdown.start(scheduler.global(), refused, List.of(), left -> { }, () -> { }))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("interval");
        assertThatThrownBy(() -> Countdown.start(scheduler.global(), Duration.ofSeconds(9), List.of(refused),
                left -> { }, () -> { }))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("reminder");
    }
}
