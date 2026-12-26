package com.ultikits.ultitools.interfaces.impl.data.json;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.entities.WhereCondition;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.DataOperator.LikeType;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * No object that a module holds is reachable from a stored row, nested lists, maps and JSON trees included. A stored
 * row therefore changes only when another instance replaces it, which the replacement of a module copy relies on.
 */
@ExtendWith(MockBukkitHelper.ServerStateExtension.class)
class StoredRowIsolationTest {
    @TempDir Path folder;
    private DataOperator<Row> rows;

    @Table("isolated_row")
    public static class Row extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;
        private static Consumer<Row> loaded = row -> { /* Nothing by default. */ };
        private static Consumer<Row> deleted = row -> { /* Nothing by default. */ };

        @Column("name")
        private String name;
        @Column("tags")
        private List<List<String>> tags;
        @Column("counts")
        private Map<String, List<String>> counts;
        @Column("tree")
        private JsonObject tree;

        static Row named(String id, String name) {
            Row row = new Row();
            row.setId(id);
            row.name = name;
            row.tags = new ArrayList<>(List.of(new ArrayList<>(List.of(name))));
            row.counts = new HashMap<>(Map.of("a", new ArrayList<>(List.of(name))));
            row.tree = new JsonObject();
            row.tree.add("inner", new JsonArray());
            return row;
        }

        /** Changes every field and everything that is reachable from it. */
        void deface() {
            name = "defaced";
            tags.getFirst().add("defaced");
            tags.add(List.of("defaced"));
            counts.get("a").add("defaced");
            counts.put("defaced", List.of());
            tree.getAsJsonArray("inner").add("defaced");
            tree.addProperty("defaced", true);
        }

