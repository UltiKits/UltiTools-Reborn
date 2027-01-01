package com.ultikits.ultitools.interfaces.impl.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.Serializable;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.logging.Logger;

import net.bytebuddy.ByteBuddy;
import net.bytebuddy.description.annotation.AnnotationDescription;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.extension.ExtendWith;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.TypeAdapter;
import com.google.gson.annotations.JsonAdapter;
import com.google.gson.annotations.SerializedName;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonWriter;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.entities.Comparison;
import com.ultikits.ultitools.entities.ModifyResult;
import com.ultikits.ultitools.entities.WhereCondition;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.exceptions.UnexpectedRollbackException;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.Query;
import com.ultikits.ultitools.interfaces.impl.data.json.SimpleJsonDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataOperator;
import com.ultikits.ultitools.manager.DataSourceTransactionManager;
import com.zaxxer.hikari.HikariDataSource;

/**
 * A {@code null} or non-finite (infinite or NaN) {@link WhereCondition} value is refused on every
 * backend with the same {@link DataAccessException} ({@link ErrorCode#DATA_ENTITY_INVALID}) before
 * anything is read, deleted or written (6.4.0, #815, #696). Before, SQLite and MySQL bound such a
 * value (a null {@code EQUAL} matched no row, a null {@code INCLUDE} matched the text {@code null},
 * NaN matched no row) while JSON threw {@code NullPointerException} or Gson's
 * {@code IllegalArgumentException}.
 * <p>
 * Each nested lane runs {@link Contract} on one backend: real SQLite (the driver Paper bundles),
 * {@code SQLiteDataOperator} and {@code MysqlDataOperator} over H2 in MySQL mode, real MySQL (only
 * when {@value RelationalTestEngines#MYSQL_URL_PROPERTY} names a throwaway database; the real-MySQL CI
 * job supplies it) and JSON. Controls prove each refusal is about the value: the same call with a
 * finite value answers normally, and {@code updateIf}'s documented {@code null EQUAL} ({@code IS NULL},
 * #640) still works.
 */
@DisplayName("Condition value validation and relational storage parity")
@ExtendWith(MockBukkitHelper.ServerStateExtension.class)
class ConditionValueParityTest {

    static final String TABLE = "condition_value_row";

    /** Every non-finite value the contract tries, boxed as a caller would pass it. */
    static final List<Object> NON_FINITE = Collections.unmodifiableList(Arrays.<Object>asList(
            Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY,
            Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY));

    /** Characters that SQL text, LIKE patterns, JSON detection or driver escaping could change. */
    static final List<Character> CHARACTERS = List.of(
            'x', ' ', '"', '\'', '\\', '7', '[', '{', '%', '_', '!', '\t', '\0', '\u96ea');

    enum Mode {
        OPEN, CLOSED,
        @SerializedName("r&d_100%") SPECIAL;

        @Override
        public String toString() {
            return "Mode " + name();
        }
    }

    @Table(TABLE)
    public static class ValueRow extends BaseDataEntity<String> {
        @Column("owner_id")
        private UUID owner;

        @Column("event_time")
        private LocalDateTime at;

        @Column("mode")
        private Mode mode;

        @Column("label")
        private String note;

        @Column("score")
        private Double score;

        @Column("note")
        private String message;

        @Column("grade")
        private Character grade;

        @Column("initial")
        private char initial;

        @Column(value = "ratio", type = "DOUBLE")
        private float ratio;

        @Column("readings")
        private List<Double> readings;

        @Column(value = "extra", type = "TEXT")
        private JsonElement extra;

        @Column(value = "attributes", type = "TEXT")
        private Map<String, Object> attributes;

        @Column(value = "exact", type = "TEXT")
        private BigDecimal exact;

        @Column(value = "total", type = "TEXT")
        private BigInteger total;

        @Column(value = "anyNumber", type = "TEXT")
        private Number anyNumber;

        public String getLabel() {
            return note;
        }

        public void setLabel(String label) {
            this.note = label;
        }

        public Double getScore() {
            return score;
        }

        public void setScore(Double score) {
            this.score = score;
        }

        public String getNote() {
            return message;
        }

        public void setNote(String note) {
            this.message = note;
        }
    }

    @BeforeAll
    static void mockServer() {
        if (Bukkit.getServer() == null) {
            Server mockServer = mock(Server.class);
            Logger mockLogger = mock(Logger.class);
            when(mockServer.getLogger()).thenReturn(mockLogger);
            org.mockito.Mockito.lenient().when(mockServer.getVersion()).thenReturn("MockBukkit (MC: 1.21.11)");
            org.mockito.Mockito.lenient().when(mockServer.getBukkitVersion()).thenReturn("1.21.11-R0.1-SNAPSHOT");
            Bukkit.setServer(mockServer);
        }
    }

    static WhereCondition condition(String column, Comparison comparison, Object value) {
        return WhereCondition.builder().column(column).comparison(comparison).value(value).build();
    }

    @Table("char_column_row")
    static class CharColumnRow extends BaseDataEntity<String> {
        @Column(value = "initial", type = "CHAR(1)") char initial;
        @Column(value = "grade", type = "CHAR(1)") Character grade;
        @Column(value = "label", type = "CHAR(1)") String label;
    }

    /** MySQL returns a space stored in a CHAR column as empty text. */
    static void assertSpaceSurvivesCharColumn(HikariDataSource pool) throws SQLException {
        RelationalTestEngines.dropTableIfExists(pool, "char_column_row");
        try {
            var rows = new MysqlDataOperator<>(pool, CharColumnRow.class);
            CharColumnRow row = new CharColumnRow();
            row.initial = ' ';
            row.grade = ' ';
            row.label = "";
            rows.insert(row);
            assertThat(rows.getAll(WhereCondition.eq("initial", ' '))).singleElement().satisfies(loaded -> {
                assertThat(loaded.initial).isEqualTo(' ');
                assertThat(loaded.grade).isEqualTo(' ');
                assertThat(loaded.label).isEmpty();
            });
            rows.update("grade", null, row.getId());
            assertThat(rows.getById(row.getId()).grade).isNull();
        } finally {
            RelationalTestEngines.dropTableIfExists(pool, "char_column_row");
        }
    }

    public static class FixedId extends TypeAdapter<Object> {
        static final UUID ID = new UUID(21, 0);

        @Override
        public void write(JsonWriter out, Object value) throws IOException {
            out.value(ID.toString());
        }

        @Override
        public Object read(JsonReader in) {
            throw new UnsupportedOperationException();
        }
    }

    public static class HolderRow extends BaseDataEntity<String> {
        @Column("holder")
        private OfflinePlayer holder;

        @Column("anything")
        private Object anything;

        @Column("members")
        private List<OfflinePlayer> members;

        @Column("raw")
        @SuppressWarnings("rawtypes")
        private List raw;

        @Column("team")
        private OfflinePlayer[] team;

        @Column("owner_id")
        private UUID owner = new UUID(21, 1);
    }

    /** Operators written outside the framework expose the entity type only through their rows. */
    @Test
    @SuppressWarnings("unchecked")
    void queriesOverACustomOperatorCompareFieldsThatHoldPlayersAndRefuseOthers() {
        OfflinePlayer one = mock(OfflinePlayer.class);
        OfflinePlayer two = mock(OfflinePlayer.class);
        HolderRow row = new HolderRow();
        row.holder = one;
        row.anything = one;
        row.members = List.of(one);
        row.raw = List.of(one);
        row.team = new OfflinePlayer[] {one};
        DataOperator<HolderRow> custom = mock(DataOperator.class);
        when(custom.getAll()).thenReturn(List.of(row));
        for (String column : List.of("holder", "anything")) {
            assertThat(new QueryImpl<>(custom).where(column).ne(one).list()).isEmpty();
            assertThat(new QueryImpl<>(custom).where(column).ne(two).list()).containsExactly(row);
            assertThat(new QueryImpl<>(custom).where(column).in(List.of(one)).list()).containsExactly(row);
        }
        for (String column : List.of("members", "raw")) {
            assertThat(new QueryImpl<>(custom).where(column).ne(List.of(one)).list()).isEmpty();
            assertThat(new QueryImpl<>(custom).where(column).ne(List.of(two)).list()).containsExactly(row);
        }
        assertThat(new QueryImpl<>(custom).where("team").ne(row.team).list()).isEmpty();
        assertThat(new QueryImpl<>(custom).where("anything").ne(List.of(one)).list()).containsExactly(row);
        assertThatThrownBy(() -> new QueryImpl<>(custom).where("owner_id").ne(one).list())
                .isInstanceOf(DataAccessException.class).hasMessageContaining("getUniqueId()");
        assertThatThrownBy(() -> new QueryImpl<>(custom).where("owner_id").in(List.of(one)).list())
                .isInstanceOf(DataAccessException.class).hasMessageContaining("getUniqueId()");
    }

    /** The contract every lane runs. */
    abstract class Contract {

        abstract DataOperator<ValueRow> operator();

        ValueRow insert(String label, Double score, String note) {
            ValueRow row = new ValueRow();
            row.setLabel(label);
            row.setScore(score);
            row.setNote(note);
            operator().insert(row);
            return row;
        }

        List<String> labels() {
            List<String> labels = new ArrayList<>();
            for (ValueRow row : operator().getAll()) {
                labels.add(row.getLabel());
            }
            Collections.sort(labels);
            return labels;
        }

        @Test
        void uuidConditionsMatchStringField() {
            UUID value = UUID.randomUUID();
            insert(value.toString(), 1.0, null);
            insert("prefix-" + value, 2.0, null);
            insert("unrelated", 3.0, null);

            assertThat(operator().getAll(WhereCondition.eq("label", value)))
                    .extracting(ValueRow::getLabel).containsExactly(value.toString());
            assertThat(operator().getAll(condition("label", Comparison.INCLUDE, value)))
                    .extracting(ValueRow::getLabel).containsExactlyInAnyOrder(value.toString(), "prefix-" + value);
        }

        @Test
        void uuidFiltersRespectMappedTypesAndLiveCollections() {
            UUID value = UUID.randomUUID();
            ValueRow row = new ValueRow();
            row.owner = value;
            row.setLabel(value.toString());
            operator().insert(row);
            insert("other", 2.0, null);
            List<Object> choices = new ArrayList<>(List.of("other"));
            var query = operator().query().where("label").in(choices);
            assertThat(query.list()).extracting(ValueRow::getLabel).containsExactly("other");
            choices.add(value);
            assertThat(query.list()).extracting(ValueRow::getLabel)
                    .containsExactlyInAnyOrder("other", value.toString());
            assertThat(operator().query().where("label").ne(value).list())
                    .extracting(ValueRow::getLabel).containsExactly("other");
            assertThat(operator().query().where("owner_id").in(List.of(value)).list()).hasSize(1);
            assertThat(operator().query().where("owner_id").ne(value).list()).isEmpty();
            assertThat(operator().query().where("label").in(new java.util.TreeSet<>(List.of(value))).list())
                    .extracting(ValueRow::getLabel).containsExactly(value.toString());
            choices.remove(value);
            assertThat(query.delete()).isOne();
            assertThat(operator().query().where("label").in(List.of(value)).delete()).isOne();
            assertThat(operator().getAll()).isEmpty();
        }

