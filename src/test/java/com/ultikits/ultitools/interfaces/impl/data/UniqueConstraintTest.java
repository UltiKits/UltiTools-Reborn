package com.ultikits.ultitools.interfaces.impl.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import org.apache.commons.dbutils.QueryRunner;
import org.apache.commons.dbutils.handlers.ColumnListHandler;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.sqlite.SQLiteErrorCode;
import org.sqlite.SQLiteException;

import com.ultikits.testfixtures.unique.BlockList;
import com.ultikits.testfixtures.unique.BlockList.Block;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.annotations.Unique;
import com.ultikits.ultitools.entities.InsertResult.Outcome;
import com.ultikits.ultitools.entities.ModifyResult;
import com.ultikits.ultitools.entities.WhereCondition;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.exceptions.UniqueConstraintException;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.impl.data.json.SimpleJsonDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataOperator;
import com.ultikits.ultitools.manager.DataSourceTransactionManager;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.zaxxer.hikari.HikariDataSource;

/** {@code @Unique} (#1846) on JSON, real SQLite and, when configured, real MySQL. */
@ExtendWith(MockBukkitHelper.ServerStateExtension.class)
class UniqueConstraintTest {
    private static final String TABLE = "unique_block";
    private static final List<String> PAIR = List.of("player_uuid", "blocked_uuid");
    private static final int CALLERS = 8;
    /** Must not be in any error about a failed statement. */
    private static final String VALUE = StatementFailuresTest.VALUE;

    /** The same table before the author added {@code @Unique}. */
    @Table(TABLE)
    public static class OldBlock extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;
        @Column("player_uuid")
        private String player;
        @Column("blocked_uuid")
        private String target;
        @Column("ticket")
        private Long ticket;

        public OldBlock() {
        }