        @Override public void onLoad() { loaded.accept(this); }
        @Override public void onDelete() { deleted.accept(this); }
    }

    /** One operation that hands rows to the module, or takes a row from it. */
    @FunctionalInterface
    interface Operation {
        void run(DataOperator<Row> rows, Consumer<Row> module) throws Exception;
    }

    @BeforeEach
    void openTable() {
        rows = new SimpleJsonDataOperator<>(folder.resolve("rows").toString(), Row.class);
        rows.insert(Row.named("one", "stored"));
    }

    @AfterEach
    void removeHooks() {
        Row.loaded = row -> { /* Nothing by default. */ };
        Row.deleted = row -> { /* Nothing by default. */ };
    }

    static Stream<Arguments> reads() {
        WhereCondition[] stored = {WhereCondition.builder().column("name").value("stored").build()};
        return Stream.<Named<Operation>>of(
                Named.of("getById", (rows, module) -> module.accept(rows.getById("one"))),
                Named.of("getAll", (rows, module) -> rows.getAll().forEach(module)),
                Named.of("getAll(conditions)", (rows, module) -> rows.getAll(stored).forEach(module)),
                Named.of("getLike", (rows, module) -> rows.getLike("name", "sto", LikeType.START).forEach(module)),
                Named.of("page", (rows, module) -> rows.page(1, 5, stored).forEach(module)),
                Named.of("forEachBatch", (rows, module) -> rows.forEachBatch(5, batch -> {
                    batch.forEach(module);
                    return true;
                })),
                Named.of("query().list", (rows, module) -> rows.query().where("name").eq("stored").list().forEach(module)),
                Named.of("query().first", (rows, module) -> module.accept(rows.query().where("name").eq("stored").first())),
                Named.of("insertIfAbsent", (rows, module) ->
                        module.accept(rows.insertIfAbsent(Row.named("one", "refused")).row())),
                Named.of("modify", (rows, module) -> rows.modify("one", row -> {
                    module.accept(row);
                    return false;
                })),
                Named.of("onLoad", (rows, module) -> {
                    Row.loaded = module;
                    rows.getAll();
                }),
                Named.of("onDelete", (rows, module) -> {
                    Row.deleted = row -> {
                        module.accept(row);
                        throw new IllegalStateException("keeps the row");
                    };
                    try {
                        rows.delById("one");
                    } catch (IllegalStateException expected) {
                        assertThat(expected).hasMessage("keeps the row");
                    }
                })).flatMap(operation -> Stream.of(Arguments.of(operation, false), Arguments.of(operation, true)));
    }

    /** In a transaction, the row is also read from the transaction's own staged writes. */
    @ParameterizedTest(name = "{0}, in a transaction: {1}")
    @MethodSource("reads")
    void aRowTheModuleReceivesIsNotTheStoredOne(Operation read, boolean transaction) throws Exception {
        List<Row> received = new ArrayList<>();
        Consumer<Row> module = row -> {
            received.add(row);
            row.deface();
        };
        if (transaction) {
            rows.transaction(() -> {
                Row changed = Row.named("one", "stored");
                changed.tree.addProperty("staged", 1);
                rows.update(changed);
                read.run(rows, module);
                removeHooks();
                assertStoredAs("stored");
                return null;
            });
        } else {
            read.run(rows, module);
        }

        removeHooks();
        assertThat(received).isNotEmpty();
        assertStoredAs("stored");
        received.forEach(Row::deface);
        assertStoredAs("stored");
    }

    static Stream<Arguments> writes() {
        return Stream.<Named<Operation>>of(
                Named.of("insert", (rows, module) -> {
                    rows.delById("one");
                    Row row = Row.named("one", "written");
                    rows.insert(row);
                    module.accept(row);
                }),
                Named.of("insertIfAbsent", (rows, module) -> {
                    rows.delById("one");
                    Row row = Row.named("one", "written");
                    module.accept(rows.insertIfAbsent(row).row());
                    module.accept(row);
                }),
                Named.of("insertAll", (rows, module) -> {
                    rows.delById("one");
                    Row row = Row.named("one", "written");
                    rows.insertAll(List.of(row));
                    module.accept(row);
                }),
                Named.of("update(entity)", (rows, module) -> {
                    Row row = Row.named("one", "written");
                    rows.update(row);
                    module.accept(row);
                }),
                Named.of("updateAll", (rows, module) -> {
                    Row row = Row.named("one", "written");
                    rows.updateAll(List.of(row));
                    module.accept(row);
                }),
                Named.of("update(column)", (rows, module) -> {
                    Row row = Row.named("one", "written");
                    rows.update("name", row.name, "one");
                    rows.update("tags", new ArrayList<>(row.tags), "one");
                    rows.update("counts", new HashMap<>(row.counts), "one");
                    module.accept(row);
                }),
                Named.of("updateIf", (rows, module) -> {
                    Row row = Row.named("one", "written");
                    assertThat(rows.updateIf(row)).isTrue();
                    module.accept(row);
                }),
                Named.of("modify", (rows, module) -> {
                    Row[] changed = new Row[1];
                    rows.modify("one", row -> {
                        Row written = Row.named("one", "written");
                        row.name = written.name;
                        row.tags = written.tags;
                        row.counts = written.counts;
                        row.tree = written.tree;
                        changed[0] = row;
                        return true;
                    });
                    module.accept(changed[0]);
                })).flatMap(operation -> Stream.of(Arguments.of(operation, false), Arguments.of(operation, true)));
    }

    @ParameterizedTest(name = "{0}, in a transaction: {1}")
    @MethodSource("writes")
    void aRowTheModuleStoresIsCopied(Operation write, boolean transaction) throws Exception {
        List<Row> given = new ArrayList<>();
        Consumer<Row> module = row -> {
            given.add(row);
            row.deface();
        };
        if (transaction) {
            rows.transaction(() -> {
                write.run(rows, module);
                assertStoredAs("written");
                return null;
            });
        } else {
            write.run(rows, module);
        }

        assertThat(given).isNotEmpty();
        assertStoredAs("written");
        given.forEach(Row::deface);
        assertStoredAs("written");
    }

    private void assertStoredAs(String name) {
        Row row = rows.getById("one");
        assertThat(row.name).isEqualTo(name);
        assertThat(row.tags).isEqualTo(List.of(List.of(name)));
        assertThat(row.counts).isEqualTo(Map.of("a", List.of(name)));
        assertThat(row.tree.getAsJsonArray("inner")).isEmpty();
        assertThat(row.tree.has("defaced")).isFalse();
    }
}
