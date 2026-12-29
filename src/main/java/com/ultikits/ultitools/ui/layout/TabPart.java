package com.ultikits.ultitools.ui.layout;

import org.jetbrains.annotations.ApiStatus;

/** Tab parts. Example: {@code Theme.builder().style(TabPart.BODY, (s, st) -> s.radius(0)).build()}.
 * @since 7.15.0 */
@ApiStatus.Experimental
public enum TabPart implements Part<ControlState> { BODY, LABEL }
