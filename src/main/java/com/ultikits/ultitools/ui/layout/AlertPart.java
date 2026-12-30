package com.ultikits.ultitools.ui.layout;

import org.jetbrains.annotations.ApiStatus;

/** Named parts of {@link Alert}. Include a default branch for future additions.
 * Example: {@code AlertPart.BODY}.
 * @since 7.15.0 */
@ApiStatus.Experimental
public enum AlertPart implements Part<ControlState> { BODY, ICON, TITLE, DESCRIPTION, ACTION }
