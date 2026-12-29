package com.ultikits.ultitools.ui.layout;

import org.jetbrains.annotations.ApiStatus;

/** Button parts. Example: {@code Theme.builder().style(ButtonPart.BODY, (s, st) -> s.radius(0)).build()}.
 * Include a {@code default} branch in switches to handle future parts.
 * @since 7.15.0 */
@ApiStatus.Experimental
public enum ButtonPart implements Part<ControlState> { BODY, LABEL }
