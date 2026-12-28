package com.ultikits.ultitools.interfaces.impl.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonElement;
import com.google.gson.JsonSyntaxException;
import com.google.gson.annotations.JsonAdapter;
import com.google.gson.annotations.SerializedName;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.entities.WhereCondition;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.impl.data.json.SimpleJsonDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataOperator;
import com.ultikits.ultitools.manager.DataSourceTransactionManager;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.zaxxer.hikari.HikariDataSource;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.Date;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

@ExtendWith(MockBukkitHelper.ServerStateExtension.class)
class StoredValueFitTest {
    @TempDir Path folder;
    private HikariDataSource pool;
    private Backend backend;

    enum Backend { SQLITE, MYSQL, JSON }
    enum Rank { SILVER }
    enum Medal { @SerializedName(value = "SILVER", alternate = "OLD") SILVER }
    record Count(int n) {}

    @Table("members")
    static class Raw extends BaseDataEntity<String> {
        @Column("rank_name") String rank;
        @Column("medal") String medal;
        @Column("auth_mode") String authMode;
        @Column("note") String note;
    }

    @Table("members")
    static class Member extends BaseDataEntity<String> {
        @Column("rank_name") Rank rank;
        @Column("medal") Medal medal;
        @Column("auth_mode") Rank authMode;
        @Column("note") String note;
        @Column("coins") int coins;
        @Column("event_time") LocalDateTime time;
        @Column("counts") List<Integer> counts;
    }

    @BeforeAll
    static void installServer() {
        Server server = mock(Server.class);
        when(server.getLogger()).thenReturn(Logger.getAnonymousLogger());
        Bukkit.setServer(server);
    }

    @AfterEach
    void close() {
        if (pool != null) {
            pool.close();
        }
    }

    private void start(Backend kind) {
        backend = kind;
        pool = switch (kind) {
            case SQLITE -> RelationalTestEngines.realSqlite(folder.toFile());
            case MYSQL -> RelationalTestEngines.h2MysqlMode("fit_" + UUID.randomUUID());
            case JSON -> null;
        };
    }

    private <T extends BaseDataEntity<String>> DataOperator<T> open(Class<T> type) {
        if (backend == Backend.JSON) {
            return new SimpleJsonDataOperator<>(folder.resolve("members").toString(), type);
        }
        AbstractRelationalDataOperator<T> rows = backend == Backend.SQLITE
                ? new SQLiteDataOperator<>(pool, type) : new MysqlDataOperator<>(pool, type);
        rows.setTransactionManager(new DataSourceTransactionManager(pool));
        return rows;
    }

    private static void flush(DataOperator<?> rows) {
        if (rows instanceof SimpleJsonDataOperator<?> json) {
            json.flush();
        }
    }

    private static Raw raw(String id, String rank) {
        Raw row = new Raw();
        row.setId(id);
        row.rank = rank;
        row.note = "before";
        return row;
    }

    private DataOperator<Member> seed(Backend kind) {
        start(kind);
        var raw = open(Raw.class);
        Raw row = raw("a", "GOLD");
        row.medal = "GOLD";
        raw.insert(row);
        flush(raw);
        return open(Member.class);
    }

    enum Save { UPDATE, COUNTED, CONDITIONAL, BATCH, MODIFY, REINSERT }

    @ParameterizedTest
    @EnumSource
    void unknownNameSurvivesEveryWholeRowWrite(Backend kind) throws Exception {
        start(kind);
        // H2 cannot execute MySQL's CONVERT(... USING utf8mb4). The real MySQL lane covers modify.
        assertSavesPreserveNames(kind == Backend.MYSQL ? EnumSet.complementOf(EnumSet.of(Save.MODIFY))
                : EnumSet.allOf(Save.class));
    }

    static void mysqlRoundTrip(HikariDataSource source) throws Exception {
        StoredValueFitTest test = new StoredValueFitTest();
        test.pool = source;
        test.backend = Backend.MYSQL;
        test.assertSavesPreserveNames(EnumSet.allOf(Save.class));
        test.assertSignedColumns();
        var rows = test.open(Member.class);
        assertThatThrownBy(() -> rows.update("coins", 2147483648L, "UPDATE"))
                .isInstanceOf(DataAccessException.class).hasNoCause();
        assertThatThrownBy(() -> rows.update("rank_name", "UNKNOWN", "UPDATE"))
                .isInstanceOf(DataAccessException.class).hasNoCause();
        try (var connection = source.getConnection(); var statement = connection.createStatement()) {
            statement.executeUpdate("UPDATE members SET coins = '2147483648' WHERE id = 'UPDATE'");
        }
        assertThatThrownBy(rows::getAll).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("Field 'coins' of row 'UPDATE' in table 'members'");
    }

