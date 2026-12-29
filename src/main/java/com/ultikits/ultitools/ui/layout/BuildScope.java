package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.Locale;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.ApiStatus;

/** Viewer-specific inputs. Component authors use {@code theme}, {@code locale},
 * {@code resolve}, {@code plain}, {@code singleLine}, {@code prefix} and both {@code width} methods.
 * The renderer supplies the scope. To prefix a localized name while keeping its colors, use
 * {@code Text.literal(Component.text("> ").append(scope.resolve().apply(name)))}.
 * @since 7.15.0 */
@ApiStatus.Experimental
public record BuildScope(Theme theme, int width, Locale locale, @ApiStatus.Internal TextMeasure measure,
                         Function<Text, Component> resolve) {
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    @ApiStatus.Internal
    public BuildScope {
        LayoutChecks.size(width, "width");
    }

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
