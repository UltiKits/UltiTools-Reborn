package com.ultikits.ultitools.ui;

import com.ultikits.ultitools.item.ItemSpec;
import com.ultikits.ultitools.text.Text;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jetbrains.annotations.Nullable;

/**
 * An item-centred screen addressed by slot: a snapshot of what each slot shows and what a click does.
 * Each slot is empty, an icon ({@link GridItem}: shown, never takeable) or a binding to a {@link SlotContainer}
 * index ({@link #bindings()}; EDITABLE or VIEW). Never completes with a value; it ends with
 * {@link UiResult.Closed}. Refresh by pushing a new snapshot through {@link GridSession#update(Grid)}.
 * Before opening from the player's own backpack, nonempty cursor or crafting inputs are returned by
 * vanilla menu cleanup to the backpack (overflow drops at the player's feet), never carried into the grid.
 * Empty backpacks and foreign containers do not receive an extra framework close.
 * Players can pick up items from their own inventory in any grid. When the grid closes, vanilla
 * returns any cursor item to the player's inventory and drops any overflow at the player's feet.
 * <p>The chest backend cancels {@code DOUBLE_CLICK} events on icons without dispatching an action.
 * By default it also ignores another left click on the same icon slot less than 250 ms after its last
 * accepted left click, measured in real time. Updating the grid does not reset that click history.
 * {@link GridItem#repeatable()} bypasses the throttle for that icon, so a vanilla double-click can
 * trigger its action twice if the client sends two left clicks.
 */
public final class Grid implements UiIntent<Ack> {
    /** The fixed number of columns. */
    public static final int COLUMNS = 9;
    private final Text title;
    private final int rows;
    private final Map<GridSlot, GridItem> items;
    private final Map<GridSlot, SlotBinding> bindings;
    private final @Nullable PagedGrid.Page page;

    private Grid(Builder builder) {
        title = builder.title;
        rows = builder.rows;
        items = Collections.unmodifiableMap(new LinkedHashMap<>(builder.items));
        bindings = Collections.unmodifiableMap(new LinkedHashMap<>(builder.bindings));
        page = builder.page;
    }

    /** @throws IllegalArgumentException if {@code rows} is outside 1..6 */
    public static Builder builder(Text title, int rows) {
        Objects.requireNonNull(title, "title");
        if (rows < 1 || rows > 6) {
            throw new IllegalArgumentException("rows must be in 1..6");
        }
        return new Builder(title, rows);
    }

    @Override public Text title() { return title; }
    /** The number of visible rows. */
    public int rows() { return rows; }
    /** Icon slots; unmodifiable. A slot with neither an icon nor a binding ({@link #bindings()}) is empty. */
    public Map<GridSlot, GridItem> items() { return items; }
    /** The icon at a slot, if any. */
    public Optional<GridItem> item(GridSlot slot) { return Optional.ofNullable(items.get(Objects.requireNonNull(slot, "slot"))); }
    /** Bound slots; unmodifiable; disjoint from {@link #items()}. */
    public Map<GridSlot, SlotBinding> bindings() { return bindings; }
    /** The binding at a slot, if any. */
    public Optional<SlotBinding> binding(GridSlot slot) {
        return Optional.ofNullable(bindings.get(Objects.requireNonNull(slot, "slot")));
    }

    /** Where a {@link PagedGrid} drew this snapshot from; not part of equality, which compares what is shown. */
    @Nullable PagedGrid.Page page() { return page; }

    @Override
    public boolean equals(@Nullable Object o) {
        if (o instanceof Grid grid && !bindings.equals(grid.bindings)) {
            return false;
        }
        return this == o || o instanceof Grid other && rows == other.rows
                && title.equals(other.title) && items.equals(other.items);
    }

    @Override public int hashCode() { return Objects.hash(title, rows, items); }
    @Override public String toString() { return "Grid[title=" + title + ", rows=" + rows + ", items=" + items + ", bindings=" + bindings + ']'; }

