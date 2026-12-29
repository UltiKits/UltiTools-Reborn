package com.ultikits.ultitools.ui.layout;

import org.jetbrains.annotations.ApiStatus;

/** Fill is absent at zero progress. Example: {@code ProgressBarPart.TRACK}.
 * Include a {@code default} branch in switches to handle future parts.
 * @since 7.15.0 */
@ApiStatus.Experimental
public enum ProgressBarPart implements Part<ItemState<Double>> { TRACK, FILL, EMPTY }
