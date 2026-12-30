package com.ultikits.ultitools.ui.layout;

import org.jetbrains.annotations.ApiStatus;

/** Named parts of {@link Card}. Include a default branch for future additions.
 * Example: {@code CardPart.BODY}.
 * @since 7.15.0 */
@ApiStatus.Experimental
public enum CardPart implements Part<ControlState> { BODY, TITLE, DESCRIPTION, CONTENT, FOOTER }
