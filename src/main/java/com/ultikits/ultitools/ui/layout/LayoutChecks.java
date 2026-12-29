package com.ultikits.ultitools.ui.layout;

import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** Shared validation for the page builder and layout nodes.
 * @since 7.15.0 */
@ApiStatus.Internal
public final class LayoutChecks {
    private LayoutChecks() {}

    /** Checks a PNG stem before either image API stores it.
     * @since 7.15.0 */
    public static void imageName(String name, String field) {
        if (name == null || !name.matches("[a-z0-9_-]{1,48}")) {
            throw new IllegalArgumentException(field + " must be a PNG stem matching [a-z0-9_-]{1,48}: " + name);
        }
    }

    static void dimensions(int width, int height) {
        size(width, "width");
        size(height, "height");
    }

    static void size(int value, String field) {
        if (value < 0) { throw new IllegalArgumentException(field + " must be non-negative: " + value); }
    }

    static void rgb(@Nullable Integer value, String field) {
        if (value != null && value >>> 24 != 0) {
            throw new IllegalArgumentException(field + " accepts only 0xRRGGBB, got 0x" + Integer.toHexString(value));
        }
    }

    static void positive(int value, String field) {
        if (value < 1) { throw new IllegalArgumentException(field + " must be positive: " + value); }
    }

    static int fit(String path, String dimension, long need, int available) {
        if (need > available) {
            throw new IllegalArgumentException(path + " needs " + dimension + " " + need + ", available " + available);
        }
        return (int) need;
    }
}
