package com.ultikits.ultitools.ui.layout;

import org.jetbrains.annotations.ApiStatus;

/** Checkbox parts. Example: {@code Theme.builder().style(CheckboxPart.MARK, (s, st) -> s.radius(0)).build()}.
 * @since 7.15.0 */
@ApiStatus.Experimental
public enum CheckboxPart implements Part<ControlState> { MARK, LABEL }
