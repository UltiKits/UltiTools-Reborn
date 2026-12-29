package com.ultikits.ultitools.ui.dialog.panel;

import java.time.Duration;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.key.Key;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;

/** Main-thread ownership of the display item's cooldown, scoped to one connection.
 * @since 7.15.0 */
@ApiStatus.Internal
public final class PanelMotion {
    public static final Key GROUP = Key.key("ultitools", "ui/layout/veil");
    private final Map<Player, Object> owners = new IdentityHashMap<>();
    private boolean enabled = true;

    PanelMotion() {}

    /** @since 7.15.0 */
    public boolean enabled() { return enabled; }

    void enabled(boolean value) {
        enabled = value;
        if (!value) clear();
    }

    /** Call after compiling the dialog. Pass zero when the overlay does not fit.
     * Run the returned callback when this particular page expires or closes.
     * @since 7.15.0 */
    public Runnable show(Player viewer, Duration fade, Runnable send) {
        if (fade.isNegative() || fade.compareTo(Duration.ofMillis(400)) > 0) {
            throw new IllegalArgumentException("fade must be between 0 and 400 ms");
        }
        stop(viewer);
        if (!enabled || fade.isZero()) {
            send.run();
            return () -> {};
        }
        Object owner = new Object();
        owners.put(viewer, owner);
        Runnable release = () -> {
            if (owners.remove(viewer, owner)) viewer.setCooldown(GROUP, 0);
        };
        try {
            // The model fades during the first quarter. A server catch-up burst can otherwise end it early.
            viewer.setCooldown(GROUP, 4 * Math.ceilDiv((int) fade.toNanos(), 50_000_000));
            send.run();
            return release;
        } catch (RuntimeException | Error failure) {
            release.run();
            throw failure;
        }
    }

    void stop(Player viewer) {
        if (owners.remove(viewer) != null) viewer.setCooldown(GROUP, 0);
    }

    void quit(Player viewer) {
        owners.remove(viewer);
    }

    void clear() {
        List.copyOf(owners.keySet()).forEach(this::stop);
    }
}
