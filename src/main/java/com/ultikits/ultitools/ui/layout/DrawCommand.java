package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.FormInput;
import com.ultikits.ultitools.ui.UiIcon;
import java.util.List;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** One instruction in paint order. Coordinates are relative to the content area's top left.
 * Future releases may add instructions. Include a {@code default} branch in switches.
 * @since 7.15.0 */
@ApiStatus.Experimental
@ApiStatus.Internal
public sealed interface DrawCommand {
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    @ApiStatus.Internal
    record Box(Rect rect, @Nullable Integer fill, @Nullable Integer border, int radius, boolean shadow)
            implements DrawCommand {}
    /** Adjacent characters with the same color and weight.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    @ApiStatus.Internal
    record Run(String text, int color, boolean bold) {}
    /** A single resolved, measured line.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    @ApiStatus.Internal
    record Line(List<Run> runs, int x, int y, FontSize size) implements DrawCommand {
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        @ApiStatus.Internal
        public Line { runs = List.copyOf(runs); }
    }
    /** Size specifies the slot. Render a head at 8 pixels centered within that slot.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    @ApiStatus.Internal
    record Icon(UiIcon icon, int x, int y, int size) implements DrawCommand {}
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    @ApiStatus.Internal
    record Sprite(String id, Rect rect, int tint) implements DrawCommand {}
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    @ApiStatus.Internal
    record Image(String reference, Rect rect) implements DrawCommand {}
    /** Zero-based index in Drawing.actions(), or null for a hover region or popup blocker.
     * Where regions overlap the last painted hit wins, even if its action is null.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    @ApiStatus.Internal
    record Hit(Rect rect, @Nullable Integer actionId, Text name, @Nullable Text hint, @Nullable String key)
            implements DrawCommand {}
    /** Internal form input. Use {@code FormPage} to collect player input.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    @ApiStatus.Internal
    record NativeControl(FormInput<?> input, Rect rect) implements DrawCommand {}
}
