package com.ultikits.ultitools.ui.layout;

import org.jetbrains.annotations.ApiStatus;

/** Quantity parts. Example: {@code Theme.builder().style(QuantityPart.LABEL, (s, st) -> s.radius(0)).build()}.
 * Include a {@code default} branch in switches to handle future parts.
 * @since 7.15.0 */
@ApiStatus.Experimental
public enum QuantityPart implements Part<ControlState> { LABEL, CELL, NUMBER, TRACK }