        @Test
        void equalityTerminalsMatchMaterializedSlices() {
            Random random = new Random(1709);
            UUID owner = new UUID(random.nextLong(), random.nextLong());
            for (int i = 0; i < 56; i++) {
                insert(i % 7 == 0 ? owner.toString() : "zone" + random.nextInt(4),
                        (double) random.nextInt(3), null);
            }
            for (int i = 0; i < 48; i++) {
                var query = operator().query();
                if (i % 4 != 0) {
                    query.where("label").eq(i % 4 == 1 ? owner : "zone" + random.nextInt(5));
                }
                if (i % 4 == 3) {
                    query.and("score").eq((double) random.nextInt(3));
                }
                int offset = i == 0 ? Integer.MAX_VALUE : random.nextInt(10) - 3;
                query.offset(offset).limit(random.nextInt(8) - 2);
                List<ValueRow> expected = query.list();
                assertThat(query.count()).isEqualTo(expected.size());
                ValueRow first = query.first();
                assertThat(first == null ? null : first.getId())
                        .isEqualTo(expected.isEmpty() ? null : expected.getFirst().getId());
                assertThat(query.count()).isEqualTo(Math.min(1, expected.size()));
            }
        }

        void assertPlayerRefused(Object given, ThrowingCallable call) {
            assertPlayerRefused("note", given, call);
        }

        void assertPlayerRefused(String field, Object given, ThrowingCallable call) {
            assertThatThrownBy(call).as(field).isInstanceOf(DataAccessException.class)
                    .hasMessageContainingAll("'" + field + "'", given.getClass().getName(), "getUniqueId()")
                    .hasMessageNotContaining("private-name")
                    .extracting(thrown -> ((DataAccessException) thrown).getErrorCode())
                    .isEqualTo(ErrorCode.DATA_ENTITY_INVALID);
        }

        /** #2100: a player or an entity is no text. Column label is the Java field note. */
        @Test
        void playersAndEntitiesAreRefusedForStringFields() {
            ValueRow row = insert("before", 1.0, null);
            for (Class<?> kind : List.of(Player.class, OfflinePlayer.class, Entity.class)) {
                Object given = mock(kind, "private-name");
                assertPlayerRefused(given, () -> operator().update("label", given, row.getId()));
                assertPlayerRefused(given, () -> operator().updateCounted("label", given, row.getId()));
                for (Comparison comparison : Comparison.values()) {
                    WhereCondition where = condition("label", comparison, given);
                    assertPlayerRefused(given, () -> operator().getAll(where));
                    assertPlayerRefused(given, () -> operator().exist(where));
                    assertPlayerRefused(given, () -> operator().page(1, 5, where));
                    assertPlayerRefused(given, () -> operator().del(where));
                    assertPlayerRefused(given, () -> operator().updateIf(row, where));
                }
            }
            assertThat(labels()).containsExactly("before");
        }

        /** A UUID never equals a player, so this filter matched every row and deleted them all. */
        @Test
        void deletingRowsOfOtherPlayersCannotEmptyTheTable() {
            Player given = mock(Player.class, "private-name");
            for (String label : List.of("one", "two")) {
                ValueRow row = new ValueRow();
                row.owner = UUID.randomUUID();
                row.setLabel(label);
                operator().insert(row);
            }

            Throwable refused = catchThrowable(() -> operator().query().where("owner_id").ne(given).delete());

            assertThat(labels()).containsExactly("one", "two");
            assertPlayerRefused("owner", given, () -> {
                if (refused != null) throw refused;
            });
        }

        /** No stored ID equals the text of a player object either. */
        @Test
        void conditionsOnTheIdRefusePlayersAndKeepEveryRow() {
            insert("one", 1.0, null);
            insert("two", 2.0, null);
            for (Object given : List.of(mock(Player.class, "private-name"), mock(Entity.class, "private-name"))) {
                List<Function<Query<ValueRow>, Query<ValueRow>>> filters = List.of(query -> query.eq(given),
                        query -> query.ne(given), query -> query.gt(given), query -> query.lt(given),
                        query -> query.gte(given), query -> query.lte(given), query -> query.in(List.of("x", given)));
                assertSoftly(softly -> {
                    for (var filter : filters) {
                        softly.assertThat(catchThrowable(() -> filter.apply(operator().query().where("id")).delete()))
                                .isInstanceOf(DataAccessException.class).hasMessageContaining("getUniqueId()");
                    }
                    for (Comparison comparison : Comparison.values()) {
                        WhereCondition where = condition("id", comparison, given);
                        softly.assertThat(catchThrowable(() -> operator().getAll(where)))
                                .isInstanceOf(DataAccessException.class).hasMessageContaining("getUniqueId()");
                        softly.assertThat(catchThrowable(() -> operator().del(where)))
                                .isInstanceOf(DataAccessException.class).hasMessageContaining("getUniqueId()");
                    }
                    softly.assertThat(labels()).containsExactly("one", "two");
                });
                assertPlayerRefused("id", given, () -> operator().query().where("id").ne(given).delete());
            }
        }

        /** Control: the documented id parameters still use the text of the object. */
        @Test
        void idParametersStillUseTheTextOfAPlayer() {
            Player given = mock(Player.class, "text-id");
            ValueRow row = new ValueRow();
            row.setId("text-id");
            row.setLabel("before");
            operator().insert(row);
            operator().update("label", "after", given);
            assertThat(operator().getById(given).getLabel()).isEqualTo("after");
            assertThat(operator().deleteById(given)).isTrue();
            operator().insert(row);
            operator().delById(given);
            assertThat(labels()).isEmpty();
        }

        /** One level: what a list, set, map, array or Optional holds directly. */
        @Test
        void playersInsideContainersAreRefusedUnlessTheFieldHoldsThem() {
            Player given = mock(Player.class, "private-name");
            ValueRow row = insert("before", 1.0, null);
            row.owner = UUID.randomUUID();
            row.readings = List.of(1.0);
            operator().update("owner_id", row.owner, row.getId());
            operator().update("readings", row.readings, row.getId());
            List<Object> containers = List.of(List.of("x", given), java.util.Set.of(given), Map.of("a", given),
                    Map.of(given, "a"), new Object[] {given}, new Player[] {given}, java.util.Optional.of(given));
            Map.of("label", "note", "owner_id", "owner", "readings", "readings", "id", "id").forEach((column, field) -> {
                for (Object container : containers) {
                    assertPlayerRefused(field, given, () -> operator().query().where(column).ne(container).delete());
                    assertPlayerRefused(field, given, () -> operator().getAll(WhereCondition.eq(column, container)));
                    if (!"id".equals(column)) {
                        assertPlayerRefused(field, given, () -> operator().update(column, container, row.getId()));
                    }
                }
            });
            assertThat(labels()).containsExactly("before");
            // Controls: the map's values are Objects, and lists of other values are as before.
            assertThat(operator().query().where("attributes").ne(Map.of("a", given)).list()).isEmpty();
            assertThat(operator().query().where("readings").ne(List.of(2.0)).list()).hasSize(1);
        }

        @Test
        void playersAndEntitiesAreRefusedForEveryOtherField() {
            Map<String, String> columns = Map.ofEntries(Map.entry("owner_id", "owner"), Map.entry("event_time", "at"),
                    Map.entry("mode", "mode"), Map.entry("score", "score"), Map.entry("grade", "grade"),
                    Map.entry("initial", "initial"), Map.entry("ratio", "ratio"), Map.entry("readings", "readings"),
                    Map.entry("extra", "extra"), Map.entry("attributes", "attributes"), Map.entry("exact", "exact"),
                    Map.entry("anyNumber", "anyNumber"));
            ValueRow row = insert("before", 1.0, null);
            for (Object given : List.of(mock(Player.class, "private-name"), mock(Entity.class, "private-name"))) {
                columns.forEach((column, field) -> {
                    assertPlayerRefused(field, given, () -> operator().update(column, given, row.getId()));
                    for (Comparison comparison : Comparison.values()) {
                        WhereCondition where = condition(column, comparison, given);
                        assertPlayerRefused(field, given, () -> operator().getAll(where));
                        assertPlayerRefused(field, given, () -> operator().del(where));
                        assertPlayerRefused(field, given, () -> operator().updateIf(row, where));
                    }
                    assertPlayerRefused(field, given, () -> operator().query().where(column).eq(given).delete());
                    assertPlayerRefused(field, given, () -> operator().query().where(column).gt(given).delete());
                    assertPlayerRefused(field, given, () -> operator().query().where(column).in(List.of(given)).delete());
                });
            }
            assertThat(labels()).containsExactly("before");
        }

        @Test
        void queriesRefusePlayersForStringFieldsEvenWithoutRows() {
            Player given = mock(Player.class, "private-name");
            List<Function<Query<ValueRow>, Query<ValueRow>>> filters = List.of(query -> query.eq(given),
                    query -> query.ne(given), query -> query.gt(given), query -> query.lt(given),
                    query -> query.gte(given), query -> query.lte(given), query -> query.in(List.of("x", given)));
            for (int rows = 0; rows < 2; rows++) {
                for (var filter : filters) {
                    assertPlayerRefused(given, () -> filter.apply(operator().query().where("label")).list());
                    assertPlayerRefused(given, () -> filter.apply(operator().query().where("label")).count());
                    assertPlayerRefused(given, () -> filter.apply(operator().query().where("label")).exists());
                    assertPlayerRefused(given, () -> filter.apply(operator().query().where("label")).first());
                    assertPlayerRefused(given, () -> filter.apply(operator().query().where("label")).delete());
                }
                assertThat(labels()).hasSize(rows);
                insert("kept", 1.0, null);
            }
            List<Object> choices = new ArrayList<>(List.of("kept"));
            var live = operator().query().where("label").in(choices);
            choices.addFirst(given);
            assertPlayerRefused(given, live::delete);
            assertThat(labels()).containsExactly("kept", "kept");
        }

        @Test
        void theIdOfAPlayerIsStillStoredAndFound() {
            Player player = mock(Player.class);
            UUID id = UUID.randomUUID();
            when(player.getUniqueId()).thenReturn(id);
            ValueRow row = insert("before", 1.0, null);
            operator().update("label", player.getUniqueId(), row.getId());
            assertThat(operator().getAll(WhereCondition.eq("label", player.getUniqueId()))).hasSize(1);
            assertThat(labels()).containsExactly(id.toString());
            assertThat(operator().getById(player)).isNull();
        }

        ValueRow characterRow(char value) {
            ValueRow row = new ValueRow();
            row.grade = value;
            row.initial = value;
            return row;
        }

        void assertCharacter(String id, char expected) {
            ValueRow loaded = operator().getById(id);
            assertThat(loaded.grade).isEqualTo(expected);
            assertThat(loaded.initial).isEqualTo(expected);
        }

