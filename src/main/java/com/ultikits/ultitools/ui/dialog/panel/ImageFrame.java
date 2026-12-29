package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.ui.layout.Rect;
import java.util.function.BiConsumer;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.jetbrains.annotations.ApiStatus;

/** Per-page budget for one owner's versioned, zero-advance translations. */
@ApiStatus.Internal
public final class ImageFrame {
    enum Status { AVAILABLE, UNAVAILABLE, DISABLED }

    private final ImageRegistry.Entry entry;
    private final Status status;
    private final BiConsumer<String, String> unbound;
    private int remaining = 128;

    ImageFrame(ImageRegistry.Entry entry) { this(entry, Status.AVAILABLE, (name, message) -> {}); }

    ImageFrame(ImageRegistry.Entry entry, Status status, BiConsumer<String, String> unbound) {
        this.entry = entry;
        this.status = status;
        this.unbound = unbound;
    }

    public record Tile(Component glyph, int width) {}

    public Tile background(String id) { return id == null ? null : resolve("background/" + id, null, 0); }

    public Tile image(String id, Rect rect, int dy) {
        return resolve(id, rect, dy);
    }

    private Tile resolve(String name, Rect rect, int dy) {
        if (entry == null) {
            unbound.accept(name, "No dialog image registration for " + name + requested(rect));
            return null;
        }
        if (entry.namespace == null && entry.sizes.isEmpty()) {
            String advice = entry.registrationAttempted
                    ? "Registration failed. Check the earlier generation warning."
                    : "Call DialogImages.generate() or offer() at startup.";
            entry.imageWarning(name, "No dialog image registration for " + name + requested(rect) + ". " + advice);
            return null;
        }
        var size = entry.sizes.get(name);
        if (size == null || rect != null && name.contains("/")) {
            entry.imageWarning(name, "Unknown image " + name + requested(rect) + ". Check the registered PNG stem.");
            return null;
        }
        if (rect != null && (rect.width() != size.width() || rect.height() != size.height())) {
            entry.imageWarning(name, "Image " + name + requested(rect) + ". Use the original "
                    + size.width() + "x" + size.height() + " dimensions.");
            return null;
        }
        return tile(name, size, dy);
    }

    private Tile tile(String name, ImagePack.Size size, int dy) {
        if (status == Status.DISABLED) return null;
        if (status == Status.UNAVAILABLE) {
            entry.once("unavailable:" + name, "Image pack unavailable for " + name + " (" + size.width() + "x" + size.height()
                    + "). Check pack delivery or merged assets.");
            return null;
        }
        if (size.tiles() == 0) return new Tile(Component.empty(), size.width());
        if (size.tiles() > remaining) {
            entry.once("tiles", "Page exceeds 128 image tiles.");
            return null;
        }
        remaining -= size.tiles();
        String key = entry.namespace + "." + name.replace('/', '.') + "." + dy;
        return new Tile(Component.translatable(key, "").font(Key.key(entry.namespace, "images"))
                .color(NamedTextColor.WHITE), size.width());
    }

    private static String requested(Rect rect) {
        return rect == null ? " (background)" : " requested at " + rect.width() + "x" + rect.height();
    }
}
