package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import org.jetbrains.annotations.ApiStatus;

/** Use square content from 8 through 162 pixels. textColor tints the animation. Example: {@code SpinnerPart.INDICATOR}.
 * Include a {@code default} branch in switches to handle future parts.
 * @since 7.15.0 */
@ApiStatus.Experimental
public enum SpinnerPart implements Part<ItemState<Text>> { INDICATOR }
