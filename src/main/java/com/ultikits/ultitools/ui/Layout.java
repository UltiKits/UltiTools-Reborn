package com.ultikits.ultitools.ui;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.layout.*;
import java.util.function.BiFunction;
import java.util.function.Function;
import com.ultikits.ultitools.ui.layout.Node;
import com.ultikits.ultitools.ui.layout.Theme;
import java.time.Duration;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** A component tree for a single {@link UiPage} view. Keep state in the page and supply immutable actions.
 * A one-line panel title takes 10 pixels plus a 4-pixel gap, leaving 148 for the body and footer.
 * A shortened panel title shows its full text on hover. Use noTitle() to recover all 14 pixels.
 * The footer follows the body with a four-pixel gap. A vertical fill consumes the remaining height.
 * <pre>{@code
 * Layout<String> friends = Layout.<String>builder(Text.plain("Friends"))
 *     .root(Node.row(4, Node.fill(Node.text(Text.plain("Alex"))),
 *             Node.button(Text.plain("Invite Alex"), "invite-alex")))
 *     .build();
 * }</pre>
 * @since 7.15.0 */
@ApiStatus.Experimental
public record Layout<A>(Text title, Node<A> root, @Nullable Node<A> footer, Theme theme,
                        Appearance appearance, @Nullable UiIntent<? extends A> fallback,
                        @Nullable String backgroundImage, Duration fadeIn, boolean contentFill,
                        boolean noTitle, PageParts<A,LayoutPart,Text> parts) implements UiIntent<A> {
    /** Width of the content area in interface pixels.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static final int CONTENT_WIDTH = 288;
    /** Includes the footer in both modes and the optional title.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static final int CONTENT_HEIGHT = 162;

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public Layout {
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(root, "root");
        Objects.requireNonNull(theme, "theme");
        Objects.requireNonNull(appearance, "appearance");
        Objects.requireNonNull(fadeIn, "fadeIn");
        if (fadeIn.isNegative() || fadeIn.compareTo(Duration.ofMillis(400)) > 0) {
            throw new IllegalArgumentException("fadeIn must be between 0 and 400 ms");
        }
        if (!fadeIn.isZero() && (!contentFill || root instanceof FormPage<?>))
            throw new IllegalArgumentException("fadeIn needs an opaque plate and adds 11 pixels before native fields. Use fadeIn(Duration.ZERO)");
        if (root instanceof FormPage<?> && footer != null)
            throw new IllegalArgumentException("FormPage footer would precede native fields. Use below(key, button) or header");
        if (noTitle && parts.has(LayoutPart.TITLE))
            throw new IllegalArgumentException("noTitle hides TITLE. Remove the title customization");
        if (!contentFill && parts.has(LayoutPart.PLATE))
            throw new IllegalArgumentException("contentFill(false) hides PLATE. Enable contentFill");
        if (contentFill) PageParts.plate(parts.style(theme,LayoutPart.PLATE,title));
    }

    /** Use the same fill for native masks and the fade veil as for the surrounding plate. */
    @ApiStatus.Internal
    public Theme controlTheme() {
        if (!contentFill || !parts.custom(theme,LayoutPart.PLATE)) return theme;
        Integer fill = parts.style(theme,LayoutPart.PLATE,title).fill();
        return fill == null ? theme : theme.toBuilder().background(fill).build();
    }

    /** Future releases may add values. Include a {@code default} branch in switches.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public enum Appearance { PANEL, FULL }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> Builder<A> builder(Text title) { return new Builder<>(title); }

    /** The default is a light floating panel with no footer.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class Builder<A> {
        private final Text title;
        private Node<A> root;
        private Node<A> footer;
        private Theme theme = Theme.LIGHT;
        private Appearance appearance = Appearance.PANEL;
        private UiIntent<? extends A> fallback;
        private String backgroundImage;
        private boolean contentFill = true;
        private Duration fadeIn;
        private boolean noTitle;
        private final PageParts.Builder<A,LayoutPart,Text> parts = new PageParts.Builder<>();

        /** Hides the drawn title. The plain fallback retains it.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A> noTitle() { noTitle = true; return this; }

        /** Style a page slot. PLATE takes fill, border, borderWidth, radii and shadow.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> style(LayoutPart part, BiFunction<Style.Builder,Text,Style.Builder> change) {
            parts.style(part,change);
            return this;
        }

        /** Replace TITLE or LEAVE. For example
         * {@code builder.render(LayoutPart.TITLE, c -> new Node.Align<>(Node.Alignment.CENTER, Node.Alignment.START, c.content()))}.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> render(LayoutPart part, Function<PartComponent.RenderContext<A,Text>,Node<A>> render) {
            parts.render(part,render);
            return this;
        }

        private Builder(Text title) { this.title = title; }

        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> root(Node<A> value) { root = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> footer(Node<A> value) { footer = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> theme(Theme value) { theme = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> appearance(Appearance value) { appearance = value; return this; }
        /** Without the resource pack this intent takes precedence over automatic conversion
         * through {@code UiComponent.buildPlain}.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> fallback(UiIntent<? extends A> value) { fallback = value; return this; }
        /** Decorative image behind the page. It takes no layout space.
         * Use the file stem in {@code dialog-images/background}, e.g. {@code clouds} for
         * {@code clouds.png}. IDs match {@code [a-z0-9_-]{1,48}}.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> backgroundImage(String id) { backgroundImage = id; return this; }
        /** Draw the content plate, including the panel border. Defaults to true.
         * Disable it to see a background image through gaps in either appearance.
         * FULL still paints the screen in the theme background color behind the image.
         * A one-pixel line in the theme background color always remains visible outside the
         * content to hide the native focus outline, even without focus. Set the theme's
         * {@code background} close to the image color to make the line less noticeable.
         * Without a plate, omit fadeIn or set it to zero. Native fields remain opaque.
         * <pre>{@code
         * var page = Layout.<String>builder(Text.plain("Bay")).appearance(Layout.Appearance.FULL)
         *     .backgroundImage("bay").contentFill(false).root(Node.text(Text.plain("Port"))).build();
         * }</pre>
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> contentFill(boolean value) { contentFill = value; return this; }
        /** Defaults to 300 ms. Zero disables the fade. The maximum is 400 ms.
         * Fades on first open or when the layout title changes within the session.
         * Consecutive layouts with equal titles, layouts without a plate and pages over 17 lines appear immediately.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> fadeIn(Duration value) { fadeIn = Objects.requireNonNull(value, "fadeIn"); return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Layout<A> build() {
            if (root == null) { throw new IllegalStateException("Layout requires a root"); }
            Duration duration = fadeIn != null ? fadeIn : contentFill && !(root instanceof FormPage<?>)
                    ? Duration.ofMillis(300) : Duration.ZERO;
            return new Layout<>(title, root, footer, theme, appearance, fallback, backgroundImage, duration,
                    contentFill,noTitle,parts.build());
        }
    }
}