    private void assertSavesPreserveNames(Set<Save> saves) throws Exception {
        var raw = open(Raw.class);
        for (Save save : saves) {
            Raw row = raw(save.name(), "GOLD");
            row.medal = "GOLD";
            raw.insert(row);
        }
        flush(raw);
        var rows = open(Member.class);
        for (Save save : saves) {
            String id = save.name();
            Member row = rows.getById(id);
            assertThat(row.rank).isNull();
            assertThat(row.medal).isNull();
            row.note = "changed";
            switch (save) {
                case UPDATE -> { rows.update(row); rows.update(row); }
                case COUNTED -> assertThat(rows.updateCounted(row)).isOne();
                case CONDITIONAL -> assertThat(rows.updateIf(row, WhereCondition.eq("note", "before"))).isTrue();
                case BATCH -> rows.updateAll(List.of(row));
                case MODIFY -> rows.modify(id, item -> { item.note = "changed"; return true; });
                case REINSERT -> { rows.delById(id); rows.insert(row); }
                default -> throw new AssertionError("Unexpected save: " + save);
            }
        }
        flush(rows);
        var newer = open(Raw.class);
        for (Save save : saves) {
            Raw stored = newer.getById(save.name());
            assertThat(stored.note).as(save.name()).isEqualTo("changed");
            assertThat(stored.rank).as(save.name()).isEqualTo("GOLD");
            assertThat(stored.medal).as(save.name()).isEqualTo("GOLD");
        }
    }

    @ParameterizedTest
    @EnumSource
    void aFieldThatWasSetCanBeClearedAgain(Backend kind) throws Exception {
        var rows = seed(kind);
        Member row = rows.getById("a");
        row.rank = Rank.SILVER;
        rows.update(row);
        assertThat(rows.getById("a").rank).isEqualTo(Rank.SILVER);
        row.rank = null;
        rows.update(row);
        flush(rows);
        assertThat(open(Raw.class).getById("a").rank).isNull();
    }

    @ParameterizedTest
    @EnumSource
    void aColumnUpdateClearsTheNameAndKeepsItOtherwise(Backend kind) {
        var rows = seed(kind);
        rows.update("note", "changed", "a");
        rows.update("rank_name", null, "a");
        flush(rows);
        Raw stored = open(Raw.class).getById("a");
        assertThat(stored.rank).isNull();
        assertThat(stored.medal).isEqualTo("GOLD");
        assertThat(stored.note).isEqualTo("changed");
        rows.update("medal", "OLD", "a");
        assertThat(rows.getById("a").medal).isEqualTo(Medal.SILVER);
    }

    @ParameterizedTest
    @EnumSource
    void aRolledBackWriteKeepsTheName(Backend kind) throws Exception {
        var rows = seed(kind);
        assertThatThrownBy(() -> rows.transaction((Runnable) () -> {
            Member row = rows.getById("a");
            row.rank = Rank.SILVER;
            rows.updateCounted(row);
            assertThat(rows.getById("a").rank).isEqualTo(Rank.SILVER);
            throw new IllegalStateException("rollback");
        })).hasMessage("rollback");
        rows.update(rows.getById("a"));
        flush(rows);
        assertThat(open(Raw.class).getById("a").rank).isEqualTo("GOLD");
    }

    static class Warnings extends Handler implements AutoCloseable {
        final List<String> lines = new CopyOnWriteArrayList<>();
        private final Logger logger = Logger.getLogger(ConditionValues.class.getName());

        Warnings() { logger.addHandler(this); }
        @Override public void publish(LogRecord log) {
            if (log.getLevel().equals(Level.WARNING)) {
                lines.add(log.getMessage());
            }
        }
        @Override public void flush() {
            // The in-memory list is updated synchronously.
        }
        @Override public void close() { logger.removeHandler(this); }
    }

