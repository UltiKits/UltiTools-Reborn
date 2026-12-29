package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.Locale;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import lombok.EqualsAndHashCode;
import lombok.ToString;
import org.jetbrains.annotations.ApiStatus;

/** Viewer-specific inputs. Component authors use {@code theme}, {@code locale},
 * {@code height}, {@code resolve}, {@code plain}, {@code singleLine}, {@code prefix}, {@code defaultWidth} and both {@code width} methods.
 * The renderer supplies the scope. To prefix a localized name while keeping its colors, use
 * {@code Text.literal(Component.text("> ").append(scope.resolve().apply(name)))}.
 * @since 7.15.0 */
@ApiStatus.Experimental
@EqualsAndHashCode
@ToString
public final class BuildScope {
    private final Theme theme;
    private final int width;
    private final int height;
    private final boolean intrinsic;
    private final Locale locale;
    private final TextMeasure measure;
    private final Function<Text, Component> resolve;

    private BuildScope(Theme theme, int width, int height, Locale locale, TextMeasure measure,
                       Function<Text, Component> resolve, boolean intrinsic) {
        LayoutChecks.dimensions(width, height);
        this.theme = theme;
        this.width = width;
        this.height = height;
        this.intrinsic = intrinsic;
        this.locale = locale;
        this.measure = measure;
        this.resolve = resolve;
    }

    /** Initial scope for a page. The renderer narrows both limits for each child.
     * @since 7.15.0 */
    @ApiStatus.Internal @ApiStatus.Experimental
    public static BuildScope of(Theme theme, int width, Locale locale, TextMeasure measure,
                                Function<Text, Component> resolve) {
        return new BuildScope(theme, width, com.ultikits.ultitools.ui.Layout.contentHeight(), locale, measure, resolve, false);
    }

    /** Returns a scope with the specified local limits.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public BuildScope withSize(int availableWidth, int availableHeight) {
        return withSize(availableWidth, availableHeight, intrinsic);
    }

    BuildScope withSize(int w, int h, boolean useContentWidth) {
        return new BuildScope(theme, w, h, locale, measure, resolve, useContentWidth);
    }

    /** Use this when a component has no explicit width: zero for content sizing in a row
     * without an assigned width, otherwise {@link #width()}.
     * Example: {@code Style.builder().width(scope.defaultWidth())}.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public int defaultWidth() { return intrinsic ? 0 : width; }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public Theme theme() { return theme; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int width() { return width; }
    /** Available height in pixels before measuring this component.
     * @since 7.15.0 */
    @ApiStatus.Experimental public int height() { return height; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public Locale locale() { return locale; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental @ApiStatus.Internal public TextMeasure measure() { return measure; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public Function<Text, Component> resolve() { return resolve; }

    /** Resolves the text in the viewer's locale and removes formatting.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public String plain(Text text) { return StyledText.read(resolve.apply(text)).text(); }

    /** Resolves text and replaces each line break with a space, retaining only color and bold.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public Text singleLine(Text text) { return Text.literal(StyledText.read(resolve.apply(text)).singleLine()); }

    /** Returns the first {@code end} UTF-16 units of resolved text, preserving color and bold.
     * Choose a character boundary, for example with {@link java.text.BreakIterator}.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public Text prefix(Text text, int end) {
        var styled = StyledText.read(resolve.apply(text));
        java.util.Objects.checkFromToIndex(0, end, styled.text().length());
        return Text.literal(styled.component(0, end));
    }

    /** Measures one resolved line. Explicit weight on a run overrides the supplied default.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public int width(Text text, FontSize size, boolean bold) {
        var value = StyledText.read(resolve.apply(text));
        return measure.width(value.runs(0, value.text().length(), theme.text(), bold, false), size);
    }
}
