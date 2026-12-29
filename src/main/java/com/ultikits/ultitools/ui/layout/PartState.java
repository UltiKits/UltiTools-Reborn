package com.ultikits.ultitools.ui.layout;

import org.jetbrains.annotations.ApiStatus;

/** Common state of a part. For example, use {@code state.selected()} in a theme callback.
 * @since 7.15.0 */
@ApiStatus.Experimental
@ApiStatus.NonExtendable
public interface PartState {
    /** @since 7.15.0 */
    @ApiStatus.Experimental boolean selected();
    /** @since 7.15.0 */
    @ApiStatus.Experimental boolean enabled();
    /** @since 7.15.0 */
    @ApiStatus.Experimental boolean clickable();
    /** Zero-based position or -1 outside a collection.
     * @since 7.15.0 */
    @ApiStatus.Experimental int index();
}