    @ParameterizedTest
    @EnumSource
    void unknownNameIsReportedOnce(Backend kind) {
        start(kind);
        var raw = open(Raw.class);
        raw.insert(raw("a", "GOLD"));
        raw.insert(raw("b", "GOLD"));
        raw.insert(raw("c", ""));
        Raw known = raw("d", "SILVER");
        known.medal = "OLD";
        raw.insert(known);
        flush(raw);
        try (var warnings = new Warnings()) {
            var rows = open(Member.class);
            assertThat(rows.getAll()).hasSize(4);
            assertThat(rows.getAll()).hasSize(4);
            if (kind != Backend.JSON) {
                assertThat(open(Member.class).getAll()).hasSize(4);
            }
            assertThat(warnings.lines).singleElement().asString()
                    .contains("Field 'rank' of row", "in table 'members' holds 'GOLD'").containsPattern("row '[ab]'");
        }
    }

    @Test
    void parallelLoadLimitsWarnings() {
        start(Backend.JSON);
        var raw = open(Raw.class);
        for (int i = 0; i < 25; i++) {
            raw.insert(raw("id" + i, "unknown" + i));
        }
        flush(raw);
        try (var warnings = new Warnings()) {
            assertThat(open(Member.class).getAll()).hasSize(25);
            assertThat(warnings.lines).hasSize(20).filteredOn(line -> line.contains("Further texts")).hasSize(1);
        }
    }

    @Test
    void warningTextIsBoundedAndMasked() {
        start(Backend.SQLITE);
        var raw = open(Raw.class);
        Raw row = raw("a", "a\nb\u2028" + "z".repeat(100));
        row.authMode = "EXAMPLE";
        raw.insert(row);
        try (var warnings = new Warnings()) {
            assertThat(open(Member.class).getAll()).hasSize(1);
            assertThat(warnings.lines).hasSize(2).noneMatch(s -> s.contains("EXAMPLE"));
            assertThat(warnings.lines).anyMatch(s -> s.contains("'a b " + "z".repeat(60) + "...'"))
                    .anyMatch(s -> s.contains("holds '***'"));
        }
    }

    @Table("members")
    static class Aliased extends BaseDataEntity<String> {
        @Column("rank_name") @SerializedName(value = "r", alternate = "previous") Rank rank;
        @Column("note") String note;
    }

    @ParameterizedTest
    @EnumSource(names = {"SQLITE", "MYSQL"})
    void renamedEnumKeepsUnknownTextAndWarnsOnce(Backend kind) throws Exception {
        start(kind);
        var raw = open(Raw.class);
        raw.insert(raw("a", "GOLD"));
        try (var warnings = new Warnings()) {
            var rows = open(Aliased.class);
            Aliased read = rows.getById("a");
            assertThat(read.rank).isNull();
            read.note = "changed";
            rows.update(read);
            assertThat(raw.getById("a").rank).isEqualTo("GOLD");
            assertThat(rows.getById("a").rank).isNull();
            assertThat(warnings.lines).singleElement().asString()
                    .contains("Field 'rank' of row 'a' in table 'members' holds 'GOLD'");
            assertThatThrownBy(() -> rows.update("rank_name", "UNKNOWN", "a"))
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("Field 'rank'");
            rows.update("rank_name", "SILVER", "a");
            assertThat(rows.getById("a").rank).isEqualTo(Rank.SILVER);
        }
    }

    @Table("members")
    static class Score extends BaseDataEntity<String> {
        @Column("rank_name") @SerializedName("points") int score;
    }

    @ParameterizedTest
    @EnumSource(names = {"SQLITE", "MYSQL"})
    void renamedFieldErrorsUseJavaName(Backend kind) {
        start(kind);
        var raw = open(Raw.class);
        raw.insert(raw("a", "invalid"));
        var rows = open(Score.class);
        assertAll(
                () -> assertThatThrownBy(() -> rows.getById("a")).isInstanceOf(DataAccessException.class)
                        .hasMessageContaining("Field 'score' of row 'a'"),
                () -> assertThatThrownBy(() -> rows.update("rank_name", "bad", "a"))
                        .isInstanceOf(DataAccessException.class).hasMessageContaining("Field 'score' of row 'a'"),
                () -> assertThat(raw.getById("a").rank).isEqualTo("invalid"));
    }

    @Table("members")
    @JsonAdapter(AdaptedReader.class)
    static class Adapted extends BaseDataEntity<String> {
        @Column("rank_name") @SerializedName("r") String rank;
    }

