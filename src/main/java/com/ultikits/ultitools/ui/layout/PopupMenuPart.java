package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import org.jetbrains.annotations.ApiStatus;

/** Layout controls the trigger. PANEL and OPTION are available while open. Example: {@code PopupMenuPart.TRIGGER}.
 * @since 7.15.0 */
@ApiStatus.Experimental
public enum PopupMenuPart implements Part<ItemState<Text>> { TRIGGER, LABEL, MARKER, PANEL, OPTION }
