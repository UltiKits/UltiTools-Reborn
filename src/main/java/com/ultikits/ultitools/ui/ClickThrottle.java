package com.ultikits.ultitools.ui;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Limits how often each player's clicks count, measured by {@link GridClick#arrivedAtNanos()}. Share one
 * instance between several screens to stop the second click of a pair from acting on the next screen:
 *
 * <pre>{@code
 * private final ClickThrottle clicks = ClickThrottle.of(Duration.ofMillis(300));
 *
 * GridAction buy = click -> {
 *     if (!clicks.tryAcquire(click)) { return; }
 *     // ...
 * };
 * }</pre>
 *
 * <p>The throttle only sees clicks that reach the action. The chest backend's own 250 ms check on repeated left
 * clicks of one slot runs first, unless the icon is {@link GridItem#repeatable()}.
 *
 * <p>Keep the instance in a field of your module or plugin, not in a static field. It remembers a player's id
 * until the first click it accepts after that player's window has passed. Thread-safe.
 * @since 7.10.0
 */
public final class ClickThrottle {
    private final long windowNanos;
    private final Map<UUID, Long> accepted = new HashMap<>();

    private ClickThrottle(long windowNanos) { this.windowNanos = windowNanos; }

    /**
     * Creates a throttle that accepts one click per player in each window.
     * @param window the least time between two accepted clicks of one player
     * @throws IllegalArgumentException if the window is not positive
     */
    public static ClickThrottle of(Duration window) {
        Objects.requireNonNull(window, "window");
        if (window.isNegative() || window.isZero()) { throw new IllegalArgumentException("window must be positive"); }
        return new ClickThrottle(window.toNanos());
    }

    /**
     * Accepts the click if the player has no accepted click within the window before it. A refused click does not
     * extend the window. Call it once per click: a second call for an accepted click is refused.
     * @return whether to act on the click
     */
    public synchronized boolean tryAcquire(GridClick click) {
        long now = click.arrivedAtNanos();
        UUID viewer = click.viewer().getUniqueId();
        Long last = accepted.get(viewer);
        if (last != null && now - last < windowNanos) { return false; }
        accepted.values().removeIf(at -> now - at >= windowNanos);
        accepted.put(viewer, now);
        return true;
    }

    synchronized int trackedViewers() { return accepted.size(); }
}
