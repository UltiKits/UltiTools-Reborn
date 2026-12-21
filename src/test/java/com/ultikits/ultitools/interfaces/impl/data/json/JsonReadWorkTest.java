package com.ultikits.ultitools.interfaces.impl.data.json;

import static com.ultikits.ultitools.entities.WhereCondition.eq;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonSerializer;
import com.google.gson.TypeAdapter;
import com.google.gson.annotations.JsonAdapter;
import com.google.gson.annotations.SerializedName;
import com.google.gson.reflect.TypeToken;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonWriter;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.entities.WhereCondition;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.interfaces.DataOperator.LikeType;
import com.ultikits.ultitools.utils.JsonPathUtil;

class JsonReadWorkTest {
    @TempDir Path root;
    private SimpleJsonDataOperator<Row> rows;

    @BeforeEach
    void seed() {
        rows = new SimpleJsonDataOperator<>(root.resolve("rows").toString(), Row.class);
        for (int i = 0; i < 12; i++) {
            rows.insert(new Row("r" + i));
        }
        Probe.reset();
    }

    @Test
    void idEqualityUsesTheKeyAndStillChecksTheWholeConjunction() {
        assertThat(rows.exist(eq("ID", "missing"))).isFalse();
        assertThat(Probe.writes).isZero();
        assertThat(rows.exist(eq("group_name", "other"), eq("id", "r4"))).isFalse();
        assertThat(Probe.writes).isLessThanOrEqualTo(1);
        assertThatThrownBy(() -> rows.exist(eq("id", "missing"), eq("other", null)))
                .isInstanceOf(DataAccessException.class);
        rows.transaction(() -> {
            rows.delById("r4");
            rows.insert(new Row("new"));
            assertThat(rows.exist(eq("id", "r4"))).isFalse();
            assertThat(rows.query().where("id").eq("new").first().getId()).isEqualTo("new");
            rows.del(eq("id", "new"), eq("group_name", "all"));
            assertThat(rows.getById("new")).isNull();
            assertThat(rows.getAll(WhereCondition.startsWith("id", "r"))).hasSize(11);
        });
    }

    @Test
    void existenceStopsAtTheFirstMatchWithoutLoading() {
        assertThat(rows.exist(eq("group_name", "all"))).isTrue();
        assertThat(Probe.writes).isOne();
        assertThat(Probe.loads).isZero();
    }

    @Test
    void pageStopsInEncounterOrderAndOnlyLoadsTheSlice() {
        rows.transaction(() -> {
            rows.delById("r2");
            rows.update("group_name", "new", "r4");
            rows.insert(new Row("last"));
            var order = rows.getAll().stream().map(Row::getId).toList();
            Probe.reset();
            assertThat(rows.page(2, 3, WhereCondition.contains("group_name", "")))
                    .extracting(Row::getId).containsExactlyElementsOf(order.subList(3, 6));
            assertThat(Probe.writes).as("six candidates and three detached results").isEqualTo(9);
            assertThat(Probe.loads).isEqualTo(3);
            assertThat(rows.page(4, 3, WhereCondition.empty()))
                    .extracting(Row::getId).containsExactlyElementsOf(order.subList(9, 12));
        });
        assertThat(Probe.loads).as("only the two returned pages").isEqualTo(6);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void interveningWriteCannotMixTwoSnapshots(boolean staged) {
        for (int i = 12; i < 130; i++) {
            rows.insert(new Row("r" + i));
        }
        Runnable read = () -> {
            if (staged) {
                rows.insert(new Row("extra"));
            }
            var order = rows.getAll().stream().map(Row::getId).toList();
            Probe.duringWrite = () -> rows.transaction(() -> {
                rows.update("group_name", "changed", order.getFirst());
                rows.update("group_name", "changed", order.getLast());
            });
            // A user adapter publishes both changes between batches. A mixed read would
            // include the first key but miss the last. Adapter code also needs to run unlocked.
            assertThat(rows.getAll(eq("group_name", "all"))).extracting(Row::getId)
                    .containsExactlyElementsOf(order.subList(1, order.size() - 1));
        };
        if (staged) {
            rows.transaction(read);
        } else {
            read.run();
        }
    }

    @Test
    void scanDoesNotPrintRowsToText() {
        assertThat(rows.exist(eq("group_name", "missing"))).isFalse();
        assertThat(Probe.writes).isEqualTo(12);
        assertThat(Probe.textWrites).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"count", "ratio", "large", "fraction", "nested.ratio", "nested", "values", "tag",
            "player", "created", "enabled", "groupName", "absent", "nested.missing", "nested.ratio."})
    void matchesLegacyTextView(String path) {
        Gson old = new GsonBuilder().serializeNulls().setPrettyPrinting()
                .registerTypeAdapter(LocalDateTime.class, (JsonSerializer<LocalDateTime>) (date, type, ctx) ->
                        new JsonPrimitive(date.toString())).create();
        Map<String, Object> view = old.fromJson(old.toJson(new Row("r1")),
                new TypeToken<Map<String, Object>>() { }.getType());
        Object legacy = JsonPathUtil.getByPath(view, path);
        if (legacy == null) {
            assertThat(rows.exist(eq(path, "null"))).isFalse();
            return;
        }
        var json = old.toJsonTree(legacy);
        String text = json.isJsonPrimitive() ? json.getAsString() : old.toJson(json);
        assertThat(rows.exist(eq(path, text))).as(path).isTrue();
        assertThat(rows.exist(eq(path, text + "!"))).as(path).isFalse();
        assertThat(rows.getLike(path, legacy.toString(), LikeType.END)).as(path).hasSize(12);
    }

    enum Tag { @SerializedName("one&two") FIRST }

    static class Row extends BaseDataEntity<String> {
        @Column("group_name") @JsonAdapter(Probe.class) String groupName = "all";
        int count = 17;
        float ratio = 0.1f;
        long large = 9_007_199_254_740_993L;
        double fraction = -0.0;
        Map<String, Float> nested = Map.of("ratio", 0.1f);
        List<Float> values = List.of(0.1f, 1.2f);
        Tag tag = Tag.FIRST;
        UUID player = UUID.fromString("2ae7757a-7762-49f8-b716-ee47913677b5");
        LocalDateTime created = LocalDateTime.parse("2026-05-15T10:03:42.123");
        boolean enabled = true;
        String absent;

        Row(String id) {
            setId(id);
        }

        @Override public void onLoad() {
            Probe.loads++;
        }
    }

    static class Probe extends TypeAdapter<String> {
        static int writes;
        static int textWrites;
        static int loads;
        static Runnable duringWrite;

        static void reset() {
            writes = textWrites = loads = 0;
            duringWrite = null;
        }

        @Override public void write(JsonWriter out, String value) throws IOException {
            Runnable callback = duringWrite;
            if (callback != null) {
                duringWrite = null;
                callback.run();
            }
            writes++;
            if (out.getClass() == JsonWriter.class) {
                textWrites++;
            }
            out.value(value);
        }

        @Override public String read(JsonReader in) throws IOException {
            return in.nextString();
        }
    }
}
