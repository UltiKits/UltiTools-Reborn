package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;

/** A non-interactive shimmering placeholder. Supply a localized label for the plain view.
 * Snaps vertically to a text line (up to 4 px away).
 * The client keeps its current frame across page changes and reopens. Replace when ready.
 * <pre>{@code Node<String> pending = Skeleton.of(Text.plain("Loading orders"));}</pre>
 * @since 7.15.0 */
@ApiStatus.Experimental
public final class Skeleton<A> extends DataComponent<A, SkeletonPart, Text, Skeleton<A>> {
    private final Text label;
    private final int width;

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> Skeleton<A> of(Text label) { return of(label, 64); }

    /** Defaults to 8 px high. Width ranges from 8 through 288.
     * @since 7.15.0 */

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> Skeleton<A> of(Text label, int width) {
        return new Skeleton<>(label, width);
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public Skeleton<A> width(int value) {
        return Skeleton.<A>of(label, value).copy(edits);
    }

    private Skeleton(Skeleton<A> source, Edits<A, SkeletonPart, Text> edits) {
        super(edits);
        label = source.label;
        width = source.width;
    }

    @Override protected Skeleton<A> copy(Edits<A, SkeletonPart, Text> edits) {
        return new Skeleton<>(this, edits);
    }

    private Skeleton(Text label, int width) {
        Objects.requireNonNull(label, "label");
        if (width < 8 || width > 288)
            throw new IllegalArgumentException("Skeleton width must be in [8, 288]");
        this.label = label;
        this.width = width;
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public Text label() { return label; }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public int width() { return width; }

    /** @since 7.15.0 */
    @Override @ApiStatus.Experimental
    protected PartComponent<A, SkeletonPart, ItemState<Text>> defaults() {
        return PartComponent.<A, SkeletonPart, ItemState<Text>>builder("Skeleton").arrangeable().plain(this::defaultPlain)
                .packed((scope, parts) -> {
                    var state = ItemState.builder(label).build();
                    var style = parts.graphic(scope, SkeletonPart.SHIMMER, state, Style.builder()
                            .width(width).height(8).textColor(scope.theme().muted()).build());
                    UiComponent<A> animation = local -> {
                        int height = style.height() == 0 ? 8 : style.height() - style.paddingTop() - style.paddingBottom();
                        if (height < 8)
                            throw new IllegalArgumentException("SkeletonPart.SHIMMER content height must be in [8, 162]");
                        if (local.width() < 8 || local.width() > 288)
                            throw new IllegalArgumentException("SkeletonPart.SHIMMER content width must be in [8, 288]");
                        return Shape.shimmer().width(local.width()).height(height)
                                .fill(Objects.requireNonNullElse(style.textColor(), scope.theme().muted())).build();
                    };
                    var node = parts.resolvedPart(SkeletonPart.SHIMMER, state, true, style, animation);
                    return parts.arrange(scope, state, true, java.util.Map.of(SkeletonPart.SHIMMER, node), () -> node);
                }).build();
    }

    @Override
    protected Node<A> defaultPlain(BuildScope scope) {
        return Node.text(DataLabels.name(scope, label));
    }
}