    /** A reusable, non-thread-safe snapshot builder. */
    public static final class Builder {
        private final Text title;
        private final int rows;
        private final Map<GridSlot, GridItem> items = new LinkedHashMap<>();
        private final Map<GridSlot, SlotBinding> bindings = new LinkedHashMap<>();
        private @Nullable PagedGrid.Page page;

        private Builder(Text title, int rows) { this.title = title; this.rows = rows; }

        /** Sets or replaces an icon. Replaces a binding on that slot. @throws IllegalArgumentException if {@code slot.row() >= rows} */
        public Builder set(GridSlot slot, GridItem item) {
            requireSlot(slot);
            items.put(slot, Objects.requireNonNull(item, "item"));
            bindings.remove(slot);
            return this;
        }

        /** Sets an icon with an optional action at zero-based coordinates. Replaces a binding on that slot. */
        public Builder set(int row, int column, ItemSpec icon, @Nullable GridAction action) {
            Objects.requireNonNull(icon, "icon");
            return set(GridSlot.of(row, column), action == null ? GridItem.of(icon) : GridItem.of(icon, action));
        }

        /** Removes an icon or a binding from this snapshot. */
        public Builder clear(GridSlot slot) {
            requireSlot(slot);
            items.remove(slot);
            bindings.remove(slot);
            return this;
        }

        /**
         * Binds {@code slot} to {@code container}'s {@code index}. Replaces an icon or binding on that slot.
         * @throws IllegalArgumentException if the slot is outside the grid's rows, {@code index} is outside
         *         {@code 0..container.size()-1}, or (at {@link #build()}) two slots bind the same container index
         */
        public Builder bind(GridSlot slot, SlotContainer container, int index, BindingMode mode) {
            requireSlot(slot);
            SlotBinding binding = new SlotBinding(container, index, mode);
            bindings.put(slot, binding);
            items.remove(slot);
            return this;
        }

        /**
         * Binds {@code count} consecutive slots in row-major order starting at ({@code row}, {@code column}) to
         * consecutive indexes from {@code firstIndex}. Same checks as {@link #bind}.
         */
        public Builder bindRange(int row, int column, int count, SlotContainer container, int firstIndex, BindingMode mode) {
            Objects.requireNonNull(container, "container");
            Objects.requireNonNull(mode, "mode");
            GridSlot start = GridSlot.of(row, column);
            requireSlot(start);
            if (count < 0 || (long) start.index() + count > (long) rows * COLUMNS
                    || firstIndex < 0 || (long) firstIndex + count > container.size()) {
                throw new IllegalArgumentException("binding range is outside the grid or container");
            }
            for (int offset = 0; offset < count; offset++) {
                bind(GridSlot.ofIndex(start.index() + offset), container, firstIndex + offset, mode);
            }
            return this;
        }

        Builder page(PagedGrid.Page source) {
            page = source;
            return this;
        }

        private void requireSlot(GridSlot slot) {
            Objects.requireNonNull(slot, "slot");
            if (slot.row() >= rows) {
                throw new IllegalArgumentException("slot is outside the grid's rows: " + slot);
            }
        }

        private void validate() {
            // Seam: the editable-slot change adds binding checks here.
            items.keySet().forEach(this::requireSlot);
            Map<SlotContainer, Set<Integer>> indexes = new IdentityHashMap<>();
            bindings.forEach((slot, binding) -> {
                requireSlot(slot);
                if (binding.index() < 0 || binding.index() >= binding.container().size()) {
                    throw new IllegalArgumentException("index is outside the container");
                }
                if (!indexes.computeIfAbsent(binding.container(), ignored -> new HashSet<>()).add(binding.index())) {
                    throw new IllegalArgumentException("two slots bind the same container index");
                }
            });
        }

        /** Validates the complete snapshot and copies its icon table. */
        public Grid build() {
            validate();
            return new Grid(this);
        }
    }
}
