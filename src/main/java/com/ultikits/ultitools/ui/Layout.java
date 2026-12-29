package com.ultikits.ultitools.ui;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.layout.FormPage;
import com.ultikits.ultitools.ui.layout.LayoutChecks;
import com.ultikits.ultitools.ui.layout.Node;
import com.ultikits.ultitools.ui.layout.Theme;
import java.time.Duration;
import java.util.Objects;
import lombok.EqualsAndHashCode;
import lombok.ToString;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** A component tree for a single {@link UiPage} view or a direct {@code ui.show(player, layout)}.
 * Direct display completes with the selected action or mapped form submission. Keep state in the page and supply immutable actions.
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
@EqualsAndHashCode
@ToString
public final class Layout<A> implements UiIntent<A> {
    private final Text title;
    private final Node<A> root;
    private final @Nullable Node<A> footer;
    private final @Nullable Theme theme;
    private final Appearance appearance;
    private final @Nullable UiIntent<? extends A> fallback;
    private final @Nullable String backgroundImage;
    private final Duration fadeIn;
    private final boolean contentFill;

    /** Width of the content area in interface pixels.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static int contentWidth() { return 288; }
    /** Includes the footer in both modes and the title in PANEL mode only.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static int contentHeight() { return 162; }

    private Layout(Builder<A> builder) {
        title = builder.title;
        root = builder.root;
        footer = builder.footer;
        theme = builder.theme;
        appearance = builder.appearance;
        fallback = builder.fallback;
        backgroundImage = builder.backgroundImage;
        contentFill = builder.contentFill;
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(appearance, "appearance");
        if (builder.fadeIn.isNegative() || builder.fadeIn.compareTo(Duration.ofMillis(400)) > 0) {
            throw new IllegalArgumentException("fadeIn must be between 0 and 400 ms");
        }
        if (!contentFill && root instanceof FormPage<?>) {
            throw new IllegalArgumentException("FormPage requires contentFill(true)");
        }
        fadeIn = contentFill ? builder.fadeIn : Duration.ZERO;
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public Text title() { return title; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public Node<A> root() { return root; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public @Nullable Node<A> footer() { return footer; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental @Override public @Nullable Theme explicitTheme() { return theme; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public Appearance appearance() { return appearance; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public @Nullable UiIntent<? extends A> fallback() { return fallback; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public @Nullable String backgroundImage() { return backgroundImage; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public Duration fadeIn() { return fadeIn; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public boolean contentFill() { return contentFill; }

    /** Copies all page settings for a new immutable view.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public Builder<A> toBuilder() {
        var copy = Layout.<A>builder(title).root(root).footer(footer).appearance(appearance)
                .fallback(fallback).backgroundImage(backgroundImage).fadeIn(fadeIn).contentFill(contentFill);
        return theme == null ? copy : copy.theme(theme);
    }

    /** Returns the declared theme or the light default for a standalone drawing.
     * During display an unset theme uses the server palette if configured.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public Theme theme() { return theme == null ? Theme.LIGHT : theme; }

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
        private Theme theme;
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
        public Builder<A> theme(Theme value) { theme = Objects.requireNonNull(value, "theme"); return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> appearance(Appearance value) { appearance = value; return this; }
        /** Without the resource pack this intent takes precedence over automatic conversion
         * through {@code UiComponent.buildPlain}. Supply a Choice, Confirm, Notice or Form.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> fallback(@Nullable UiIntent<? extends A> value) {
            if (value instanceof Layout<?> || value instanceof Grid) {
                throw new IllegalArgumentException("Layout fallback cannot open another layout or grid. Use Choice, Confirm, Notice or Form.");
            }
            fallback = value;
            return this;
        }
        /** Decorative image behind the page. It takes no layout space.
         * Use the file stem in {@code dialog-images/background}, e.g. {@code clouds} for
         * {@code clouds.png}. IDs match {@code [a-z0-9_-]{1,48}}.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> backgroundImage(@Nullable String id) {
            if (id != null) LayoutChecks.imageName(id, "backgroundImage");
            backgroundImage = id;
            return this;
        }
        /** Draw the content plate, including the panel border. Defaults to true.
         * Disable it to see a background image through gaps in either appearance.
         * FULL still paints the screen in the theme background color behind the image.
         * A one-pixel line in the theme background color always remains visible outside the
         * content to hide the native focus outline, even without focus. Set the theme's
         * {@code background} close to the image color to make the line less noticeable.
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
            return new Layout<>(this);
        }
    }
}
