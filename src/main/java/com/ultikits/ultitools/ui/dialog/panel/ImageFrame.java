package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.ui.layout.Rect;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.jetbrains.annotations.ApiStatus;

/** Per-page budget for one owner's versioned, zero-advance translations. */
@ApiStatus.Internal
public final class ImageFrame {
    private final ImageRegistry.Entry entry;
    private int remaining = 128;
    ImageFrame(ImageRegistry.Entry entry) { this.entry = entry; }

    public record Tile(Component glyph, int width) {}

    public Tile background(String id) { return id == null ? null : resolve("background/" + id, null, 0); }

    public Tile image(String id, Rect rect, int dy) {
        return resolve(id, rect, dy);
    }

    private Tile resolve(String name, Rect rect, int dy) {
        if (entry == null) return null;
        var size = entry.sizes.get(name);
        if (size == null || rect != null && (name.contains("/") || rect.width() != size.width() || rect.height() != size.height())) {
            entry.once("Unknown image or incorrect dimensions. Check the image name and original size.");
            return null;
        }
        if (size.tiles() == 0) return new Tile(Component.empty(), size.width());
        if (size.tiles() > remaining) {
            entry.once("Page exceeds 128 image tiles.");
            return null;
        }
        remaining -= size.tiles();
        String key = entry.namespace + "." + name.replace('/', '.') + "." + dy;
        return new Tile(Component.translatable(key, "").font(Key.key(entry.namespace, "images"))
                .color(NamedTextColor.WHITE), size.width());
    }
}
