package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

class RegistrationLedgerTest {

    @Test
    void unwindsInReverseRegistrationOrderOnlyOnce() {
        RegistrationLedger ledger = new RegistrationLedger();
        List<String> cleanup = new ArrayList<>();
        ledger.push("first", () -> cleanup.add("first"));
        ledger.push("second", () -> cleanup.add("second"));
        ledger.push("third", () -> cleanup.add("third"));
        Throwable cause = new IllegalStateException("attach failed");

        ledger.unwind(cause);
        ledger.unwind(cause);

        assertThat(cleanup).containsExactly("third", "second", "first");
        assertThat(cause.getSuppressed()).isEmpty();
    }

    @Test
    void isolatesCleanupFailuresAndAttachesThemInUnwindOrder() {
        RegistrationLedger ledger = new RegistrationLedger();
        List<String> cleanup = new ArrayList<>();
        var cause = new IllegalStateException("attach failed");
        var first = new IllegalArgumentException("first cleanup failed");
        var last = new AssertionError("last cleanup failed");
        ledger.push("first", () -> { throw first; });
        ledger.push("reached", () -> cleanup.add("reached"));
        ledger.push("last", () -> { throw last; });

        ledger.unwind(cause);

        assertThat(cleanup).containsExactly("reached");
        assertThat(cause.getSuppressed()).containsExactly(last, first);
    }

    @Test
    void continuesWhenAReverseOperationRethrowsTheOriginalFailure() {
        RegistrationLedger ledger = new RegistrationLedger();
        List<String> cleanup = new ArrayList<>();
        var cause = new IllegalStateException("attach failed");
        ledger.push("remaining", () -> cleanup.add("remaining"));
        ledger.push("cause", () -> { throw cause; });

        ledger.unwind(cause);

        assertThat(cleanup).containsExactly("remaining");
        assertThat(cause.getSuppressed()).isEmpty();
    }

    @Test
    void attachesDistinctCleanupFailureEvenWhenItEqualsTheCause() {
        RegistrationLedger ledger = new RegistrationLedger();
        var cause = new EqualFailure();
        var cleanupFailure = new EqualFailure();
        ledger.push("cleanup", () -> { throw cleanupFailure; });

        ledger.unwind(cause);

        assertThat(cause.getSuppressed()).singleElement().isSameAs(cleanupFailure);
    }

    private static final class EqualFailure extends RuntimeException {
        @Override
        public boolean equals(Object other) {
            return other instanceof EqualFailure;
        }

        @Override
        public int hashCode() {
            return EqualFailure.class.hashCode();
        }
    }
}
