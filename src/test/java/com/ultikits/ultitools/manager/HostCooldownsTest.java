package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.utils.ReflectionUtil;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Timeout(20)
class HostCooldownsTest {
    private static final Duration TEN = Duration.ofSeconds(10);

    private final AtomicLong clock = new AtomicLong();
    private final HostCooldowns cooldowns = new HostCooldowns(clock::get);
    private final Player alice = player();
    private final Player bob = player();

    private static Player player() {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        return player;
    }

    private void advance(Duration time) {
        clock.addAndGet(time.toNanos());
    }

    private Map<?, ?> stored() {
        return (Map<?, ?>) ReflectionUtil.getFieldValue(cooldowns, "endTimes");
    }

    @ParameterizedTest
    @ValueSource(longs = {0, Long.MAX_VALUE - 5, Long.MIN_VALUE, -5})
    void refusesUntilTheEndTimeOnAnyClockOrigin(long origin) {
        clock.set(origin);
        assertThat(cooldowns.tryStart(alice, "mention", TEN)).isTrue();
        assertThat(cooldowns.remaining(alice, "mention")).isEqualTo(TEN);

        advance(TEN.minusNanos(1));
        assertThat(cooldowns.tryStart(alice, "mention", TEN)).isFalse();
        assertThat(cooldowns.remaining(alice, "mention")).isEqualTo(Duration.ofNanos(1));

        advance(Duration.ofNanos(1));
        assertThat(cooldowns.remaining(alice, "mention")).isZero();
        assertThat(cooldowns.tryStart(alice, "mention", TEN)).isTrue();
    }

    @Test
    void refusedStartKeepsTheRunningEndTime() {
        cooldowns.tryStart(alice, "mention", TEN);
        advance(Duration.ofSeconds(4));

        assertThat(cooldowns.tryStart(alice, "mention", Duration.ofHours(1))).isFalse();
        assertThat(cooldowns.tryStart(alice, "mention", Duration.ZERO)).isFalse();
        assertThat(cooldowns.remaining(alice, "mention")).isEqualTo(Duration.ofSeconds(6));
    }

    @Test
    void playersAndKeysAreSeparate() {
        cooldowns.tryStart(alice, "mention", TEN);

        assertThat(cooldowns.tryStart(bob, "mention", TEN)).isTrue();
        assertThat(cooldowns.tryStart(alice, "trade", TEN)).isTrue();
        assertThat(cooldowns.remaining(bob, "trade")).isZero();
    }

    @Test
    void zeroDurationSucceedsAndStoresNothing() {
        assertThat(cooldowns.tryStart(alice, "mention", Duration.ZERO)).isTrue();
        assertThat(cooldowns.tryStart(alice, "mention", Duration.ZERO)).isTrue();
        assertThat(cooldowns.remaining(alice, "mention")).isZero();
        assertThat(stored()).isEmpty();
    }

    @Test
    void negativeDurationAndNullArgumentsAreRejected() {
        assertThatThrownBy(() -> cooldowns.tryStart(alice, "mention", Duration.ofNanos(-1)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("PT-0.000000001S");
        assertThatThrownBy(() -> cooldowns.tryStart(null, "mention", TEN)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> cooldowns.tryStart(alice, null, TEN)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> cooldowns.tryStart(alice, "mention", null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> cooldowns.remaining(alice, null)).isInstanceOf(NullPointerException.class);
        assertThat(stored()).isEmpty();
    }

    @Test
    void durationBeyondTheClockRangeStaysRunning() {
        clock.set(5);
        assertThat(cooldowns.tryStart(alice, "mention", Duration.ofSeconds(Long.MAX_VALUE))).isTrue();
        advance(Duration.ofDays(3650));
        assertThat(cooldowns.tryStart(alice, "mention", TEN)).isFalse();
    }

    @Test
    void sweepDropsOnlyExpiredEntries() {
        cooldowns.tryStart(alice, "short", TEN);
        cooldowns.tryStart(alice, "long", Duration.ofMinutes(1));
        cooldowns.tryStart(bob, "short", TEN);
        advance(TEN);

        cooldowns.sweepExpired();

        assertThat(stored()).hasSize(1);
        assertThat((Map<?, ?>) stored().get(alice.getUniqueId())).hasSize(1);
        assertThat(cooldowns.remaining(alice, "long")).isEqualTo(Duration.ofSeconds(50));
    }

    @Test
    void onlyOneOfSeveralConcurrentStartsSucceedsWhileSweeping() throws Exception {
        int threads = 8;
        var barrier = new CyclicBarrier(threads);
        try (var pool = Executors.newFixedThreadPool(threads)) {
            for (int round = 0; round < 200; round++) {
                advance(TEN);
                var attempts = new ArrayList<Callable<Boolean>>();
                for (int thread = 0; thread < threads; thread++) {
                    boolean sweeps = thread == 0;
                    attempts.add(() -> {
                        barrier.await();
                        if (sweeps) {
                            cooldowns.sweepExpired();
                            return false;
                        }
                        return cooldowns.tryStart(alice, "mention", TEN);
                    });
                }
                int started = 0;
                for (var attempt : pool.invokeAll(attempts)) {
                    started += attempt.get() ? 1 : 0;
                }
                assertThat(started).isEqualTo(1);
                assertThat(cooldowns.remaining(alice, "mention")).isEqualTo(TEN);
            }
        }
    }
}
