package com.ultikits.ultitools.ui.layout;

import java.util.function.BiFunction;
import java.util.function.Function;
import org.jetbrains.annotations.ApiStatus;

/** Immutable customization of data views, e.g.
 * {@code new Table<String>(columns, rows, empty).style(Table.Piece.CELL, (s,x) -> s.fill(255))}.
 * @since 7.15.0 */
@ApiStatus.Experimental
public interface DataComponent<A, P extends Enum<P> & Part<ItemState<T>>, T> extends UiComponent<A> {
    /** Starts a fresh customization chain.
     * @since 7.15.0 */
    @ApiStatus.Experimental PartComponent<A,P,ItemState<T>> parts();

    /** Edits the themed defaults of each occurrence.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    default PartComponent<A,P,ItemState<T>> style(P part, BiFunction<Style.Builder,ItemState<T>,Style.Builder> change) {
        return parts().style(part, change);
    }

    /** Inner targets take priority over containing actions. Disabled items suppress inner actions.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    default PartComponent<A,P,ItemState<T>> render(P part, Function<PartComponent.RenderContext<A,ItemState<T>>,Node<A>> change) {
        return parts().render(part, change);
    }

    /** Arranges data rows, days, options, steps or legend entries in source order.
     * Example: {@code table.items((scope, rows) -> Node.column(3, rows))}.
     * @throws IllegalArgumentException for components without repeated items
     * @since 7.15.0 */
    @ApiStatus.Experimental
    default PartComponent<A,P,ItemState<T>> items(BiFunction<BuildScope, java.util.List<Node<A>>,Node<A>> change) {
        return parts().items(change);
    }

    /** Rearranges the component's parts. Requesting an absent part reports the component and part name.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    default PartComponent<A,P,ItemState<T>> layout(Function<PartComponent.LayoutContext<A,P,ItemState<T>>,Node<A>> change) {
        return parts().layout(change);
    }

    @Override @ApiStatus.Experimental
    default Node<A> build(BuildScope scope) { return parts().build(scope); }
}
