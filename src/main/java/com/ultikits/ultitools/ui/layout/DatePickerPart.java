package com.ultikits.ultitools.ui.layout;

import java.time.LocalDate;
import org.jetbrains.annotations.ApiStatus;

/** Layout receives all weekdays and all days as two grids. Weekdays use their first occurrence. Example: {@code DatePickerPart.PREVIOUS}.
 * @since 7.15.0 */
@ApiStatus.Experimental
public enum DatePickerPart implements Part<ItemState<LocalDate>> { PREVIOUS, TITLE, NEXT, WEEKDAY, DAY }
