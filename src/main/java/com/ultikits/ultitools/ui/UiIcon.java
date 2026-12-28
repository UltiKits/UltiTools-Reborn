package com.ultikits.ultitools.ui;

import java.util.Objects;
import java.util.UUID;
import org.bukkit.Material;
import org.jetbrains.annotations.ApiStatus;

/**
 * An optional decoration. Plain dialogs omit icons.
 * @since 7.15.0
 */
@ApiStatus.Experimental
public sealed interface UiIcon {
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    static UiIcon item(Material material) { return new Item(material); }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    static UiIcon head(UUID playerId) { return new Head(playerId); }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    record Item(Material material) implements UiIcon {
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Item { Objects.requireNonNull(material, "material"); }
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    record Head(UUID playerId) implements UiIcon {
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Head { Objects.requireNonNull(playerId, "playerId"); }
    }
}
