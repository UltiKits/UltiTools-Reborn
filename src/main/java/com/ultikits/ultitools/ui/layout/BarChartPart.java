package com.ultikits.ultitools.ui.layout;

import org.jetbrains.annotations.ApiStatus;

/** Layout runs for each bar. A zero value has no filled bar. Example: {@code BarChartPart.LABEL}.
 * Include a {@code default} branch in switches to handle future parts.
 * @since 7.15.0 */
@ApiStatus.Experimental
public enum BarChartPart implements Part<ItemState<BarChart.Bar>> { LABEL, VALUE, TRACK, BAR, EMPTY }
