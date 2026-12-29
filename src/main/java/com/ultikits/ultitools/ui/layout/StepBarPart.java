package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import org.jetbrains.annotations.ApiStatus;

/** Layout runs for each step. Column is its index. Example: {@code StepBarPart.TRACK}.
 * @since 7.15.0 */
@ApiStatus.Experimental
public enum StepBarPart implements Part<ItemState<Text>> { TRACK, LABEL, STEP }
