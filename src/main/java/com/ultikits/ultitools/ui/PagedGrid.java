package com.ultikits.ultitools.ui;

import com.ultikits.ultitools.item.ItemSpec;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;
import org.jetbrains.annotations.Nullable;

/**
 * A list spread over the pages of a chest screen. It draws ordinary {@link Grid} snapshots and works for modules
 * and connected external plugins alike:
 * <pre>{@code
 * PagedGrid<Kit> menu = PagedGrid.builder(frame, kits)       // frame: a Grid with the title, rows and fixed icons
 *         .area(1, 1, 4, 7)                                  // 28 entries per page
 *         .item(kit -> GridItem.of(icon(kit), click -> give(click.viewer(), kit)))
 *         .previous(GridSlot.ofIndex(45), arrow)
 *         .next(GridSlot.ofIndex(53), arrow)
 *         .indicator(GridSlot.ofIndex(49), (page, pages) -> label(page, pages))
 *         .build();
 * ui.show(player, menu.page(1));
 * }</pre>
 *
 * <p>Pages are numbered from 1. An empty list has one page without entries. A slot that a page does not need
 * keeps what the frame has there: area slots after the last entry, the previous button on the first page and the
 * next button on the last page.
 *
 * <p>The previous and next buttons react to every kind of click and are {@link GridItem#repeatable() repeatable},
 * so quick clicks turn one page each. They turn from the page {@link GridSession#current()} shows when their
 * action runs, with that page's list. If the session has moved on to another paged grid by then, a late click
 * turns that one; if it shows a grid that no paged grid drew, the click does nothing.
 *
 * <p>The list is copied. To show changed data, build a new paged grid and pass its page to
 * {@link GridSession#update(Grid)}, keeping the viewer's page with {@link #pageOf(Grid)}. Read the current page,
 * draw the new one and update in one task of the viewer's entity context, where the buttons run too:
 * <pre>{@code
 * scheduler.entity(player).run(() ->
 *         session.update(menu(newKits).page(PagedGrid.pageOf(session.current()))));
 * }</pre>
 * A {@link GridAction} already runs there and can do this directly. On another thread, a page turn can fall
 * between these steps; the old list then replaces the new one, or the viewer returns to the page before.
 *
 * <p>As described in {@link GridAction}, a click made on the previous page can run the action of the entry now in
 * that slot; ask for confirmation before an entry does something that cannot be undone.
 *
 * <p>Immutable. The {@code item} and {@code indicator} functions run inside {@link #page(int)}, on its caller's
 * thread, or in the viewer's entity context when a button turns the page. If one throws there, the failure is
 * logged and the page does not change.
 * @param <T> the entry type
 * @since 7.10.0
 */
public final class PagedGrid<T> {
    private static final GridAction TURN_BACK = click -> turn(click, -1);
    private static final GridAction TURN_FORWARD = click -> turn(click, 1);
    private final Grid frame;
    private final List<T> entries;
    private final List<GridSlot> area;
    private final Function<? super T, GridItem> item;
    private final @Nullable Button previous;
    private final @Nullable Button next;
    private final @Nullable Indicator indicator;

    private PagedGrid(Builder<T> builder, List<GridSlot> area, Function<? super T, GridItem> item) {
        frame = builder.frame;
        entries = builder.entries;
        this.area = area;
        this.item = item;
        previous = builder.previous;
        next = builder.next;
        indicator = builder.indicator;
    }

    /**
     * Starts a paged grid.
     * @param frame the title, the row count and everything that is the same on every page, including slot bindings
     * @param entries the list to show; copied, without null elements
     * @param <T> the entry type
     * @return a new builder
     * @throws IllegalArgumentException if {@code frame} is itself a page drawn by a paged grid
     */
    public static <T> Builder<T> builder(Grid frame, Collection<? extends T> entries) {
        Objects.requireNonNull(frame, "frame");
        if (frame.page() != null) {
            throw new IllegalArgumentException("The frame is already a page of a paged grid");
        }
        return new Builder<>(frame, List.copyOf(entries));
    }

    /** The number of pages; at least 1. */
    public int pages() { return Math.max(1, Math.ceilDiv(entries.size(), area.size())); }

    /**
     * Draws one page.
     * @param number the page, from 1; a lower number draws the first page and a higher one the last page
     * @return a snapshot for {@link UiService#show} or {@link GridSession#update(Grid)}
     */
    public Grid page(int number) {
        int pages = pages();
        int shown = Math.clamp(number, 1, pages);
        Grid.Builder grid = Grid.builder(frame.title(), frame.rows()).page(new Page(this, shown));
        frame.items().forEach(grid::set);
        frame.bindings().forEach((slot, binding) -> grid.bind(slot, binding.container(), binding.index(), binding.mode()));
        int first = (shown - 1) * area.size();
        for (int offset = 0; offset < area.size() && first + offset < entries.size(); offset++) {
            grid.set(area.get(offset), item.apply(entries.get(first + offset)));
        }
        if (previous != null && shown > 1) {
            grid.set(previous.slot(), GridItem.of(previous.icon(), TURN_BACK).repeatable());
        }
        if (next != null && shown < pages) {
            grid.set(next.slot(), GridItem.of(next.icon(), TURN_FORWARD).repeatable());
        }
        if (indicator != null) {
            grid.set(indicator.slot(), GridItem.of(indicator.icon().apply(shown, pages)));
        }
        return grid.build();
    }