    static class AdaptedReader implements JsonDeserializer<Adapted> {
        @Override
        public Adapted deserialize(JsonElement json, Type type, JsonDeserializationContext context) {
            var row = json.getAsJsonObject();
            Adapted result = new Adapted();
            result.setId(row.get("id").getAsString());
            result.rank = row.get("rank").getAsString();
            return result;
        }
    }

    @ParameterizedTest
    @EnumSource(names = {"SQLITE", "MYSQL"})
    void entityAdapterStillReceivesJavaNames(Backend kind) {
        start(kind);
        open(Raw.class).insert(raw("a", "GOLD"));
        assertThat(open(Adapted.class).getById("a").rank).isEqualTo("GOLD");
    }

    @Test
    void jsonColumnUpdatesUseTheSerializedMember() throws Exception {
        start(Backend.JSON);
        Path file = Files.createDirectory(folder.resolve("members")).resolve("a.json");
        Files.writeString(file, "{\"id\":\"a\",\"r\":null,\"previous\":\"GOLD\"}");
        var rows = open(Aliased.class);
        rows.update("note", "kept", "a");
        flush(rows);
        assertThat(Files.readString(file)).contains("\"r\": \"GOLD\"");
        rows.update("rank_name", "SILVER", "a");
        assertThat(rows.getById("a").rank).isEqualTo(Rank.SILVER);
        rows.update("rank_name", null, "a");
        flush(rows);
        assertThat(open(Aliased.class).getById("a").rank).isNull();
    }

