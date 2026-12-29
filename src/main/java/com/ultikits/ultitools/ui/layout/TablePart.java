package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import org.jetbrains.annotations.ApiStatus;

/** Layout receives the header row and either all data rows or the empty message. Example: {@code TablePart.HEADER}.
 * @since 7.15.0 */
@ApiStatus.Experimental
public enum TablePart implements Part<ItemState<Text>> { HEADER, ROW, CELL, EMPTY }