        @Test
        void charactersRoundTripThroughInserts() {
            List<ValueRow> batch = new ArrayList<>();
            for (char value : CHARACTERS) {
                ValueRow single = characterRow(value);
                operator().insert(single);
                assertCharacter(single.getId(), value);
                batch.add(characterRow(value));
            }
            operator().insertAll(batch);
            for (int i = 0; i < batch.size(); i++) {
                assertCharacter(batch.get(i).getId(), CHARACTERS.get(i));
            }
            ValueRow empty = new ValueRow();
            operator().insert(empty);
            assertThat(operator().getById(empty.getId()).grade).isNull();
            assertThat(operator().getById(empty.getId()).initial).isEqualTo('\0');
        }

        @Test
        void charactersRoundTripThroughUpdates() throws IllegalAccessException {
            ValueRow row = characterRow('a');
            operator().insert(row);
            String id = row.getId();
            for (char value : CHARACTERS) {
                row.grade = value;
                row.initial = value;
                operator().update(row);
                assertCharacter(id, value);

                operator().update("grade", 'b', id);
                operator().update("initial", 'b', id);
                assertCharacter(id, 'b');

                operator().updateAll(List.of(row));
                assertCharacter(id, value);

                row.grade = 'c';
                row.initial = 'c';
                assertThat(operator().updateIf(row, WhereCondition.eq("grade", 'q'))).isFalse();
                assertCharacter(id, value);
                assertThat(operator().updateIf(row, WhereCondition.eq("grade", value),
                        WhereCondition.eq("initial", value))).isTrue();
                assertCharacter(id, 'c');
            }
        }

        @Test
        void characterConditionsMatchStoredText() {
            for (char value : List.of('a', 'm', 'x')) {
                ValueRow row = characterRow(value);
                row.setLabel(String.valueOf(value));
                operator().insert(row);
            }
            for (String column : List.of("grade", "initial", "label")) {
                assertThat(operator().getAll(WhereCondition.eq(column, 'm')))
                        .extracting(ValueRow::getLabel).containsExactly("m");
                assertThat(operator().getAll(WhereCondition.gt(column, 'm')))
                        .extracting(ValueRow::getLabel).containsExactly("x");
                assertThat(operator().getAll(WhereCondition.lt(column, 'm')))
                        .extracting(ValueRow::getLabel).containsExactly("a");
                assertThat(operator().getAll(condition(column, Comparison.INCLUDE, 'm')))
                        .extracting(ValueRow::getLabel).containsExactly("m");
                assertThat(operator().exist(WhereCondition.eq(column, 'm'))).isTrue();
                assertThat(operator().exist(WhereCondition.eq(column, 'q'))).isFalse();
                assertThat(operator().page(1, 5, WhereCondition.eq(column, 'x'))).hasSize(1);
                assertThat(operator().query().where(column).eq('m').count()).isOne();
            }
            operator().del(WhereCondition.eq("grade", 'm'));
            assertThat(labels()).containsExactly("a", "x");
        }

        void seedNumericLabels() {
            for (String label : List.of("7", "007", "7.0", "10", "9", "1", "true", "abc")) {
                insert(label, 1.0, null);
            }
        }

        void assertMatches(WhereCondition condition, String... expected) {
            assertThat(operator().getAll(condition)).extracting(ValueRow::getLabel)
                    .containsExactlyInAnyOrder(expected);
        }

        @Test
        void numericConditionsCompareLabelsAsText() {
            seedNumericLabels();
            assertMatches(WhereCondition.gt("label", 9), "abc", "true");
            assertMatches(WhereCondition.lt("label", 10), "007", "1");
            assertMatches(WhereCondition.eq("label", 7.0), "7.0");
            assertThat(operator().page(1, 10, WhereCondition.eq("label", 7)))
                    .extracting(ValueRow::getLabel).containsExactly("7");
            assertThat(operator().query().where("label").eq(7).count()).isOne();
            assertThat(operator().query().where("label").eq(7.0).first().getLabel()).isEqualTo("7.0");
            operator().del(WhereCondition.lt("label", 10));
            assertThat(labels()).containsExactly("10", "7", "7.0", "9", "abc", "true");
        }

        @Test
        void numericPreconditionsDoNotMatchOtherSpellings() {
            ValueRow row = insert("007", 1.0, null);
            row.setLabel("changed");
            assertThat(operator().exist(WhereCondition.eq("label", 7))).isFalse();
            assertThat(operator().updateIf(row, WhereCondition.eq("label", 7))).isFalse();
            assertThat(labels()).containsExactly("007");
            assertThat(operator().updateIf(row, WhereCondition.lt("label", 10))).isTrue();
            assertThat(labels()).containsExactly("changed");
        }

        @Test
        void numericLookingLabelsRemainDistinctWhenDeleting() {
            for (String label : List.of("7", "007", "7.0", "10", "9", "1")) {
                insert(label, 1.0, null);
            }
            operator().del(WhereCondition.lt("label", 10));
            assertThat(labels()).containsExactly("10", "7", "7.0", "9");
            assertThat(operator().query().where("label").eq(7).delete()).isOne();
            assertThat(labels()).containsExactly("10", "7.0", "9");
        }

        @Test
        void numberUpdatesAndFiltersUseJavaText() {
            String id = insert("before", 1.0, null).getId();
            assertLabelUpdate(id, 0.1f, "0.1");
            assertLabelUpdate(id, 0.1 + 0.2, "0.30000000000000004");
            assertLabelUpdate(id, -0.0, "0.0");
            assertLabelUpdate(id, -0.0f, "0.0");
            assertLabelUpdate(id, 1e-5, "1.0E-5");
            assertLabelUpdate(id, 1e15, "1.0E15");
            assertLabelUpdate(id, 9007199254740993L, "9007199254740993");
            assertLabelUpdate(id, new BigDecimal("7.00"), "7.00");
            assertLabelUpdate(id, new BigDecimal("1E+7"), "1E+7");
        }

        @Test
        void numericQueryFiltersCompareOnlyStringFieldsAsText() {
            insert("0.100000001490116", 0.1, null);
            insert("0.1", 2.0, null);
            insert("7", 7.0, null);
            assertThat(operator().query().where("label").ne(0.1f).list())
                    .extracting(ValueRow::getLabel).containsExactlyInAnyOrder("0.100000001490116", "7");
            assertThat(operator().query().where("label").lte(0.1f).list())
                    .extracting(ValueRow::getLabel).containsExactly("0.1");
            assertThat(operator().query().where("score").in(List.of(0.1)).list())
                    .extracting(ValueRow::getLabel).containsExactly("0.100000001490116");
            var numbers = new java.util.TreeSet<>(List.of(7));
            var selection = operator().query().where("label").in(numbers);
            assertThat(selection.list()).extracting(ValueRow::getLabel).containsExactly("7");
            numbers.clear();
            assertThat(selection.delete()).isZero();
            assertThat(operator().query().where("label").lte(0.1f).delete()).isOne();
            assertThat(labels()).containsExactly("0.100000001490116", "7");
        }

        @Test
        void textConditionsIncludeInheritedStringIds() {
            for (String id : List.of("Mode OPEN", "OPEN", "0.3", "0.30000000000000004")) {
                ValueRow row = new ValueRow();
                row.setId(id);
                row.setLabel(id);
                operator().insert(row);
            }
            assertMatches(WhereCondition.eq("id", Mode.OPEN), "Mode OPEN");
            assertThat(operator().getById(Mode.OPEN).getLabel()).isEqualTo("Mode OPEN");
            assertThat(operator().query().where("id").ne(Mode.OPEN).list()).extracting(ValueRow::getId)
                    .containsExactlyInAnyOrder("OPEN", "0.3", "0.30000000000000004");
            operator().update("label", "updated", Mode.OPEN);
            assertThat(operator().getById("Mode OPEN").getLabel()).isEqualTo("updated");
            assertMatches(WhereCondition.eq("id", 0.1 + 0.2), "0.30000000000000004");
            assertThat(operator().query().where("id").in(List.of(Mode.OPEN, 0.1 + 0.2)).list())
                    .extracting(ValueRow::getLabel).containsExactlyInAnyOrder("updated", "0.30000000000000004");
            operator().delById(Mode.OPEN);
            assertThat(operator().query().where("id").in(List.of(0.1 + 0.2)).delete()).isOne();
            assertThat(labels()).containsExactly("0.3", "OPEN");
        }

        @Test
        void enumUpdatesAndConditionsUseTheGsonName() {
            ValueRow legacy = insert("Mode OPEN", 1.0, null);
            String id = insert("before", 2.0, null).getId();
            assertLabelUpdate(id, Mode.OPEN, "OPEN");
            assertMatches(WhereCondition.eq("label", "Mode OPEN"), "Mode OPEN");
            assertThat(operator().query().where("label").ne(Mode.OPEN).list())
                    .extracting(ValueRow::getId).containsExactly(legacy.getId());
            assertThat(operator().query().where("label").gte(Mode.OPEN).list())
                    .extracting(ValueRow::getLabel).containsExactly("OPEN");
            assertLabelUpdate(id, Mode.SPECIAL, "r&d_100%");
            insert("r&dX100Y", 3.0, null);
            assertMatches(condition("label", Comparison.INCLUDE, Mode.SPECIAL), "r&d_100%");
            var selected = operator().query().where("label").in(List.of(Mode.SPECIAL, 7, "extra"));
            assertThat(selected.list()).extracting(ValueRow::getId).containsExactly(id);
            ValueRow special = operator().getById(id);
            special.setNote("updated");
            assertThat(operator().updateIf(special, WhereCondition.eq("label", Mode.SPECIAL))).isTrue();
            assertThat(operator().getById(id).getNote()).isEqualTo("updated");
            assertThat(selected.delete()).isOne();
            assertThat(labels()).containsExactly("Mode OPEN", "r&dX100Y");
            assertLabelUpdate(legacy.getId(), Mode.OPEN, "OPEN");
        }

        void assertLabelUpdate(String id, Object value, String expected) {
            operator().update("label", value, id);
            assertThat(operator().getById(id).getLabel()).isEqualTo(expected);
            assertMatches(WhereCondition.eq("label", value), expected);
        }

        /** Every way a condition reaches a backend: the reads, the delete and the conditional write. */
        List<Function<WhereCondition, Object>> calls(ValueRow target) {
            return Arrays.<Function<WhereCondition, Object>>asList(
                    condition -> operator().getAll(condition),
                    condition -> operator().exist(condition),
                    condition -> operator().page(1, 10, condition),
                    condition -> {
                        operator().del(condition);
                        return null;
                    },
                    condition -> operator().updateIf(target, condition));
        }

        void assertRefused(Object outcome, Throwable thrown, String description) {
            assertThat(thrown).as(description + " (returned " + outcome + ")")
                    .isInstanceOf(DataAccessException.class);
            assertThat(((DataAccessException) thrown).getErrorCode()).as(description)
                    .isEqualTo(ErrorCode.DATA_ENTITY_INVALID);
        }

