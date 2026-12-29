package com.ultikits.ultitools.ui.dialog.layout;

import org.jetbrains.annotations.ApiStatus;

/** Framework contributions register before the catalog is sorted and frozen. */
@ApiStatus.Internal
final class LayoutAssets {
    private LayoutAssets() {}

    static void register(LayoutSprites sprites) {
        // Add feature contributions here, e.g. ChartAssets.register(sprites).
    }
}
