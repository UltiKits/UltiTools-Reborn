package com.ultikits.ultitools.ui.dialog;

import com.ultikits.ultitools.text.Messages;
import java.util.function.LongSupplier;
import java.util.logging.Logger;

/** Supplies a controllable monotonic clock to page tests outside the dialog package. */
public final class ClockedDialogs {
    private ClockedDialogs() { }

    public static DialogBackend create(Messages messages, DialogPresenter presenter, Logger logger,
                                       String owner, LongSupplier nanoTime) {
        return new DialogBackend(messages, presenter, logger, ignored -> owner, nanoTime);
    }
}