        @Test
        void rangeFiltersIgnoreNullMappedValues() {
            insert("zzz", 1.0, null);
            insert("low", 1.0, "alpha");
            insert("high", 1.0, "zulu");

            assertSoftly(softly -> {
                softly.assertThat(operator().getAll(condition("note", Comparison.LESS, "middle")))
                        .extracting(ValueRow::getLabel).containsExactly("low");
                softly.assertThat(operator().query().where("note").lte("alpha").list())
                        .extracting(ValueRow::getLabel).containsExactly("low");
                softly.assertThat(operator().query().where("note").gt("middle").list())
                        .extracting(ValueRow::getLabel).containsExactly("high");
                softly.assertThat(operator().query().where("note").gte("zulu").list())
                        .extracting(ValueRow::getLabel).containsExactly("high");
                softly.assertThat(operator().query().orderBy("note").list())
                        .extracting(ValueRow::getLabel).containsExactly("zzz", "low", "high");
                softly.assertThat(operator().query().where("note").lt("middle").delete()).isOne();
                softly.assertThat(labels()).containsExactly("high", "zzz");
            });
        }

        @Test
        void mappedColumnWinsOverJavaName() {
            // The Java field note stores the label, while the column note stores the message.
            insert("alpha", 1.0, "zulu");
            insert("zulu", 1.0, "alpha");

            assertSoftly(softly -> {
                softly.assertThat(operator().query().where("note").eq("alpha").list())
                        .extracting(ValueRow::getLabel).containsExactly("zulu");
                softly.assertThat(operator().query().where("note").lt("middle").list())
                        .extracting(ValueRow::getLabel).containsExactly("zulu");
                softly.assertThat(operator().query().orderBy("note").list())
                        .extracting(ValueRow::getLabel).containsExactly("zulu", "alpha");
                softly.assertThat(operator().query().where("note").ne("zulu").delete()).isOne();
                softly.assertThat(labels()).containsExactly("alpha");
            });
        }

        @Test
        void nullComparisonIsRefusedBeforeQuery() {
            insert("kept", 5.0, null);
            Throwable failure = catchThrowable(() -> operator().getAll(condition("label", null, "kept")));
            assertRefused(null, failure, "explicit null comparison");
        }

        @Test
        void nullComparisonCannotReplaceDefault() {
            insert("kept", 5.0, null);
            WhereCondition filter = WhereCondition.eq("label", "kept");
            assertRefused(null, catchThrowable(() -> filter.setComparison(null)), "null comparison setter");
            assertThat(operator().getAll(filter)).hasSize(1);
        }

        @Test
        @DisplayName("a null value is refused under every comparison by getAll, exist, page and del")
        void nullValueIsRefusedByReadsAndDelete() {
            ValueRow kept = insert("kept", 5.0, null);
            insert("other", 7.0, "text null");
            for (Comparison comparison : Comparison.values()) {
                for (String column : Arrays.asList("note", "score")) {
                    List<Function<WhereCondition, Object>> calls = calls(kept).subList(0, 4);
                    for (int call = 0; call < calls.size(); call++) {
                        WhereCondition condition = condition(column, comparison, null);
                        Object[] outcome = new Object[1];
                        int index = call;
                        Throwable thrown = catchThrowable(() -> outcome[0] = calls.get(index).apply(condition));
                        assertRefused(outcome[0], thrown, "call " + call + " with " + column + " " + comparison + " null");
                    }
                }
            }
            assertThat(labels()).containsExactly("kept", "other");
        }

        @Test
        @DisplayName("updateIf refuses a null value under every comparison except EQUAL")
        void updateIfRefusesNullOutsideEqual() {
            ValueRow row = insert("row", 5.0, null);
            for (Comparison comparison : Comparison.values()) {
                if (comparison == Comparison.EQUAL) {
                    continue;
                }
                row.setLabel("changed");
                Throwable thrown = catchThrowable(() -> operator().updateIf(row, condition("note", comparison, null)));
                assertRefused(null, thrown, "updateIf note " + comparison + " null");
            }
            assertThat(labels()).containsExactly("row");
        }

        @Test
        @DisplayName("control: updateIf with a null EQUAL value still means IS NULL (#640)")
        void updateIfNullEqualStillMeansIsNull() {
            ValueRow row = insert("row", 5.0, null);
            row.setLabel("written");

            boolean written = operator().updateIf(row, condition("note", Comparison.EQUAL, null));

            assertThat(written).isTrue();
            assertThat(labels()).containsExactly("written");
        }

        @Test
        @DisplayName("a non-finite value is refused under every comparison by every call")
        void nonFiniteValueIsRefusedEverywhere() {
            ValueRow target = insert("kept", 5.0, "n");
            // A refused updateIf must not write this label, so "change no row" covers updateIf too.
            target.setLabel("changed");
            assertSoftly(softly -> {
                for (Object value : NON_FINITE) {
                    for (Comparison comparison : Comparison.values()) {
                        List<Function<WhereCondition, Object>> calls = calls(target);
                        for (int call = 0; call < calls.size(); call++) {
                            WhereCondition condition = condition("score", comparison, value);
                            int index = call;
                            Throwable thrown = catchThrowable(() -> calls.get(index).apply(condition));
                            String description = "call " + call + " with score " + comparison + " "
                                    + value + " (" + value.getClass().getSimpleName() + ")";
                            softly.assertThat(thrown).as(description).isInstanceOf(DataAccessException.class);
                            if (thrown instanceof DataAccessException) {
                                softly.assertThat(((DataAccessException) thrown).getErrorCode()).as(description)
                                        .isEqualTo(ErrorCode.DATA_ENTITY_INVALID);
                            }
                        }
                    }
                }
            });
            assertThat(labels()).containsExactly("kept");
        }

        /** Every way to store a row under the id of {@code row}, or a copy of it under a new one. */
        List<ThrowingCallable> writes(ValueRow row) {
            return List.of(
                    () -> operator().update(row),
                    () -> operator().updateCounted(row),
                    () -> operator().updateIf(row, condition("label", Comparison.EQUAL, "kept")),
                    () -> operator().updateIf(row, condition("label", Comparison.EQUAL, "no match")),
                    () -> operator().updateAll(List.of(operator().getById("other"), row)),
                    () -> operator().modify(row.getId(), read -> {
                        read.score = row.score;
                        read.ratio = row.ratio;
                        read.readings = row.readings;
                        read.extra = row.extra;
                        read.attributes = row.attributes;
                        return true;
                    }),
                    () -> operator().insert(copy(row)),
                    () -> operator().insertIfAbsent(copy(row)),
                    () -> operator().insertAll(List.of(new ValueRow(), copy(row))));
        }

        private ValueRow copy(ValueRow row) {
            ValueRow copy = new ValueRow();
            copy.score = row.score;
            copy.ratio = row.ratio;
            copy.readings = row.readings;
            copy.extra = row.extra;
            copy.attributes = row.attributes;
            return copy;
        }

        /** A row "kept" and a row "other", both with finite numbers other than zero. */
        void seedMeasurements() {
            for (String id : List.of("kept", "other")) {
                ValueRow row = new ValueRow();
                row.setId(id);
                row.setLabel(id);
                row.score = 5.0;
                row.ratio = 2.5f;
                operator().insert(row);
            }
        }

        void assertMeasurementsUnchanged() {
            assertThat(operator().getAll()).hasSize(2).allSatisfy(row -> {
                assertThat(row.score).isEqualTo(5.0);
                assertThat(row.ratio).isEqualTo(2.5f);
                assertThat(row.readings).isNull();
                assertThat(row.extra).isNull();
                assertThat(row.attributes).isNull();
                // A zero read from an unset column would not match.
                assertThat(operator().exist(condition("id", Comparison.EQUAL, row.getId()),
                        condition("ratio", Comparison.EQUAL, 2.5))).isTrue();
            });
        }

        void assertNamesField(ThrowingCallable call, String field, String row) {
            Throwable thrown = catchThrowable(call);
            assertRefused(null, thrown, field);
            assertThat(thrown).hasMessageContaining("'" + field + "'").hasMessageContaining(TABLE);
            if (row != null) {
                assertThat(thrown).hasMessageContaining("'" + row + "'");
            }
        }

        @Test
        @DisplayName("every entity write refuses a number that is not finite, names the field and stores nothing")
        @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // assertNamesField and assertMeasurementsUnchanged check every write.
        void entityWritesRefuseNonFiniteNumbers() {
            seedMeasurements();
            for (Object value : NON_FINITE) {
                Map<String, ValueRow> rows = new LinkedHashMap<>();
                for (String field : List.of("score", "ratio", "readings", "extra")) {
                    ValueRow row = operator().getById("kept");
                    double number = ((Number) value).doubleValue();
                    switch (field) {
                        case "score" -> row.score = number;
                        case "ratio" -> row.ratio = (float) number;
                        case "readings" -> row.readings = new ArrayList<>(List.of(1.0, number));
                        default -> {
                            JsonObject tree = new JsonObject();
                            tree.add("list", new Gson().toJsonTree(List.of(1)));
                            tree.getAsJsonArray("list").add((Number) value);
                            row.extra = tree;
                        }
                    }
                    rows.put(field, row);
                }
                rows.forEach((field, row) -> writes(row).forEach(write -> {
                    assertNamesField(write, field, null);
                    assertMeasurementsUnchanged();
                }));
            }
        }

        @Test
        @DisplayName("a single-column write refuses a number that is not finite once the field holds it")
        void columnWritesRefuseNonFiniteNumbers() {
            seedMeasurements();
            for (Object value : NON_FINITE) {
                for (String column : List.of("score", "ratio", "label", "readings")) {
                    assertNamesField(() -> operator().update(column, value, "kept"), storedField(column), "kept");
                    assertNamesField(() -> operator().updateCounted(column, value, "missing"), storedField(column), "missing");
                }
            }
            for (Object value : List.of(1e40d, -1e40d, "1e40", new BigDecimal("1e40"), "NaN", "-Infinity")) {
                assertNamesField(() -> operator().update("ratio", value, "kept"), "ratio", "kept");
                assertNamesField(() -> operator().updateCounted("ratio", value, "kept"), "ratio", "kept");
            }
            assertNamesField(() -> operator().update("score", new BigDecimal("1e400"), "kept"), "score", "kept");
            assertNamesField(() -> operator().update("readings", new ArrayList<>(List.of(1.0, Double.NaN)), "kept"),
                    "readings", "kept");
            assertMeasurementsUnchanged();
        }

