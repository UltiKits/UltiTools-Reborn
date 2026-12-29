package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import org.jetbrains.annotations.ApiStatus;

/** textColor tints the animation. Example: {@code SkeletonPart.SHIMMER}.
 * Include a {@code default} branch in switches to handle future parts.
 * @since 7.15.0 */
@ApiStatus.Experimental
public enum SkeletonPart implements Part<ItemState<Text>> { SHIMMER }
