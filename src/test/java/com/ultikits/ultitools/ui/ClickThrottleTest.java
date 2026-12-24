package com.ultikits.ultitools.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.UUID;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class ClickThrottleTest {
    private static final long MILLIS = 1_000_000L;
    private final ClickThrottle throttle = ClickThrottle.of(Duration.ofMillis(300));
    private final Player alice = player();
    private final Player bob = player();

    @Test void theWindowStartsAtTheLastAcceptedClickAndRefusedClicksDoNotExtendIt() {
        assertThat(throttle.tryAcquire(click(alice, 1_000))).isTrue();
        assertThat(throttle.tryAcquire(click(alice, 1_200))).isFalse();
        assertThat(throttle.tryAcquire(click(alice, 1_299))).isFalse();
        assertThat(throttle.tryAcquire(click(alice, 1_300))).isTrue();
        assertThat(throttle.tryAcquire(click(alice, 1_599))).isFalse();
    }

    @Test void viewersAreIndependent() {
        assertThat(throttle.tryAcquire(click(alice, 1_000))).isTrue();
        assertThat(throttle.tryAcquire(click(bob, 1_001))).isTrue();
        assertThat(throttle.tryAcquire(click(alice, 1_100))).isFalse();
    }

    @Test void theMonotonicClockMayWrapOrBeNegative() {
        assertThat(throttle.tryAcquire(clickAtNanos(alice, Long.MAX_VALUE))).isTrue();
        assertThat(throttle.tryAcquire(clickAtNanos(alice, Long.MAX_VALUE + 299 * MILLIS))).isFalse();
        assertThat(throttle.tryAcquire(clickAtNanos(alice, Long.MAX_VALUE + 300 * MILLIS))).isTrue();
    }

    @Test void entriesOfViewersWhoseWindowPassedAreDropped() {
        for (int i = 0; i < 50; i++) { throttle.tryAcquire(click(player(), 1_000)); }
        assertThat(throttle.trackedViewers()).isEqualTo(50);
        throttle.tryAcquire(click(alice, 1_299));
        assertThat(throttle.trackedViewers()).isEqualTo(51);
        throttle.tryAcquire(click(bob, 1_300));
        assertThat(throttle.trackedViewers()).isEqualTo(2);
    }

    @Test void rejectsAnEmptyWindowAndNulls() {
        assertThatIllegalArgumentException().isThrownBy(() -> ClickThrottle.of(Duration.ZERO));
        assertThatIllegalArgumentException().isThrownBy(() -> ClickThrottle.of(Duration.ofMillis(-1)));
        assertThatNullPointerException().isThrownBy(() -> ClickThrottle.of(null));
        assertThatNullPointerException().isThrownBy(() -> throttle.tryAcquire(null));
    }

    @Test void aClickThatDoesNotRecordItsArrivalReportsTheCurrentTime() {
        long before = System.nanoTime();
        long reported = new GridClick() {
            @Override public Player viewer() { return alice; }
            @Override public GridSlot slot() { return GridSlot.ofIndex(0); }
            @Override public ClickKind kind() { return ClickKind.LEFT; }
            @Override public GridSession session() { throw new UnsupportedOperationException(); }
        }.arrivedAtNanos();
        assertThat(reported - before).isNotNegative();
        assertThat(System.nanoTime() - reported).isNotNegative();
    }

    private static Player player() {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        return player;
    }

    private static GridClick click(Player viewer, long millis) { return clickAtNanos(viewer, millis * MILLIS); }

    private static GridClick clickAtNanos(Player viewer, long nanos) {
        GridClick click = mock(GridClick.class);
        when(click.viewer()).thenReturn(viewer);
        when(click.arrivedAtNanos()).thenReturn(nanos);
        return click;
    }
}