        /** A map reads each number as a double, whatever its type was before the write. */
        @Test
        @DisplayName("a number that its field would read as an infinity is refused, and other rows are still stored")
        void refusesANumberThatOverflowsWhenItIsReadBack() throws Exception {
            seedMeasurements();
            for (Number number : List.of(new BigDecimal("1e400"), new BigDecimal("-1e309"),
                    BigInteger.TEN.pow(309).subtract(BigInteger.ONE))) {
                for (Object value : List.of(number, List.of(1, Map.of("deep", number)))) {
                    ValueRow row = operator().getById("kept");
                    row.attributes = new LinkedHashMap<>(Map.of("value", value));
                    for (ThrowingCallable write : writes(row)) {
                        assertNamesField(write, "attributes", null);
                        assertMeasurementsUnchanged();
                    }
                    assertNamesField(() -> operator().update("attributes", (Serializable) row.attributes, "kept"),
                            "attributes", "kept");
                    ValueRow missing = new ValueRow();
                    missing.setId("missing");
                    missing.attributes = row.attributes;
                    assertNamesField(() -> operator().updateCounted(missing), "attributes", "missing");
                }
            }
            operator().update("score", 7.0, "other");
            reopen();
            assertThat(operator().getById("other").score).isEqualTo(7.0);
            assertThat(operator().getAll()).hasSize(2);
        }

        @Test
        @DisplayName("control: a text that only looks like a list with a large number is stored")
        void textThatIsNotJsonIsStored() throws Exception {
            for (String text : List.of("[Code123] hi", "{e400", "[1e400")) {
                ValueRow row = new ValueRow();
                row.extra = new JsonPrimitive(text);
                operator().insert(row);
                assertThat(operator().getById(row.getId()).extra).isEqualTo(row.extra);
            }
        }

        /** The check of a tree must not need more stack than writing it does. */
        @Test
        void aDeeplyNestedTreeIsStoredAndANumberInItIsStillFound() throws Exception {
            seedMeasurements();
            ValueRow row = operator().getById("kept");
            AtomicReference<Throwable> thrown = new AtomicReference<>();
            for (Number number : List.of(1.5, Double.NaN)) {
                JsonElement tree = new JsonPrimitive(number);
                for (int depth = 0; depth < 1500; depth++) {
                    JsonArray outer = new JsonArray();
                    outer.add(tree);
                    tree = outer;
                }
                row.extra = tree;
                Thread writer = new Thread(null, () -> thrown.set(catchThrowable(() -> operator().update(row))), "writer", 1 << 20);
                writer.start();
                writer.join();
                if (number.equals(1.5)) {
                    assertThat(thrown.get()).isNull();
                }
            }
            assertNamesField(() -> {
                throw thrown.get();
            }, "extra", "kept");
        }

        /** Stores what is only in memory and opens the table again. */
        void reopen() throws Exception {
            // A database has stored each write already.
        }

        @Test
        @DisplayName("control: a field that keeps every digit stores a number that is too large for a double")
        void exactFieldsKeepLargeNumbers() throws Exception {
            BigDecimal large = new BigDecimal("1e400");
            JsonObject tree = new JsonObject();
            tree.addProperty("value", large);
            ValueRow row = new ValueRow();
            row.setId("exact");
            row.exact = large;
            row.total = BigInteger.TEN.pow(400);
            row.anyNumber = large;
            row.extra = tree;
            row.attributes = new LinkedHashMap<>(Map.of("text", "1e400", "digits", "9".repeat(400), "number", 1e300));
            operator().insert(row);
            operator().update(operator().getById("exact"));
            operator().update("exact", large.negate(), "exact");
            reopen();
            ValueRow stored = operator().getById("exact");
            assertThat(stored.exact).isEqualByComparingTo(large.negate());
            assertThat(stored.total).isEqualTo(row.total);
            assertThat(new BigDecimal(stored.anyNumber.toString())).isEqualByComparingTo(large);
            assertThat(stored.extra.getAsJsonObject().get("value").getAsBigDecimal()).isEqualByComparingTo(large);
            assertThat(stored.attributes).isEqualTo(row.attributes);
        }

        /** The Java field behind the column. */
        private String storedField(String column) {
            return "label".equals(column) ? "note" : column;
        }

        @Test
        @DisplayName("control: the largest finite numbers and null are stored")
        void finiteBoundariesAndNullAreStored() throws IllegalAccessException {
            seedMeasurements();
            ValueRow row = operator().getById("kept");
            row.ratio = -Float.MAX_VALUE;
            row.score = null;
            row.readings = new ArrayList<>(List.of(Double.MAX_VALUE, Double.MIN_VALUE));
            operator().update(row);
            operator().update("ratio", (double) Float.MAX_VALUE, "other");
            operator().update("score", null, "other");
            ValueRow stored = operator().getById("kept");
            assertThat(stored.ratio).isEqualTo(-Float.MAX_VALUE);
            assertThat(stored.score).isNull();
            assertThat(stored.readings).containsExactly(Double.MAX_VALUE, Double.MIN_VALUE);
            assertThat(operator().getById("other").ratio).isEqualTo(Float.MAX_VALUE);
            assertThat(operator().getById("other").score).isNull();
        }

        @Test
        @DisplayName("control: the same calls with a finite value answer normally")
        void finiteValueAnswers() {
            insert("low", 1.0, "a");
            ValueRow high = insert("high", 9.0, "b");

            assertSoftly(softly -> {
                softly.assertThat(operator().getAll(condition("score", Comparison.GREATER, 5.0)))
                        .extracting(ValueRow::getLabel).containsExactly("high");
                softly.assertThat(operator().exist(condition("score", Comparison.LESS, 5.0))).isTrue();
                softly.assertThat(operator().page(1, 10, condition("note", Comparison.EQUAL, "a")))
                        .extracting(ValueRow::getLabel).containsExactly("low");
                high.setNote("c");
                softly.assertThat(operator().updateIf(high, condition("score", Comparison.GREATER, 5.0f))).isTrue();
            });
            operator().del(condition("score", Comparison.LESS, 5.0));
            assertThat(labels()).containsExactly("high");
        }

        @Test
        @DisplayName("del refuses an empty condition with the typed exception")
        void delRefusesAnEmptyCondition() {
            insert("kept", 5.0, null);

            Throwable thrown = catchThrowable(() -> operator().del(WhereCondition.empty()));

            assertRefused(null, thrown, "del(WhereCondition.empty())");
            assertThat(labels()).containsExactly("kept");
        }

        @Test
        @DisplayName("exist(entity) answers false for an entity without an id")
        void existOfAnEntityWithoutIdIsFalse() {
            insert("kept", 5.0, null);

            assertThat(operator().exist(new ValueRow())).isFalse();
        }
    }

    @Table("renamed_fields")
    static class Account extends BaseDataEntity<String> {
        @Column("amount") @SerializedName("b") int balance = 7;
        @Column("memo") @SerializedName(value = "m", alternate = "note") String note;
        @Column("debit") @SerializedName("credit") int debit;
        @Column("credit") @SerializedName("debit") int credit;
    }

    @Table("cached_accounts")
    static class CachedAccount extends BaseDataEntity<String> {
        @Column("balance") int balance;
        @Column("points") int points;
        @Column("amount") @SerializedName("cached") int amount;
        @Column("memo") String note;
        @Column("display") @SerializedName("balance") transient String display = "12";
        @Column("baseline") @SerializedName("points") static int baseline;
        @Column("cached") transient int cached;
    }

    abstract class RelationalContract extends Contract {
        HikariDataSource pool;

        /** Control for #2100: a class that names its own JSON adapter is written as that adapter says. */
        @Test
        void aPlayerTypeWithItsOwnAdapterIsStillStored() throws Exception {
            Object given = new ByteBuddy().subclass(Object.class).implement(OfflinePlayer.class)
                    .annotateType(AnnotationDescription.Builder.ofType(JsonAdapter.class)
                            .define("value", FixedId.class).build())
                    .make().load(getClass().getClassLoader()).getLoaded().getDeclaredConstructor().newInstance();
            ValueRow row = insert("before", 1.0, null);

            operator().update("owner_id", given, row.getId());

            assertThat(operator().getById(row.getId()).owner).isEqualTo(FixedId.ID);
            assertThat(operator().getAll(WhereCondition.eq("owner_id", given))).hasSize(1);
            assertPlayerRefusedByFilter(given);
        }

        /** Filters in memory compare the object itself and never use the adapter. */
        void assertPlayerRefusedByFilter(Object given) {
            assertThatThrownBy(() -> operator().query().where("owner_id").ne(given).delete())
                    .isInstanceOf(DataAccessException.class);
            assertThat(labels()).containsExactly("before");
        }

        @Test
        void excludedFieldsCannotOverwriteBoundMembers() throws Exception {
            RelationalTestEngines.dropTableIfExists(pool, "cached_accounts");
            try {
                DataOperator<CachedAccount> rows = operator() instanceof SQLiteDataOperator<?>
                        ? new SQLiteDataOperator<>(pool, CachedAccount.class) : new MysqlDataOperator<>(pool, CachedAccount.class);
                CachedAccount sample = new CachedAccount();
                sample.setId("a");
                sample.balance = 99;
                sample.points = 98;
                sample.amount = 97;
                rows.insert(sample);

                CachedAccount read = rows.getById("a");
                read.note = "updated";
                rows.update(read);
                CachedAccount saved = rows.getById("a");
                assertSoftly(softly -> {
                    softly.assertThat(saved.balance).isEqualTo(99);
                    softly.assertThat(saved.points).isEqualTo(98);
                    softly.assertThat(saved.amount).isEqualTo(97);
                    softly.assertThat(saved.note).isEqualTo("updated");
                    softly.assertThatCode(() -> rows.update("display", "text", "a")).doesNotThrowAnyException();
                });
            } finally {
                RelationalTestEngines.dropTableIfExists(pool, "cached_accounts");
            }
        }

        @Test
        void renamedFieldsSurviveSqlReadsAndSaves() throws Exception {
            RelationalTestEngines.dropTableIfExists(pool, "renamed_fields");
            try {
                DataOperator<Account> rows = operator() instanceof SQLiteDataOperator<?>
                        ? new SQLiteDataOperator<>(pool, Account.class) : new MysqlDataOperator<>(pool, Account.class);
                Account sample = new Account();
                sample.setId("a");
                sample.balance = 99;
                sample.note = "before";
                sample.debit = 11;
                sample.credit = 22;
                rows.insert(sample);

                Account read = rows.getById("a");
                assertSoftly(softly -> {
                    softly.assertThat(read.balance).isEqualTo(99);
                    softly.assertThat(read.note).isEqualTo("before");
                    softly.assertThat(read.debit).isEqualTo(11);
                    softly.assertThat(read.credit).isEqualTo(22);
                });
                read.note = "updated";
                rows.update(read);
                var all = rows.getAll();
                assertThat(all).singleElement().satisfies(row -> {
                    assertThat(row.balance).isEqualTo(99);
                    assertThat(row.note).isEqualTo("updated");
                });
                all.getFirst().note = "batch";
                rows.updateAll(all);
                assertThat(rows.getAll(WhereCondition.eq("memo", "batch")))
                        .extracting(row -> row.balance).containsExactly(99);
                rows.update("amount", 101, "a");
                assertThat(rows.getById("a").balance).isEqualTo(101);

                // H2 does not support the MySQL dialect's exact text comparison.
                if (this instanceof RealSqlite || this instanceof RealMysql) {
                    assertThat(rows.modify("a", row -> {
                        row.balance++;
                        return true;
                    })).isEqualTo(ModifyResult.WRITTEN);
                    assertThat(rows.getById("a").balance).isEqualTo(102);
                }
            } finally {
                RelationalTestEngines.dropTableIfExists(pool, "renamed_fields");
            }
        }

