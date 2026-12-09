package com.ultikits.ultitools.signal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Signal failure isolation")
class SignalFailureTest {

    private static final Logger SIGNAL_LOGGER =
            Logger.getLogger("com.ultikits.ultitools.signal");

    @Test
    void aFailingSubscriberDoesNotStopLaterSubscribers() {
        MutableSignal<Integer> health = Signal.mutable(1);
        List<Integer> values = new ArrayList<>();
        List<LogRecord> records = new ArrayList<>();
        Handler handler = collectingHandler(records);
        SIGNAL_LOGGER.addHandler(handler);
        try {
            health.subscribe(value -> {
                throw new IllegalStateException("subscriber failed");
            });
            health.subscribe(values::add);

            health.set(2);
        } finally {
            SIGNAL_LOGGER.removeHandler(handler);
        }

        assertThat(values).containsExactly(1, 2);
        assertThat(records).hasSize(2);
        assertThat(records).allMatch(record -> record.getLevel().equals(Level.WARNING));
    }

    @Test
    void aFailingMapperIsLoggedAndSkipped() {
        MutableSignal<Integer> health = Signal.mutable(1);
        AtomicBoolean fail = new AtomicBoolean();
        Signal<Integer> mapped = health.map(value -> {
            if (fail.get()) {
                throw new IllegalStateException("mapper failed");
            }
            return value;
        });
        List<Integer> values = new ArrayList<>();
        mapped.subscribe(values::add);
        fail.set(true);

        List<LogRecord> records = new ArrayList<>();
        Handler handler = collectingHandler(records);
        SIGNAL_LOGGER.addHandler(handler);
        try {
            health.set(2);
        } finally {
            SIGNAL_LOGGER.removeHandler(handler);
        }

        assertThat(values).containsExactly(1);
        assertThat(records).hasSize(1);
        assertThat(records.get(0).getLevel()).isEqualTo(Level.WARNING);
        assertThat(records.get(0).getMessage()).contains("mapper");
    }

    @Test
    void anErrorFromASubscriberPropagatesAndTheSignalStaysUsable() {
        MutableSignal<Integer> health = Signal.mutable(0);
        AtomicBoolean explode = new AtomicBoolean();
        List<Integer> values = new ArrayList<>();
        health.subscribe(value -> {
            values.add(value);
            if (explode.get()) {
                throw new AssertionError("boom");
            }
        });
        explode.set(true);

        assertThatThrownBy(() -> health.set(1)).isInstanceOf(AssertionError.class);

        explode.set(false);
        health.set(2);

        assertThat(values).containsExactly(0, 1, 2);
    }

    @Test
    void anErrorDuringTheInitialDeliveryDoesNotLeaveTheSubscriptionBehind() {
        MutableSignal<Integer> health = Signal.mutable(0);

        assertThatThrownBy(() -> health.subscribe(value -> {
            throw new AssertionError("boom");
        })).isInstanceOf(AssertionError.class);

        List<Integer> values = new ArrayList<>();
        health.subscribe(values::add);
        health.set(1);

        assertThat(values).containsExactly(0, 1);
    }

    private static Handler collectingHandler(List<LogRecord> records) {
        return new Handler() {
            @Override
            public void publish(LogRecord record) {
                records.add(record);
            }

            @Override
            public void flush() {
                // Nothing to flush.
            }

            @Override
            public void close() {
                // Nothing to close.
            }
        };
    }
}
