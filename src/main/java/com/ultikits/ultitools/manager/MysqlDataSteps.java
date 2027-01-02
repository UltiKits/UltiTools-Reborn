package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.compat.ScopedValue;
import com.ultikits.ultitools.exceptions.CommitOutcomeUnknownException;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataOperator;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Locale;
import java.util.logging.Logger;
import javax.sql.DataSource;

record MysqlDataSteps(DataStepRunner plan, DataSource pool) {
    private static final Logger LOG = Logger.getLogger(MysqlDataSteps.class.getName());
    // By table, not by host: a host under another name has no history here but would convert the same rows.
    private static final String KEY = "SHA2(CONCAT(DATABASE(), ':', ?), 256)";

    int probe() {
        boolean found = false;
        try (var db = connect()) {
            found = exists(db, StepRecord.TABLE);
            return found ? plan.prefix(db, true) : 0;
        } catch (SQLException failure) {
            if (found || !plan.steps().isEmpty()) {
                throw new IllegalStateException("Cannot read data steps for " + plan.owner(), failure);
            }
            LOG.warning("Could not check for data step history for " + plan.owner() + ": " + failure.getMessage());
            return 0;
        }
    }

    private Connection connect() throws SQLException {
        if (pool == null) {
            throw new SQLException("MySQL pool unavailable");
        }
        return pool.getConnection();
    }

    void apply(int done) {
        LOG.warning("Back up MySQL manually before data steps for " + plan.owner() + ". No local copy is made.");
        for (int position = done + 1; position <= plan.steps().size(); position++) {
            try {
                locked(position, false);
            } catch (CommitOutcomeUnknownException lost) {
                confirm(position, lost);
            } catch (Exception failure) {
                throw new IllegalStateException(plan.owner() + " stopped at MySQL data step "
                        + plan.steps().get(position - 1).id + ". Fix the cause and restart. " + failure.getMessage(), failure);
            }
        }
    }

    private void confirm(int position, CommitOutcomeUnknownException lost) {
        boolean saved;
        try {
            saved = locked(position, true);
        } catch (Exception unavailable) {
            lost.addSuppressed(unavailable);
            throw new CommitOutcomeUnknownException(plan.owner() + " step " + position + " outcome unknown", lost);
        }
        if (!saved) {
            throw new IllegalStateException(plan.owner() + " step " + position + " not committed. Restart to retry.", lost);
        }
        LOG.info(plan.owner() + " confirmed MySQL data step " + position + " after a lost commit reply");
    }

    private boolean locked(int position, boolean verifyOnly) throws Exception {
        var step = plan.steps().get(position - 1);
        try (var db = connect()) {
            boolean released = false;
            try {
                lock(db.prepareStatement("SELECT GET_LOCK(" + KEY + ", 10)"), step.table, true);
                boolean history = exists(db, StepRecord.TABLE);
                int done = history ? plan.prefix(db, true) : 0;
                if (!verifyOnly && done < position) {
                    if (done != position - 1) {
                        throw new IllegalStateException("Data step history changed");
                    }
                    if (history) {
                        refuseOtherOwner(db, position);
                    }
                    convert(db, step, position);
                }
                lock(db.prepareStatement("SELECT RELEASE_LOCK(" + KEY + ")"), step.table, false);
                released = true;
                return done >= position;
            } finally {
                if (!released) {
                    DataSourceTransactionManager.discardConnection(pool, db);
                }
            }
        }
    }

