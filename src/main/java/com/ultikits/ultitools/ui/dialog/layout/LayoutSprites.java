package com.ultikits.ultitools.ui.dialog.layout;

import java.util.List;
import net.kyori.adventure.key.Key;
import org.jetbrains.annotations.ApiStatus;

@ApiStatus.Internal
public final class LayoutSprites {
    public static final LayoutSprites INSTANCE = new LayoutSprites();

    @ApiStatus.Internal
    public sealed interface Paint permits Tile, ObjectTile { int advance4(); }

    @ApiStatus.Internal
    public record ObjectTile(Key atlas, Key sprite, int advance4) implements Paint {}

    @ApiStatus.Internal
    public record Tile(Key font, String translationKey, int advance4, int width, int height) implements Paint {}

    private LayoutSprites() {}

    /** Relative PNG under dialog-assets, empty identifiers skip cells. */
    void registerAtlas(String path, int cellPx, int displaySize, List<String> rowMajorIds) {
        throw new UnsupportedOperationException();
    }

    /** dy is the top offset from the line top (0..17 for solid/WxH). */
    public Tile tile(String id, int dy) {
        throw new UnsupportedOperationException();
    }

    /** Signed quarter pixels. Apply each translation in order without bold. */
    public List<Tile> move4(int distance4) {
        throw new UnsupportedOperationException();
    }
}
