package com.ultikits.ultitools.ui.layout;

import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import org.jetbrains.annotations.ApiStatus;

/** Immutable data view. Customization preserves the concrete view and its configuration methods.
 * Example: {@code SelectCard.of(name, action).style(SelectCardPart.CARD, (s,x) -> s.fill(255)).detail(detail)}.
 * @since 7.15.0 */
@ApiStatus.Experimental
public abstract class DataComponent<A, P extends Enum<P> & Part<ItemState<T>>, T, C extends UiComponent<A>>
        implements UiComponent<A> {
    /** Applies the same edits to a newly configured instance, or to an item in a collection. */
    @FunctionalInterface
    protected interface Edits<A, P extends Enum<P> & Part<ItemState<T>>, T>
            extends UnaryOperator<PartComponent<A, P, ItemState<T>>> {}

    protected final Edits<A, P, T> edits;

    protected DataComponent() { this(parts -> parts); }

    protected DataComponent(Edits<A, P, T> edits) { this.edits = edits; }

    protected abstract C copy(Edits<A, P, T> edits);
    protected abstract PartComponent<A, P, ItemState<T>> defaults();
    protected abstract Node<A> defaultPlain(BuildScope scope);

    private C edit(Edits<A, P, T> change) {
        var previous = edits;
        return copy(parts -> change.apply(previous.apply(parts)));
    }

    /** Returns the configured parts for composition.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public final PartComponent<A, P, ItemState<T>> parts() { return edits.apply(defaults()); }

    /** Edits the themed defaults of each occurrence.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public final C style(P part, BiFunction<Style.Builder,ItemState<T>,Style.Builder> change) {
        return edit(p -> p.style(part, change));
    }

    /** Replaces one part. Use plain for any actions introduced by the replacement.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public final C render(P part, Function<PartComponent.RenderContext<A,ItemState<T>>,Node<A>> change) {
        return edit(p -> p.render(part, change));
    }

    /** Arranges the primary collection in source order.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public final C items(BiFunction<BuildScope,List<Node<A>>,Node<A>> change) {
        return edit(p -> p.items(change));
    }

    /** Arranges a secondary collection, such as TablePart.CELL or DatePickerPart.WEEKDAY.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public final C items(P part, BiFunction<BuildScope,List<Node<A>>,Node<A>> change) {
        return edit(p -> p.items(part, change));
    }

    /** Rearranges named parts.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public final C layout(Function<PartComponent.LayoutContext<A,P,ItemState<T>>,Node<A>> change) {
        return edit(p -> p.layout(change));
    }

    /** Supplies the complete view for players without the pack.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public final C plain(Function<BuildScope,Node<A>> change) { return edit(p -> p.plain(change)); }

    @Override public final Node<A> build(BuildScope scope) { return parts().build(scope); }
    @Override public final Node<A> buildPlain(BuildScope scope) { return parts().buildPlain(scope); }
}