        @Test
        void batchedDeleteUsesOneOrderedSlice() {
            List<ValueRow> rows = new ArrayList<>();
            for (int i = 0; i < 110; i++) {
                ValueRow row = new ValueRow();
                row.setLabel("match");
                row.score = (double) i;
                rows.add(row);
            }
            operator().insertAll(rows);
            assertThat(operator().query().where("label").eq("match")
                    .orderBy("score").offset(2).limit(105).delete()).isEqualTo(105);
            assertThat(operator().getAll()).extracting(row -> row.score)
                    .containsExactlyInAnyOrder(0.0, 1.0, 107.0, 108.0, 109.0);
        }

        @Test
        void uuidUpdateStoresTextInStringField() throws SQLException {
            ValueRow row = insert("before", 1.0, null);
            UUID value = UUID.randomUUID();

            operator().update("label", value, row.getId());

            assertThat(operator().getById(row.getId()).getLabel()).isEqualTo(value.toString());
            assertStoredScalar("label", value, value.toString());
        }

        @Test
        void stringFieldPreservesLiteralTreeAndNullValues() throws SQLException {
            String id = insert("before", 1.0, null).getId();

            operator().update("label", "true", id);
            assertStoredScalar("label", "true", "true");
            JsonPrimitive ambiguous = new JsonPrimitive("true");
            operator().update("label", ambiguous, id);
            assertStoredScalar("label", ambiguous, "\"true\"");
            JsonPrimitive plain = new JsonPrimitive("plain");
            operator().update("label", plain, id);
            assertStoredScalar("label", plain, "plain");

            operator().update("label", null, id);
            assertThat(operator().getById(id).getLabel()).isNull();
        }

        @Test
        void typedConditionsMatchStoredValues() {
            ValueRow row = new ValueRow();
            row.owner = UUID.randomUUID();
            row.setId(row.owner.toString());
            row.mode = Mode.OPEN;
            row.at = LocalDateTime.of(2026, 12, 12, 1, 2, 3);
            operator().insert(row);

            WhereCondition[] typed = {
                    WhereCondition.eq("owner_id", row.owner),
                    WhereCondition.eq("mode", row.mode),
                    WhereCondition.eq("event_time", row.at)
            };
            assertThat(operator().getAll(WhereCondition.eq("owner_id", row.owner.toString()),
                    WhereCondition.eq("mode", "OPEN"), WhereCondition.eq("event_time", row.at.toString())))
                    .hasSize(1);
            assertThat(operator().getAll(typed)).hasSize(1);
            assertThat(operator().exist(typed)).isTrue();
            row.setLabel("changed");
            assertThat(operator().updateIf(row, typed)).isTrue();
            assertThat(operator().getById(row.owner).getLabel()).isEqualTo("changed");
            operator().del(typed);
            assertThat(operator().getAll()).isEmpty();
        }

        @Test
        void textIdArgumentsKeepDistinctKeys() {
            StringBuilder id = new StringBuilder("a=b");
            ValueRow literal = new ValueRow();
            literal.setId(id.toString());
            ValueRow escaped = new ValueRow();
            escaped.setId("a\\u003db");
            escaped.setLabel("untouched");
            operator().insert(literal);
            operator().insert(escaped);

            assertThat(operator().getById(id).getId()).isEqualTo(literal.getId());
            assertThat(operator().getAll(WhereCondition.eq("id", id)))
                    .extracting(ValueRow::getId).containsExactly(literal.getId());
            operator().update("label", "changed", id);
            assertThat(operator().getById(literal.getId()).getLabel()).isEqualTo("changed");
            operator().delById(id);
            assertThat(operator().getById(literal.getId())).isNull();
            assertThat(operator().getById(escaped.getId()).getLabel()).isEqualTo("untouched");
        }

        @Test
        void dateIdMatchesLiteralText() {
            LocalDate id = LocalDate.of(2026, 12, 12);
            ValueRow row = new ValueRow();
            row.setId(id.toString());
            operator().insert(row);
            assertThat(operator().getById(id).getId()).isEqualTo(row.getId());
        }

        @Test
        void typedIdMatchesStringKey() {
            UUID id = UUID.randomUUID();
            ValueRow row = new ValueRow();
            row.setId(id.toString());
            operator().insert(row);
            assertThat(operator().getById(id).getId()).isEqualTo(row.getId());
            operator().update("label", "changed", id);
            assertThat(operator().getById(row.getId()).getLabel()).isEqualTo("changed");
            operator().delById(id);
            assertThat(operator().getAll()).isEmpty();
        }

        @Test
        void columnUpdatesRoundTrip() throws SQLException {
            ValueRow row = insert("label", 1.0, null);
            UUID owner = UUID.randomUUID();
            LocalDateTime at = LocalDateTime.of(2027, 1, 1, 0, 0);
            operator().update("mode", Mode.CLOSED, row.getId());
            assertStoredScalar("mode", Mode.CLOSED, "CLOSED");
            assertThat(operator().getById(row.getId()).mode).isEqualTo(Mode.CLOSED);
            operator().update("event_time", at, row.getId());
            assertStoredScalar("event_time", at, at.toString());
            assertThat(operator().getById(row.getId()).at).isEqualTo(at);
            operator().update("owner_id", owner, row.getId());
            assertStoredScalar("owner_id", owner, owner.toString());
            assertThat(operator().getById(row.getId()).owner).isEqualTo(owner);
        }

        @Test
        void characterWritesStoreText() throws SQLException {
            ValueRow row = characterRow('x');
            operator().insert(row);
            assertStoredScalar("grade", 'x', "x");
            operator().update("label", 'y', row.getId());
            assertStoredScalar("label", 'y', "y");
        }