    /** The page number, from 1, that {@code grid} was drawn as, or 0 if no paged grid drew it. */
    public static int pageOf(Grid grid) {
        Page page = grid.page();
        return page == null ? 0 : page.number();
    }

    private static void turn(GridClick click, int pages) {
        // The clicked snapshot may be older than the current one; its own list would undo a refresh.
        Page page = click.session().current().page();
        if (page != null) { click.session().update(page.source().page(page.number() + pages)); }
    }

    /** Which page of which paged grid a snapshot shows. */
    record Page(PagedGrid<?> source, int number) { }

    private record Button(GridSlot slot, ItemSpec icon) { }

    private record Indicator(GridSlot slot, BiFunction<Integer, Integer, ItemSpec> icon) { }

    /**
     * A reusable, non-thread-safe builder. {@link #area} and {@link #item} are required.
     * @param <T> the entry type
     * @since 7.10.0
     */
    public static final class Builder<T> {
        private final Grid frame;
        private final List<T> entries;
        private List<GridSlot> area = List.of();
        private @Nullable Function<? super T, GridItem> item;
        private @Nullable Button previous;
        private @Nullable Button next;
        private @Nullable Indicator indicator;

        private Builder(Grid frame, List<T> entries) {
            this.frame = frame;
            this.entries = entries;
        }

        /**
         * Sets the rectangle that entries fill, row by row; a page holds {@code rows * columns} entries.
         * @param row the zero-based top row
         * @param column the zero-based left column
         * @param rows the height
         * @param columns the width
         * @return this builder
         * @throws IllegalArgumentException if the rectangle is empty or reaches outside the frame
         */
        public Builder<T> area(int row, int column, int rows, int columns) {
            if (row < 0 || column < 0 || rows < 1 || columns < 1
                    || rows > frame.rows() - row || columns > Grid.COLUMNS - column) {
                throw new IllegalArgumentException("The area must hold at least one slot and lie inside the frame");
            }
            List<GridSlot> slots = new ArrayList<>(rows * columns);
            for (int index = 0; index < rows * columns; index++) {
                slots.add(GridSlot.of(row + index / columns, column + index % columns));
            }
            area = List.copyOf(slots);
            return this;
        }

        /** Sets what an entry shows and does. Called once for each entry of the page being drawn. */
        public Builder<T> item(Function<? super T, GridItem> item) {
            this.item = Objects.requireNonNull(item, "item");
            return this;
        }

        /** Adds a button to the page before. @throws IllegalArgumentException if the slot is outside the frame */
        public Builder<T> previous(GridSlot slot, ItemSpec icon) {
            previous = new Button(requireSlot(slot), Objects.requireNonNull(icon, "icon"));
            return this;
        }

        /** Adds a button to the page after. @throws IllegalArgumentException if the slot is outside the frame */
        public Builder<T> next(GridSlot slot, ItemSpec icon) {
            next = new Button(requireSlot(slot), Objects.requireNonNull(icon, "icon"));
            return this;
        }

        /**
         * Adds a page indicator, shown on every page.
         * @param slot its slot
         * @param icon receives the page number, from 1, and the number of pages, in that order
         * @return this builder
         * @throws IllegalArgumentException if the slot is outside the frame
         */
        public Builder<T> indicator(GridSlot slot, BiFunction<Integer, Integer, ItemSpec> icon) {
            indicator = new Indicator(requireSlot(slot), Objects.requireNonNull(icon, "icon"));
            return this;
        }

        /**
         * Builds the paged grid.
         * @return an immutable paged grid
         * @throws IllegalStateException if {@link #area} or {@link #item} was not called
         * @throws IllegalArgumentException if the area, the buttons or the indicator share a slot, or cover a slot
         *         that the frame binds to a container
         */
        public PagedGrid<T> build() {
            if (area.isEmpty() || item == null) {
                throw new IllegalStateException("A paged grid needs an area and an item function");
            }
            List<GridSlot> slots = new ArrayList<>(area);
            if (previous != null) { slots.add(previous.slot()); }
            if (next != null) { slots.add(next.slot()); }
            if (indicator != null) { slots.add(indicator.slot()); }
            Set<GridSlot> used = new HashSet<>(frame.bindings().keySet());
            for (GridSlot slot : slots) {
                if (!used.add(slot)) {
                    throw new IllegalArgumentException("The slot is bound by the frame or used twice: " + slot);
                }
            }
            return new PagedGrid<>(this, area, item);
        }

        private GridSlot requireSlot(GridSlot slot) {
            if (Objects.requireNonNull(slot, "slot").row() >= frame.rows()) {
                throw new IllegalArgumentException("slot is outside the frame's rows: " + slot);
            }
            return slot;
        }
    }
}
