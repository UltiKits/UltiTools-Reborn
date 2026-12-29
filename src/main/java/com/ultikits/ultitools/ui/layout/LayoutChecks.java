package com.ultikits.ultitools.ui.layout;

import org.jetbrains.annotations.Nullable;

final class LayoutChecks {
    private LayoutChecks() {}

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
