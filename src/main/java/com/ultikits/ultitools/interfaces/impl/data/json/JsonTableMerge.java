package com.ultikits.ultitools.interfaces.impl.data.json;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import java.util.stream.Collectors;

import com.ultikits.ultitools.exceptions.DataAccessException;

/**
 * One table that an older and a newer copy of a module both have open while the newer one replaces the older one, each
 * with entity classes from its own class loader. Until the replacement ends, neither sees what the other one stores.
 * Then the two are merged like two branches, from the rows both had when the newer copy opened the table: a change that
 * only one copy made is kept, and of a row that both changed the copy that stays keeps its own value. A row that was
 * stored again with the same content is not changed.
 * <p>
 * The snapshots hold references only, because a stored row is never changed in place.
 */
final class JsonTableMerge {
    private static final Logger LOGGER = Logger.getLogger(JsonTableMerge.class.getName());

    private final Side older;
    private final Side newer;

    /** An operator, with the rows it had when the newer copy opened the table. */
    private record Side(SimpleJsonDataOperator<?> operator, Map<Object, ?> opened) {
        /** Every row that was stored or deleted since then, each with whether its content differs. */
        @SuppressWarnings("PMD.CompareObjectsWithEquals") // Identity: every write replaces the instance.
        Map<Object, Boolean> changes(Map<Object, ?> now) {
            Map<Object, Boolean> changes = new HashMap<>();
            operator.dirtyKeys().forEach(key -> changes.put(key, false));
            Set<Object> keys = new HashSet<>(opened.keySet());
            keys.addAll(now.keySet());
            keys.stream().filter(key -> now.get(key) != opened.get(key)).forEach(key ->
                    changes.put(key, !entry(key, now).equals(entry(key, opened))));
            return changes;
        }

        JsonJournal.Entry entry(Object key, Map<Object, ?> rows) {
            return operator.checkpointEntry(key, rows.get(key));
        }
    }

    /** What the end of a replacement does with the rows of a table. */
    static final class Plan {
        /** Rows that the operator that stays stores again, because the file can hold the other one's value. */
        final Set<Object> own = new HashSet<>();
        /** Rows it takes from the other operator, with the content of their files. */
        final Map<Object, JsonJournal.Entry> taken = new HashMap<>();
        /** Files to write without a change of its rows. */
        final List<JsonJournal.Entry> written = new ArrayList<>();
        /** Changes of the other operator that are lost. */
        final Set<Object> overruled = new HashSet<>();
        /** Taken rows that it cannot read. */
        final Set<Object> unreadable = new HashSet<>();
    }

    /**
     * @param olderRows the older copy's rows, exactly those in the files that {@code newer} has just read
     * @param newer     an operator that nobody else has yet
     */
    JsonTableMerge(SimpleJsonDataOperator<?> older, Map<Object, ?> olderRows, SimpleJsonDataOperator<?> newer) {
        this.older = new Side(older, olderRows);
        this.newer = new Side(newer, newer.rows());
    }

    /** Merges the tables once the older copy, which does not stay, is retired. */
    void settle() {
        JsonLockTable locks = newer.operator.lockTable();
        boolean locked = true;
        try {
            locks.acquire(newer.operator, locks.defaultDeadlineNanos());
        } catch (DataAccessException busy) {
            locked = false;
        }
        try {
            settle(newer, older, locked);
        } finally {
            if (locked) {
                locks.release(newer.operator);
            }
        }
    }

    private static void settle(Side stays, Side leaves, boolean locked) {
        Map<Object, ?> now = stays.operator.rows();
        Map<Object, ?> left = leaves.operator.rows();
        Map<Object, Boolean> kept = stays.changes(now);
        Plan plan = new Plan();
        kept.keySet().stream().filter(kept::get).forEach(plan.own::add);
        leaves.changes(left).forEach((key, changed) -> {
            if (plan.own.contains(key)) {
                if (changed) {
                    plan.overruled.add(key);
                }
            } else if (changed) {
                plan.taken.put(key, leaves.entry(key, left));
            } else if (!stays.operator.dirtyKeys().contains(key)) {
                plan.written.add(leaves.entry(key, left));
            }
        });
        stays.operator.takeOver(leaves.operator, plan, now, locked);
        warn(stays, plan.overruled, "changes of the replaced module copy are dropped, because the new copy has changed"
                + " the same rows or uses their unique values");
        warn(stays, plan.unreadable, "the module cannot read these rows of the other copy, or a transaction had the"
                + " table locked; the rows are in their files and are not overwritten");
    }

    private static void warn(Side stays, Set<Object> keys, String what) {
        if (!keys.isEmpty()) {
            LOGGER.warning("JSON table '" + stays.operator.tableName() + "': " + what + ": "
                    + keys.stream().map(Object::toString).sorted().collect(Collectors.joining(", ")));
        }
    }
}