        OldBlock(String id, String player, String target) {
            setId(id);
            this.player = player;
            this.target = target;
        }
    }

    /** What a caller sees through the public API, on every backend. */
    abstract static class Contract {
        DataOperator<Block> blocks;

        /** Opens the table again, as a restart does. */
        abstract <T extends BaseDataEntity<String>> DataOperator<T> open(Class<T> type);

        /** Makes earlier writes of {@code old} visible to the next {@link #open}. */
        void persist(DataOperator<?> old) {
            // SQL writes are stored at once.
        }

        private static void refused(List<String> columns, ThrowingCallable write) {
            assertThatThrownBy(write).isInstanceOfSatisfying(UniqueConstraintException.class, e -> {
                assertThat(e.columns()).isEqualTo(columns);
                assertThat(e.getErrorCode()).isEqualTo(ErrorCode.DATA_OPERATION_FAILED);
                assertThat(e).hasMessageContaining(TABLE).hasMessageContaining(columns.toString());
            });
        }

        @Test
        void aSecondRowWithTheSameValuesIsRefused() {
            BlockList list = new BlockList(blocks);
            assertThat(list.block("p1", "t1")).isTrue();
            assertThat(list.block("p1", "t1")).isFalse();
            assertThat(list.block("p1", "t2")).isTrue();
            assertThat(list.block("p2", "t1")).isTrue();
            assertThat(blocks.getAll()).hasSize(3);
        }

        @Test
        void everyWriteReportsTheConstraintAndStoresNothing() {
            blocks.insert(new Block("a", "p1", "t1"));
            blocks.insert(new Block("b", "p1", "t2"));
            Block moved = blocks.getById("b");
            moved.setTarget("t1");

            refused(PAIR, () -> blocks.insert(new Block("c", "p1", "t1")));
            refused(PAIR, () -> blocks.insertIfAbsent(new Block("c", "p1", "t1")));
            refused(PAIR, () -> blocks.insertAll(List.of(new Block("c", "p3", "t3"), new Block("d", "p1", "t1"))));
            refused(PAIR, () -> blocks.update(moved));
            refused(PAIR, () -> blocks.updateCounted(moved));
            refused(PAIR, () -> blocks.updateIf(moved, WhereCondition.eq("blocked_uuid", "t2")));
            refused(PAIR, () -> blocks.updateAll(List.of(moved)));
            refused(PAIR, () -> blocks.update("blocked_uuid", "t1", "b"));
            refused(PAIR, () -> blocks.modify("b", row -> {
                row.setTarget("t1");
                return true;
            }));

            assertThat(blocks.getAll()).extracting(BaseDataEntity::getId).containsExactlyInAnyOrder("a", "b");
            assertThat(blocks.getById("b").getTarget()).isEqualTo("t2");
        }

        @Test
        @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // refused(...) asserts
        void theExceptionNamesTheConstraintThatRefused() {
            Block first = new Block("a", "p1", "t1");
            first.setTicket(7L);
            blocks.insert(first);
            Block second = new Block("b", "p2", "t2");
            second.setTicket(7L);
            refused(List.of("ticket"), () -> blocks.insert(second));
        }

        @Test
        void insertIfAbsentStillAnswersForAnExistingId() {
            blocks.insert(new Block("a", "p1", "t1"));
            var result = blocks.insertIfAbsent(new Block("a", "p1", "t1"));
            assertThat(result.outcome()).isEqualTo(Outcome.EXISTED);
        }

        @Test
        void rowsWithANullInAnyColumnAreNeverCompared() {
            blocks.insertAll(List.of(new Block("a", "p1", null), new Block("b", "p1", null),
                    new Block("c", null, null), new Block("d", null, null)));
            assertThat(blocks.getAll()).hasSize(4);
        }

        @Test
        void aRowKeepsItsOwnValuesAndFreesThemWhenItChangesOrGoes() throws IllegalAccessException {
            blocks.insert(new Block("a", "p1", "t1"));
            Block row = blocks.getById("a");
            row.setNote("same pair");
            blocks.update(row);
            assertThat(blocks.modify("a", read -> {
                read.setTarget("t2");
                return true;
            })).isEqualTo(ModifyResult.WRITTEN);
            blocks.insert(new Block("b", "p1", "t1"));
            blocks.delById("b");
            blocks.insert(new Block("c", "p1", "t1"));
            assertThat(blocks.getAll()).hasSize(2);
        }

        @Test
        void aTransactionSeesItsOwnWritesAndGoesOnAfterARefusal() {
            blocks.insert(new Block("a", "p1", "t1"));
            blocks.transaction(() -> {
                blocks.insert(new Block("b", "p2", "t2"));
                refused(PAIR, () -> blocks.insert(new Block("c", "p2", "t2")));
                blocks.delById("a");
                blocks.insert(new Block("d", "p1", "t1"));
            });
            assertThat(blocks.getAll()).extracting(BaseDataEntity::getId).containsExactlyInAnyOrder("b", "d");
        }

        @Test
        void aRepeatedValueInAWriteTransactionIsNotAConflictToRetry() {
            blocks.insert(new Block("a", "p1", "t1"));
            blocks.insert(new Block("b", "p1", "t2"));
            AtomicInteger runs = new AtomicInteger();
            refused(PAIR, () -> blocks.writeTransaction(() -> {
                blocks.insert(new Block("c", "p3", "t3"));
                blocks.modify("b", row -> {
                    runs.incrementAndGet();
                    row.setTarget("t1");
                    return true;
                });
            }));
            assertThat(runs).as("modify does not start over").hasValue(1);
            assertThat(blocks.getAll()).extracting(BaseDataEntity::getId).containsExactlyInAnyOrder("a", "b");
            List<String> seen = new ArrayList<>();
            blocks.forEachBatch(1, batch -> seen.add(batch.getFirst().getTarget()));
            assertThat(seen).containsExactly("t1", "t2");
        }

        @Test
        void aRolledBackRowDoesNotKeepItsValues() {
            assertThatThrownBy(() -> blocks.transaction((Runnable) () -> {
                blocks.insert(new Block("a", "p1", "t1"));
                throw new IllegalStateException("undo");
            })).hasMessage("undo");
            blocks.insert(new Block("b", "p1", "t1"));
            assertThat(blocks.getAll()).hasSize(1);
        }

        @Test
        void exactlyOneOfSeveralCallersStoresTheRow() throws Exception {
            BlockList list = new BlockList(blocks);
            List<Boolean> stored = concurrently(() -> list.block("p1", "t1"));
            assertThat(stored).filteredOn(Boolean::booleanValue).hasSize(1);
            assertThat(blocks.getAll()).hasSize(1);
        }

        @Test
        void anOldTableWithoutRepeatedValuesIsProtectedAfterTheUpgrade() {
            resetToOldTable(new OldBlock("a", "p1", "t1"), new OldBlock("b", "p1", "t2"));
            blocks = open(Block.class);
            refused(PAIR, () -> blocks.insert(new Block("c", "p1", "t1")));
            blocks = open(Block.class);
            refused(PAIR, () -> blocks.insert(new Block("c", "p1", "t2")));
            assertThat(blocks.getAll()).hasSize(2);
        }

        @Test
        void anOldTableWithRepeatedValuesIsRefusedAndKept() {
            OldBlock ticket = new OldBlock("e", "p5", "t5");
            resetToOldTable(new OldBlock("a", "p1", "t1"), new OldBlock("b", "p1", "t1"), new OldBlock("c", "p2", "t2"),
                    new OldBlock("d", "p2", "t2"), ticket, new OldBlock("f", null, "t1"), new OldBlock("g", null, "t1"));

            assertThatThrownBy(() -> open(Block.class)).isInstanceOfSatisfying(DataAccessException.class, e -> {
                assertThat(e.getErrorCode()).isEqualTo(ErrorCode.DATA_INTEGRITY_VIOLATION);
                assertThat(e).isNotInstanceOf(UniqueConstraintException.class)
                        .hasMessageContaining("Table 'unique_block' was not opened and no row was changed")
                        .hasMessageContaining("@Unique [player_uuid, blocked_uuid]")
                        .hasMessageContaining("4 rows share 2 repeated value(s)")
                        .hasMessageContaining("[p1, t1] in rows [a, b]; [p2, t2] in rows [c, d]")
                        .hasMessageContaining("back up");
            });

            DataOperator<OldBlock> old = open(OldBlock.class);
            assertThat(old.getAll()).hasSize(7);
            old.delById("b");
            old.delById("d");
            persist(old);
            assertThat(open(Block.class).getAll()).hasSize(5);
        }

        @Test
        void theErrorListsOnlySomeOfManyRowsButCountsThemAll() {
            OldBlock[] rows = new OldBlock[50];
            for (int i = 0; i < rows.length; i++) {
                rows[i] = new OldBlock("id-" + (10 + i), "p" + i / 25, "x".repeat(200));
            }
            resetToOldTable(rows);
            assertThatThrownBy(() -> open(Block.class)).isInstanceOf(DataAccessException.class)
                    .hasMessageContaining("50 rows share 2 repeated value(s). The first 20 rows")
                    .hasMessageContaining("id-29").hasMessageNotContaining("id-30").hasMessageNotContaining("x".repeat(65));
        }

        abstract void resetToOldTable(OldBlock... rows);

        @Test
        void aDeclarationThatCannotWorkIsRefused() {
            assertThatThrownBy(() -> open(UnknownColumn.class)).isInstanceOf(DataAccessException.class)
                    .hasMessageContaining("[missing]").hasMessageContaining("mapped @Column");
            assertThatThrownBy(() -> open(NoColumn.class)).isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> open(RepeatedColumn.class)).isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> open(BadName.class)).isInstanceOf(DataAccessException.class)
                    .hasMessageContaining("index name");
            assertThatThrownBy(() -> open(RepeatedName.class)).isInstanceOf(DataAccessException.class)
                    .hasMessageContaining("declared twice");
        }
    }

    @Table("unique_invalid")
    @Unique("missing")
    public static class UnknownColumn extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;
    }

    @Table("unique_invalid")
    @Unique({})
    public static class NoColumn extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;
    }

    @Table("unique_invalid")
    @Unique({"id", "id"})
    public static class RepeatedColumn extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;
    }

    @Table("unique_invalid")
    @Unique(value = "id", name = "not a name")
    public static class BadName extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;
    }

    @Table("unique_invalid")
    @Unique(value = "id", name = "same")
    @Unique(value = "code", name = "SAME")
    public static class RepeatedName extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;
        @Column("code")
        private String code;
    }

    private static <R> List<R> concurrently(Callable<R> call) throws Exception {
        try (var pool = Executors.newFixedThreadPool(CALLERS)) {
            CyclicBarrier start = new CyclicBarrier(CALLERS);
            List<Future<R>> calls = new ArrayList<>();
            for (int i = 0; i < CALLERS; i++) {
                calls.add(pool.submit(() -> {
                    start.await(30, TimeUnit.SECONDS);
                    return call.call();
                }));
            }
            List<R> results = new ArrayList<>();
            for (Future<R> each : calls) {
                results.add(each.get(60, TimeUnit.SECONDS));
            }
            return results;
        }
    }

    @Nested
    class Json extends Contract {
        @TempDir
        Path folder;

        @BeforeEach
        void open() {
            blocks = open(Block.class);
        }

        @Override
        <T extends BaseDataEntity<String>> DataOperator<T> open(Class<T> type) {
            return new SimpleJsonDataOperator<>(folder.resolve(TABLE).toString(), type);
        }

        @Override
        void persist(DataOperator<?> old) {
            ((SimpleJsonDataOperator<?>) old).flush();
        }

        @Override
        void resetToOldTable(OldBlock... rows) {
            DataOperator<OldBlock> old = open(OldBlock.class);
            old.insertAll(List.of(rows));
            persist(old);
        }

        @Test
        void textIsComparedByItsExactCharacters() {
            blocks.insertAll(List.of(new Block("a", "p1", "Bob"), new Block("b", "p1", "BOB"),
                    new Block("c", "p1", "Bob "), new Block("d", "p1, Bob", "x"), new Block("e", "p1", "Bob, x")));
            assertThat(blocks.getAll()).hasSize(5);
        }

        @Test
        void aRefusedTableKeepsItsFiles() throws IOException {
            resetToOldTable(new OldBlock("a", "p1", "t1"), new OldBlock("b", "p1", "t1"));
            byte[] before = Files.readAllBytes(folder.resolve(TABLE).resolve("a.json"));
            assertThatThrownBy(() -> open(Block.class)).hasMessageContaining(folder.resolve(TABLE).toString());
            assertThat(folder.resolve(TABLE).resolve("a.json")).hasBinaryContent(before);
            assertThat(folder.resolve(TABLE).resolve("b.json")).exists();
        }
    }

    abstract static class Relational extends Contract {
        HikariDataSource pool;

        abstract <T extends BaseDataEntity<String>> AbstractRelationalDataOperator<T> operator(DataSource source, Class<T> type);

        void open(HikariDataSource opened) throws SQLException {
            pool = opened;
            for (String table : List.of(TABLE, "unique_invalid", "unique_code", "unique_wide", "unique_other")) {
                RelationalTestEngines.dropTableIfExists(pool, table);
            }
            blocks = open(Block.class);
        }

        @AfterEach
        void close() {
            pool.close();
        }

        @Override
        <T extends BaseDataEntity<String>> DataOperator<T> open(Class<T> type) {
            var operator = operator(pool, type);
            operator.setTransactionManager(new DataSourceTransactionManager(pool));
            return operator;
        }

        @Override
        void resetToOldTable(OldBlock... rows) {
            execute("DROP TABLE " + TABLE);
            open(OldBlock.class).insertAll(List.of(rows));
        }

        void execute(String sql) {
            try (var connection = pool.getConnection(); var statement = connection.createStatement()) {
                statement.execute(sql);
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        }

        abstract List<String> uniqueIndexes(String table) throws SQLException;

        /** Makes the database refuse {@link #VALUE} as a note, with an error that repeats it. */
        abstract void refuseNotes();

        /** The driver's own exception for {@code failure}, or its replacement. */
        private static SQLException driverFailure(Throwable failure) {
            Throwable last = failure;
            while (last.getCause() != null || (last instanceof SQLException sql && sql.getNextException() != null)) {
                last = last instanceof SQLException sql && sql.getNextException() != null ? sql.getNextException() : last.getCause();
            }
            return (SQLException) last;
        }

        /** Every way to write {@code row} over a stored row or as a new one. */
        private List<ThrowingCallable> writes(Block row) {
            Block fresh = new Block("fresh", row.getPlayer(), row.getTarget());
            fresh.setNote(row.getNote());
            return List.of(() -> blocks.insert(fresh), () -> blocks.insertIfAbsent(fresh), () -> blocks.insertAll(List.of(fresh)),
                    () -> blocks.insertAll(List.of(new Block("first", "p8", "t8"), fresh)), () -> blocks.update(row),
                    () -> blocks.updateCounted(row), () -> blocks.updateIf(row, WhereCondition.eq("player_uuid", "p2")),
                    () -> blocks.updateAll(List.of(row)), () -> blocks.modify("b", read -> {
                        read.setPlayer(row.getPlayer());
                        read.setTarget(row.getTarget());
                        read.setNote(row.getNote());
                        return true;
                    }));
        }

        /** Shows that the checks below find a value where the driver or the query runner puts one. */
        @Test
        void aPlainQueryRunnerRepeatsTheValue() {
            blocks.insert(new Block("a", VALUE, "t1"));
            assertThatThrownBy(() -> new QueryRunner(pool).update("INSERT INTO " + TABLE
                    + " (id, player_uuid, blocked_uuid) VALUES (?, ?, ?)", "b", VALUE, "t1"))
                    .satisfies(e -> assertThat(StatementFailuresTest.everythingIn(e)).contains(StatementFailuresTest.MARK));
        }

        @Test
        @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // The overload with the stored rows asserts every write.
        void aRefusedRepeatedValueIsRecognizedButNotRepeated() {
            aRefusedRepeatedValueIsRecognizedButNotRepeated(List.of(new Block("a", VALUE, "t1"), new Block("b", "p2", "t1")));
        }

        void aRefusedRepeatedValueIsRecognizedButNotRepeated(List<Block> stored) {
            blocks.insertAll(stored);
            List<ThrowingCallable> writes = new ArrayList<>(writes(new Block("b", VALUE, "t1")));
            writes.add(() -> blocks.update("player_uuid", VALUE, "b"));
            for (ThrowingCallable write : writes) {
                assertThatThrownBy(write).isInstanceOfSatisfying(UniqueConstraintException.class, e -> {
                    assertThat(e.columns()).isEqualTo(PAIR);
                    assertThat(StatementFailuresTest.everythingIn(e)).doesNotContain(StatementFailuresTest.MARK).contains(TABLE);
                    assertStillRecognizable(driverFailure(e));
                });
            }
        }

        abstract void assertStillRecognizable(SQLException repeated);

        @Test
        void aWriteRefusedForAnotherReasonDoesNotRepeatTheValue() {
            blocks.insert(new Block("b", "p2", "t2"));
            refuseNotes();
            Block row = new Block("b", "p2", "t2");
            row.setNote(VALUE);
            List<ThrowingCallable> writes = new ArrayList<>(writes(row));
            writes.add(() -> blocks.update("note", VALUE, "b"));
            for (ThrowingCallable write : writes) {
                assertThatThrownBy(write).isInstanceOf(DataAccessException.class).isNotInstanceOf(UniqueConstraintException.class)
                        .satisfies(e -> assertThat(StatementFailuresTest.everythingIn(e)).doesNotContain(StatementFailuresTest.MARK));
            }
            assertThat(blocks.getAll()).singleElement().satisfies(stored -> assertThat(stored.getNote()).isNull());
        }

        /** Statements that the database refuses, each for another reason, and the first with {@code setup} run before. */
        abstract List<String> setup();

        /** A statement by a part of its expected text. {@code :v} is bound to the value. */
        abstract Map<String, String> refusedStatements();

        @Test
        @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // The assertions are in the loop over the refused statements.
        void everyKindOfRefusalKeepsItsCodesAndNamesButNoValue() {
            execute("DROP TABLE IF EXISTS refusal_probe");
            setup().forEach(this::execute);
            QueryRunner cleaned = new TimeoutAwareQueryRunner(pool, () -> null);
            for (String value : StatementFailuresTest.MISLEADING) {
                refusedStatements().forEach((kept, statement) -> {
                    String sql = statement.replace(":v", "?");
                    Object[] values = Collections.nCopies(statement.split(":v", -1).length - 1, value).toArray();
                    SQLException before = catchThrowableOfType(SQLException.class, () -> new QueryRunner(pool).update(sql, values));
                    SQLException after = catchThrowableOfType(SQLException.class, () -> cleaned.update(sql, values));

                    assertThat(StatementFailuresTest.everythingIn(before)).as(kept).contains(StatementFailuresTest.MARK);
                    assertThat(StatementFailuresTest.everythingIn(after)).as(kept).contains(kept, sql)
                            .doesNotContain(StatementFailuresTest.MARK);
                    assertThat(after.getSQLState()).as(kept).isEqualTo(before.getSQLState());
                    assertThat(after.getErrorCode()).as(kept).isEqualTo(before.getErrorCode());
                    assertThat((Throwable) before.getNextException()).as(kept).isInstanceOf(
                            StatementFailuresTest.standardType(after.getNextException()));
                });
            }
        }

        @Test
        void aFailedReadOrDeleteDoesNotRepeatTheId() {
            execute("DROP TABLE " + TABLE);
            WhereCondition condition = WhereCondition.eq("note", VALUE);
            for (ThrowingCallable call : List.<ThrowingCallable>of(() -> blocks.getById(VALUE), () -> blocks.getAll(condition),
                    () -> blocks.exist(condition), () -> blocks.page(1, 5, condition), () -> blocks.del(condition),
                    () -> blocks.getLike("note", VALUE, DataOperator.LikeType.CONTAINS), () -> blocks.deleteById(VALUE),
                    () -> blocks.modify(VALUE, row -> true), () -> blocks.update("note", VALUE, VALUE))) {
                assertThatThrownBy(call).isInstanceOf(DataAccessException.class)
                        .satisfies(e -> assertThat(StatementFailuresTest.everythingIn(e)).doesNotContain(StatementFailuresTest.MARK).contains(TABLE));
            }
        }

        @Test
        void aRepeatedPrimaryKeyIsRecognizedToo() {
            blocks.insert(new Block("a", "p1", "t1"));
            assertThatThrownBy(() -> blocks.insert(new Block("a", "p2", "t2")))
                    .isInstanceOfSatisfying(UniqueConstraintException.class,
                            e -> assertThat(e.columns()).containsExactly("id"));
        }

        /** The value is chosen by a player, so it must not be able to pick the reported constraint. */
        @Test
        void aValueThatLooksLikeAnErrorDoesNotChangeTheAnswer() {
            String value = "x' for key 'unique_block.unique_block_ticket'";
            String other = "UNIQUE constraint failed: unique_block.ticket";
            blocks.insert(new Block("a", value, other));
            assertThatThrownBy(() -> blocks.insert(new Block("b", value, other)))
                    .isInstanceOfSatisfying(UniqueConstraintException.class, e -> assertThat(e.columns()).isEqualTo(PAIR));
        }

        @Test
        void aUniqueColumnTypeIsReusedAndOthersReportNoColumns() throws SQLException {
            DataOperator<TypedCode> typed = open(TypedCode.class);
            typed.insert(new TypedCode("a", "x"));
            assertThatThrownBy(() -> typed.insert(new TypedCode("b", "x")))
                    .isInstanceOfSatisfying(UniqueConstraintException.class, e -> assertThat(e.columns()).isEmpty());
            List<String> before = uniqueIndexes("unique_code");

            DataOperator<DeclaredCode> declared = open(DeclaredCode.class);
            assertThat(uniqueIndexes("unique_code")).isEqualTo(before);
            assertThatThrownBy(() -> declared.insert(new DeclaredCode("b", "x")))
                    .isInstanceOfSatisfying(UniqueConstraintException.class, e -> assertThat(e.columns()).containsExactly("code"));
        }

        @Test
        void aNonUniqueIndexWithTheSameNameIsRefused() {
            open(PlainCode.class);
            execute("CREATE INDEX code_key ON unique_code(code)");
            assertThatThrownBy(() -> open(DeclaredCode.class)).isInstanceOf(DataAccessException.class)
                    .hasMessageContaining("cannot be guaranteed").hasMessageContaining("code_key");
        }

        /** Two servers start together: the other one finishes the index first. */
        @Test
        @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // refusedPair(...) asserts
        void anIndexThatAnotherServerJustBuiltIsAccepted() throws SQLException {
            execute("DROP TABLE " + TABLE);
            open(OldBlock.class);
            DataSource late = beforeUniqueIndex(() -> open(Block.class));
            DataOperator<Block> rows = operator(late, Block.class);
            rows.insert(new Block("a", "p1", "t1"));
            refusedPair(rows);
        }

        /** Another writer stores a repeated value just before the index is built. */
        @Test
        void aRowStoredJustBeforeTheIndexIsBuiltIsReported() throws SQLException {
            resetToOldTable(new OldBlock("a", "p1", "t1"));
            DataSource late = beforeUniqueIndex(() -> open(OldBlock.class).insert(new OldBlock("b", "p1", "t1")));
            assertThatThrownBy(() -> operator(late, Block.class)).isInstanceOf(DataAccessException.class)
                    .hasMessageContaining("[p1, t1] in rows [a, b]")
                    .cause().satisfies(e -> assertThat(StatementFailuresTest.everythingIn(e)).doesNotContain("p1"));
        }

        @Test
        void aLostConnectionWhileBuildingRefusesTheTable() throws SQLException {
            resetToOldTable(new OldBlock("a", "p1", "t1"));
            DataSource broken = beforeUniqueIndex(() -> {
                throw new SQLException("Read timed out", "08S01");
            });
            assertThatThrownBy(() -> operator(broken, Block.class)).isInstanceOf(DataAccessException.class)
                    .hasMessageContaining("may still be building it");
        }

        private static void refusedPair(DataOperator<Block> rows) {
            assertThatThrownBy(() -> rows.insert(new Block("z", "p1", "t1"))).isInstanceOf(UniqueConstraintException.class);
        }

        private interface Step {
            void run() throws SQLException;
        }

        /** Runs {@code step} once, right before the first unique index is built. */
        private DataSource beforeUniqueIndex(Step step) throws SQLException {
            List<Step> pending = new ArrayList<>(List.of(step));
            DataSource source = mock(DataSource.class);
            when(source.getConnection()).thenAnswer(call -> {
                Connection real = pool.getConnection();
                Connection connection = mock(Connection.class, delegatesTo(real));
                doAnswer(prepare -> {
                    if (!pending.isEmpty()) {
                        pending.removeFirst().run();
                    }
                    return real.prepareStatement(prepare.getArgument(0));
                }).when(connection).prepareStatement(startsWith("CREATE UNIQUE INDEX"));
                return connection;
            });
            return source;
        }
    }

    @Table("unique_code")
    public static class PlainCode extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;
        @Column("code")
        private String code;
    }

    @Table("unique_code")
    public static class TypedCode extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;
        @Column(value = "code", type = "VARCHAR(100) UNIQUE")
        private String code;

        public TypedCode() {
        }

        TypedCode(String id, String code) {
            setId(id);
            this.code = code;
        }
    }

    @Table("unique_code")
    @Unique(value = "code", name = "code_key")
    public static class DeclaredCode extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;
        @Column("code")
        private String code;

        public DeclaredCode() {
        }

        DeclaredCode(String id, String code) {
            setId(id);
            this.code = code;
        }
    }

    @Nested
    class RealSqlite extends Relational {
        @TempDir
        Path folder;

        @BeforeEach
        void open() throws SQLException {
            open(RelationalTestEngines.realSqlite(folder.toFile()));
        }

        @Override
        <T extends BaseDataEntity<String>> AbstractRelationalDataOperator<T> operator(DataSource source, Class<T> type) {
            return new SQLiteDataOperator<>(source, type);
        }

        @Override
        List<String> uniqueIndexes(String table) throws SQLException {
            return new QueryRunner(pool).query("SELECT name FROM pragma_index_list('" + table
                    + "') WHERE \"unique\" = 1 ORDER BY name", new ColumnListHandler<>());
        }

        @Override
        void refuseNotes() {
            execute("CREATE TRIGGER refuse_insert BEFORE INSERT ON unique_block WHEN NEW.note IS NOT NULL "
                    + "BEGIN SELECT RAISE(ABORT, 'refused ' || NEW.note); END");
            execute("CREATE TRIGGER refuse_update BEFORE UPDATE ON unique_block WHEN NEW.note IS NOT NULL "
                    + "BEGIN SELECT RAISE(ABORT, 'refused ' || NEW.note); END");
        }

        @Override
        List<String> setup() {
            return List.of("CREATE TABLE refusal_probe (id TEXT PRIMARY KEY, name TEXT UNIQUE, must TEXT NOT NULL DEFAULT '', "
                            + "tiny TEXT CONSTRAINT tiny_text CHECK (length(tiny) < 3), raised TEXT)",
                    "CREATE TRIGGER refusal_raise BEFORE UPDATE OF raised ON refusal_probe "
                            + "BEGIN SELECT RAISE(ABORT, 'UNIQUE constraint failed: ' || NEW.raised); END",
                    "INSERT INTO refusal_probe (id, name) VALUES ('a', 'n')");
        }

        @Override
        Map<String, String> refusedStatements() {
            return Map.of("(UNIQUE constraint failed: refusal_probe.id)", "INSERT INTO refusal_probe (id, raised) VALUES ('a', :v)",
                    "(UNIQUE constraint failed: refusal_probe.name)", "INSERT INTO refusal_probe (id, name, raised) VALUES ('b', 'n', :v)",
                    "(NOT NULL constraint failed: refusal_probe.must)", "UPDATE refusal_probe SET name = :v, must = NULL",
                    "(CHECK constraint failed: tiny_text)", "UPDATE refusal_probe SET tiny = :v",
                    "[SQLITE_CONSTRAINT_TRIGGER]", "UPDATE refusal_probe SET raised = :v",
                    "[SQLITE_ERROR]", "UPDATE refusal_probe SET name = json_extract('{}', :v)",
                    "(no such table: refusal_missing)", "UPDATE refusal_missing SET name = :v",
                    "(near \"WHER\": syntax error)", "UPDATE refusal_probe SET name = :v WHER id = 'a'",
                    "(table refusal_probe has no column named absent)", "INSERT INTO refusal_probe (id, absent) VALUES ('b', :v)");
        }

        @Override
        void assertStillRecognizable(SQLException repeated) {
            assertThat((Throwable) repeated).isInstanceOfSatisfying(SQLiteException.class,
                    e -> assertThat(e.getResultCode()).isEqualTo(SQLiteErrorCode.SQLITE_CONSTRAINT_UNIQUE));
            assertThat(repeated.getErrorCode()).isEqualTo(19);
            assertThat(repeated.getSQLState()).isNull();
        }

        /** UltiTools-API 6.2.0 stored rows without an id. The error must still tell them apart. */
        @Test
        void repeatedRowsWithoutAnIdAreListedByRowid() {
            resetToOldTable();
            execute("INSERT INTO unique_block (id, player_uuid, blocked_uuid) "
                    + "VALUES (NULL, 'p1', 't1'), (NULL, 'p1', 't1'), ('c', 'p1', 't1')");
            assertThatThrownBy(() -> open(Block.class)).isInstanceOf(DataAccessException.class)
                    .hasMessageContaining("[p1, t1] in rows [rowid 1, rowid 2, c]");
        }

        @Test
        void theColumnTypeDecidesWhichValuesAreTheSame() {
            DataOperator<Measured> rows = open(Measured.class);
            rows.insert(new Measured("a", "Bob", 0.3));
            assertThatThrownBy(() -> rows.insert(new Measured("b", "BOB", 1)))
                    .isInstanceOfSatisfying(UniqueConstraintException.class,
                            e -> assertThat(e.columns()).containsExactly("name"));
            rows.insert(new Measured("c", "Sam", 0.1 + 0.2));
            assertThat(rows.getAll()).hasSize(2);
        }

        @Test
        void aPartialUniqueIndexIsNotEnough() throws SQLException {
            open(PlainCode.class);
            execute("CREATE UNIQUE INDEX partial_code ON unique_code(code) WHERE code > 'm'");
            open(DeclaredCode.class);
            assertThat(uniqueIndexes("unique_code")).contains("code_key", "partial_code");
        }

        @Test
        void aNameUsedByAnotherTableIsRefused() {
            execute("CREATE TABLE unique_other(id TEXT)");
            execute("CREATE INDEX code_key ON unique_other(id)");
            assertThatThrownBy(() -> open(DeclaredCode.class)).isInstanceOf(DataAccessException.class)
                    .hasMessageContaining("code_key").hasMessageContaining("already exists");
        }
    }

    @Table("unique_measured")
    @Unique("name")
    @Unique("size")
    public static class Measured extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;
        @Column(value = "name", type = "VARCHAR(64) COLLATE NOCASE")
        private String name;
        @Column(value = "size", type = "DOUBLE")
        private double size;

        public Measured() {
        }

        Measured(String id, String name, double size) {
            setId(id);
            this.name = name;
            this.size = size;
        }
    }

    @Table("unique_wide")
    @Unique({"a", "b", "c"})
    public static class ThreeDefaultColumns extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;
        @Column("a")
        private String a;
        @Column("b")
        private String b;
        @Column("c")
        private String c;
        @Column("d")
        private String d;
        @Column(value = "body", type = "TEXT")
        private String body;
    }

    @Table("unique_wide")
    @Unique({"a", "b", "c", "d"})
    public static class FourDefaultColumns extends ThreeDefaultColumns {
        private static final long serialVersionUID = 1L;
    }

    @Table("unique_wide")
    @Unique("body")
    public static class TextColumn extends ThreeDefaultColumns {
        private static final long serialVersionUID = 1L;
    }

    @Nested
    @EnabledIfSystemProperty(named = RelationalTestEngines.MYSQL_URL_PROPERTY, matches = ".+")
    class RealMysql extends Relational {
        @BeforeEach
        void open() throws SQLException {
            open(RelationalTestEngines.realMysql());
        }

        @Override
        <T extends BaseDataEntity<String>> AbstractRelationalDataOperator<T> operator(DataSource source, Class<T> type) {
            return new MysqlDataOperator<>(source, type);
        }

        @Override
        List<String> uniqueIndexes(String table) throws SQLException {
            return new QueryRunner(pool).query("SELECT DISTINCT INDEX_NAME FROM information_schema.STATISTICS "
                    + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ? AND NON_UNIQUE = 0 ORDER BY INDEX_NAME",
                    new ColumnListHandler<>(), table);
        }

        @Override
        void refuseNotes() {
            execute("ALTER TABLE unique_block MODIFY note INT");
        }

        @Override
        List<String> setup() {
            return List.of("CREATE TABLE refusal_probe (id VARCHAR(255) PRIMARY KEY, name VARCHAR(255) UNIQUE, "
                    + "must VARCHAR(255) NOT NULL, amount INT, short VARCHAR(5), at DATETIME, tiny VARCHAR(255), "
                    + "CONSTRAINT tiny_text CHECK (CHAR_LENGTH(tiny) < 3))", "INSERT INTO refusal_probe (id, name, must) VALUES ('a', 'n', '')");
        }

        @Override
        Map<String, String> refusedStatements() {
            return Map.ofEntries(
                    Map.entry("for key 'refusal_probe.PRIMARY'", "INSERT INTO refusal_probe (id, must) SELECT :v, '' UNION ALL SELECT :v, ''"),
                    Map.entry("for key 'refusal_probe.name'", "INSERT INTO refusal_probe (id, name, must) VALUES ('b', :v, ''), ('c', :v, '')"),
                    Map.entry("for column 'amount' at row 1", "UPDATE refusal_probe SET amount = :v"),
                    Map.entry("Data too long for column 'short' at row 1", "UPDATE refusal_probe SET short = :v"),
                    Map.entry("Out of range value for column 'amount' at row 1", "UPDATE refusal_probe SET amount = 99999999999, name = :v"),
                    Map.entry("for column 'at' at row 1", "UPDATE refusal_probe SET at = :v"),
                    Map.entry("error code 1292", "UPDATE refusal_probe SET name = 'm' WHERE amount + 1 = :v + 1 OR id + 1 = :v + 1 OR :v + 1 > 0"),
                    Map.entry("Column 'must' cannot be null", "UPDATE refusal_probe SET name = :v, must = NULL"),
                    Map.entry("Field 'must' doesn't have a default value", "INSERT INTO refusal_probe (id) VALUES (:v)"),
                    Map.entry("Check constraint 'tiny_text' is violated.", "UPDATE refusal_probe SET tiny = :v"),
                    Map.entry("refusal_missing' doesn't exist", "UPDATE refusal_missing SET name = :v"),
                    Map.entry("Unknown column 'absent' in 'field list'", "UPDATE refusal_probe SET absent = :v"),
                    Map.entry("error code 1064", "UPDATE refusal_probe SET name = 'm' WHER id = :v"));
        }

        @Override
        void assertStillRecognizable(SQLException repeated) {
            assertThat((Throwable) repeated).isInstanceOf(SQLIntegrityConstraintViolationException.class);
            assertThat(repeated.getErrorCode()).isEqualTo(1062);
            assertThat(repeated.getSQLState()).isEqualTo("23000");
        }

        /** The server's language changes the text of the error, but not the answer. */
        @ParameterizedTest
        @ValueSource(strings = {"fr_FR", "de_DE", "ru_RU", "es_ES"})
        void theColumnsAreKnownInOtherLanguages(String language) {
            blocks.insert(new Block("a", VALUE, "t1"));
            blocks.insert(new Block("b", "p2", "t1"));
            pool.close();
            pool = RelationalTestEngines.realMysql("SET SESSION lc_messages = '" + language + "'");
            blocks = open(Block.class);
            assertThatThrownBy(() -> new QueryRunner(pool).update("UPDATE " + TABLE + " SET id = 'a'"))
                    .hasMessageNotContaining("Duplicate entry");
            aRefusedRepeatedValueIsRecognizedButNotRepeated(List.of());
            assertThatThrownBy(() -> blocks.insert(new Block("a", "p3", "t3")))
                    .isInstanceOfSatisfying(UniqueConstraintException.class, e -> assertThat(e.columns()).containsExactly("id"));
        }

        @Test
        void theDefaultCollationDecidesWhichTextIsTheSame() {
            blocks.insert(new Block("a", "p1", "Bob"));
            for (String same : List.of("BOB", "B\u00f6b", "Bob ")) {
                assertThatThrownBy(() -> blocks.insert(new Block("b", "p1", same))).as(same)
                        .isInstanceOf(UniqueConstraintException.class);
            }
            blocks.insert(new Block("c", "p1", "Bobby"));
        }

        @Test
        void rowsThatDifferOnlyInCaseAreListedForAnOldTable() {
            resetToOldTable(new OldBlock("a", "p1", "Bob"), new OldBlock("b", "p1", "BOB"));
            assertThatThrownBy(() -> open(Block.class)).isInstanceOf(DataAccessException.class)
                    .hasMessageContaining("in rows [a, b]");
        }

        @Test
        void aPrefixIndexIsNotEnough() throws SQLException {
            open(PlainCode.class);
            execute("CREATE UNIQUE INDEX prefix_code ON unique_code(code(10))");
            open(DeclaredCode.class);
            assertThat(uniqueIndexes("unique_code")).contains("code_key", "prefix_code");
        }

        @Test
        void threeDefaultColumnsFitAndWhatDoesNotFitIsRefused() {
            open(ThreeDefaultColumns.class);
            assertThatThrownBy(() -> open(FourDefaultColumns.class)).isInstanceOf(DataAccessException.class)
                    .hasMessageContaining("cannot be guaranteed").hasMessageContaining("combined key length");
            assertThatThrownBy(() -> open(TextColumn.class)).isInstanceOf(DataAccessException.class)
                    .hasMessageContaining("cannot be guaranteed").hasMessageContaining("instead of TEXT");
        }
    }
}