    /** Checks every pending step, so that none runs if a later one would repeat another owner's conversion. */
    private void refuseOtherOwner(Connection db, int position) throws SQLException {
        for (var step : plan.steps().subList(position - 1, plan.steps().size())) {
            if (!exists(db, step.table)) {
                continue; // Nothing to overwrite.
            }
            try (var query = db.prepareStatement("SELECT owner FROM " + StepRecord.TABLE + " WHERE table_name = ?"
                    + " AND step_id = ? AND CAST(owner AS BINARY) <> CAST(? AS BINARY)"
                    + " AND (@@lower_case_table_names <> 0 OR CAST(table_name AS BINARY) = CAST(? AS BINARY)) LIMIT 1")) {
                query.setString(1, step.table);
                query.setString(2, step.id);
                query.setString(3, plan.owner());
                query.setString(4, step.table);
                try (var row = query.executeQuery()) {
                    if (row.next()) {
                        throw new IllegalStateException("Data step " + step.id + " on table '" + step.table
                                + "' is already recorded by " + row.getString(1) + ". Running it again as " + plan.owner()
                                + " would overwrite current values, so this step changed no data. Server owners: reinstall the"
                                + " version that uses the recorded name. Authors: after publishing steps, keep the same"
                                + " name and do not turn a module into an external plugin or back.");
                    }
                }
            }
        }
    }

    private void lock(java.sql.PreparedStatement call, String table, boolean acquire) throws SQLException {
        try (call) {
            call.setString(1, table.toLowerCase(Locale.ROOT));
            try (var result = call.executeQuery()) {
                if (result.next()) {
                    int status = result.getInt(1);
                    if (status == 1) {
                        return;
                    }
                    if (acquire && status == 0 && !result.wasNull()) {
                        throw new SQLException("Another server is converting data for table '" + table
                                + "'. Restart this server after the conversion finishes.");
                    }
                }
                throw new SQLException("Could not acquire or release MySQL data step lock for " + plan.owner());
            }
        }
    }

    private <O extends BaseDataEntity<String>, N extends BaseDataEntity<String>> void convert(
            Connection db, DataConversion<O, N> step, int position) throws Exception {
        var pinned = MysqlDataOperator.pinnedSession(pool, db);
        // MySQL implicitly commits DDL. Finish schema work before starting the row transaction.
        // Two hosts that create this table at once can deadlock, and they can hold different conversion locks.
        lock(db.prepareStatement("SELECT GET_LOCK(" + KEY + ", 10)"), StepRecord.TABLE, true);
        var records = view(pinned, StepRecord.class);
        lock(db.prepareStatement("SELECT RELEASE_LOCK(" + KEY + ")"), StepRecord.TABLE, false);
        requireInnoDB(db, StepRecord.TABLE);
        boolean present = exists(db, step.table);
        if (present) {
            requireInnoDB(db, step.table);
            DataStepRunner.checkSource(db, step);
        }
        var from = present ? view(pinned, step.from) : null;
        var to = present ? view(pinned, step.to) : null;
        records.setTransactionManager(new DataSourceTransactionManager(pinned));
        var counts = records.writeTransaction(() -> {
            var result = present ? step.apply(from, to, DataStepRunner.checkSource(db, step), db)
                    : new DataConversion.Counts(0, 0);
            records.insert(new StepRecord(plan.owner(), position, step));
            if (plan.prefix(db, true) != position) {
                throw new IllegalStateException("Missing completion record");
            }
            return result;
        });
        LOG.info(plan.owner() + " completed MySQL data step " + step.id + " " + counts);
    }

    private static <T extends BaseDataEntity<String>> MysqlDataOperator<T> view(DataSource session, Class<T> type) {
        return ScopedValue.where(DataScope.STEP_VIEW, type).call(() -> new MysqlDataOperator<>(session, type));
    }

    private static boolean exists(Connection db, String table) throws SQLException {
        // Only the no-such-table error proves absence. Metadata can hide inaccessible tables.
        try (var query = db.createStatement()) {
            query.execute("SELECT 1 FROM `" + table + "` LIMIT 0");
            return true;
        } catch (SQLException e) {
            if (e.getErrorCode() == 1146) {
                return false;
            }
            throw e;
        }
    }

    private static void requireInnoDB(Connection db, String table) throws SQLException {
        try (var query = db.prepareStatement("SELECT ENGINE FROM information_schema.TABLES "
                + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ?")) {
            query.setString(1, table);
            try (var row = query.executeQuery()) {
                if (!row.next() || !"InnoDB".equalsIgnoreCase(row.getString(1)) || row.next()) {
                    throw new SQLException("Expected an InnoDB table at " + table);
                }
            }
        }
    }
}
