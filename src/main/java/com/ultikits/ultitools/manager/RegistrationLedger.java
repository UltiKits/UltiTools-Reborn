package com.ultikits.ultitools.manager;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;

import org.jetbrains.annotations.ApiStatus;

/** Records the inverse operations for a plugin registration. */
@ApiStatus.Internal
final class RegistrationLedger {

    private final Deque<Runnable> reverseOperations = new ArrayDeque<>();

    void push(Runnable reverseOperation) {
        reverseOperations.push(reverseOperation);
    }

    /**
     * Drains the ledger in reverse order, preserving the original failure as the primary cause.
     * If an operation rethrows that failure, {@link Throwable#addSuppressed(Throwable)} rejects
     * the self-suppression and the ledger continues unwinding.
     */
    void unwind(Throwable cause) {
        Objects.requireNonNull(cause);
        Runnable operation;
        while ((operation = reverseOperations.pollFirst()) != null) {
            try {
                operation.run();
            } catch (Throwable cleanupFailure) {
                try {
                    cause.addSuppressed(cleanupFailure);
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
    }
}
