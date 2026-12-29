package com.ultikits.ultitools.ui.layout;

import org.jetbrains.annotations.ApiStatus;

/** Layout runs per visible row. Column reports depth. Example: {@code TreeListPart.ROW}.
 * Include a {@code default} branch in switches to handle future parts.
 * @since 7.15.0 */
@ApiStatus.Experimental
public enum TreeListPart implements Part<ItemState<TreeList.Entry<?>>> { ROW, SELECTION, EXPANDER, LABEL }
