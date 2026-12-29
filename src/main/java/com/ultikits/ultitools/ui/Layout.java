package com.ultikits.ultitools.ui;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.layout.FormPage;
import com.ultikits.ultitools.ui.layout.Node;
import com.ultikits.ultitools.ui.layout.Theme;
import java.time.Duration;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** A component tree for a single {@link UiPage} view. Keep state in the page and supply immutable actions.
 * A one-line panel title takes 10 pixels plus a 4-pixel gap, leaving 148 for the body and footer.
 * A shortened panel title shows its full text on hover. Full pages draw the title separately.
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
                        @Nullable String backgroundImage, Duration fadeIn, boolean contentFill) implements UiIntent<A> {
    /** Width of the content area in interface pixels.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static final int CONTENT_WIDTH = 288;
    /** Includes the footer in both modes and the title in PANEL mode only.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static final int CONTENT_HEIGHT = 162;

    /** Creates a layout with the default content plate.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public Layout(Text title, Node<A> root, @Nullable Node<A> footer, Theme theme, Appearance appearance,
                  @Nullable UiIntent<? extends A> fallback, @Nullable String backgroundImage, Duration fadeIn) {
        this(title, root, footer, theme, appearance, fallback, backgroundImage, fadeIn, true);
    }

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
        if (!contentFill) {
            if (root instanceof FormPage<?>) throw new IllegalArgumentException("FormPage requires contentFill(true)");
            // The fade uses an opaque copy of the plate color.
            fadeIn = Duration.ZERO;
        }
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
         * The native one-pixel focus outline outside the content stays masked in that color.
         * Disabling the plate also disables its fade. A {@link FormPage} needs the plate
         * behind its native fields and is rejected at build time if this is false.
         * <pre>{@code
         * var page = Layout.<String>builder(Text.plain("Bay")).appearance(Layout.Appearance.FULL)
         *     .backgroundImage("bay").contentFill(false).root(Node.text(Text.plain("Port"))).build();
         * }</pre>
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> contentFill(boolean value) { contentFill = value; return this; }
        /** Defaults to 300 ms. Zero disables the fade. The maximum is 400 ms.
         * Fades on first open or when the layout title changes within the session.
         * Consecutive layouts with equal titles, FULL layouts, layouts without a plate and pages over 17 lines appear immediately.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> fadeIn(Duration value) { fadeIn = Objects.requireNonNull(value, "fadeIn"); return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Layout<A> build() {
            if (root == null) { throw new IllegalStateException("Layout requires a root"); }
            return new Layout<>(title, root, footer, theme, appearance, fallback, backgroundImage, fadeIn, contentFill);
        }
    }
}
