package com.ultikits.ultitools.ui.layout;

import org.jetbrains.annotations.Nullable;

final class TargetKeys {
    private TargetKeys() {}

    static @Nullable String checkedKey(@Nullable String value) {
        if (value != null && value.isBlank()) throw new IllegalArgumentException("Expected a nonblank target key");
        return value;
    }
}
