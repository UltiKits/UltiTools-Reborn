package com.ultikits.ultitools.ui.layout;

import org.jetbrains.annotations.ApiStatus;

/** Named parts of {@link Separator}. Include a default branch for future additions.
 * Example: {@code SeparatorPart.LINE}.
 * @since 7.15.0 */
@ApiStatus.Experimental
public enum SeparatorPart implements Part<ControlState> { LINE, LABEL }
