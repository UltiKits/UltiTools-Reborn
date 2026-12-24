package com.ultikits.ultitools.entities;

import java.util.function.Predicate;

import com.ultikits.ultitools.interfaces.DataOperator;

/**
 * What {@link DataOperator#modify(Object, Predicate)} did.
 *
 * @since 7.10.0
 */
public enum ModifyResult {
    /** The changed row was written. */
    WRITTEN,
    /** The function returned {@code false}, so nothing was written. */
    UNCHANGED,
    /** No row has this id, so nothing was written. */
    MISSING,
    /** Other writers kept changing the row, so nothing was written. */
    CONTENDED
}
