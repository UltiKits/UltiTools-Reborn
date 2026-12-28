package com.ultikits.ultitools.interfaces.impl.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Calendar;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.google.gson.Gson;
import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.TypeAdapter;
import com.google.gson.annotations.JsonAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonWriter;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataOperator;

class RelationalAdapterParityTest {
    private static final Gson LEGACY = new Gson();

    @JsonAdapter(WalletReader.class)
    record Wallet(int n, long l) {}

    static class WalletReader extends TypeAdapter<Wallet> {
        @Override public void write(JsonWriter out, Wallet wallet) throws IOException {
            out.beginObject().name("n").value(wallet.n()).name("l").value(wallet.l()).endObject();
        }

        @Override public Wallet read(JsonReader in) throws IOException {
            int n = 0;
            long l = 0;
            in.beginObject();
            while (in.hasNext()) {
                if ("n".equals(in.nextName())) {
                    n = in.nextInt();
                } else {
                    l = in.nextLong();
                }
            }
            in.endObject();
            return new Wallet(n, l);
        }
    }

    @JsonAdapter(DelegatingReader.class)
    record Delegated(int n) {}

    static class DelegatingReader implements JsonDeserializer<Delegated> {
        @Override public Delegated deserialize(JsonElement json, Type type, JsonDeserializationContext context) {
            return new Delegated(context.deserialize(json.getAsJsonObject().get("n"), int.class));
        }
    }

    @Table("adapter_parity")
    static class Row extends BaseDataEntity<String> {
        @Column("counter") AtomicInteger counter;
        @Column("wide") AtomicLong wide;
        @Column("bits") BitSet bits;
        @Column("stamp") Calendar stamp;
        @Column("wallet") Wallet wallet;
        @Column("delegated") Delegated delegated;
    }

    static List<Arguments> adapterCases() {
        List<Arguments> cases = new ArrayList<>();
        for (Object value : List.of(" 7", "42.0", "1e3", "-0.0", 0.1f, Float.MIN_VALUE, Float.MAX_VALUE,
                0.1d, 42.5d, 1e19d, Double.MIN_VALUE, Double.MAX_VALUE, new BigDecimal("0.1000"),
                new BigDecimal("42.5"), new BigInteger("18446744073709551615"))) {
            cases.add(Arguments.of("counter", value));
            cases.add(Arguments.of("wide", value));
        }
        cases.add(Arguments.of("wide", "9223372036854775808"));
        for (Object value : List.of(2147483648L, 9007199254740993L, Long.MAX_VALUE, Long.MIN_VALUE,
                1e10f, 1e10d, 9.007199254740993E15d, 1.234567890123E18d)) {
            cases.add(Arguments.of("counter", value));
        }
        for (String bits : List.of("[2147483648]", "[3.5]", "[\"1\",\"42.0\"]")) {
            cases.add(Arguments.of("bits", bits));
        }
        for (String json : List.of("{\"n\":\"42.0\",\"l\":\"42.0\"}", "{\"n\":3.5}", "{\"n\":2147483648}")) {
            cases.add(Arguments.of("wallet", json));
            cases.add(Arguments.of("delegated", json));
            cases.add(Arguments.of("stamp", json));
        }
        String overflow = "{\"l\":9223372036854775808}";
        cases.add(Arguments.of("wallet", overflow));
        for (String json : List.of(overflow, "{\"1.0\":\"2.0\"}", "{\"1\":2147483648}",
                "{\"a\":1,\"b\":0.1,\"c\":null,\"d\":[1,{\"e\":2}],\"e\":9007199254740993}",
                "{\"n\":5,\"l\":9007199254740993}", "{\"s\":1.50,\"d\":1}")) {
            cases.add(Arguments.of("stamp", json));
        }
        return cases;
    }

    @ParameterizedTest
    @MethodSource("adapterCases")
    void retainsStreamingSemantics(String name, Object input, @TempDir File directory) throws Exception {
        try (var pool = RelationalTestEngines.realSqlite(directory)) {
            var handler = new SQLiteDataOperator<>(pool, Row.class).getListHandler();
            ResultSet rs = RelationalReadPlanTest.cursor(false);
            ResultSetMetaData metadata = mock(ResultSetMetaData.class);
            when(rs.getMetaData()).thenReturn(metadata);
            when(metadata.getColumnCount()).thenReturn(1);
            when(metadata.getColumnLabel(1)).thenReturn(name);
            when(rs.getObject(1)).thenReturn(input);
            JsonObject row = new JsonObject();
            row.add(name, input instanceof String s && (s.startsWith("[") || s.startsWith("{"))
                    ? JsonParser.parseString(s) : LEGACY.toJsonTree(input));
            String text = LEGACY.toJson(row);
            Throwable expected = catchThrowable(() -> LEGACY.fromJson(text, Row.class));
            if (expected == null) {
                assertThat(LEGACY.toJson(handler.handle(rs).getFirst()))
                        .isEqualTo(LEGACY.toJson(LEGACY.fromJson(text, Row.class)));
            } else {
                assertThatThrownBy(() -> handler.handle(rs)).isInstanceOf(DataAccessException.class)
                        .hasCauseExactlyInstanceOf(expected.getClass());
            }
        }
    }

    @Table("wallets")
    static class Stored extends BaseDataEntity<String> {
        @Column("wallet") String wallet;
        @Column(value = "kills", type = "BIGINT") long kills;
    }

    @Table("wallets")
    static class Player extends BaseDataEntity<String> {
        @Column("wallet") Wallet wallet;
        @Column(value = "kills", type = "BIGINT") AtomicInteger kills;
    }

    static List<Arguments> storedValues() {
        return List.of(Arguments.of("{\"n\":3000000000}", 1L, false), Arguments.of("{\"n\":3.5}", 1L, false),
                Arguments.of("{\"n\":1}", 3000000000L, false),
                Arguments.of("{\"n\":42,\"l\":9007199254740993}", 7L, true));
    }

    @ParameterizedTest
    @MethodSource("storedValues")
    void readThenUpdatePreservesStoredValues(String wallet, long kills, boolean valid, @TempDir File directory) {
        try (var pool = RelationalTestEngines.realSqlite(directory)) {
            var raw = new SQLiteDataOperator<>(pool, Stored.class);
            Stored row = new Stored();
            row.wallet = wallet;
            row.kills = kills;
            raw.insert(row);
            var players = new SQLiteDataOperator<>(pool, Player.class);
            Throwable failure = catchThrowable(() -> players.update(players.getById(row.getId())));
            Stored after = raw.getById(row.getId());
            assertThat(after.wallet).isEqualTo(wallet);
            assertThat(after.kills).isEqualTo(kills);
            if (valid) {
                assertThat(failure).isNull();
            } else {
                assertThat(failure).isInstanceOf(DataAccessException.class);
                assertThat(failure.getCause()).isInstanceOfAny(NumberFormatException.class, com.google.gson.JsonSyntaxException.class);
            }
        }
    }
}
