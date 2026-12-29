package com.ultikits.ultitools.ui;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.layout.FormPage;
import com.ultikits.ultitools.ui.layout.LayoutPart;
import com.ultikits.ultitools.ui.layout.PageParts;
import com.ultikits.ultitools.ui.layout.PartComponent;
import com.ultikits.ultitools.ui.layout.Style;
import java.util.function.BiFunction;
import java.util.function.Function;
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
 * A shortened panel title shows its full text on hover. Use noTitle() to reclaim all 14 pixels.
 * The footer follows the body with a four-pixel gap. A vertical fill consumes the remaining height.
 * <pre>{@code
 * Layout<String> friends = Layout.<String>builder(Text.plain("Friends"))
 *     .root(Node.row(4, Node.fill(Node.text(Text.plain("Alex"))),
 *             Controls.button(Text.plain("Invite Alex"), "invite-alex").style(ButtonPart.BODY, (s,x) -> s.width(0))))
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
    private final boolean noTitle;
    private final boolean explicitFade;
    private final PageParts<A,LayoutPart,LayoutPart.State> parts;

    /** Width of the content area in interface pixels.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static int contentWidth() { return 288; }
    /** Includes the footer in both modes and the optional title.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static int contentHeight() { return 162; }

    private Layout(Builder<A> builder) {
        title = builder.title;
        noTitle = builder.noTitle;
        parts = builder.parts.build();
        theme = builder.theme;
        root = builder.root instanceof FormPage<A> form ? form.forLayout(theme(), noTitle) : builder.root;
        footer = builder.footer;
        appearance = builder.appearance;
        fallback = builder.fallback;
        backgroundImage = builder.backgroundImage;
        contentFill = builder.contentFill;
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(appearance, "appearance");
        explicitFade = builder.fadeIn != null;
        fadeIn = explicitFade ? builder.fadeIn : contentFill && !(root instanceof FormPage<?>)
                ? Duration.ofMillis(300) : Duration.ZERO;
        validateFade();
        validateParts();
    }

    @ApiStatus.Internal public LayoutPart.State partState() { return new LayoutPart.State(title); }

    private void validateFade() {
        if (fadeIn.isNegative() || fadeIn.compareTo(Duration.ofMillis(400)) > 0) {
            throw new IllegalArgumentException("fadeIn must be between 0 and 400 ms");
        }
        if (!fadeIn.isZero() && (!contentFill || root instanceof FormPage<?>))
            throw new IllegalArgumentException("fadeIn needs an opaque plate and cannot cover native fields drawn after the overlay. Use fadeIn(Duration.ZERO)");
    }

    private void validateParts() {
        if (!noTitle) PageParts.slot(LayoutPart.TITLE,parts.style(theme(),LayoutPart.TITLE,partState()),288,10);
        PageParts.slot(LayoutPart.LEAVE,parts.style(theme(),LayoutPart.LEAVE,partState()),108,20);
        if (root instanceof FormPage<?> && footer != null)
            throw new IllegalArgumentException("This version of FormPage has no footer. Use below(key, button)");
        if (noTitle && parts.has(LayoutPart.TITLE))
            throw new IllegalArgumentException("noTitle hides TITLE. Remove the title customization");
        if (!contentFill && parts.has(LayoutPart.PLATE))
            throw new IllegalArgumentException("contentFill(false) hides PLATE. Enable contentFill");
        if (contentFill) PageParts.plate(parts.style(theme(),LayoutPart.PLATE,partState()));
    }

    /** Use the same fill for native masks and the fade veil as for the surrounding plate. */
    @ApiStatus.Internal
    public Theme controlTheme() {
        Theme resolved = theme();
        if (!contentFill || !parts.custom(resolved,LayoutPart.PLATE)) return resolved;
        var plate = parts.style(resolved,LayoutPart.PLATE,partState());
        return resolved.toBuilder().background(Objects.requireNonNullElse(plate.fill(),resolved.background()))
                .border(Objects.requireNonNullElse(plate.border(),resolved.border())).build();
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public boolean noTitle() { return noTitle; }
    /** Preserve the default 18-row geometry unless the author explicitly requests a fade. */
    @ApiStatus.Internal public boolean veil(int rows) { return rows <= 17 || explicitFade && !fadeIn.isZero(); }
    @ApiStatus.Internal public PageParts<A,LayoutPart,LayoutPart.State> parts() { return parts; }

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
                .fallback(fallback).backgroundImage(backgroundImage).contentFill(contentFill);
        if (explicitFade) copy.fadeIn(fadeIn);
        if (noTitle) copy.noTitle();
        parts.copyTo(copy.parts);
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
        private Duration fadeIn;
        private boolean noTitle;
        private final PageParts.Builder<A,LayoutPart,LayoutPart.State> parts = new PageParts.Builder<>();

        /** Hides the drawn title. The plain fallback retains it.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A> noTitle() { noTitle = true; return this; }

        /** Style a page slot. Center the title with
         * {@code builder.style(LayoutPart.TITLE, (s, t) -> s.textAlign(Node.Alignment.CENTER))}.
         * PLATE takes fill, border, borderWidth, radii and shadow.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> style(LayoutPart part, BiFunction<Style.Builder,LayoutPart.State,Style.Builder> change) {
            parts.style(part,change);
            return this;
        }

        /** Replace TITLE or LEAVE. For example
         * {@code builder.render(LayoutPart.TITLE, c -> Node.align(Node.Alignment.CENTER, Node.Alignment.START, c.content()))}.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> render(LayoutPart part, Function<PartComponent.RenderContext<A,LayoutPart.State>,Node<A>> render) {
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
        public Builder<A> theme(Theme value) { theme = Objects.requireNonNull(value, "theme"); return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> appearance(Appearance value) { appearance = value; return this; }
        /** Without the pack or if preparing the drawing fails, this intent takes precedence over automatic conversion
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
         * Omit fadeIn or set it to zero without a plate. Native fields remain opaque.
         * <pre>{@code
         * var page = Layout.<String>builder(Text.plain("Bay")).appearance(Layout.Appearance.FULL)
         *     .backgroundImage("bay").contentFill(false).root(Node.text(Text.plain("Port"))).build();
         * }</pre>
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> contentFill(boolean value) { contentFill = value; return this; }
        /** Defaults to 300 ms. Zero disables the fade. The maximum is 400 ms.
         * Fades on first open or when the layout title changes within the session.
         * Consecutive layouts with equal titles, layouts without a plate and forms appear immediately. At 18 rows opt in explicitly.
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
