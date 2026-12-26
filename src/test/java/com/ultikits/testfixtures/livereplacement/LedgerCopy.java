package com.ultikits.testfixtures.livereplacement;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/** Drives the stored rows of one copy of the ledger module, whichever class loader defined it. */
public interface LedgerCopy {
    /** What a test makes the copy do. Each part runs in the copy's own lifecycle callback. */
    record Script(Predicate<LedgerCopy> start, Consumer onUnregister, Consumer preDestroy) {
        /** Not {@code java.util.function.Consumer}, so that a test can throw checked exceptions. */
        @FunctionalInterface
        public interface Consumer {
            void accept(LedgerCopy copy) throws Exception;
        }
    }

    /** The trades of an account, or {@code null} without a row. */
    Integer trades(String id);

    /** Updates the account, or inserts it. */
    void save(String id, int trades);

    void delete(String id);

    /** Runs {@code work} in a transaction that reads the account first and adds one trade at the end. */
    void addTradeInTransaction(String id, Runnable work);

    /** Saves the account in a transaction and runs {@code beforeCommit} before it commits. */
    void saveInTransaction(String id, int trades, Runnable beforeCommit);

    /** Module code that the storage layer runs, whichever class loader defined it. */
    enum Hook {
        /** A Gson adapter of the next version reads a note. */
        READ_NOTE,
        /** The next version's archive class is initialized. */
        INITIALIZE_ARCHIVE,
        /** {@code onDelete} of an account. */
        DELETE_ACCOUNT;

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

    /** Deletes one account and saves another one with its trades, in one transaction. */
    void renameInTransaction(String from, String to);

    /** Reads the account, changes the entity and its list of tags, and stores the entity only if told to. */
    void changeEntity(String id, int trades, String tag, boolean update);

    /** The tags of an account. */
    List<String> tags(String id);

    /** Writes the note of an account. The next version of the module can only read a number. */
    void saveNote(String id, String note);

    /** Ids of the accounts that this copy knows but cannot read. */
    List<String> unreadable();

    /** The amount in a table that the module opens only when it is used, or {@code null}. */
    Integer archived(String id);

    void archive(String id, int amount);

    /** Archives the amount unless the row exists, and returns the stored one. */
    int archiveIfAbsent(String id, int amount);

    /** Writes both tables in one transaction. */
    void saveAndArchiveInTransaction(String id, int trades, int amount);

    /** Takes a seat. No two rows can hold the same place. */
    void takeSeat(String id, String place);

    /** Moves a seat to another place. */
    void moveSeat(String id, String place);

    /** Exchanges the places of two seats in one transaction. */
    void swapSeats(String first, String second);

    /** The place of a seat, or {@code null}. */
    String seat(String id);

    /** The account's trades read through a second entity class for the same table. */
    Integer tradesInOtherView(String id);
}
