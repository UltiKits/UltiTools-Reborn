package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import org.jetbrains.annotations.ApiStatus;

/** Page slots. TITLE and LEAVE receive their original text. PLATE receives the page title.
 * Example: {@code builder.style(LayoutPart.TITLE, (s, title) -> s.bold(false))}.
 * @since 7.15.0 */
@ApiStatus.Experimental
public enum LayoutPart implements Part<Text> { TITLE, LEAVE, PLATE }
