package com.ultikits.ultitools.manager;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;

import org.jetbrains.annotations.ApiStatus;

/** Records the inverse operations for a plugin registration. */
@ApiStatus.Internal
final class RegistrationLedger {

    private record Undo(Runnable rollback, Runnable detach) {}

    private final Deque<Undo> reverseOperations = new ArrayDeque<>();

    void push(Runnable reverseOperation) {
        push(reverseOperation, reverseOperation);
    }

    void push(Runnable rollback, Runnable detach) {
        reverseOperations.push(new Undo(rollback, detach));
    }

    void pushForRollback(Runnable operation) {
        push(operation, null);
    }

    void pushForDetach(Runnable operation) {
        push(null, operation);
    }

    /** Discard rollback-only references once attachment has succeeded. */
    void commit() {
        int pending = reverseOperations.size();
        for (int index = 0; index < pending; index++) {
            Runnable detach = reverseOperations.removeFirst().detach();
            if (detach != null) {
                reverseOperations.addLast(new Undo(null, detach));
            }
        }
    }

    /**
     * Drains the ledger in reverse order, preserving the original failure as the primary cause.
     */
    void unwind(Throwable cause) {
        unwind(cause, false);
    }

    Throwable unwind(Throwable cause, boolean detaching) {
        Objects.requireNonNull(cause);
        Throwable first = null;
        Undo undo;
        while ((undo = reverseOperations.pollFirst()) != null) {
            var operation = detaching ? undo.detach() : undo.rollback();
            if (operation != null) {
                Throwable failure = attempt(cause, operation);
                if (first == null) {
                    first = failure;
                }
            }
        }
        return first;
    }

    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    static Throwable attempt(Throwable summary, Runnable operation) {
        try {
            operation.run();
            return null;
        } catch (Throwable failure) {
            if (summary != failure) {
                summary.addSuppressed(failure);
            }
            return failure;
        }
    }
}
