package com.ultikits.ultitools.interfaces.impl.data.mysql;

import com.zaxxer.hikari.HikariDataSource;
import lombok.experimental.Delegate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLTransientConnectionException;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** One outage window per MySQL pool. Only acquisition participates, never statement execution. */
final class MysqlAcquisitionGuard implements DataSource {
    @Delegate
    private final DataSource pool;
    private final long cooldownNanos;
    private final LongSupplier clock;

    private int failures;
    private long openedAt;
    private boolean probing;
    private long generation;

    MysqlAcquisitionGuard(DataSource pool, long cooldownMillis, LongSupplier clock) {
        this.pool = pool;
        this.cooldownNanos = TimeUnit.MILLISECONDS.toNanos(cooldownMillis);
        this.clock = clock;
    }

    @Override
    public Connection getConnection() throws SQLException {
        if (cooldownNanos <= 0) {
            return pool.getConnection();
        }
        long attempt = begin();
        boolean acquired = false;
        boolean disconnected = false;
        try {
            // Never hold the monitor while waiting for Hikari, including during recovery.
            Connection connection = pool.getConnection();
            acquired = true;
            return connection;
        } catch (SQLTransientConnectionException e) {
            disconnected = e.getSQLState() != null ? e.getSQLState().startsWith("08")
                    : e.getCause() != null || !hasPooledConnections();
            throw e;
        } catch (SQLNonTransientConnectionException e) {
            disconnected = e.getSQLState() == null || e.getSQLState().startsWith("08");
            throw e;
        } catch (SQLException e) {
            disconnected = e.getSQLState() != null && e.getSQLState().startsWith("08");
            throw e;
        } finally {
            finish(attempt, acquired, disconnected);
        }
    }

    // Hikari can time out without a driver failure when every connection is on loan.
    private boolean hasPooledConnections() {
        if (pool instanceof HikariDataSource hikari) {
            var stats = hikari.getHikariPoolMXBean();
            return stats != null && stats.getTotalConnections() > 0;
        }
        return false;
    }

    private synchronized long begin() throws SQLException {
        if (failures >= 2) {
            if (probing || clock.getAsLong() - openedAt < cooldownNanos) {
                throw new SQLTransientConnectionException("MySQL connection acquisition is cooling down", "08001");
            }
            probing = true;
        }
        return generation;
    }

    private synchronized void finish(long attempt, boolean acquired, boolean disconnected) {
        // Older in-flight requests must not close or extend a newer outage window.
        if (attempt != generation) {
            return;
        }
        // An interrupted or otherwise inconclusive probe cannot establish recovery.
        if (acquired || (!probing && !disconnected)) {
            failures = 0;
        } else if (probing || ++failures >= 2) {
            failures = 2;
            generation++;
            openedAt = clock.getAsLong();
        }
        probing = false;
    }
}
