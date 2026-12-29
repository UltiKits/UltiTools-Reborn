package com.ultikits.ultitools.ui.layout;

import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;

/** Data before display formatting. Coordinates start at zero, or -1 outside the data grid.
 * Example: {@code ItemState.builder("Alice").row(2).selected(true).build()}.
 * @since 7.15.0 */
@ApiStatus.Experimental
public final class ItemState<T> implements PartState {
    private final T data;
    private final int index;
    private final int row;
    private final int column;
    private final boolean selected;
    private final boolean enabled;
    private final boolean clickable;
    private final boolean current;
    private final boolean expanded;

    @Override public int index() { return index; }

    private ItemState(Builder<T> b) {
        data = b.data;
        index = b.index >= 0 ? b.index : (b.row >= 0 ? b.row : b.column);
        row = b.row;
        column = b.column;
        selected = b.selected;
        enabled = b.enabled;
        clickable = enabled && b.clickable;
        current = b.current;
        expanded = b.expanded;
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public T data() { return data; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int row() { return row; }
    /** Zero-based week row for a calendar day, or -1 outside the calendar grid.
     * @since 7.15.0 */
    @ApiStatus.Experimental public int week() { return data instanceof java.time.LocalDate ? row : -1; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int column() { return column; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public boolean selected() { return selected; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public boolean enabled() { return enabled; }
    /** Whether this item currently triggers an action. Disabled items never do.
     * @since 7.15.0 */
    @ApiStatus.Experimental public boolean clickable() { return clickable; }
    /** Today or the current step.
     * @since 7.15.0 */
    @ApiStatus.Experimental public boolean current() { return current; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public boolean expanded() { return expanded; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public static <T> Builder<T> builder(T data) { return new Builder<>(data); }

    /** Enabled by default. Example: {@code ItemState.builder(1).enabled(false).build()}.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class Builder<T> {
        private final T data;
        private int index = -1;
        private int row = -1;
        private int column = -1;
        private boolean selected;
        private boolean enabled = true;
        private boolean clickable;
        private boolean current;
        private boolean expanded;
        private Builder(T data) { this.data = Objects.requireNonNull(data); }

        /** Position in the containing collection, independent of grid coordinates.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder<T> index(int n) { index = n; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder<T> row(int n) { row = n; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder<T> column(int n) { column = n; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder<T> selected(boolean v) { selected = v; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder<T> enabled(boolean v) { enabled = v; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder<T> clickable(boolean v) { clickable = v; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder<T> current(boolean v) { current = v; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder<T> expanded(boolean v) { expanded = v; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public ItemState<T> build() { return new ItemState<>(this); }
    }
}
