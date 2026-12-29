package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import org.jetbrains.annotations.ApiStatus;

/** The client displays the supplied hint. The anchor can be replaced. Example: {@code TooltipPart.CONTENT}.
 * @since 7.15.0 */
@ApiStatus.Experimental
public enum TooltipPart implements Part<ItemState<Text>> { CONTENT }
