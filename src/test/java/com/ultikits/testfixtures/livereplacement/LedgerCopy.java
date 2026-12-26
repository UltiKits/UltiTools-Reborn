package com.ultikits.testfixtures.livereplacement;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * Drives the stored rows of one copy of the ledger module, whichever class loader defined it. A version implements
 * what a test asks of it.
 */
public interface LedgerCopy {
    /** What a test makes the copy do. Each part runs in the copy's own lifecycle callback. */
    record Script(Predicate<LedgerCopy> start, Consumer onUnregister, Consumer preDestroy) {
        /** Not {@code java.util.function.Consumer}, so that a test can throw checked exceptions. */
        @FunctionalInterface
        public interface Consumer {
            void accept(LedgerCopy copy) throws Exception;
        }
    }

    /** Module code that the storage layer runs, whichever class loader defined it. */
    enum Hook {
        /** A Gson adapter of the reformatted version reads a note. */
        READ_NOTE,
        /** The reformatted version's archive class is initialized. */
        INITIALIZE_ARCHIVE;

        private static final Map<Hook, Runnable> ACTIONS = new ConcurrentHashMap<>();

        public void does(Runnable action) {
            ACTIONS.put(this, action);
        }

        public void run() {
            ACTIONS.getOrDefault(this, () -> { /* Nothing by default. */ }).run();
        }

        public static void reset() {
            ACTIONS.clear();
        }
    }

    /** The trades of an account, or {@code null} without a row. */
    Integer trades(String id);

    /** Stores the whole account with these trades: updates it, or inserts it. */
    void save(String id, int trades);

    void delete(String id);

    default void deleteInTransaction(String id) {
        throw new UnsupportedOperationException();
    }

    /** Ids of the accounts that this copy knows but cannot read. */
    List<String> unreadable();

    /** The account as this copy reads it now. */
    default Object hold(String id) {
        throw new UnsupportedOperationException();
    }

    /** Stores an account that {@link #hold} returned earlier, with these trades. */
    default void saveHeld(Object account, int trades) {
        throw new UnsupportedOperationException();
    }

    /** Updates the one column. */
    default void updateTrades(String id, int trades) {
        throw new UnsupportedOperationException();
    }

    /** Saves the account in a transaction and runs {@code beforeCommit} before it commits. */
    default void saveInTransaction(String id, int trades, Runnable beforeCommit) {
        throw new UnsupportedOperationException();
    }

    /** Adds one trade in a transaction that reads the account first. */
    default void addTradeInTransaction(String id) {
        throw new UnsupportedOperationException();
    }

    /** Adds one trade with {@code modify}, however often another writer comes first. */
    default void addTradeWithModify(String id) {
        throw new UnsupportedOperationException();
    }

    /** Deletes the account and inserts one with the same id and trades, in one transaction. */
    default void replaceInTransaction(String id) {
        throw new UnsupportedOperationException();
    }

    /** Writes the note of an account. The reformatted version of the module can only read a number. */
    default void saveNote(String id, String note) {
        throw new UnsupportedOperationException();
    }

    /** A field that only the extended version has. */
    default Integer coins(String id) {
        throw new UnsupportedOperationException();
    }

    default void saveCoins(String id, int coins) {
        throw new UnsupportedOperationException();
    }

    /** The name of the account's grade. The extended version knows one grade more. */
    default String grade(String id) {
        throw new UnsupportedOperationException();
    }

    default void saveGrade(String id, String grade) {
        throw new UnsupportedOperationException();
    }

    /** Stores the account exactly as this copy reads it. */
    default void saveUnchanged(String id) {
        throw new UnsupportedOperationException();
    }

    /** The lives that a version with another default value reads. */
    default Integer livesInLaterVersion(String id) {
        throw new UnsupportedOperationException();
    }

    /** The amount in a table that the module opens only when it is used, or {@code null}. */
    default Integer archived(String id) {
        throw new UnsupportedOperationException();
    }

    default void archive(String id, int amount) {
        throw new UnsupportedOperationException();
    }

    /** Archives the amount unless the row exists, and returns the stored one. */
    default int archiveIfAbsent(String id, int amount) {
        throw new UnsupportedOperationException();
    }

    /** The account's trades read through a second entity class for the same table. */
    default Integer tradesInOtherView(String id) {
        throw new UnsupportedOperationException();
    }

    /** Writes a field that only the second entity class has, and trades that both have. */
    default void saveInOtherView(String id, int trades, String remark) {
        throw new UnsupportedOperationException();
    }

    default String remark(String id) {
        throw new UnsupportedOperationException();
    }
}
