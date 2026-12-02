package com.ultikits.ultitools.manager;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Objects;

import org.jetbrains.annotations.ApiStatus;

/** Records the inverse operations for a plugin registration. */
@ApiStatus.Internal
final class RegistrationLedger {

    private record Undo(String step, Runnable rollback, Runnable detach) {}

    private final Deque<Undo> reverseOperations;
    private final String step;

    RegistrationLedger() {
        this(new ArrayDeque<>(), "reverse registration");
    }

    private RegistrationLedger(Deque<Undo> reverseOperations, String step) {
        this.reverseOperations = reverseOperations;
        this.step = step;
    }

    RegistrationLedger forStep(String step) {
        return new RegistrationLedger(reverseOperations, step);
    }

    void push(Runnable reverseOperation) {
        push(step, reverseOperation);
    }

    void push(String step, Runnable reverseOperation) {
        push(step, reverseOperation, reverseOperation);
    }

    void push(String step, Runnable rollback, Runnable detach) {
        reverseOperations.push(new Undo(Objects.requireNonNull(step), rollback, detach));
    }

    void pushForRollback(Runnable operation) {
        reverseOperations.push(new Undo(null, operation, null));
    }

    void pushForDetach(String step, Runnable operation) {
        push(step, null, operation);
    }

    /** Discard rollback-only references once attachment has succeeded. */
    void commit() {
        int pending = reverseOperations.size();
        for (int index = 0; index < pending; index++) {
            Undo undo = reverseOperations.removeFirst();
            if (undo.detach() != null) {
                reverseOperations.addLast(new Undo(undo.step(), null, undo.detach()));
            }
        }
    }

    /**
     * Drains the ledger in reverse order, preserving the original failure as the primary cause.
     */
    void unwind(Throwable cause) {
        unwind(cause, null);
    }

    Throwable unwind(Throwable cause, List<String> failedDetachSteps) {
        Objects.requireNonNull(cause);
        boolean detaching = failedDetachSteps != null;
        Throwable first = null;
        Undo undo;
        while ((undo = reverseOperations.pollFirst()) != null) {
            var operation = detaching ? undo.detach() : undo.rollback();
            if (operation != null) {
                Throwable failure = attempt(cause, operation);
                if (failure != null && detaching) {
                    failedDetachSteps.add(undo.step());
                }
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
