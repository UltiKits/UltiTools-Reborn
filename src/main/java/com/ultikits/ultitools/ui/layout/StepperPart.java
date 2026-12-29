package com.ultikits.ultitools.ui.layout;

import org.jetbrains.annotations.ApiStatus;

/** Stepper parts. Example: {@code Theme.builder().style(StepperPart.LABEL, (s, st) -> s.radius(0)).build()}.
 * @since 7.15.0 */
@ApiStatus.Experimental
public enum StepperPart implements Part<ControlState> { LABEL, DECREASE, VALUE, INCREASE }
