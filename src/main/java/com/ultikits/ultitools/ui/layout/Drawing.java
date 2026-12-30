package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Layout;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.ApiStatus;

/** Recorded canvas. Hit instructions reference actions in this drawing only.
 * Height includes the body, any panel title, footer, gaps and popup extent.
 * The dismissal region covers the resulting panel or the entire fixed canvas.
 * @since 7.15.0 */
@ApiStatus.Experimental
@ApiStatus.Internal
public record Drawing<A>(List<DrawCommand> commands, List<A> actions, int height) {
    /** Component path segment shared with native fallback diagnostics.
     * @since 7.15.0 */
    @ApiStatus.Internal
    public static String nodeName(Node<?> node) { return LayoutEngine.name(node); }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    @ApiStatus.Internal
    public Drawing {
        commands = List.copyOf(commands);
        actions = List.copyOf(actions);
        LayoutChecks.size(height, "height");
    }

    /** Records a page. Overflow is a build error naming the offending component.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    @ApiStatus.Internal
    public static <A> Drawing<A> layout(Layout<A> page, Locale locale, TextMeasure measure,
                                        Function<Text, Component> resolve) {
        var scope = BuildScope.of(page.theme(), Layout.contentWidth(), locale, measure, resolve);
        int height = page.root() instanceof FormPage<?> ? FormPage.CANVAS_HEIGHT : Layout.contentHeight();
        return new LayoutEngine<A>(scope, height).page(page);
    }

    /** Records just one subtree at the origin within the scope's width and the supplied height.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    @ApiStatus.Internal
    public static <A> Drawing<A> record(Node<A> node, BuildScope scope, int height) {
        return new LayoutEngine<A>(scope, height).record(node);
    }
}