        private void assertStoredScalar(String column, Object value, String expected) throws SQLException {
            // The compatibility reader also accepts quoted values, so inspect the stored text directly.
            try (var connection = pool.getConnection();
                 var statement = connection.createStatement();
                 var rows = statement.executeQuery("SELECT * FROM " + TABLE)) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getString(column)).isEqualTo(expected);
            }
            assertThat(operator().getAll(WhereCondition.eq(column, value))).hasSize(1);
        }

        @Test
        void legacyQuotedColumnsRoundTrip() throws SQLException {
            UUID owner = UUID.randomUUID();
            try (var connection = pool.getConnection();
                 var statement = connection.prepareStatement("INSERT INTO " + TABLE
                         + " (id, owner_id, event_time, mode, label) VALUES (?, ?, ?, ?, ?)")) {
                statement.setString(1, "legacy");
                statement.setString(2, "\"" + owner + "\"");
                statement.setString(3, "\"2027-01-01T00:00\"");
                statement.setString(4, "\"OPEN\"");
                statement.setString(5, "\"literal\"");
                statement.executeUpdate();
            }
            ValueRow row = operator().getById("legacy");
            assertThat(row.owner).isEqualTo(owner);
            assertThat(row.at).isEqualTo(LocalDateTime.of(2027, 1, 1, 0, 0));
            assertThat(row.mode).isEqualTo(Mode.OPEN);
            assertThat(row.getLabel()).isEqualTo("\"literal\"");
        }

        @Test
        void stringIdsStayLiteral() throws Exception {
            String id = "bob's=a&b<>\"\\u0027";
            ValueRow row = new ValueRow();
            row.setId(id);
            operator().insert(row);
            try (var connection = pool.getConnection();
                 var statement = connection.createStatement();
                 var rows = statement.executeQuery("SELECT id FROM " + TABLE)) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getString(1)).isEqualTo(id);
            }
            assertThat(operator().exist(row)).isTrue();
            operator().update(operator().getById(id));
            operator().updateAll(operator().getAll());
            assertThat(operator().getById(id).getId()).isEqualTo(id);
            operator().delById(id);
            assertThat(operator().getAll()).isEmpty();
            operator().insertAll(Collections.singletonList(row));
            assertThat(operator().getById(id).getId()).isEqualTo(id);
        }
    }

    @Nested
    @DisplayName("Real SQLite (the driver Paper bundles)")
    class RealSqlite extends RelationalContract {
        @TempDir
        Path tempDir;

        private SQLiteDataOperator<ValueRow> operator;

        /** Control for #2100: other types keep the text that SQLite gives them. */
        @Test
        void otherObjectsKeepTheirTextOnSqlite() {
            ValueRow row = insert("before", 1.0, null);
            NamespacedKey key = NamespacedKey.minecraft("stone");
            operator().update("label", key, row.getId());
            assertThat(labels()).containsExactly("minecraft:stone");
            assertThat(operator().getAll(WhereCondition.eq("label", key))).hasSize(1);
        }

        @Test
        void sqliteKeepsExistingStringBindings() {
            String id = insert("before", 1.0, null).getId();
            assertLabelUpdate(id, true, "1");
            assertLabelUpdate(id, new Date(0), "0");
            assertLabelUpdate(id, LocalDateTime.of(2027, 1, 1, 0, 0), "2027-01-01T00:00");
            assertLabelUpdate(id, new ArrayList<>(List.of("a", "b")), "[a, b]");
        }

        /** Rows that an earlier version stored: SQLite keeps an infinity as a number, or as Inf in a text column. */
        @Test
        void aStoredInfinityIsReportedByTableRowAndField() throws Exception {
            seedMeasurements();
            for (String[] stored : new String[][] {{"score", "1e999"}, {"score", "-1e999"}, {"ratio", "1e999"}}) {
                try (var connection = pool.getConnection(); var statement = connection.createStatement()) {
                    statement.executeUpdate("UPDATE " + TABLE + " SET " + stored[0] + " = " + stored[1] + " WHERE id = 'kept'");
                }
                assertNamesField(() -> operator().getById("kept"), stored[0], "kept");
                assertNamesField(() -> operator().getAll(), stored[0], "kept");
                assertThat(operator().getById("other").score).isEqualTo(5.0);
                operator().update(stored[0], 5.0, "kept");
                assertThat(operator().getAll()).hasSize(2);
            }
        }

        @Test
        void aRowWithoutAnIdAndAnInfinityDoesNotKeepTheTableClosed() throws SQLException {
            try (var connection = pool.getConnection(); var statement = connection.createStatement()) {
                statement.executeUpdate("INSERT INTO " + TABLE + " (id, ratio) VALUES (NULL, 1e999)");
            }
            operator = new SQLiteDataOperator<>(pool, ValueRow.class);
            assertThat(operator.query().count()).isOne();
        }

        @Test
        void sqliteStoresCharactersAsText() throws SQLException {
            operator().insert(characterRow('7'));
            try (var connection = pool.getConnection();
                 var statement = connection.createStatement();
                 var rows = statement.executeQuery("SELECT typeof(grade), hex(grade), typeof(initial) FROM " + TABLE)) {
                assertThat(rows.next()).isTrue();
                assertThat(List.of(rows.getString(1), rows.getString(2), rows.getString(3)))
                        .containsExactly("text", "37", "text");
            }
        }

        @Test
        void sqliteRefusesABlobInAStringField() {
            String id = insert("before", 1.0, null).getId();
            byte[] bytes = "hello".getBytes(StandardCharsets.UTF_8);
            assertThatThrownBy(() -> operator().update("label", bytes, id))
                    .isInstanceOf(DataAccessException.class).hasNoCause();
            assertThat(operator().getById(id).getLabel()).isEqualTo("before");
        }

        @BeforeEach
        void open() {
            pool = RelationalTestEngines.realSqlite(tempDir.toFile());
            operator = new SQLiteDataOperator<>(pool, ValueRow.class);
        }

        @AfterEach
        void close() {
            pool.close();
        }

        @Override
        DataOperator<ValueRow> operator() {
            return operator;
        }
    }

    @Nested
    @DisplayName("SQLiteDataOperator over H2 in MySQL mode")
    class H2SqliteOperator extends RelationalContract {
        private SQLiteDataOperator<ValueRow> operator;

        @BeforeEach
        void open() {
            pool = RelationalTestEngines.h2MysqlMode("cv_h2_sqlite_" + UUID.randomUUID().toString().replace("-", ""));
            operator = new SQLiteDataOperator<>(pool, ValueRow.class);
        }

        @AfterEach
        void close() throws SQLException {
            RelationalTestEngines.dropTableIfExists(pool, TABLE);
            pool.close();
        }

        @Override
        DataOperator<ValueRow> operator() {
            return operator;
        }
    }

    @Nested
    @DisplayName("MysqlDataOperator over H2 in MySQL mode")
    class H2MysqlOperator extends RelationalContract {
        private MysqlDataOperator<ValueRow> operator;

        @Test
        @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // Assertions run in the shared helper.
        void spaceSurvivesCharColumn() throws SQLException {
            assertSpaceSurvivesCharColumn(pool);
        }

        @BeforeEach
        void open() {
            pool = RelationalTestEngines.h2MysqlMode("cv_h2_mysql_" + UUID.randomUUID().toString().replace("-", ""));
            operator = new MysqlDataOperator<>(pool, ValueRow.class);
        }

        @AfterEach
        void close() throws SQLException {
            RelationalTestEngines.dropTableIfExists(pool, TABLE);
            pool.close();
        }

        @Override
        DataOperator<ValueRow> operator() {
            return operator;
        }
    }

    @Nested
    @DisplayName("Real MySQL (throwaway local database)")
    @EnabledIfSystemProperty(named = RelationalTestEngines.MYSQL_URL_PROPERTY, matches = ".+")
    class RealMysql extends RelationalContract {
        private MysqlDataOperator<ValueRow> operator;

        @Test
        @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // Assertions run in the shared storage contract.
        void storedValuesThatDoNotFit() throws Exception {
            RelationalTestEngines.dropTableIfExists(pool, "members");
            try {
                StoredValueFitTest.mysqlRoundTrip(pool);
            } finally {
                RelationalTestEngines.dropTableIfExists(pool, "members");
            }
        }

        @Table("json_payload")
        static class JsonRow extends BaseDataEntity<String> {
            @Column(value = "payload", type = "JSON") String text;
        }

        private MysqlDataOperator<JsonRow> jsonRows(String... values) throws SQLException {
            RelationalTestEngines.dropTableIfExists(pool, "json_payload");
            var rows = new MysqlDataOperator<>(pool, JsonRow.class);
            for (String value : values) {
                var row = new JsonRow();
                row.setId(value);
                row.text = value;
                rows.insert(row);
            }
            return rows;
        }

        @Test
        void jsonDeleteKeepsLargerNumbers() throws SQLException {
            var rows = jsonRows("1", "5", "50", "500", "{\"a\":1}");
            rows.del(WhereCondition.lt("payload", 10));
            assertThat(rows.getAll()).extracting(JsonRow::getId).containsExactlyInAnyOrder("50", "500", "{\"a\":1}");
        }

        @Test
        void jsonConditionsKeepNumericBindings() throws SQLException {
            var rows = jsonRows("7", "\"7\"", "50");
            var seven = WhereCondition.eq("payload", 7);
            assertThat(rows.getAll(seven)).extracting(JsonRow::getId).containsExactly("7");
            assertThat(rows.exist(seven, WhereCondition.eq("id", "7"))).isTrue();
            assertThat(rows.query().where("payload").eq(7).count()).isOne();
            assertThat(rows.query().where("payload").in(List.of(7)).list()).isEmpty();
            assertThat(rows.query().where("payload").ne(7).count()).isEqualTo(3);
            var row = rows.getById("7");
            row.text = "9";
            assertThat(rows.updateIf(row, seven)).isTrue();
            assertThat(rows.getById("7").text).isEqualTo("9");
            assertThatThrownBy(() -> rows.update("payload", 7, "7")).isInstanceOf(DataAccessException.class);
            assertThat(rows.getById("7").text).isEqualTo("9");
        }

        @Table("race_rows")
        static class RaceRow extends BaseDataEntity<String> {
            static final List<Integer> EVENTS = new CopyOnWriteArrayList<>();
            @Column(value = "points", type = "INT") int points;

            @Override public void onDelete() {
                EVENTS.add(points);
            }
        }

        private MysqlDataOperator<RaceRow> seedRace(int size) throws SQLException {
            RelationalTestEngines.dropTableIfExists(pool, "race_rows");
            var rows = new MysqlDataOperator<>(pool, RaceRow.class);
            rows.setTransactionManager(new DataSourceTransactionManager(pool));
            RaceRow.EVENTS.clear();
            List<RaceRow> seed = new ArrayList<>();
            for (int i = 1; i <= size; i++) {
                RaceRow row = new RaceRow();
                row.setId("r" + i);
                row.points = i;
                seed.add(row);
            }
            rows.insertAll(seed);
            return rows;
        }

        @Test
        void deleteObservesConcurrentChangesAfterSelection() throws SQLException {
            var rows = seedRace(4);
            var query = new QueryImpl<>(rows) {
                @Override public List<RaceRow> list() {
                    var selected = super.list();
                    CompletableFuture.runAsync(() -> {
                        rows.update("points", 0, "r2");
                        rows.delById("r3");
                    }).orTimeout(10, TimeUnit.SECONDS).join();
                    return selected;
                }
            };
            assertThat(query.where("points").gt(0).orderBy("points").delete()).isEqualTo(3);
            assertThat(RaceRow.EVENTS).containsExactly(3, 1, 0, 4);
            assertThat(rows.getAll()).isEmpty();
        }

        @Test
        void oppositeOrderDeletesLockTheSameBatchOnce() throws Exception {
            var rows = seedRace(100);
            var start = new CyclicBarrier(2);
            try (var executor = Executors.newFixedThreadPool(2)) {
                var ascending = executor.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return rows.query().where("points").gt(0).orderBy("points").delete();
                });
                var descending = executor.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return rows.query().where("points").gt(0).orderByDesc("points").delete();
                });
                assertThat(ascending.get(30, TimeUnit.SECONDS) + descending.get(30, TimeUnit.SECONDS)).isEqualTo(100);
                assertThat(RaceRow.EVENTS).hasSize(100).doesNotHaveDuplicates();
                assertThat(rows.getAll()).isEmpty();
            }
        }

        private record NumberResult(String stored, List<String> equalIds, List<String> memberIds) {}

        private NumberResult writeAndQuery(DataOperator<ValueRow> store, Number value) {
            store.update("label", value, "current");
            return new NumberResult(store.getById("current").getLabel(),
                    store.getAll(WhereCondition.eq("label", value)).stream().map(ValueRow::getId).sorted().toList(),
                    store.query().where("label").in(List.of(value)).list().stream()
                            .map(ValueRow::getId).sorted().toList());
        }

        @Test
        void randomNumericTextAndMatchesAgreeAcrossRealBackends(@TempDir Path directory) throws IOException {
            Random random = new Random(1661);
            List<Number> numbers = new ArrayList<>(List.of(0.1f, 0.1 + 0.2, 1e-5, 1e15, Double.MIN_VALUE,
                    Double.MAX_VALUE, Float.MIN_VALUE, Float.MAX_VALUE));
            for (int i = 0; i < 16; i++) {
                numbers.add(random.nextFloat());
                numbers.add(1 + random.nextDouble());
                numbers.add(Math.scalb(1 + random.nextDouble(), i % 2 == 0 ? -120 : 120));
            }
            try (var sqlitePool = RelationalTestEngines.realSqlite(directory.toFile())) {
                var sqlite = new SQLiteDataOperator<>(sqlitePool, ValueRow.class);
                var json = new SimpleJsonDataOperator<>(Files.createDirectory(directory.resolve("json")).toString(),
                        ValueRow.class);
                for (DataOperator<ValueRow> store : List.of(operator, sqlite, json)) {
                    for (String label : List.of("current", "0.100000001490116", "0.3", "1.0e-05", "1.0e+15")) {
                        ValueRow row = new ValueRow();
                        row.setId(label);
                        row.setLabel(label);
                        store.insert(row);
                    }
                }
                for (Number number : numbers) {
                    var expected = new NumberResult(number.toString(), List.of("current"), List.of("current"));
                    assertThat(List.of(writeAndQuery(operator, number), writeAndQuery(sqlite, number),
                            writeAndQuery(json, number))).as("MySQL, SQLite, JSON for %s", number)
                            .containsExactly(expected, expected, expected);
                }
            }
        }

        @Test
        void mysqlKeepsExistingStringBindings() {
            String id = insert("before", 1.0, null).getId();
            assertLabelUpdate(id, true, "1");
            Date epoch = new Date(0);
            String localTimestamp = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss")
                    .withZone(ZoneId.systemDefault()).format(epoch.toInstant());
            assertLabelUpdate(id, epoch, localTimestamp);
            assertLabelUpdate(id, LocalDateTime.of(2027, 1, 1, 0, 0), "2027-01-01 00:00:00");
            assertLabelUpdate(id, "hello".getBytes(StandardCharsets.UTF_8), "hello");
        }

        @Test
        void mysqlStillRejectsSerializedObjectsInTextColumns() {
            String id = insert("before", 1.0, null).getId();
            assertThatThrownBy(() -> operator().update("label", new ArrayList<>(List.of("a", "b")), id))
                    .isInstanceOf(DataAccessException.class).hasCauseInstanceOf(SQLException.class);
            assertThat(operator().getById(id).getLabel()).isEqualTo("before");
        }

        @BeforeEach
        void open() throws SQLException {
            pool = RelationalTestEngines.realMysql();
            RelationalTestEngines.dropTableIfExists(pool, TABLE);
            operator = new MysqlDataOperator<>(pool, ValueRow.class);
        }

        @Test
        void nonStrictSessionStillRejectsNullInNotNullColumn() throws SQLException {
            try (var connection = pool.getConnection(); var schema = connection.createStatement()) {
                schema.executeUpdate("ALTER TABLE " + TABLE + " MODIFY label VARCHAR(255) NOT NULL");
            }
            var manager = new DataSourceTransactionManager(pool);
            operator.setTransactionManager(manager);
            ValueRow valid = new ValueRow();
            valid.setLabel("valid");
            manager.begin();
            try (var session = manager.getConnection().createStatement()) {
                session.execute("SET SESSION sql_mode = ''");
                assertThatThrownBy(() -> operator.insertAll(List.of(valid, new ValueRow())))
                        .isInstanceOf(DataAccessException.class).hasCauseInstanceOf(java.sql.BatchUpdateException.class);
                assertThatThrownBy(manager::commit).isInstanceOf(UnexpectedRollbackException.class);
            } finally {
                if (manager.hasActiveTransaction()) {
                    manager.rollback();
                }
            }
            assertThat(operator.getAll()).isEmpty();
        }

        @Test
        void insertAllGroupsRowsOnTheServer() throws Exception {
            var manager = new DataSourceTransactionManager(pool);
            operator.setTransactionManager(manager);
            List<ValueRow> batch = new ArrayList<>();
            for (int index = 0; index < 1000; index++) {
                ValueRow row = new ValueRow();
                row.setLabel("item-" + index);
                batch.add(row);
            }
            manager.begin();
            try {
                long before = insertStatements(manager.getConnection());
                operator.insertAll(batch);
                long statements = insertStatements(manager.getConnection()) - before;
                assertThat(statements).isBetween(1L, 10L);
                assertThat(operator.getAll()).hasSize(batch.size());
                assertThat(batch).extracting(ValueRow::getId).doesNotContainNull().doesNotHaveDuplicates();
                ValueRow last = batch.getLast();
                String key = last.getId();
                last.setId("changed");
                last.setLabel("updated");
                operator.update(last);
                assertThat(operator.getById(key).getLabel()).isEqualTo("updated");
            } finally {
                manager.rollback();
            }
            assertThat(operator.getAll()).isEmpty();
        }

        @Test
        void charactersSurviveGroupedInsertInTransaction() throws Exception {
            var manager = new DataSourceTransactionManager(pool);
            operator.setTransactionManager(manager);
            List<ValueRow> batch = CHARACTERS.stream().map(this::characterRow).toList();
            manager.begin();
            try {
                long before = insertStatements(manager.getConnection());
                operator.insertAll(batch);
                // One statement for all rows proves that this did not fall back to the JDBC batch.
                assertThat(insertStatements(manager.getConnection()) - before).isOne();
                manager.commit();
            } finally {
                if (manager.hasActiveTransaction()) {
                    manager.rollback();
                }
            }
            for (int i = 0; i < batch.size(); i++) {
                assertCharacter(batch.get(i).getId(), CHARACTERS.get(i));
            }
        }

        private long insertStatements(Connection connection) throws SQLException {
            try (var statement = connection.createStatement();
                 var result = statement.executeQuery("SHOW SESSION STATUS LIKE 'Com_insert'")) {
                assertThat(result.next()).isTrue();
                return result.getLong(2);
            }
        }

        @Test
        void duplicateAfterChunkBoundaryRollsBackEarlierInserts() throws SQLException {
            var manager = new DataSourceTransactionManager(pool);
            operator.setTransactionManager(manager);
            ValueRow existing = insert("kept", 1.0, null);
            List<ValueRow> batch = new ArrayList<>();
            for (int index = 0; index < 1200; index++) {
                ValueRow row = new ValueRow();
                row.setLabel("雪'\\".repeat(60));
                row.setNote("雪'\\".repeat(60));
                batch.add(row);
            }
            batch.add(existing);
            manager.begin();
            try {
                long before = insertStatements(manager.getConnection());
                assertThatThrownBy(() -> operator.insertAll(batch)).isInstanceOf(DataAccessException.class)
                        .hasRootCauseInstanceOf(java.sql.SQLIntegrityConstraintViolationException.class);
                assertThat(insertStatements(manager.getConnection()) - before).isBetween(2L, 100L);
                // The first chunk was written inside the outer transaction before the last failed.
                ValueRow first = batch.getFirst();
                assertThat(operator.getById(first.getId()).getLabel()).isEqualTo(first.getLabel());
                assertThatThrownBy(manager::commit).isInstanceOf(UnexpectedRollbackException.class);
            } finally {
                if (manager.hasActiveTransaction()) {
                    manager.rollback();
                }
            }
            assertThat(operator.getAll()).extracting(ValueRow::getLabel).containsExactly("kept");
        }

        @Test
        void realMysqlUpgrade() throws SQLException {
            RelationalTestEngines.dropTableIfExists(pool, "upgrade_row");
            assertThat(RelationalSchemaUpgradeTest.upgradeAndReadLegacyValue(pool,
                    () -> new MysqlDataOperator<>(pool, RelationalSchemaUpgradeTest.Row.class)))
                    .isEqualTo("keep");
        }

        @Test
        @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // Assertions run in the shared helper.
        void spaceSurvivesCharColumn() throws SQLException {
            assertSpaceSurvivesCharColumn(pool);
        }

        @Test
        @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // Assertions run in the shared helper.
        void concurrentColumnAddition() throws SQLException {
            RelationalTestEngines.dropTableIfExists(pool, "upgrade_row");
            RelationalSchemaUpgradeTest.openAfterRivalAddsColumns(pool,
                    source -> new MysqlDataOperator<>(source, RelationalSchemaUpgradeTest.Row.class));
        }

        @Test
        @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // Assertions run in the shared helper.
        void concurrentColumnAdditionUsesTheStoredType() throws SQLException {
            RelationalTestEngines.dropTableIfExists(pool, "upgrade_row");
            RelationalSchemaUpgradeTest.openAfterRivalAddsNumericColumn(pool);
        }

        @Test
        void twoServersUpgradeTheSameTable() throws Exception {
            RelationalTestEngines.dropTableIfExists(pool, "upgrade_row");
            RelationalSchemaUpgradeTest.oldTable(pool);
            // Both operators have read the old columns before either one alters the table.
            var bothMissing = new CyclicBarrier(2);
            try (var servers = Executors.newFixedThreadPool(2)) {
                List<java.util.concurrent.Future<String>> opened = new ArrayList<>();
                for (int server = 0; server < 2; server++) {
                    var source = RelationalSchemaUpgradeTest.beforeFirstAlter(pool,
                            () -> bothMissing.await(20, TimeUnit.SECONDS));
                    opened.add(servers.submit(() -> new MysqlDataOperator<>(source,
                            RelationalSchemaUpgradeTest.Row.class).getById("old").region));
                }
                for (var region : opened) {
                    assertThat(region.get(60, TimeUnit.SECONDS)).isEqualTo("spawn");
                }
            }
        }

        @Test
        void invisibleColumnSurvivesReopen() throws SQLException {
            RelationalTestEngines.dropTableIfExists(pool, "upgrade_row");
            assertThat(RelationalSchemaUpgradeTest.reopenAndReadInvisibleWorld(pool)).isEqualTo("nether");
        }

        @Test
        void jsonColumnRoundTrip() throws SQLException {
            RelationalTestEngines.dropTableIfExists(pool, "json_column_row");
            try {
                var loaded = RelationalJsonColumnTest.roundTrip(
                        new MysqlDataOperator<>(pool, RelationalJsonColumnTest.Row.class));
                assertThat(loaded.tags).containsExactly("x", "y");
            } finally {
                RelationalTestEngines.dropTableIfExists(pool, "json_column_row");
            }
        }

        @AfterEach
        void close() throws SQLException {
            RelationalTestEngines.dropTableIfExists(pool, TABLE);
            pool.close();
        }

        @Override
        DataOperator<ValueRow> operator() {
            return operator;
        }
    }

    @Nested
    @DisplayName("JSON")
    class Json extends Contract {
        @TempDir
        Path tempDir;

        private SimpleJsonDataOperator<ValueRow> operator;

        /** Control for #2100: JSON refuses other objects as before. */
        @Test
        void otherObjectsAreStillNotSerializable() {
            ValueRow row = insert("before", 1.0, null);
            NamespacedKey key = NamespacedKey.minecraft("stone");
            assertThatThrownBy(() -> operator().update("label", key, row.getId()))
                    .hasMessageContaining("not serializable");
            assertThatThrownBy(() -> operator().getAll(WhereCondition.eq("label", key)))
                    .hasMessageContaining("not serializable");
        }

        @Test
        void uuidUpdateStoresTextInStringField() {
            UUID value = UUID.randomUUID();
            assertLabelUpdate(insert("before", 1.0, null).getId(), value, value.toString());
        }

        @Test
        void jsonKeepsExistingStringBindings() {
            String id = insert("before", 1.0, null).getId();
            assertLabelUpdate(id, true, "true");
            Date epoch = new Date(0);
            assertLabelUpdate(id, epoch, new Gson().toJsonTree(epoch).getAsString());
            assertLabelUpdate(id, LocalDateTime.of(2027, 1, 1, 0, 0), "2027-01-01T00:00");
            assertLabelUpdate(id, Mode.OPEN, "OPEN");
            for (Object value : List.of("hello".getBytes(StandardCharsets.UTF_8), new ArrayList<>(List.of("a", "b")))) {
                assertThatThrownBy(() -> operator().update("label", value, id))
                        .isInstanceOf(DataAccessException.class).hasNoCause();
                assertThat(operator().getById(id).getLabel()).isEqualTo("OPEN");
            }
        }

        /** Files that were edited by hand, or that an earlier version wrote. */
        @Test
        void aStoredInfinityIsReportedByTableRowAndField() throws Exception {
            Path rows = tempDir.resolve("json").resolve("rows");
            Files.writeString(rows.resolve("kept.json"), "{\"id\": \"kept\", \"note\": \"kept\", \"ratio\": 1e40}");
            Files.writeString(rows.resolve("other.json"), "{\"id\": \"other\", \"note\": \"other\", \"score\": 5.0, \"ratio\": 2.5}");
            open();
            assertNamesField(() -> operator().getById("kept"), "ratio", "kept");
            assertNamesField(() -> operator().getAll(), "ratio", "kept");
            assertThat(operator().getAll(condition("ratio", Comparison.LESS, 3.0))).hasSize(1);
            operator().update("ratio", 2.5, "kept");
            assertThat(operator().getAll()).hasSize(2);
            operator.flush();
            open();
            assertThat(operator().getById("kept").ratio).isEqualTo(2.5f);
        }

        @BeforeEach
        void open() throws IOException {
            Path tableDirectory = Files.createDirectories(tempDir.resolve("json").resolve("rows"));
            operator = new SimpleJsonDataOperator<>(tableDirectory.toFile().getAbsolutePath(), ValueRow.class);
        }

        @Override
        void reopen() throws Exception {
            operator.flush();
            open();
        }

        @Override
        DataOperator<ValueRow> operator() {
            return operator;
        }
    }
}
