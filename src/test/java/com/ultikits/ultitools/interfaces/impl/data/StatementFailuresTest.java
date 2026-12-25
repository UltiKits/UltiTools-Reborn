package com.ultikits.ultitools.interfaces.impl.data;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.SocketTimeoutException;
import java.sql.BatchUpdateException;
import java.sql.DataTruncation;
import java.sql.SQLDataException;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.SQLTimeoutException;
import java.sql.SQLTransactionRollbackException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.sqlite.SQLiteErrorCode;
import org.sqlite.SQLiteException;

/** What is left of a driver's error: standard type, SQLState, error code and schema names, but no value of a row. */
class StatementFailuresTest {
    /** In every value below, so that no part of a value can stay unnoticed. */
    static final String MARK = "kept-out-4711";
    /** Looks like the end of a driver's text, with a quote and a line break. */
    static final String VALUE = MARK + "'\n' for key '" + MARK;
    static final List<String> MISLEADING = List.of(VALUE, MARK + "' for column '" + MARK + "' at row 1",
            MARK + " for key 'x'", "x\n" + MARK + ")", "x (UNIQUE constraint failed: " + MARK, "no such table: " + MARK);

    /** Everything a log, a report or a caller can read from {@code failure}. */
    static String everythingIn(Throwable failure) {
        StringWriter text = new StringWriter();
        failure.printStackTrace(new PrintWriter(text, true));
        text.append(failure.toString());
        if (failure instanceof SQLException sql && sql.getNextException() != null) {
            text.append(everythingIn(sql.getNextException()));
        }
        if (failure.getCause() != null) {
            text.append(everythingIn(failure.getCause()));
        }
        for (Throwable suppressed : failure.getSuppressed()) {
            text.append(everythingIn(suppressed));
        }
        return text.toString();
    }

