package com.ultikits.ultitools.interfaces.impl.data;

import java.util.function.Supplier;

import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.interfaces.DataOperator.ModifyResult;

/** The retry limit that every built-in {@code DataOperator#modify} shares. */
@ApiStatus.Internal
public final class ModifyAttempts {

    /** Each lost attempt means that another writer succeeded, so a longer run is not a stuck row. */
    static final int LIMIT = 10;

    private ModifyAttempts() {
        // Static rule only; not instantiated.
    }

    /**
     * Runs {@code attempt} until it does not end in {@link ModifyResult#CONTENDED}, or the limit is
     * reached. An active transaction gets one attempt: its later reads can return the same snapshot.
     *
     * @param inTransaction whether the calling thread is in a transaction of this store
     * @param attempt       one read, change and conditional write
     * @return the last attempt's result
     */
    public static ModifyResult run(boolean inTransaction, Supplier<ModifyResult> attempt) {
        ModifyResult result = attempt.get();
        for (int made = 1; result == ModifyResult.CONTENDED && !inTransaction && made < LIMIT; made++) {
            result = attempt.get();
        }
        return result;
    }
}
