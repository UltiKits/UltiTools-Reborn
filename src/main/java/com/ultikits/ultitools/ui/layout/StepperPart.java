package com.ultikits.ultitools.ui.layout;

import org.jetbrains.annotations.ApiStatus;

/** Stepper parts. Example: {@code Theme.builder().style(StepperPart.LABEL, (s, st) -> s.radius(0)).build()}.
 * Include a {@code default} branch in switches to handle future parts.
 * @since 7.15.0 */
@ApiStatus.Experimental
public enum StepperPart implements Part<ControlState> { LABEL, DECREASE, VALUE, INCREASE }
