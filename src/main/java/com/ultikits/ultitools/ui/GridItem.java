package com.ultikits.ultitools.ui;

import com.ultikits.ultitools.item.ItemSpec;
import java.util.Objects;
import java.util.Optional;
import org.jetbrains.annotations.Nullable;

/** What one slot shows and does. */
public final class GridItem {
    private final ItemSpec icon;
    private final @Nullable GridAction action;
    private final boolean repeatable;

    private GridItem(ItemSpec icon, @Nullable GridAction action, boolean repeatable) {
        this.icon = icon;
        this.action = action;
        this.repeatable = repeatable;
    }
    /** Creates an icon without an action. */
    public static GridItem of(ItemSpec icon) { return new GridItem(Objects.requireNonNull(icon, "icon"), null, false); }
    /** Creates an icon with an action. */
    public static GridItem of(ItemSpec icon, GridAction action) {
        return new GridItem(Objects.requireNonNull(icon, "icon"), Objects.requireNonNull(action, "action"), false);
    }

    /**
     * Returns a version of this icon that bypasses the chest backend's same-slot left-click throttle.
     * Modules and external plugins can use it for inputs such as keypad digits or quantity buttons.
     * A vanilla client double-click can trigger the action twice if it sends two left clicks;
     * the {@code DOUBLE_CLICK} event itself is still cancelled. Other icons are unaffected.
     * Use a {@link ClickThrottle} for a limit of your own.
     * @return an immutable repeatable icon with the same description and action
     * @since 7.4.0
     */
    public GridItem repeatable() { return repeatable ? this : new GridItem(icon, action, true); }

    /**
     * @return whether this icon bypasses the chest backend's same-slot left-click throttle (false by default)
     * @since 7.4.0
     */
    public boolean allowsRepeatedLeftClicks() { return repeatable; }

    /** The immutable icon description. */
    public ItemSpec icon() { return icon; }
    /** The optional entity-thread action. */
    public Optional<GridAction> action() { return Optional.ofNullable(action); }

    /** Compares repeatability, icon equality and action identity, never an action's custom equality. */
    @Override
    public boolean equals(@Nullable Object o) {
        return this == o || o instanceof GridItem other && repeatable == other.repeatable
                && icon.equals(other.icon) && action == other.action;
    }

    @Override public int hashCode() {
        return 31 * (31 * icon.hashCode() + System.identityHashCode(action)) + Boolean.hashCode(repeatable);
    }
    @Override public String toString() {
        return "GridItem[icon=" + icon + ", action=" + action + ", repeatable=" + repeatable + ']';
    }
}
