package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import org.jetbrains.annotations.ApiStatus;

/** Layout runs once per card, including when in a list. Example: {@code SelectCardPart.CARD}.
 * Include a {@code default} branch in switches to handle future parts.
 * @since 7.15.0 */
@ApiStatus.Experimental
public enum SelectCardPart implements Part<ItemState<Text>> { CARD, LEADING, LABEL, DETAIL, TRAILING }
