package com.ultikits.ultitools.ui.layout;

import org.jetbrains.annotations.ApiStatus;

/** Named parts of {@link Accordion}. Include a default branch for future additions.
 * Example: {@code AccordionPart.HEADER}.
 * @since 7.15.0 */
@ApiStatus.Experimental
public enum AccordionPart implements Part<ItemState<GroupItem<?>>> { HEADER, MARKER, LABEL, CONTENT }
