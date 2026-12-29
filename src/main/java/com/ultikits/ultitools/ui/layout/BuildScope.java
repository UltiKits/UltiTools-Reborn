package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.Locale;
import java.util.function.Function;
import org.jetbrains.annotations.ApiStatus;

/** Viewer-specific inputs. Resolve deferred text before measuring it.
 * @since 7.15.0 */
@ApiStatus.Experimental
public record BuildScope(Theme theme, int width, Locale locale, TextMeasure measure, Function<Text, String> resolve) {
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public BuildScope {
        LayoutChecks.size(width, "width");
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public int width(Text text, FontSize size, boolean bold) {
        return measure.width(resolve.apply(text), size, bold);
    }
}
