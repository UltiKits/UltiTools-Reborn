package com.ultikits.ultitools.ui.layout;

import org.jetbrains.annotations.ApiStatus;

/** Radio parts. Example: {@code Theme.builder().style(RadioPart.BODY, (s, st) -> s.radius(0)).build()}.
 * @since 7.15.0 */
@ApiStatus.Experimental
public enum RadioPart implements Part<ControlState> { BODY, MARK, LABEL }
