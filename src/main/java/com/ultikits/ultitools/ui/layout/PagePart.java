package com.ultikits.ultitools.ui.layout;

import org.jetbrains.annotations.ApiStatus;

/** Page parts. Example: {@code Theme.builder().style(PagePart.PREVIOUS, (s, st) -> s.radius(0)).build()}.
 * @since 7.15.0 */
@ApiStatus.Experimental
public enum PagePart implements Part<ControlState> { PREVIOUS, COUNTER, NEXT }
