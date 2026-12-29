package com.ultikits.ultitools.ui.dialog.layout;

import com.ultikits.ultitools.ui.layout.FontSize;
import com.ultikits.ultitools.ui.layout.TextMeasure;
import java.util.List;
import net.kyori.adventure.key.Key;
import org.jetbrains.annotations.ApiStatus;

@ApiStatus.Internal
public final class LayoutFonts implements TextMeasure {
    public static final LayoutFonts INSTANCE = new LayoutFonts();

    @ApiStatus.Internal
    public record Run(String text, Key font, int advance4, int residualY) {}

    private LayoutFonts() {}
    @ApiStatus.Internal
    public static final class Unmeasurable extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;
    }

    @Override public int width(String line, FontSize size, boolean bold) {
        throw new UnsupportedOperationException();
    }

    /** dy is the signed distance from the nearest line center (-4..4). */
    public List<Run> runs(String line, FontSize size, boolean bold, int dy) {
        throw new UnsupportedOperationException();
    }
}