    /** The JDBC type a caller can check for, or the type of the SQLite driver, which is on the class path. */
    static Class<?> standardType(SQLException failure) {
        Class<?> type = failure.getClass();
        while (!"java.sql".equals(type.getPackageName()) && type != SQLiteException.class) {
            type = type.getSuperclass();
        }
        return type;
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
        "23000 | 1062 | Duplicate entry '%s' for key 'homes.owner' | 1062): for key 'homes.owner'",
        "HY000 | 1366 | Incorrect integer value: '%s' for column 'level' at row 3 | 1366): for column 'level' at row 3",
        "22001 | 1406 | Data truncation: Data too long for column 'note' at row 1 | 1406): Data too long for column 'note' at row 1",
        "22003 | 1264 | Data truncation: Out of range value for column 'level' at row 1 | Out of range value for column 'level'",
        "42000 | 1142 | INSERT command denied to user '%s'@'host' for table 'homes' | 1142): the account has no permission",
        "42000 | 1044 | Access denied for user '%s'@'host' to database 'homes' | 1044): the account has no permission",
        "HY000 | 1290 | The MySQL server is running with the --read-only option '%s' | 1290): the server does not accept",
        "42S22 | 1054 | Unknown column 'level' in 'field list' | 1054): Unknown column 'level' in 'field list'",
        "42S22 | 1054 | Unknown column '%s' in 'field list'! | error code 1054): the driver's text is left out",
        "S1000 | 0 | Packet for query is too large (9,048 > 1,024). You can change this value on the server by setting the 'max_allowed_packet' variable. | too large (9,048 > 1,024)",
        "S1000 | 0 | Packet for query is too large (%s > 1,024). You can change this value | error code 0): the driver's text",
        "40001 | 1213 | Deadlock found when trying to get lock; try restarting transaction | Deadlock found",
        "42000 | 1071 | Specified key was too long; max key length is 3072 bytes | max key length is 3072 bytes",
        "22007 | 1292 | Truncated incorrect DOUBLE value: '%s' | error code 1292): the driver's text is left out",
        "42000 | 1064 | You have an error in your SQL syntax near '%s' at line 1 | error code 1064): the driver's text is left out",
        "45000 | 1644 | refused for key '%s' | error code 1644): the driver's text is left out",
        "S1009 | 0 | Cannot convert value '%s' from column 3 | SQLState S1009, error code 0): the driver's text",
        "08S01 | 0 | Communications link failure '%s' | SQLState 08S01, error code 0): the driver's text",
        "    | 0 | Bad format for number '%s' | SQLState null, error code 0): the driver's text",
        "23505 | 23505 | Unique index violation: HOMES(NAME) VALUES ('%s') | error code 23505): the driver's text"})
    void keepsTheCodesAndOnlyTheNamesOfAKnownText(String state, int code, String driverText, String kept) {
        for (String value : MISLEADING) {
            SQLException failure = new SQLException(driverText.formatted(value), state, code);
            SQLException clean = StatementFailures.withoutValues(failure, "UPDATE homes SET note = ?");

            assertThat((Throwable) clean).isNotSameAs(failure).hasMessageStartingWith("UPDATE homes SET note = ?: SQLException (");
            assertThat(everythingIn(clean)).contains(kept).doesNotContain(MARK);
            assertThat(clean.getSQLState()).isEqualTo(state);
            assertThat(clean.getErrorCode()).isEqualTo(code);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"Duplicate entry '%s' for key '%s'", "Duplicata du champ '%s' pour la clef '%s'",
        "Doppelter Eintrag '%s' f\u00fcr Schl\u00fcssel '%s'", "'%s' '%s'"})
    void recognizesAnIndexOfTheTableInEveryLanguage(String driverText) {
        Set<String> names = Set.of("homes_owner", "primary");
        List<String> values = new ArrayList<>(MISLEADING);
        values.addAll(List.of(MARK + "' pour la clef 'homes.PRIMARY", MARK + "'homes_owner'"));
        for (String value : values) {
            for (int code : new int[] {1062, 1586, 1859}) {
                SQLException failure = new SQLException(driverText.formatted(value, "homes.Homes_Owner"), "23000", code);
                String clean = everythingIn(StatementFailures.withoutValues(failure, null, names));
                assertThat(clean).containsIgnoringCase("homes_owner'").doesNotContain(MARK).doesNotContain("primary");
            }
        }
        // A name in the wrong place, or one that is not an index of this table, can be a value.
        for (String text : List.of("'%s' \u306f\u7d22\u5f15 'homes.homes_owner' \u3067", "Duplicata '%s' pour la clef 'homes.other'",
                "homes_owner '%s'", "Duplicata '%s' pour la clef 'homes_owner")) {
            SQLException failure = new SQLException(text.formatted(MARK), "23000", 1062);
            assertThat(StatementFailures.withoutValues(failure, null, names).getMessage()).contains("is left out").doesNotContain(MARK);
        }
        SQLException other = new SQLException("'" + MARK + "' 'homes_owner'", "HY000", 1366);
        assertThat(StatementFailures.withoutValues(other, null, names).getMessage()).contains("is left out");
    }

    @Test
    void namesTheKindOfCauseThatIsLeftOut() {
        SQLException lost = new SQLException("Communications link failure " + VALUE, "08S01");
        lost.initCause(new IllegalStateException(VALUE, new SocketTimeoutException(VALUE)));
        SQLException clean = StatementFailures.withoutValues(lost, null);
        assertThat(everythingIn(clean)).contains("SQLState 08S01, error code 0, caused by IllegalStateException, SocketTimeoutException)")
                .doesNotContain(MARK);
        assertThat((Throwable) clean).hasNoCause();
    }

    @Test
    void namesAMissingSqliteColumn() {
        SQLiteException missing = sqlite(SQLiteErrorCode.SQLITE_ERROR, "no such column: level");
        assertThat((Throwable) StatementFailures.withoutValues(missing, null)).hasMessage(missing.getMessage());
    }

    @ParameterizedTest
    @EnumSource(SQLiteErrorCode.class)
    void keepsEverySqliteResultCodeButNoUnknownText(SQLiteErrorCode code) {
        for (String value : MISLEADING) {
            SQLException clean = StatementFailures.withoutValues(sqlite(code, "refused " + value), null);
            assertThat(everythingIn(clean)).contains(code.name()).doesNotContain(MARK);
            assertThat((Throwable) clean).isInstanceOfSatisfying(SQLiteException.class, e -> assertThat(e.getResultCode()).isEqualTo(code));
        }
    }

    @Test
    void aTriggerCannotImitateAConstraint() {
        for (String text : List.of("UNIQUE constraint failed: ", "no such table: ")) {
            SQLiteException raised = sqlite(SQLiteErrorCode.SQLITE_CONSTRAINT_TRIGGER, text + MARK);
            assertThat(everythingIn(raised)).contains(MARK);
            assertThat(everythingIn(StatementFailures.withoutValues(raised, null))).doesNotContain(MARK);
        }
    }

    @Test
    void keepsTheNamesOfASqliteConstraint() {
        SQLiteException unique = sqlite(SQLiteErrorCode.SQLITE_CONSTRAINT_UNIQUE, "UNIQUE constraint failed: homes.owner, homes.name");
        assertThat((Throwable) StatementFailures.withoutValues(unique, null)).hasMessage(unique.getMessage());
    }

    @Test
    void keepsTheStandardTypeAndCleansTheWholeChain() {
        class VendorException extends SQLTransactionRollbackException {
            private static final long serialVersionUID = 1L;

            VendorException() {
                super(VALUE, "40001", 1213);
            }

            @Override
            public String toString() {
                return VALUE;
            }
        }
        SQLException row = new SQLIntegrityConstraintViolationException(VALUE, "23000", 1062);
        row.initCause(new IllegalStateException(VALUE));
        BatchUpdateException batch = new BatchUpdateException(VALUE, "23000", 1062, new long[] {1, -3}, row);
        batch.setNextException(new VendorException());
        batch.getNextException().setNextException(new SQLTimeoutException(VALUE, "57014", 9));
        batch.addSuppressed(new DataTruncation(1, true, false, 300, 255, new IllegalStateException(VALUE)));
        batch.addSuppressed(new IllegalStateException(VALUE));
        assertThat(everythingIn(batch)).contains(MARK);

        SQLException clean = StatementFailures.withoutValues(batch, null);

        assertThat(everythingIn(clean)).doesNotContain(MARK);
        assertThat(clean.getStackTrace()).isEqualTo(batch.getStackTrace());
        assertThat((Throwable) clean).isExactlyInstanceOf(BatchUpdateException.class);
        assertThat(((BatchUpdateException) clean).getUpdateCounts()).containsExactly(1, -3);
        assertThat(((BatchUpdateException) clean).getLargeUpdateCounts()).containsExactly(1, -3);
        assertThat(clean.getCause()).isExactlyInstanceOf(SQLIntegrityConstraintViolationException.class).hasNoCause();
        assertThat((Throwable) clean.getNextException()).isExactlyInstanceOf(SQLTransactionRollbackException.class);
        assertThat((Throwable) clean.getNextException().getNextException()).isExactlyInstanceOf(SQLTimeoutException.class);
        assertThat(clean.getSuppressed()).singleElement().isInstanceOfSatisfying(DataTruncation.class, e -> {
            assertThat(e.getSQLState()).isEqualTo("22001");
            assertThat(e.getTransferSize()).isEqualTo(255);
        });
        assertThat((Throwable) StatementFailures.withoutValues(new SQLDataException(VALUE, "22018", 1), null))
                .isExactlyInstanceOf(SQLDataException.class);
    }

    private static SQLiteException sqlite(SQLiteErrorCode code, String detail) {
        return new SQLiteException(code + " (" + detail + ")", code);
    }
}
