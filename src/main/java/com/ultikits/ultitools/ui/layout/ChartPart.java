package com.ultikits.ultitools.ui.layout;

import org.jetbrains.annotations.ApiStatus;

/** MARKER textColor sets point and slice tint. PLOT textColor tints the line.
 * Set PLOT width and height together for circular charts (equal dimensions). PLOT uses the first entry, EMPTY a zero placeholder. Example: {@code ChartPart.PLOT}.
 * Include a {@code default} branch in switches to handle future parts.
 * @since 7.15.0 */
@ApiStatus.Experimental
public enum ChartPart implements Part<ItemState<Chart.Entry>> { PLOT, LEGEND, MARKER, LABEL, EMPTY }