    @Table("members")
    static class Numbers extends BaseDataEntity<String> {
        int coins;
        Long wide;
        short small;
        Byte tiny;
        List<Integer> counts;
        Map<String, Integer> totals;
        Count nested;
        int[] array;
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"coins\":2147483648", "\"coins\":-2147483649", "\"wide\":9223372036854775808",
            "\"wide\":-9223372036854775809", "\"small\":32768", "\"tiny\":-129", "\"tiny\":128",
            "\"counts\":[2147483653]", "\"totals\":{\"a\":2147483648}", "\"nested\":{\"n\":2147483648}",
            "\"array\":[2147483648]", "\"coins\":1e999999999"})
    void numberOutsideTheFieldHidesTheRow(String member) throws Exception {
        start(Backend.JSON);
        Path file = Files.createDirectory(folder.resolve("members")).resolve("big.json");
        String original = "{\"id\":\"big\"," + member + "}";
        Files.writeString(file, original);
        var rows = open(Numbers.class);
        assertThat(rows.getById("big")).isNull();
        assertThat(rows.unreadableIds()).containsExactly("big");
        Numbers replacement = new Numbers();
        replacement.setId("big");
        assertThatThrownBy(() -> rows.insert(replacement)).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("Refusing to overwrite");
        flush(rows);
        assertThat(Files.readString(file)).isEqualTo(original);
    }

    @Test
    void jsonKeepsBoundaryValuesAndDecimalTruncation() throws Exception {
        start(Backend.JSON);
        Files.writeString(Files.createDirectory(folder.resolve("members")).resolve("a.json"), """
                {"id":"a","coins":42.7,"small":32767,"tiny":-128,"wide":9223372036854775807,
                 "counts":[-2147483648,2147483647,"42"]}
                """);
        Numbers actual = open(Numbers.class).getById("a");
        assertThat(actual.coins).isEqualTo(42);
        assertThat(actual.small).isEqualTo(Short.MAX_VALUE);
        assertThat(actual.tiny).isEqualTo(Byte.MIN_VALUE);
        assertThat(actual.wide).isEqualTo(Long.MAX_VALUE);
        assertThat(actual.counts).containsExactly(Integer.MIN_VALUE, Integer.MAX_VALUE, 42);
    }

    @ParameterizedTest
    @CsvSource({"coins,-2147483648", "small,-32768", "tiny,-128"})
    void jsonTruncatesBeforeCheckingTheLowerBound(String field, int minimum) throws Exception {
        start(Backend.JSON);
        Files.writeString(Files.createDirectory(folder.resolve("members")).resolve("a.json"),
                "{\"id\":\"a\",\"" + field + "\":" + minimum + ".5}");
        var rows = open(Numbers.class);
        assertThat(rows.unreadableIds()).isEmpty();
        Numbers row = rows.getById("a");
        assertThat(switch (field) {
            case "coins" -> row.coins;
            case "small" -> (int) row.small;
            case "tiny" -> (int) row.tiny;
            default -> throw new AssertionError(field);
        }).isEqualTo(minimum);
    }

    @Table("members")
    static class Narrow extends BaseDataEntity<String> {
        @Column("level_8") byte tiny;
        @Column("level_16") Short small;
    }

    @Table("members")
    static class WithList extends Narrow {
        @Column("counts") List<Integer> counts;
    }

    @ParameterizedTest
    @EnumSource(value = Backend.class, names = {"SQLITE", "MYSQL"})
    void sqlRejectsUnsignedValuesInSignedColumns(Backend kind) throws Exception {
        start(kind);
        assertSignedColumns();
    }

    private void assertSignedColumns() throws Exception {
        var direct = open(Narrow.class);
        var streaming = open(WithList.class);
        Narrow row = new Narrow();
        row.setId("a");
        direct.insert(row);
        for (DataOperator<? extends Narrow> rows : List.of(direct, streaming)) {
            rows.update("level_8", -128, "a");
            rows.update("level_16", -32768, "a");
            assertThat(rows.getById("a").tiny).isEqualTo(Byte.MIN_VALUE);
            assertThat(rows.getById("a").small).isEqualTo(Short.MIN_VALUE);
            rows.update("level_8", "127.0", "a");
            rows.update("level_16", 32767, "a");
            assertThat(rows.getById("a").tiny).isEqualTo(Byte.MAX_VALUE);
            assertThat(rows.getById("a").small).isEqualTo(Short.MAX_VALUE);
        }
        assertAll(() -> assertRefused(direct, "level_8", 200),
                () -> assertRefused(streaming, "level_8", "128.0"),
                () -> assertRefused(direct, "level_16", 40000),
                () -> assertRefused(streaming, "level_16", 32768),
                () -> assertThat(direct.getById("a").tiny).isEqualTo(Byte.MAX_VALUE),
                () -> assertThat(direct.getById("a").small).isEqualTo(Short.MAX_VALUE),
                () -> assertBadColumn("tiny", "UPDATE members SET level_8 = '200', level_16 = '0' WHERE id = 'a'"),
                () -> assertBadColumn("small", "UPDATE members SET level_8 = '0', level_16 = '40000' WHERE id = 'a'"));
    }

    private void assertBadColumn(String field, String sql) throws Exception {
        try (var connection = pool.getConnection(); var statement = connection.createStatement()) {
            assertThat(statement.executeUpdate(sql)).isOne();
        }
        assertAll(List.of(open(Narrow.class), open(WithList.class)).stream().map(rows -> () ->
                assertThatThrownBy(() -> rows.getById("a")).isInstanceOf(DataAccessException.class)
                        .hasMessageContaining("Field '" + field + "' of row 'a' in table 'members'")));
    }

    @ParameterizedTest
    @EnumSource(value = Backend.class, names = {"SQLITE", "MYSQL"})
    void sqlFailureNamesTableRowAndField(Backend kind) throws Exception {
        start(kind);
        var rows = open(Member.class);
        Member row = new Member();
        row.setId("bad");
        rows.insert(row);
        try (var connection = pool.getConnection(); var statement = connection.createStatement()) {
            statement.executeUpdate("UPDATE members SET coins = '2147483648'");
            assertReadFailure(rows, "coins", JsonSyntaxException.class);
            rows.update("coins", 7, "bad");
            statement.executeUpdate("UPDATE members SET event_time = 'invalid'");
            assertReadFailure(rows, "time", DateTimeParseException.class);
            rows.update("event_time", null, "bad");
            statement.executeUpdate("UPDATE members SET counts = '[1,'");
            assertReadFailure(rows, "counts", JsonSyntaxException.class);
            rows.update("counts", null, "bad");
            assertThat(rows.getById("bad").coins).isEqualTo(7);
        }
    }

    private static void assertReadFailure(DataOperator<Member> rows, String field, Class<? extends Throwable> cause) {
        for (ThrowingCallable read : List.<ThrowingCallable>of(rows::getAll, () -> rows.page(1, 10),
                () -> rows.getById("bad"), () -> rows.query().list(), () -> rows.modify("bad", row -> true),
                () -> rows.deleteById("bad"))) {
            assertThatThrownBy(read).isInstanceOf(DataAccessException.class).hasCauseInstanceOf(cause)
                    .hasMessageContaining("Field '" + field + "' of row 'bad' in table 'members' cannot be read");
        }
    }

    @Table("members")
    static class Broken extends BaseDataEntity<String> {
        @Column("coins") int coins;

        Broken() { throw new IllegalStateException("constructor"); }
    }

    @Test
    void constructorFailureNamesOnlyTheRow() {
        start(Backend.SQLITE);
        open(Raw.class).insert(raw("bad", "SILVER"));
        var rows = open(Broken.class);
        assertThatThrownBy(rows::getAll).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("Row 'bad' in table 'members' cannot be read").hasRootCauseMessage("constructor");
    }

    @Test
    void rowWithoutAnIdAndABadDateDoesNotKeepTheTableClosed() throws Exception {
        start(Backend.SQLITE);
        open(Member.class);
        try (var connection = pool.getConnection(); var statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO members (id, event_time) VALUES (NULL, 'invalid')");
        }
        assertThat(open(Member.class).query().count()).isOne();
    }

    @ParameterizedTest
    @EnumSource
    void columnWriteThatCannotBeReadBackIsRefused(Backend kind) {
        start(kind);
        var rows = open(Member.class);
        Member row = new Member();
        row.setId("a");
        row.rank = Rank.SILVER;
        row.counts = List.of(5);
        rows.insert(row);
        rows.transaction(() -> {
            assertRefused(rows, "coins", 2147483648L);
            assertRefused(rows, "coins", "not-a-number");
            assertRefused(rows, "counts", Map.of("n", 7));
            assertRefused(rows, "rank_name", "GOLD");
            rows.update("note", "committed", "a");
        });
        assertThat(rows.getAll()).hasSize(1);
        Member stored = rows.getById("a");
        assertThat(stored.coins).isZero();
        assertThat(stored.counts).containsExactly(5);
        assertThat(stored.rank).isEqualTo(Rank.SILVER);
        assertThat(stored.note).isEqualTo("committed");
        if (kind == Backend.JSON) {
            assertThat(rows.updateCounted("coins", 2147483648L, "missing")).isZero();
        } else {
            assertThatThrownBy(() -> rows.updateCounted("coins", 2147483648L, "missing"))
                    .isInstanceOf(DataAccessException.class);
        }
    }

    private static void assertRefused(DataOperator<?> rows, String column, Object value) {
        assertThatThrownBy(() -> rows.update(column, value, "a")).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("of row 'a' in table 'members' was not written")
                .hasMessageContaining(value.getClass().getName()).hasMessageNotContaining(value.toString())
                .hasNoCause().satisfies(error -> assertThat(error.getSuppressed()).isEmpty());
    }

    @Table("moments")
    static class Moment extends BaseDataEntity<String> {
        @Column("coins") int coins;
        @Column("epoch") long epoch;
        @Column(value = "moment", type = "TIMESTAMP") LocalDateTime time;
    }

    @ParameterizedTest
    @EnumSource
    void columnWritesThatWorkTodayStillWork(Backend kind) throws Exception {
        start(kind);
        var rows = open(Moment.class);
        Moment row = new Moment();
        row.setId("a");
        rows.insert(row);
        switch (kind) {
            case SQLITE -> {
                rows.update("coins", true, "a");
                assertThat(rows.getById("a").coins).isOne();
                rows.update("epoch", new Date(1234), "a");
                assertThat(rows.getById("a").epoch).isEqualTo(1234);
                rows.update("coins", "42.0", "a");
                assertThat(rows.getById("a").coins).isEqualTo(42);
            }
            case JSON -> {
                rows.update("coins", 42.7, "a");
                assertThat(rows.getById("a").coins).isEqualTo(42);
            }
            case MYSQL -> {
                rows.update("moment", "2026-12-28 10:00:00", "a");
                try (var connection = pool.getConnection(); var statement = connection.createStatement();
                        var result = statement.executeQuery("SELECT moment FROM moments")) {
                    assertThat(result.next()).isTrue();
                    assertThat(result.getTimestamp(1).toLocalDateTime()).isEqualTo(LocalDateTime.of(2026, 12, 28, 10, 0));
                }
            }
            default -> throw new AssertionError("Unexpected backend: " + kind);
        }
    }
}
