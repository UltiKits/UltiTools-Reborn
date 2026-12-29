package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.ArrayList;
import java.util.List;
import java.math.BigDecimal;
import java.math.RoundingMode;
import org.jetbrains.annotations.ApiStatus;

/** A fraction clamped to [0, 1]. Non-finite input displays EMPTY with fraction zero. Positive values occupy at least one pixel.
 * Incomplete progress leaves a pixel empty when the track is at least two pixels wide.
 * Plain percentages use up to two decimals and distinguish both endpoints.
 * Example: {@code ProgressBar.<String>of(0.25)}.
 * @since 7.15.0 */
@ApiStatus.Experimental
public final class ProgressBar<A> extends DataComponent<A, ProgressBarPart, Double, ProgressBar<A>> {
    private final double fraction;
    private final boolean empty;

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> ProgressBar<A> of(double fraction) {
        return new ProgressBar<>(fraction);
    }

    private ProgressBar(ProgressBar<A> source, Edits<A, ProgressBarPart, Double> edits) {
        super(edits);
        fraction = source.fraction;
        empty = source.empty;
    }

    @Override protected ProgressBar<A> copy(Edits<A, ProgressBarPart, Double> edits) {
        return new ProgressBar<>(this, edits);
    }

    private ProgressBar(double fraction) {
        empty = !Double.isFinite(fraction);
        this.fraction = empty ? 0 : Math.clamp(fraction, 0, 1);
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public double fraction() { return fraction; }

    static int pixels(double fraction, int width) {
        if (width < 1) throw new IllegalArgumentException("ProgressBar needs a pixel");
        if (fraction == 0) return 0;
        if (fraction == 1) return width;
        return Math.max(1, Math.min(width - 1, (int) Math.round(width * fraction)));
    }

    /** @since 7.15.0 */
    @Override @ApiStatus.Experimental
    protected PartComponent<A, ProgressBarPart, ItemState<Double>> defaults() {
        return PartComponent.<A, ProgressBarPart, ItemState<Double>>builder("ProgressBar").arrangeable()
                .plain(this::defaultPlain).packed(this::packed).build();
    }

    private Node<A> packed(BuildScope scope, PartComponent<A, ProgressBarPart, ItemState<Double>> parts) {
        var state = ItemState.builder(fraction).build();
        if (empty) return DataLabels.empty(scope, parts, ProgressBarPart.EMPTY, state);
        // Use a stable full-scale label width so changes in progress do not move siblings.
        int width = scope.defaultWidth() == 0
                ? Math.min(scope.width(), Math.max(2, scope.width(Text.plain("100%"), FontSize.BODY, false)))
                : scope.defaultWidth();
        var track = parts.graphic(scope, ProgressBarPart.TRACK, state, strip(width, 6, scope.theme().border()));
        int filled = pixels(fraction, track.width());
        var nodes = new java.util.EnumMap<ProgressBarPart, Node<A>>(ProgressBarPart.class);
        nodes.put(ProgressBarPart.TRACK, parts.resolvedPart(ProgressBarPart.TRACK, state, true, track, Node.space(0, 0)));
        var fill = parts.graphic(scope, ProgressBarPart.FILL, state, strip(filled, track.height(), scope.theme().accent()));
        if (filled > 0) {
            if (fill.width() == filled) fill = fill.toBuilder().width(Math.max(0, filled - fill.marginLeft() - fill.marginRight())).build();
            nodes.put(ProgressBarPart.FILL, parts.resolvedPart(ProgressBarPart.FILL, state, true, fill, Node.space(0, 0)));
        }
        return parts.arrange(scope, state, true, nodes, () -> {
            List<Node.At<A>> layers = new ArrayList<>();
            layers.add(Node.at(0, 0, nodes.get(ProgressBarPart.TRACK)));
            if (filled > 0) layers.add(Node.at(track.marginLeft(), track.marginTop(), nodes.get(ProgressBarPart.FILL)));
            return Node.stack(track.width() + track.marginLeft() + track.marginRight(),
                    track.height() + track.marginTop() + track.marginBottom(), layers);
        });
    }

    private Style strip(int width, int height, int color) {
        return Style.builder().width(width).height(height).fill(color).radius(Math.min(2, width / 2)).build();
    }

    @Override @ApiStatus.Experimental
    protected Node<A> defaultPlain(BuildScope scope) {
        if (empty) return Node.text(DataLabels.EMPTY);
        if (fraction > 0 && fraction < .0001) return Node.text(Text.plain("<0.01%"));
        if (fraction > .9999 && fraction < 1) return Node.text(Text.plain(">99.99%"));
        BigDecimal percent = BigDecimal.valueOf(fraction).movePointRight(2).setScale(2, RoundingMode.HALF_UP);
        return Node.text(Text.plain(percent.stripTrailingZeros().toPlainString() + "%"));
    }
}
