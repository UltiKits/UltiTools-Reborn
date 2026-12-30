package com.ultikits.ultitools.ui.layout;

import org.jetbrains.annotations.ApiStatus;

/** Named parts of {@link ButtonGroup}. Include a default branch for future additions.
 * Example: {@code ButtonGroupPart.BUTTON}.
 * @since 7.15.0 */
@ApiStatus.Experimental
public enum ButtonGroupPart implements Part<ItemState<GroupItem<?>>> { BUTTON, LABEL }
