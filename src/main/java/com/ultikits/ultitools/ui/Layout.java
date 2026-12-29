package com.ultikits.ultitools.ui;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.layout.Node;
import com.ultikits.ultitools.ui.layout.Theme;
import java.time.Duration;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** A component tree for a single {@link UiPage} view. Keep state in the page and supply immutable actions.
 * The panel title and its gap reserve at least nine pixels. Full pages draw the title separately.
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
                        @Nullable String backgroundImage, Duration fadeIn) implements UiIntent<A> {
    /** Width of the content area in interface pixels.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static final int CONTENT_WIDTH = 288;
    /** Includes the footer in both modes and the title in PANEL mode only.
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
    }

    /** @since 7.15.0 */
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
        private Duration fadeIn = Duration.ofMillis(300);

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
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> fallback(UiIntent<? extends A> value) { fallback = value; return this; }
        /** Decorative image behind the page. It takes no layout space.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> backgroundImage(String id) { backgroundImage = id; return this; }
        /** Defaults to 300 ms. Zero disables the fade. The maximum is 400 ms.
         * Fades on first open or when the layout title changes within the session.
         * Consecutive layouts with equal titles, FULL layouts and pages over 17 lines appear immediately.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> fadeIn(Duration value) { fadeIn = Objects.requireNonNull(value, "fadeIn"); return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Layout<A> build() {
            if (root == null) { throw new IllegalStateException("Layout requires a root"); }
            return new Layout<>(title, root, footer, theme, appearance, fallback, backgroundImage, fadeIn);
        }
    }
}
