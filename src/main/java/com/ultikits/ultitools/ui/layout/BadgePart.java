package com.ultikits.ultitools.ui.layout;

import org.jetbrains.annotations.ApiStatus;

/** Named parts of {@link Badge}. Include a default branch for future additions.
 * Example: {@code BadgePart.BODY}.
 * @since 7.15.0 */
@ApiStatus.Experimental
public enum BadgePart implements Part<ControlState> { BODY, LABEL }
