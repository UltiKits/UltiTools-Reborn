package com.ultikits.ultitools.ui.layout;

import org.jetbrains.annotations.ApiStatus;

/** Parts of {@link Controls#toggle}. Leave a default branch in switches for future additions.
 * Example: {@code Controls.toggle(name, true, b -> b).style(TogglePart.TRACK, (s, st) -> s.radius(0))}.
 * @since 7.15.0 */
@ApiStatus.Experimental
public enum TogglePart implements Part<ToggleState> {
    /** Background behind the thumb, 20 by 10 pixels.
     * @since 7.15.0 */
    @ApiStatus.Experimental TRACK,
    /** Moving handle, 8 by 8 pixels.
     * @since 7.15.0 */
    @ApiStatus.Experimental THUMB,
    /** Caption in the remaining row width. Style decorates its box. Replace it to change typography.
     * @since 7.15.0 */
    @ApiStatus.Experimental LABEL
}
