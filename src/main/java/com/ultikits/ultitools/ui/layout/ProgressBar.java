package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.ArrayList;
import java.util.List;
import java.math.BigDecimal;
import java.math.RoundingMode;
import org.jetbrains.annotations.ApiStatus;

/** A fraction in [0, 1]. Positive values occupy at least one pixel.
 * Incomplete progress leaves a pixel empty when the track is at least two pixels wide.
 * Plain percentages use up to two decimals and distinguish both endpoints.
 * Example: {@code new ProgressBar<String>(0.25)}.
 * @since 7.15.0 */
@ApiStatus.Experimental
public record ProgressBar<A>(double fraction) implements UiComponent<A> {
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public ProgressBar {
        if (!(fraction >= 0 && fraction <= 1)) throw new IllegalArgumentException("ProgressBar requires 0..1");
    }

    static int pixels(double fraction, int width) {
        if (width < 1) throw new IllegalArgumentException("ProgressBar needs a pixel");
        if (fraction == 0) return 0;
        if (fraction == 1) return width;
        return Math.max(1, Math.min(width - 1, (int) Math.round(width * fraction)));
    }

    /** @since 7.15.0 */
    @Override @ApiStatus.Experimental
    public Node<A> build(BuildScope scope) {
        int filled = pixels(fraction, scope.width());
        List<Node.At<A>> layers = new ArrayList<>();
        layers.add(strip(scope.width(), scope.theme().border()));
        if (filled > 0) layers.add(strip(filled, scope.theme().accent()));
        return new Node.Stack<>(scope.width(), 6, layers);
    }

    private Node.At<A> strip(int width, int color) {
        return new Node.At<>(0, 0, Node.box(Style.builder().fill(color).radius(Math.min(2, width / 2)).build(),
                new Node.Space<>(width, 6)));
    }

    /** @since 7.15.0 */
    @Override @ApiStatus.Experimental
    public Node<A> buildPlain(BuildScope scope) {
        if (fraction > 0 && fraction < .0001) return Node.text(Text.plain("<0.01%"));
        if (fraction > .9999 && fraction < 1) return Node.text(Text.plain(">99.99%"));
        BigDecimal percent = BigDecimal.valueOf(fraction).movePointRight(2).setScale(2, RoundingMode.HALF_UP);
        return Node.text(Text.plain(percent.stripTrailingZeros().toPlainString() + "%"));
    }
}
