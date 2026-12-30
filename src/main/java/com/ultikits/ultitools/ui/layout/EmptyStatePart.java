package com.ultikits.ultitools.ui.layout;

import org.jetbrains.annotations.ApiStatus;

/** Named parts of {@link EmptyState}. Include a default branch for future additions.
 * Example: {@code EmptyStatePart.BODY}.
 * @since 7.15.0 */
@ApiStatus.Experimental
public enum EmptyStatePart implements Part<ControlState> { BODY, ICON, TITLE, DESCRIPTION, ACTION }
