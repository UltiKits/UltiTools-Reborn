package com.ultikits.ultitools.interfaces.impl.data.json;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.FileWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.abstracts.data.AuditableDataEntity;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.abstracts.data.DataEntityTest;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.entities.Comparison;
import com.ultikits.ultitools.entities.WhereCondition;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.interfaces.DataOperator.LikeType;

class SimpleJsonDataOperatorTest {
    @RegisterExtension
    static final MockBukkitHelper.ServerStateExtension SERVER_STATE = new MockBukkitHelper.ServerStateExtension();

    @TempDir
    Path tempDir;

    private SimpleJsonDataOperator<TestData> operator;
    private File storeDir;

    @BeforeAll
    static void setUpClass() {
        if (Bukkit.getServer() == null) {
            Server mockServer = mock(Server.class);
            Logger mockLogger = mock(Logger.class);
            when(mockServer.getLogger()).thenReturn(mockLogger);
            org.mockito.Mockito.lenient().when(mockServer.getVersion()).thenReturn("MockBukkit (MC: 1.21.11)");
            org.mockito.Mockito.lenient().when(mockServer.getBukkitVersion()).thenReturn("1.21.11-R0.1-SNAPSHOT");
            Bukkit.setServer(mockServer);
        }
    }

    @BeforeEach
    void setUp() throws java.io.IOException {
        storeDir = Files.createDirectories(tempDir.resolve("rows")).toFile();
        operator = new SimpleJsonDataOperator<>(storeDir.getAbsolutePath(), TestData.class);
    }

    @Test
    void issue1453TextEqualityPreservesSpelling() {
        var rows = new SimpleJsonDataOperator<>(storeDir.getAbsolutePath(), MutableRow.class);
        for (String name : List.of("007", "7", "100", "1e2", "0123", "123", "123d")) {
            rows.insert(new MutableRow("row-" + name, name, "tag", "attr"));
        }
        for (String name : List.of("7", "100", "123")) {
            assertThat(rows.getAll(WhereCondition.eq("name", name)))
                    .extracting(MutableRow::getId).containsExactly("row-" + name);
        }
        rows.del(WhereCondition.eq("name", "7"));
        assertThat(rows.exist(WhereCondition.eq("name", "7"))).isFalse();
        assertThat(rows.getById("row-007")).isNotNull();

        operator.insert(new TestData("numeric", "test", 7));
        assertThat(operator.exist(WhereCondition.eq("value", 7))).isTrue();
    }

    @Test
    void issue1453ConditionalUpdateRequiresExactText() {
        var rows = new SimpleJsonDataOperator<>(storeDir.getAbsolutePath(), MutableRow.class);
        rows.insert(new MutableRow("row", "1e2", "tag", "attr"));
        assertThat(rows.updateIf(new MutableRow("row", "changed", "tag", "attr"),
                WhereCondition.eq("name", "100"))).isFalse();
    }

    @Table("owner_rows")
    static class OwnerRow extends BaseDataEntity<String> {
        @Column("name")
        private String name;
        @Column("value")
        private int value;

        OwnerRow() {}

        OwnerRow(String id, int value) {
            setId(id);
            name = "one";
            this.value = value;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof OwnerRow row && name.equals(row.name);
        }

        @Override
        public int hashCode() {
            return name.hashCode();
        }
    }

    @Test
    void issue1458ConditionsMustMatchTheSameRow() {
        var rows = new SimpleJsonDataOperator<>(storeDir.getAbsolutePath(), OwnerRow.class);
        rows.insert(new OwnerRow("a", 1));
        rows.insert(new OwnerRow("b", 2));
        WhereCondition first = WhereCondition.eq("value", 1);
        WhereCondition second = WhereCondition.eq("id", "b");
        assertThat(rows.getAll(first, second)).isEmpty();
        assertThat(rows.exist(second, first)).isFalse();
        assertThat(rows.query().where("value").eq(1).and("id").eq("b").delete()).isZero();
        assertThat(rows.query().where("name").eq("one").and("id").eq("b").delete()).isOne();
        assertThat(rows.getAll()).extracting(OwnerRow::getId).containsExactly("a");
    }

    @Table("derived_rows")
    static class DerivedRow extends BaseDataEntity<String> {
        @Column("uuid")
        private String uuid;

        @Override
        public String getId() {
            return uuid;
        }

        @Override
        public void setId(String id) {
            uuid = id;
        }
    }

    @Test
    void issue1459DerivedIdMatchesStorageKey() {
        var rows = new SimpleJsonDataOperator<>(storeDir.getAbsolutePath(), DerivedRow.class);
        DerivedRow row = new DerivedRow();
        row.setId("u");
        rows.insert(row);
        WhereCondition id = WhereCondition.eq("ID", "u");
        assertThat(rows.getById("u")).isNotNull();
        assertThat(rows.getAll(id)).extracting(DerivedRow::getId).containsExactly("u");
        assertThat(rows.exist(id)).isTrue();
        assertThat(rows.getLike("id", "u", LikeType.START)).hasSize(1);
        assertThat(rows.query().where("id").eq("u").first()).isNotNull();
        assertThat(rows.query().where("id").eq("u").delete()).isOne();
        rows.insert(row);
        rows.del(id);
        assertThat(rows.getById("u")).isNull();
    }

    @Test
    void issue1459DerivedIdIsNeverNullForConditionalUpdate() {
        var rows = new SimpleJsonDataOperator<>(storeDir.getAbsolutePath(), DerivedRow.class);
        DerivedRow row = new DerivedRow();
        row.setId("u");
        rows.insert(row);
        assertThat(rows.updateIf(row, WhereCondition.eq("id", null))).isFalse();
        assertThat(rows.updateIf(row, WhereCondition.eq("id", "u"))).isTrue();
    }

    private SimpleJsonDataOperator<DerivedRow> derivedRows(String... ids) {
        var rows = new SimpleJsonDataOperator<>(storeDir.getAbsolutePath(), DerivedRow.class);
        for (String id : ids) {
            DerivedRow row = new DerivedRow();
            row.setId(id);
            rows.insert(row);
        }
        return rows;
    }

    @Test
    void review1MixedFiltersCannotDeleteANonmatchingDerivedId() {
        var rows = derivedRows("u");
        assertThat(rows.query().where("id").eq("u").and("id").lt("a").delete()).isZero();
        assertThat(rows.getById("u")).isNotNull();
    }

    @Test
    void review1MembershipAndOrderingUseDerivedIds() {
        var rows = derivedRows("u", "a");
        assertThat(rows.query().where("id").in(List.of("u")).list())
                .extracting(DerivedRow::getId).containsExactly("u");
        assertThat(rows.query().orderBy("id").list()).extracting(DerivedRow::getId).containsExactly("a", "u");
        assertThat(rows.query().orderByDesc("ID").list()).extracting(DerivedRow::getId).containsExactly("u", "a");
    }

    @Test
    void review2SingleFieldUpdatesCannotChangeTheStorageIdentity() {
        var rows = derivedRows("a", "b");
        assertThatThrownBy(() -> rows.update("uuid", "b", "a")).isInstanceOf(DataAccessException.class);
        assertThat(rows.getById("a").getId()).isEqualTo("a");
        operator.insert(new TestData("a", "original", 1));
        assertThatThrownBy(() -> operator.update("id", "b", "a")).isInstanceOf(DataAccessException.class);
        assertThat(operator.getById("a").getId()).isEqualTo("a");
    }

    @Test
    void review2LegacyDerivedIdMismatchCannotRedirectQueryDelete() throws Exception {
        Path other = Files.writeString(storeDir.toPath().resolve("b.json"), "{\"uuid\":\"b\"}");
        Files.writeString(storeDir.toPath().resolve("a.json"), "{\"uuid\":\"b\"}");
        assertThatThrownBy(() -> derivedRows()).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("a.json");
        assertThat(Files.readString(other)).isEqualTo("{\"uuid\":\"b\"}");
    }

    @Test
    void review2LegacyIdMismatchCannotRedirectConditionalUpdate() throws Exception {
        String original = "{\"id\":\"b\",\"name\":\"original\"}";
        Path other = Files.writeString(storeDir.toPath().resolve("b.json"), original);
        Files.writeString(storeDir.toPath().resolve("a.json"), "{\"id\":\"b\"}");
        assertThatThrownBy(() -> new SimpleJsonDataOperator<>(storeDir.getAbsolutePath(), TestData.class))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("a.json");
        assertThat(Files.readString(other)).isEqualTo(original);
    }

    @Table("changing_ids")
    static class ChangingIdRow extends DerivedRow {
        @Override
        public void onLoad() {
            setId("b");
        }

        @Override
        public void onUpdate() {
            setId("b");
        }
    }

    @Test
    void review2HooksCannotRedirectWritesAfterOpeningTheTable() {
        var rows = new SimpleJsonDataOperator<>(storeDir.getAbsolutePath(), ChangingIdRow.class);
        ChangingIdRow first = new ChangingIdRow();
        first.setId("a");
        rows.insert(first);
        ChangingIdRow second = new ChangingIdRow();
        second.setId("b");
        rows.insert(second);

        Throwable failure = catchThrowable(() -> rows.query().where("id").eq("a").delete());
        assertThat(rows.getById("b")).isNotNull();
        assertThat(failure).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> rows.updateIf(first, WhereCondition.eq("id", "a")))
                .isInstanceOf(DataAccessException.class);
        assertThat(rows.exist(WhereCondition.eq("uuid", "a"))).isTrue();
    }

    @Test
    void review3DerivedIdRangesUseTextOrder() {
        var rows = derivedRows("2", "10");
        rows.del(WhereCondition.lt("id", "10"));
        assertThat(rows.getById("2")).isNotNull();
        assertThat(rows.getAll(WhereCondition.gt("id", "10")))
                .extracting(DerivedRow::getId).containsExactly("2");
    }

    @Test
    void review3RangeComparisonDistinguishesTextAndNumbers() {
        operator.insert(new TestData("a", "10", 10));
        assertThat(operator.exist(WhereCondition.lt("name", "2"))).isTrue();
        assertThat(operator.exist(WhereCondition.gt("name", "2"))).isFalse();
        assertThat(operator.exist(WhereCondition.lt("value", 2))).isFalse();
        assertThat(operator.exist(WhereCondition.gt("value", 2))).isTrue();
    }

    @Test
    void review4ContainsCannotDeleteByAnEscapeSequenceFragment() {
        var rows = derivedRows("R&D");
        rows.del(WhereCondition.contains("id", "u"));
        assertThat(rows.getById("R&D")).isNotNull();
        assertThat(rows.exist(WhereCondition.contains("id", "&"))).isTrue();
    }

    @Test
    void review4PrefixAndSuffixUseDecodedText() {
        operator.insert(new TestData("a", "&value&", 1));
        assertThat(operator.exist(WhereCondition.endsWith("name", "0026"))).isFalse();
        assertThat(operator.exist(WhereCondition.startsWith("name", "\\"))).isFalse();
        assertThat(operator.exist(WhereCondition.startsWith("name", "&v"))).isTrue();
        assertThat(operator.exist(WhereCondition.endsWith("name", "e&"))).isTrue();
    }

    @Test
    void missingMiddleDirectoryPreservesExistingRows() throws Exception {
        operator.insert(new TestData("a", "original", 1));
        operator.insert(new TestData("b", "second", 2));
        operator.flush();

        Path alias = tempDir.resolve("missing/../rows");
        operator = new SimpleJsonDataOperator<>(alias.toString(), TestData.class);
        operator.insert(new TestData("a", "replacement", 3));
        operator.flush();

        Path orphan = Files.writeString(storeDir.toPath().resolve("orphan.json"), "{}");
        operator.gc();
        assertThat(operator.getById("a").getName()).isEqualTo("original");
        assertThat(operator.getAll()).hasSize(2);
        assertThat(Files.readString(orphan)).isEqualTo("{}");
        operator = new SimpleJsonDataOperator<>(storeDir.getAbsolutePath(), TestData.class);
        assertThat(operator.getById("a").getName()).isEqualTo("original");
        assertThat(operator.getById("b").getName()).isEqualTo("second");
    }

    @Nested
    class NullComparisonValues {
        private WhereCondition condition(Comparison comparison, Object value) {
            return WhereCondition.builder().column("name").comparison(comparison).value(value).build();
        }

        private void assertTypedRefusal(Runnable operation) {
            assertThatThrownBy(operation::run).isInstanceOf(DataAccessException.class)
                    .extracting(e -> ((DataAccessException) e).getErrorCode())
                    .isEqualTo(ErrorCode.DATA_ENTITY_INVALID);
        }

        @Test
        void nullNonEqualQueriesAndDeletesAreTypedRefusals() {
            for (boolean populated : Arrays.asList(false, true)) {
                if (populated) {
                    operator.insert(new TestData("null-guard", "kept", 1));
                }
                for (Comparison comparison : Comparison.values()) {
                    if (comparison == Comparison.EQUAL) {
                        continue;
                    }
                    WhereCondition invalid = condition(comparison, null);
                    WhereCondition misses = condition(Comparison.EQUAL, "missing");
                    for (WhereCondition[] conditions : Arrays.asList(new WhereCondition[]{invalid},
                            new WhereCondition[]{invalid, misses}, new WhereCondition[]{misses, invalid})) {
                        assertTypedRefusal(() -> operator.getAll(conditions));
                        assertTypedRefusal(() -> operator.exist(conditions));
                        assertTypedRefusal(() -> operator.page(1, 10, conditions));
                        assertTypedRefusal(() -> operator.del(conditions));
                        assertThat(operator.getAll()).hasSize(populated ? 1 : 0);
                    }
                }
            }
        }

        @Test
        void refusedNullDeleteStagesNothingInATransaction() throws Exception {
            operator.insert(new TestData("null-guard", "kept", 1));
            operator.transaction(() -> {
                for (Comparison comparison : Comparison.values()) {
                    if (comparison != Comparison.EQUAL) {
                        assertTypedRefusal(() -> operator.del(condition(comparison, null)));
                    }
                }
                assertThat(operator.transactionManager().currentTransaction().hasStagedWrites(operator)).isFalse();
                assertThat(operator.getById("null-guard").getName()).isEqualTo("kept");
                return null;
            });
            assertThat(operator.getById("null-guard").getName()).isEqualTo("kept");
        }

        /**
         * As of 6.4.0 (#815) an {@code EQUAL} condition with a null value and
         * {@code del(WhereCondition.empty())} are refused with {@code DataAccessException}
         * ({@code DATA_ENTITY_INVALID}), as on SQLite and MySQL; 6.3.x threw a raw
         * {@link NullPointerException}. An empty condition still means "no filter" for the reads.
         */
        @Test
        void equalNullAndEmptyDeleteAreRefusedWithTheTypedException() {
            operator.insert(new TestData("null-guard", "kept", 1));
            WhereCondition equalNull = condition(Comparison.EQUAL, null);
            assertThatThrownBy(() -> operator.getAll(equalNull)).isInstanceOf(DataAccessException.class)
                    .extracting(e -> ((DataAccessException) e).getErrorCode()).isEqualTo(ErrorCode.DATA_ENTITY_INVALID);
            assertThatThrownBy(() -> operator.exist(equalNull)).isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> operator.page(1, 10, equalNull)).isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> operator.del(equalNull)).isInstanceOf(DataAccessException.class);
            assertThat(operator.getAll(WhereCondition.empty())).hasSize(1);
            assertThat(operator.getAll(new WhereCondition[0])).isEmpty();
            assertThat(operator.exist()).isFalse();
            assertThat(operator.page(1, 10)).isEmpty();
            assertThatThrownBy(() -> operator.del(WhereCondition.empty())).isInstanceOf(DataAccessException.class)
                    .extracting(e -> ((DataAccessException) e).getErrorCode()).isEqualTo(ErrorCode.DATA_ENTITY_INVALID);
            assertThat(operator.getById("null-guard")).isNotNull();
        }

        @Test
        void absentStoredFieldsDoNotMatchAnyOrdinaryFilter() {
            operator.insert(new TestData("null-field", null, 1));
            for (Comparison comparison : Comparison.values()) {
                WhereCondition condition = condition(comparison, "anything");
                assertThat(operator.getAll(condition)).isEmpty();
                assertThat(operator.exist(condition)).isFalse();
                assertThat(operator.page(1, 10, condition)).isEmpty();
                operator.del(condition);
                assertThat(operator.getById("null-field")).isNotNull();
            }
        }
    }

    // ==================== Constructor Tests ====================
    
    @Test
    void backupsCannotDeleteAnUnreadableEntityAcrossRestarts() throws Exception {
        Path live = storeDir.toPath().resolve("a.json");
        Files.writeString(live, "{broken");
        String copy = "{\"id\":\"a\",\"name\":\"backup\"}";
        Files.writeString(live.resolveSibling("a.bak"), copy);
        Files.writeString(live.resolveSibling("a.json.bak"), copy);

        operator = new SimpleJsonDataOperator<>(storeDir.getAbsolutePath(), TestData.class);
        operator.del(WhereCondition.builder().column("name").comparison(Comparison.EQUAL).value("backup").build());
        operator.flush();

        assertThat(live).hasContent("{broken");
        assertThat(new SimpleJsonDataOperator<>(storeDir.getAbsolutePath(), TestData.class).getAll()).isEmpty();
    }

    @Test
    void refusesUnlistableTable() throws Exception {
        Path table = storeDir.toPath();
        operator.insert(new TestData("a", "original", 1));
        operator.flush();
        assumeTrue(table.getFileSystem().supportedFileAttributeViews().contains("posix"));
        var original = Files.getPosixFilePermissions(table);
        try {
            Files.setPosixFilePermissions(table, PosixFilePermissions.fromString("-wx------"));
            assumeTrue(storeDir.listFiles() == null);
            assertOpenFails(table);
        } finally {
            Files.setPosixFilePermissions(table, original);
        }
        assertThat(new SimpleJsonDataOperator<>(table.toString(), TestData.class).getById("a").getName())
                .isEqualTo("original");
    }

    @Test
    void refusesUnsearchableTable() throws Exception {
        Path table = storeDir.toPath();
        assumeTrue(table.getFileSystem().supportedFileAttributeViews().contains("posix"));
        Path entity = Files.writeString(table.resolve("a.json"), "{\"id\":\"a\"}");
        var original = Files.getPosixFilePermissions(table);
        try {
            Files.setPosixFilePermissions(table, PosixFilePermissions.fromString("rw-------"));
            assumeTrue(!Files.isExecutable(table));
            assertThat(storeDir.list()).contains("a.json");
            assertThatThrownBy(() -> new SimpleJsonDataOperator<>(table.toString(), TestData.class))
                    .isInstanceOf(DataAccessException.class).hasMessageContaining(entity.toString())
                    .hasCauseInstanceOf(java.io.IOException.class)
                    .extracting(t -> ((DataAccessException) t).getErrorCode())
                    .isEqualTo(ErrorCode.DATA_PERSISTENCE_FAILED);
        } finally {
            Files.setPosixFilePermissions(table, original);
        }
    }

    @Test
    void refusesNonDirectoryTable() throws Exception {
        assertOpenFails(Files.createFile(tempDir.resolve("blocked")));
    }

    private void assertOpenFails(Path table) {
        assertThatThrownBy(() -> new SimpleJsonDataOperator<>(table.toString(), TestData.class))
                .isInstanceOf(DataAccessException.class).hasMessageContaining(table.toString())
                .extracting(t -> ((DataAccessException) t).getErrorCode())
                .isEqualTo(ErrorCode.DATA_PERSISTENCE_FAILED);
    }

    @Nested
    @DisplayName("Constructor Tests")
    class ConstructorTests {
        
        @Test
        @DisplayName("Should load existing JSON files on construction")
        void testLoadExistingFiles() throws Exception {
            // Create a JSON file first
            File jsonFile = new File(storeDir, "existing-id.json");
            try (FileWriter writer = new FileWriter(jsonFile)) {
                writer.write("{\"id\":\"existing-id\",\"name\":\"loaded\",\"value\":100}");
            }
            
            // Create new operator which should load the file
            SimpleJsonDataOperator<TestData> newOp = new SimpleJsonDataOperator<>(storeDir.getAbsolutePath(), TestData.class);
            
            TestData loaded = newOp.getById("existing-id");
            assertThat(loaded).isNotNull();
            assertThat(loaded.getName()).isEqualTo("loaded");
            assertThat(loaded.getValue()).isEqualTo(100);
        }
        
        @Test
        @DisplayName("Should handle corrupted JSON files gracefully")
        void testHandleCorruptedFiles() throws Exception {
            // Create a corrupted JSON file
            File corruptedFile = new File(storeDir, "corrupted.json");
            try (FileWriter writer = new FileWriter(corruptedFile)) {
                writer.write("{invalid json content");
            }
            
            // Should not throw, just log the error
            SimpleJsonDataOperator<TestData> newOp = new SimpleJsonDataOperator<>(storeDir.getAbsolutePath(), TestData.class);
            assertThat(newOp.getById("corrupted")).isNull();
        }
        
        @Test
        @DisplayName("Should handle empty directory")
        void testEmptyDirectory() {
            File emptyDir = new File(tempDir.toFile(), "empty");
            emptyDir.mkdirs();
            
            SimpleJsonDataOperator<TestData> newOp = new SimpleJsonDataOperator<>(emptyDir.getAbsolutePath(), TestData.class);
            assertThat(newOp.getAll()).isEmpty();
        }
        
        @Test
        @DisplayName("Should handle non-existent directory")
        void testNonExistentDirectory() {
            File nonExistent = new File(tempDir.toFile(), "nonexistent");
            
            SimpleJsonDataOperator<TestData> newOp = new SimpleJsonDataOperator<>(nonExistent.getAbsolutePath(), TestData.class);
            assertThat(newOp.getAll()).isEmpty();
        }
    }

    // ==================== Insert Tests ====================
    
    @Nested
    @DisplayName("Insert Tests")
    class InsertTests {
        
        @Test
        @DisplayName("Should insert new entity")
        void testInsert() {
            TestData data = new TestData("1", "test", 10);
            operator.insert(data);
            
            TestData retrieved = operator.getById("1");
            assertThat(retrieved).isNotNull();
            assertThat(retrieved.getName()).isEqualTo("test");
        }
        
        @Test
        @DisplayName("Should not replace existing entity with same ID")
        void testInsertDuplicateId() {
            operator.insert(new TestData("1", "first", 10));
            operator.insert(new TestData("1", "second", 20));
            
            TestData retrieved = operator.getById("1");
            assertThat(retrieved.getName()).isEqualTo("first");
        }
        
        @Test
        @DisplayName("Should insert multiple entities")
        void testInsertMultiple() {
            operator.insert(new TestData("1", "a", 1));
            operator.insert(new TestData("2", "b", 2));
            operator.insert(new TestData("3", "c", 3));
            
            assertThat(operator.getAll()).hasSize(3);
        }
    }

    // ==================== Exist Tests ====================
    
    @Nested
    @DisplayName("Exist Tests")
    class ExistTests {
        
        @Test
        @DisplayName("exist(object) should return true for existing entity")
        void testExistObject() {
            TestData data = new TestData("1", "test", 10);
            operator.insert(data);
            
            assertThat(operator.exist(data)).isTrue();
        }
        
        @Test
        @DisplayName("exist(object) should return false for non-existing entity")
        void testExistObjectNotFound() {
            TestData data = new TestData("nonexistent", "test", 10);
            assertThat(operator.exist(data)).isFalse();
        }
        
        @Test
        @DisplayName("exist(conditions) should return true when matching entity exists")
        void testExistConditions() {
            operator.insert(new TestData("1", "findme", 10));
            
            assertThat(operator.exist(WhereCondition.builder().column("name").value("findme").build())).isTrue();
        }
        
        @Test
        @DisplayName("exist(conditions) should return false when no matching entity")
        void testExistConditionsNotFound() {
            operator.insert(new TestData("1", "other", 10));
            
            assertThat(operator.exist(WhereCondition.builder().column("name").value("notfound").build())).isFalse();
        }
    }

    // ==================== GetAll Tests ====================
    
    @Nested
    @DisplayName("GetAll Tests")
    class GetAllTests {
        
        @Test
        @DisplayName("getAll() should return all entities")
        void testGetAll() {
            operator.insert(new TestData("1", "a", 1));
            operator.insert(new TestData("2", "b", 2));
            
            List<TestData> all = operator.getAll();
            assertThat(all).hasSize(2);
        }
        
        @Test
        @DisplayName("getAll() should return empty list when no entities")
        void testGetAllEmpty() {
            assertThat(operator.getAll()).isEmpty();
        }
        
        @Test
        @DisplayName("getAll(empty condition) should return all entities")
        void testGetAllEmptyCondition() {
            operator.insert(new TestData("1", "a", 1));
            operator.insert(new TestData("2", "b", 2));
            
            List<TestData> all = operator.getAll(WhereCondition.empty());
            assertThat(all).hasSize(2);
        }
        
        @Test
        @DisplayName("getAll with EQUAL comparison")
        void testGetAllEqual() {
            operator.insert(new TestData("1", "target", 10));
            operator.insert(new TestData("2", "other", 20));
            operator.insert(new TestData("3", "target", 30));
            
            List<TestData> results = operator.getAll(
                WhereCondition.builder().column("name").value("target").comparison(Comparison.EQUAL).build()
            );
            assertThat(results).hasSize(2);
        }
        
        @Test
        @DisplayName("getAll with INCLUDE comparison")
        void testGetAllInclude() {
            // Note: Due to JSON serialization, INCLUDE only works correctly for non-string types
            // or when the JSON representation contains the search value
            // For strings, "\"hello world\"".contains("\"world\"") = false
            // So we test with integer values where 123 contains 2 in string representation
            operator.insert(new TestData("1", "a", 123));
            operator.insert(new TestData("2", "b", 234));
            operator.insert(new TestData("3", "c", 567));
            
            // Search for values containing "23" (id "1" has 123, id "2" has 234)
            List<TestData> results = operator.getAll(
                WhereCondition.builder().column("value").value(23).comparison(Comparison.INCLUDE).build()
            );
            // Due to JSON serialization: "123".contains("23") = true, "234".contains("23") = true
            assertThat(results).hasSize(2);
        }
        
        @Test
        @DisplayName("getAll with STARTSWITH comparison")
        void testGetAllStartsWith() {
            // For numeric values: 100, 101, 200
            // "100".startsWith("10") = true, "101".startsWith("10") = true
            operator.insert(new TestData("1", "a", 100));
            operator.insert(new TestData("2", "b", 101));
            operator.insert(new TestData("3", "c", 200));
            
            List<TestData> results = operator.getAll(
                WhereCondition.builder().column("value").value(10).comparison(Comparison.STARTSWITH).build()
            );
            assertThat(results).hasSize(2);
        }
        
        @Test
        @DisplayName("getAll with ENDSWITH comparison")
        void testGetAllEndsWith() {
            // Use string field for ENDSWITH comparison (more appropriate use case)
            operator.insert(new TestData("1", "test_suffix", 100));
            operator.insert(new TestData("2", "another_suffix", 200));
            operator.insert(new TestData("3", "no_match", 300));
            
            List<TestData> results = operator.getAll(
                WhereCondition.builder().column("name").value("suffix").comparison(Comparison.ENDSWITH).build()
            );
            assertThat(results).hasSize(2);
        }
        
        @Test
        @DisplayName("getAll with GREATER comparison - numeric")
        void testGetAllGreaterNumeric() {
            operator.insert(new TestData("1", "a", 10));
            operator.insert(new TestData("2", "b", 20));
            operator.insert(new TestData("3", "c", 30));
            
            List<TestData> results = operator.getAll(
                WhereCondition.builder().column("value").value(15).comparison(Comparison.GREATER).build()
            );
            assertThat(results).hasSize(2);
        }
        
        @Test
        @DisplayName("getAll with LESS comparison - numeric")
        void testGetAllLessNumeric() {
            operator.insert(new TestData("1", "a", 10));
            operator.insert(new TestData("2", "b", 20));
            operator.insert(new TestData("3", "c", 30));
            
            List<TestData> results = operator.getAll(
                WhereCondition.builder().column("value").value(25).comparison(Comparison.LESS).build()
            );
            assertThat(results).hasSize(2);
        }
        
        @Test
        @DisplayName("getAll with GREATER comparison - string")
        void testGetAllGreaterString() {
            operator.insert(new TestData("1", "apple", 10));
            operator.insert(new TestData("2", "banana", 20));
            operator.insert(new TestData("3", "cherry", 30));
            
            List<TestData> results = operator.getAll(
                WhereCondition.builder().column("name").value("banana").comparison(Comparison.GREATER).build()
            );
            assertThat(results).hasSize(1);
            assertThat(results.get(0).getName()).isEqualTo("cherry");
        }
        
        @Test
        @DisplayName("getAll with LESS comparison - string")
        void testGetAllLessString() {
            operator.insert(new TestData("1", "apple", 10));
            operator.insert(new TestData("2", "banana", 20));
            operator.insert(new TestData("3", "cherry", 30));
            
            List<TestData> results = operator.getAll(
                WhereCondition.builder().column("name").value("banana").comparison(Comparison.LESS).build()
            );
            assertThat(results).hasSize(1);
            assertThat(results.get(0).getName()).isEqualTo("apple");
        }
        
        @Test
        @DisplayName("getAll with multiple conditions (AND)")
        void testGetAllMultipleConditions() {
            operator.insert(new TestData("1", "target", 10));
            operator.insert(new TestData("2", "target", 20));
            operator.insert(new TestData("3", "other", 20));
            
            List<TestData> results = operator.getAll(
                WhereCondition.builder().column("name").value("target").build(),
                WhereCondition.builder().column("value").value(20).build()
            );
            assertThat(results).hasSize(1);
            assertThat(results.get(0).getId()).isEqualTo("2");
        }
        
        @Test
        @DisplayName("getAll should skip null byPath results")
        void testGetAllSkipNullPath() {
            operator.insert(new TestData("1", "test", 10));
            
            List<TestData> results = operator.getAll(
                WhereCondition.builder().column("nonexistent").value("value").build()
            );
            assertThat(results).isEmpty();
        }
        
        @Test
        @DisplayName("getAll should throw for non-serializable value")
        void testGetAllNonSerializable() {
            operator.insert(new TestData("1", "test", 10));
            
            Object nonSerializable = new Object();
            // GATE-05 group two (08-21): tightened from RuntimeException to the typed
            // DataAccessException this site now throws, plus its carried ErrorCode.
            assertThatThrownBy(() -> operator.getAll(
                WhereCondition.builder().column("name").value(nonSerializable).build()
            )).isInstanceOf(DataAccessException.class)
              .hasMessageContaining("not serializable")
              .extracting(t -> ((DataAccessException) t).getErrorCode())
              .isEqualTo(ErrorCode.DATA_QUERY_FAILED);
        }
    }

    // ==================== GetLike Tests ====================
    
    @Nested
    @DisplayName("GetLike Tests")
    class GetLikeTests {
        
        @Test
        @DisplayName("getLike with EndWith")
        void testGetLikeEndWith() {
            operator.insert(new TestData("1", "hello_world", 10));
            operator.insert(new TestData("2", "foo_world", 20));
            operator.insert(new TestData("3", "world_bar", 30));
            
            List<TestData> results = operator.getLike("name", "world", LikeType.END);
            assertThat(results).hasSize(2);
        }
        
        @Test
        @DisplayName("getLike with StartWith")
        void testGetLikeStartWith() {
            operator.insert(new TestData("1", "hello_foo", 10));
            operator.insert(new TestData("2", "hello_bar", 20));
            operator.insert(new TestData("3", "world_hello", 30));
            
            List<TestData> results = operator.getLike("name", "hello", LikeType.START);
            assertThat(results).hasSize(2);
        }
        
        @Test
        @DisplayName("getLike with Contains")
        void testGetLikeContains() {
            operator.insert(new TestData("1", "abc_test_xyz", 10));
            operator.insert(new TestData("2", "test", 20));
            operator.insert(new TestData("3", "no match", 30));
            
            List<TestData> results = operator.getLike("name", "test", LikeType.CONTAINS);
            assertThat(results).hasSize(2);
        }
    }

    // ==================== Page Tests ====================
    
    @Nested
    @DisplayName("Page Tests")
    class PageTests {
        
        @BeforeEach
        void setUpData() {
            for (int i = 1; i <= 25; i++) {
                operator.insert(new TestData(String.valueOf(i), "item" + i, i));
            }
        }
        
        @Test
        @DisplayName("page should return correct page size")
        void testPageSize() {
            // Note: page() with no conditions needs WhereCondition.empty() to work correctly
            // due to implementation detail in getAll(WhereCondition...)
            List<TestData> page1 = operator.page(1, 10, WhereCondition.empty());
            assertThat(page1).hasSize(10);
        }
        
        @Test
        @DisplayName("page should return correct items for page 2")
        void testPage2() {
            List<TestData> page2 = operator.page(2, 10, WhereCondition.empty());
            assertThat(page2).hasSize(10);
        }
        
        @Test
        @DisplayName("page should return remaining items for last page")
        void testLastPage() {
            List<TestData> page3 = operator.page(3, 10, WhereCondition.empty());
            assertThat(page3).hasSize(5);
        }
        
        @Test
        @DisplayName("page should return empty for page beyond data")
        void testPageBeyondData() {
            List<TestData> page10 = operator.page(10, 10, WhereCondition.empty());
            assertThat(page10).isEmpty();
        }
        
        @Test
        @DisplayName("page with conditions")
        void testPageWithConditions() {
            // Items 1-9 have single digit values
            List<TestData> page = operator.page(1, 5, 
                WhereCondition.builder().column("value").value(10).comparison(Comparison.LESS).build()
            );
            assertThat(page).hasSize(5);
        }
        
        @Test
        @DisplayName("page with empty varargs should return empty list (due to implementation)")
        void testPageWithNoConditions() {
            // This tests the actual behavior: page() with no conditions returns empty
            // because getAll() with empty varargs doesn't iterate and returns empty results
            List<TestData> page1 = operator.page(1, 10);
            assertThat(page1).isEmpty();
        }
    }

    // ==================== Update Tests ====================
    
    @Table("column_rows")
    static class ColumnRow extends BaseDataEntity<String> {
        @Column("stamp")
        Long stamp;
        @Column("note")
        String note;
        @Column("item_count")
        int count;
        @Column("details")
        Map<String, String> details;
    }

    @Nested
    class ColumnUpdateTests {
        private SimpleJsonDataOperator<ColumnRow> rows;

        @BeforeEach
        void insertRow() {
            rows = new SimpleJsonDataOperator<>(storeDir.getAbsolutePath(), ColumnRow.class);
            ColumnRow row = new ColumnRow();
            row.setId("1");
            row.stamp = 9007199254740993L;
            row.note = "original";
            row.count = 7;
            rows.insert(row);
        }

        @ParameterizedTest
        @NullSource
        @ValueSource(strings = "changed")
        void preservesLargeIntegerWhenUpdatingNote(String note) {
            rows.update("note", note, "1");
            assertBeforeAndAfterReload(note);
        }

        @ParameterizedTest
        @ValueSource(strings = {"id", "item_count"})
        void refusesNullForIdAndPrimitiveColumns(String column) {
            assertThatThrownBy(() -> rows.update(column, null, "1"))
                    .isInstanceOf(DataAccessException.class)
                    .extracting(e -> ((DataAccessException) e).getErrorCode())
                    .isEqualTo(ErrorCode.DATA_ENTITY_INVALID);
            assertBeforeAndAfterReload("original");
        }

        @Test
        void preservesDottedPaths() {
            rows.update("details.note", "nested", "1");
            assertThat(rows.getById("1").details).containsEntry("note", "nested");
            rows.flush();
            ColumnRow reloaded = new SimpleJsonDataOperator<>(storeDir.getAbsolutePath(), ColumnRow.class)
                    .getById("1");
            assertThat(reloaded.details).containsEntry("note", "nested");
            assertThat(reloaded.stamp).isEqualTo(9007199254740993L);
        }

        private void assertBeforeAndAfterReload(String note) {
            ColumnRow updated = rows.getById("1");
            rows.flush();
            ColumnRow reloaded = new SimpleJsonDataOperator<>(storeDir.getAbsolutePath(), ColumnRow.class)
                    .getById("1");
            assertThat(Arrays.asList(updated, reloaded)).allSatisfy(row -> {
                assertThat(row.getId()).isEqualTo("1");
                assertThat(row.note).isEqualTo(note);
                assertThat(row.count).isEqualTo(7);
                assertThat(row.stamp).isEqualTo(9007199254740993L);
            });
        }
    }

    @Nested
    @DisplayName("Update Tests")
    class UpdateTests {
        
        @Test
        @DisplayName("update(column, value, id) should update specific field")
        void testUpdateColumn() {
            operator.insert(new TestData("1", "original", 10));
            
            operator.update("name", "updated", "1");
            
            TestData retrieved = operator.getById("1");
            assertThat(retrieved.getName()).isEqualTo("updated");
        }
        
        @Test
        @DisplayName("Clearing a nullable column should preserve other fields across reloads")
        void testClearNullableColumn() {
            operator.insert(new TestData("1", "original", 10));

            operator.update("name", null, "1");

            TestData updated = operator.getById("1");
            assertThat(updated.getName()).isNull();
            assertThat(updated.getValue()).isEqualTo(10);

            operator.flush();
            SimpleJsonDataOperator<TestData> reopened =
                    new SimpleJsonDataOperator<>(storeDir.getAbsolutePath(), TestData.class);
            TestData reloaded = reopened.getById("1");
            assertThat(reloaded.getName()).isNull();
            assertThat(reloaded.getValue()).isEqualTo(10);
        }

        @Test
        @DisplayName("update(object) should update entity")
        void testUpdateObject() {
            operator.insert(new TestData("1", "original", 10));
            
            TestData updated = new TestData("1", "updated", 20);
            operator.update(updated);
            
            TestData retrieved = operator.getById("1");
            assertThat(retrieved.getName()).isEqualTo("updated");
            assertThat(retrieved.getValue()).isEqualTo(20);
        }
        
        @Test
        @DisplayName("update(object) with string ID should find by toString")
        void testUpdateObjectStringId() {
            TestData original = new TestData("test-id", "original", 10);
            operator.insert(original);
            
            TestData updated = new TestData("test-id", "updated", 20);
            operator.update(updated);
            
            TestData retrieved = operator.getById("test-id");
            assertThat(retrieved.getName()).isEqualTo("updated");
        }
        
        @Test
        @DisplayName("update(column, value, id) should throw for non-serializable value")
        void testUpdateNonSerializable() {
            operator.insert(new TestData("1", "test", 10));
            Object nonSerializable = new Object();
            
            // GATE-05 group two (08-21): tightened to the typed DataAccessException, and to
            // DATA_PERSISTENCE_FAILED rather than getAll/del's DATA_QUERY_FAILED -- this
            // validates the value being written, not a WhereCondition.
            assertThatThrownBy(() -> operator.update("name", nonSerializable, "1"))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("not serializable")
                .extracting(t -> ((DataAccessException) t).getErrorCode())
                .isEqualTo(ErrorCode.DATA_PERSISTENCE_FAILED);
        }
    }

    // ==================== Delete Tests ====================
    
    @Nested
    @DisplayName("Delete Tests")
    class DeleteTests {
        
        @Test
        @DisplayName("delById should remove entity")
        void testDelById() {
            operator.insert(new TestData("1", "test", 10));
            
            operator.delById("1");
            
            assertThat(operator.getById("1")).isNull();
        }
        
        @Test
        @DisplayName("del(conditions) should remove matching entities")
        void testDelConditions() {
            operator.insert(new TestData("1", "delete-me", 10));
            operator.insert(new TestData("2", "keep-me", 20));
            operator.insert(new TestData("3", "delete-me", 30));
            
            operator.del(WhereCondition.builder().column("name").value("delete-me").build());
            
            assertThat(operator.getAll()).hasSize(1);
            assertThat(operator.getById("2")).isNotNull();
        }
        
        @Test
        @DisplayName("del with multiple conditions")
        void testDelMultipleConditions() {
            operator.insert(new TestData("1", "target", 10));
            operator.insert(new TestData("2", "target", 20));
            operator.insert(new TestData("3", "other", 20));
            
            operator.del(
                WhereCondition.builder().column("name").value("target").build(),
                WhereCondition.builder().column("value").value(20).build()
            );
            
            assertThat(operator.getAll()).hasSize(2);
            assertThat(operator.getById("2")).isNull();
        }
        
        @Test
        @DisplayName("del should throw for non-serializable value")
        void testDelNonSerializable() {
            operator.insert(new TestData("1", "test", 10));
            Object nonSerializable = new Object();
            
            // GATE-05 group two (08-21): tightened to the typed DataAccessException, same
            // DATA_QUERY_FAILED code as getAll's identical WhereCondition-validation check.
            assertThatThrownBy(() -> operator.del(
                WhereCondition.builder().column("name").value(nonSerializable).build()
            )).isInstanceOf(DataAccessException.class)
              .hasMessageContaining("not serializable")
              .extracting(t -> ((DataAccessException) t).getErrorCode())
              .isEqualTo(ErrorCode.DATA_QUERY_FAILED);
        }
        
        @Test
        @DisplayName("del should skip null byPath results")
        void testDelSkipNullPath() {
            operator.insert(new TestData("1", "test", 10));
            int sizeBefore = operator.getAll().size();

            operator.del(WhereCondition.builder().column("nonexistent").value("value").build());

            assertThat(operator.getAll()).hasSize(sizeBefore);
        }

        /**
         * CR-02 (02-REVIEW.md, 02-13): {@link com.ultikits.ultitools.interfaces.DataOperator#del}'s
         * interface javadoc, added in this same phase, promises a {@code null} or zero-length
         * {@code whereConditions} is rejected with a {@code DataAccessException} -- the guarantee
         * {@code AbstractRelationalDataOperator.del()} already enforces. Before 02-13,
         * {@code SimpleJsonDataOperator.del()} did not: a zero-length array made the {@code for}
         * loop body never run, so the call returned normally having deleted nothing, in direct
         * contradiction of the promise; a {@code null} array threw a raw {@code
         * NullPointerException} instead of the promised exception type.
         */
        @Test
        @DisplayName("del() with a zero-length array should throw DataAccessException, not silently delete nothing (CR-02, 02-13)")
        void testDelZeroLengthArrayShouldThrow() {
            operator.insert(new TestData("1", "test", 10));

            assertThatThrownBy(() -> operator.del())
                    .isInstanceOf(DataAccessException.class)
                    .extracting(e -> ((DataAccessException) e).getErrorCode())
                    .isEqualTo(ErrorCode.DATA_ENTITY_INVALID);

            // A refused call must not have deleted anything as a side effect.
            assertThat(operator.getById("1")).isNotNull();
        }

        @Test
        @DisplayName("del(null) should throw DataAccessException, not a raw NullPointerException (CR-02, 02-13)")
        void testDelNullArrayShouldThrowDataAccessException() {
            operator.insert(new TestData("1", "test", 10));

            assertThatThrownBy(() -> operator.del((WhereCondition[]) null))
                    .isInstanceOf(DataAccessException.class)
                    .extracting(e -> ((DataAccessException) e).getErrorCode())
                    .isEqualTo(ErrorCode.DATA_ENTITY_INVALID);

            assertThat(operator.getById("1")).isNotNull();
        }

        @Test
        @DisplayName("a refused del() inside a transaction stages nothing and writes nothing (CR-02, 02-13)")
        void refusedDelInsideATransactionStagesAndWritesNothing() throws Exception {
            // Data inserted before the transaction; del() with no condition is the only write
            // attempted inside it, so any staged write or committed change would come from it.
            operator.insert(new TestData("1", "test", 10));

            operator.transaction(() -> {
                assertThatThrownBy(() -> operator.del()).isInstanceOf(DataAccessException.class);
                assertThat(operator.transactionManager().currentTransaction().hasStagedWrites(operator))
                        .as("nothing staged by the refused delete").isFalse();
                assertThat(operator.getById("1")).as("the entry, seen inside the transaction").isNotNull();
                return null;
            });

            assertThat(operator.getAll()).as("nothing written by the refused delete").hasSize(1);
            assertThat(operator.getById("1")).isNotNull();
        }
    }

    // ==================== Flush Tests ====================
    
    @Nested
    @DisplayName("Flush Tests")
    class FlushTests {
        
        @Test
        @DisplayName("flush should persist all data to disk")
        void testFlush() {
            operator.insert(new TestData("1", "test1", 10));
            operator.insert(new TestData("2", "test2", 20));
            
            operator.flush();
            
            // Verify files exist
            assertThat(new File(storeDir, "1.json")).exists();
            assertThat(new File(storeDir, "2.json")).exists();
        }
        
        @Test
        @DisplayName("flush should allow data to be reloaded")
        void testFlushAndReload() {
            operator.insert(new TestData("reload-test", "data", 100));
            operator.flush();
            
            SimpleJsonDataOperator<TestData> newOp = new SimpleJsonDataOperator<>(storeDir.getAbsolutePath(), TestData.class);
            TestData reloaded = newOp.getById("reload-test");
            
            assertThat(reloaded).isNotNull();
            assertThat(reloaded.getName()).isEqualTo("data");
        }

        @Test
        @DisplayName("GATE-05 group two (08-21): flush should throw DataAccessException when the store location cannot be written")
        void testFlushThrowsDataAccessExceptionWhenUnwritable() throws Exception {
            // Given - a storeLocation whose own parent path segment is a regular file, so
            // neither FileUtils.touch (which swallows its own IOException and merely returns
            // false) nor Files.newBufferedWriter can create the target file. The write attempt
            // still throws a genuine IOException regardless of process permissions (unlike
            // File.setWritable(false), which is a no-op when tests run as root).
            File blocker = new File(storeDir, "blocker-file");
            String badStoreLocation = blocker.getAbsolutePath() + File.separator + "subdir";
            SimpleJsonDataOperator<TestData> badOperator =
                    new SimpleJsonDataOperator<>(badStoreLocation, TestData.class);
            badOperator.insert(new TestData("1", "test", 10));
            assertThat(blocker.createNewFile()).isTrue();

            // When / Then
            assertThatThrownBy(badOperator::flush)
                    .isInstanceOf(DataAccessException.class)
                    .extracting(t -> ((DataAccessException) t).getErrorCode())
                    .isEqualTo(ErrorCode.DATA_PERSISTENCE_FAILED);
        }

        @Test
        @DisplayName("a flush that cannot write leaves the entry dirty, so the next flush writes it once the location is writable")
        void failedFlushLeavesTheEntryDirty() throws Exception {
            File blocker = new File(storeDir, "blocker-file");
            String badStoreLocation = blocker.getAbsolutePath() + File.separator + "subdir";
            SimpleJsonDataOperator<TestData> badOperator =
                    new SimpleJsonDataOperator<>(badStoreLocation, TestData.class);
            badOperator.insert(new TestData("1", "test", 10));
            assertThat(blocker.createNewFile()).isTrue();
            assertThatThrownBy(badOperator::flush).isInstanceOf(DataAccessException.class);

            assertThat(blocker.delete()).isTrue();
            badOperator.flush();

            assertThat(new File(badStoreLocation, "1.json"))
                    .as("the entry stayed dirty after the failed flush and the next flush wrote it")
                    .exists();
        }
    }

    // ==================== GC Tests ====================
    
    @Nested
    @DisplayName("GC Tests")
    class GCTests {
        
        @Test
        @DisplayName("gc should preserve unrecognized files")
        void testGCKeepsUnrecognizedFiles() throws Exception {
            // Insert and flush
            operator.insert(new TestData("keep", "data", 10));
            operator.flush();
            
            // Create an orphaned file
            File orphaned = new File(storeDir, "orphaned.json");
            try (FileWriter writer = new FileWriter(orphaned)) {
                writer.write("{\"id\":\"orphaned\",\"name\":\"test\"}");
            }
            assertThat(orphaned).exists();
            
            // Remove from cache but file still exists
            operator.delById("keep");
            // Add back a different one
            operator.insert(new TestData("keep-new", "data", 10));
            
            operator.gc();
            
            assertThat(orphaned).exists();
        }
        
        @Test
        @DisplayName("gc should not delete files for cached entities")
        void testGCKeepsCachedFiles() {
            operator.insert(new TestData("keep", "data", 10));
            operator.flush();
            
            operator.gc();
            
            assertThat(new File(storeDir, "keep.json")).exists();
        }
        
        @Test
        @DisplayName("gc should handle empty directory")
        void testGCEmptyDirectory() {
            assertThatCode(() -> operator.gc())
                    .as("gc must not throw when the store directory has no .json files to scan")
                    .doesNotThrowAnyException();
            assertThat(storeDir).as("gc on an empty directory must not remove the directory itself").exists();
            assertThat(storeDir.listFiles())
                    .as("gc on an empty directory must not create any file")
                    .isEmpty();
        }
    }

    // ==================== Test Data Entity ====================
    
    @Table("test_data")
    public static class TestData extends BaseDataEntity<String> {
        private String name;
        private int value;

        public TestData() {}

        public TestData(String id, String name, int value) {
            this.setId(id);
            this.name = name;
            this.value = value;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public int getValue() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }
    }

    /**
     * SILENT-02 (02-08): the same set of assertions as
     * {@code SQLiteDataOperatorTest$LifecycleHookTests}, run against the JSON backend, so the
     * two backends cannot diverge on when the entity lifecycle hooks fire.
     */
    @Nested
    @DisplayName("Lifecycle Hook Tests (SILENT-02)")
    class LifecycleHookTests {

        private SimpleJsonDataOperator<DataEntityTest.CountingAuditableEntity> hookOperator;

        @BeforeEach
        void setUpHookOperator() {
            File hookDir = new File(storeDir, "counting-auditable");
            hookDir.mkdirs();
            hookOperator = new SimpleJsonDataOperator<>(hookDir.getAbsolutePath(),
                    DataEntityTest.CountingAuditableEntity.class);
            DataEntityTest.CountingAuditableEntity.resetCounters();
            AuditableDataEntity.clearCurrentUser();
        }

        @AfterEach
        void tearDownHookOperator() {
            DataEntityTest.CountingAuditableEntity.resetCounters();
            AuditableDataEntity.clearCurrentUser();
        }

        private DataEntityTest.CountingAuditableEntity newEntity(String label) {
            DataEntityTest.CountingAuditableEntity entity = new DataEntityTest.CountingAuditableEntity();
            entity.setLabel(label);
            return entity;
        }

        @Test
        @DisplayName("insert should populate created_at and created_by (previously always NULL)")
        void insertShouldPopulateCreatedAtAndCreatedBy() {
            UUID user = UUID.randomUUID();
            AuditableDataEntity.setCurrentUser(user);
            DataEntityTest.CountingAuditableEntity entity = newEntity("insert-1");

            hookOperator.insert(entity);

            assertThat(entity.getCreatedAt()).isNotNull();
            assertThat(entity.getCreatedBy()).isEqualTo(user);
        }

        @Test
        @DisplayName("update should populate updated_at and updated_by (previously always NULL)")
        void updateShouldPopulateUpdatedAtAndUpdatedBy() {
            DataEntityTest.CountingAuditableEntity entity = newEntity("update-1");
            hookOperator.insert(entity);

            UUID user = UUID.randomUUID();
            AuditableDataEntity.setCurrentUser(user);
            entity.setLabel("update-1-changed");
            hookOperator.update(entity);

            assertThat(entity.getUpdatedAt()).isNotNull();
            assertThat(entity.getUpdatedBy()).isEqualTo(user);
        }

        @Test
        @DisplayName("insert/update/getById/delById each fire their matching hook exactly once")
        void hooksFireExactlyOnceEachForSingleEntityOperations() {
            DataEntityTest.CountingAuditableEntity entity = newEntity("count-1");

            hookOperator.insert(entity);
            assertThat(DataEntityTest.CountingAuditableEntity.onCreateCount()).isEqualTo(1);

            entity.setLabel("count-1-updated");
            hookOperator.update(entity);
            assertThat(DataEntityTest.CountingAuditableEntity.onUpdateCount()).isEqualTo(1);

            DataEntityTest.CountingAuditableEntity loaded = hookOperator.getById(entity.getId());
            assertThat(loaded).isNotNull();
            assertThat(DataEntityTest.CountingAuditableEntity.onLoadCount()).isEqualTo(1);

            hookOperator.delById(entity.getId());
            assertThat(DataEntityTest.CountingAuditableEntity.onDeleteCount()).isEqualTo(1);
        }

        @Test
        @DisplayName("getAll/page fire onLoad exactly once per returned entity")
        void getAllAndPageFireOnLoadOncePerReturnedEntity() {
            hookOperator.insert(newEntity("load-1"));
            hookOperator.insert(newEntity("load-2"));
            hookOperator.insert(newEntity("load-3"));
            DataEntityTest.CountingAuditableEntity.resetCounters();

            List<DataEntityTest.CountingAuditableEntity> all = hookOperator.getAll();
            assertThat(all).hasSize(3);
            assertThat(DataEntityTest.CountingAuditableEntity.onLoadCount()).isEqualTo(3);

            DataEntityTest.CountingAuditableEntity.resetCounters();
            List<DataEntityTest.CountingAuditableEntity> page = hookOperator.page(1, 2, WhereCondition.empty());
            assertThat(page).hasSize(2);
            assertThat(DataEntityTest.CountingAuditableEntity.onLoadCount())
                    .as("onLoad must fire only for the entities actually returned by the page, not every matched row")
                    .isEqualTo(2);
        }

        @Test
        @DisplayName("exist(WhereCondition...) does not fire onLoad -- it is a boolean check, not a read")
        void existDoesNotFireOnLoad() {
            hookOperator.insert(newEntity("exist-1"));
            DataEntityTest.CountingAuditableEntity.resetCounters();

            boolean found = hookOperator.exist(
                    WhereCondition.builder().column("label").value("exist-1").build());

            assertThat(found).isTrue();
            assertThat(DataEntityTest.CountingAuditableEntity.onLoadCount()).isEqualTo(0);
        }

        @Test
        @DisplayName("insert then immediate update: created_at keeps the insert value, updated_at is non-null")
        void adjacentInsertThenUpdatePreservesCreatedAt() {
            DataEntityTest.CountingAuditableEntity entity = newEntity("adjacency-1");
            hookOperator.insert(entity);
            LocalDateTime createdAt = entity.getCreatedAt();
            assertThat(createdAt).isNotNull();

            entity.setLabel("adjacency-1-updated");
            hookOperator.update(entity);

            assertThat(entity.getCreatedAt()).isEqualTo(createdAt);
            assertThat(entity.getUpdatedAt()).isNotNull();

            DataEntityTest.CountingAuditableEntity reloaded = hookOperator.getById(entity.getId());
            assertThat(reloaded.getCreatedAt()).isEqualTo(createdAt);
            assertThat(reloaded.getUpdatedAt()).isNotNull();
        }

        @Test
        @DisplayName("insertAll(empty list) fires no hooks and stores no entries")
        void insertAllEmptyFiresNoHooksAndWritesNoRows() {
            hookOperator.insertAll(Collections.emptyList());

            assertThat(DataEntityTest.CountingAuditableEntity.onCreateCount()).isEqualTo(0);
            assertThat(hookOperator.getAll()).isEmpty();
        }

        @Test
        @DisplayName("with no current user set, created_by/updated_by stay null (not a placeholder string)")
        void nullActorLeavesCreatedByNull() {
            DataEntityTest.CountingAuditableEntity entity = newEntity("null-actor-1");

            hookOperator.insert(entity);

            assertThat(entity.getCreatedBy()).isNull();
            assertThat(entity.getUpdatedBy()).isNull();
            DataEntityTest.CountingAuditableEntity reloaded = hookOperator.getById(entity.getId());
            assertThat(reloaded.getCreatedBy()).isNull();
            assertThat(reloaded.getUpdatedBy()).isNull();
        }

        @Test
        @DisplayName("insertAll(3 entities) fires onCreate exactly 3 times, in list order")
        void insertAllFiresOnCreateThreeTimesInOrder() {
            DataEntityTest.CountingAuditableEntity e1 = newEntity("batch-1");
            e1.setId("batch-id-1");
            DataEntityTest.CountingAuditableEntity e2 = newEntity("batch-2");
            e2.setId("batch-id-2");
            DataEntityTest.CountingAuditableEntity e3 = newEntity("batch-3");
            e3.setId("batch-id-3");

            hookOperator.insertAll(Arrays.asList(e1, e2, e3));

            assertThat(DataEntityTest.CountingAuditableEntity.onCreateCount()).isEqualTo(3);
            assertThat(DataEntityTest.CountingAuditableEntity.onCreateOrder())
                    .containsExactly("batch-id-1", "batch-id-2", "batch-id-3");
        }

        @Test
        @DisplayName("updateAll(3 entities) fires onUpdate exactly 3 times, in list order")
        void updateAllFiresOnUpdateThreeTimesInOrder() throws Exception {
            DataEntityTest.CountingAuditableEntity e1 = newEntity("batch-u-1");
            e1.setId("batch-u-id-1");
            DataEntityTest.CountingAuditableEntity e2 = newEntity("batch-u-2");
            e2.setId("batch-u-id-2");
            DataEntityTest.CountingAuditableEntity e3 = newEntity("batch-u-3");
            e3.setId("batch-u-id-3");
            hookOperator.insertAll(Arrays.asList(e1, e2, e3));
            DataEntityTest.CountingAuditableEntity.resetCounters();

            hookOperator.updateAll(Arrays.asList(e1, e2, e3));

            assertThat(DataEntityTest.CountingAuditableEntity.onUpdateCount()).isEqualTo(3);
            assertThat(DataEntityTest.CountingAuditableEntity.onUpdateOrder())
                    .containsExactly("batch-u-id-1", "batch-u-id-2", "batch-u-id-3");
        }

        @Test
        @DisplayName("del(WhereCondition...) deletes by predicate but does not fire onDelete (rows never materialised)")
        void delByConditionDoesNotFireOnDelete() {
            DataEntityTest.CountingAuditableEntity entity = newEntity("del-condition-1");
            hookOperator.insert(entity);
            DataEntityTest.CountingAuditableEntity.resetCounters();

            hookOperator.del(WhereCondition.builder().column("label").value("del-condition-1").build());

            assertThat(DataEntityTest.CountingAuditableEntity.onDeleteCount())
                    .as("del(WhereCondition...) deletes by predicate without materialising entries -- it must not fire onDelete")
                    .isEqualTo(0);
        }

        @Test
        @DisplayName("a rollback discards a staged insert without firing onLoad")
        @SuppressWarnings("PMD.AvoidThrowingRawExceptionTypes")
        void rollbackDiscardsStagedInsertWithoutOnLoad() {
            hookOperator.insert(newEntity("txn-1"));
            DataEntityTest.CountingAuditableEntity.resetCounters();

            assertThatThrownBy(() -> hookOperator.transaction(() -> {
                hookOperator.insert(newEntity("txn-2"));
                throw new RuntimeException("force rollback");
            })).isInstanceOf(RuntimeException.class);

            // Discarding the staged insert reads nothing back, so it is not a load; the getAll()
            // check below fires its own onLoad on the surviving entity.
            assertThat(DataEntityTest.CountingAuditableEntity.onLoadCount())
                    .as("a rollback only discards staged writes; that is not a load")
                    .isEqualTo(0);
            assertThat(hookOperator.getAll()).hasSize(1);
        }
    }

    /** An entity with mutable List and Map columns, for {@link CallerMutableFieldIsolationTests}. */
    @Table("mutable_rows")
    public static class MutableRow extends BaseDataEntity<String> {
        @Column("name")
        private String name;
        @Column("tags")
        private List<String> tags;
        @Column("attrs")
        private Map<String, String> attrs;

        public MutableRow() {
        }

        MutableRow(String id, String name, String tag, String attrValue) {
            setId(id);
            this.name = name;
            this.tags = new ArrayList<>(Collections.singletonList(tag));
            this.attrs = new LinkedHashMap<>(Collections.singletonMap("key", attrValue));
        }

        public String getName() {
            return name;
        }

        public List<String> getTags() {
            return tags;
        }

        public Map<String, String> getAttrs() {
            return attrs;
        }
    }

    /**
     * C11: after {@code updateIf} or {@code update(T)} returns, the caller still holds its entity,
     * whose List and Map fields it may go on changing. No object reachable from the caller's
     * entity may be reachable from the stored entry (committed or staged), or the caller's later
     * change would silently rewrite stored data and reach disk at the next flush.
     */
    @Nested
    @DisplayName("Caller-owned mutable fields never alias stored or staged values (C11)")
    class CallerMutableFieldIsolationTests {

        private SimpleJsonDataOperator<MutableRow> rows;
        private File rowsDir;

        @BeforeEach
        void setUpRows() {
            rowsDir = new File(storeDir, "mutable-rows");
            rowsDir.mkdirs();
            rows = new SimpleJsonDataOperator<>(rowsDir.getAbsolutePath(), MutableRow.class);
            rows.insert(new MutableRow("row-1", "before", "stored", "stored"));
        }

        private void mutate(MutableRow caller) {
            caller.getTags().add("leaked");
            caller.getAttrs().put("leaked", "leaked");
        }

        private void assertStoredValueHasNoCallerChange(String when) {
            MutableRow stored = rows.getById("row-1");
            assertThat(stored.getTags()).as(when + ": stored List").containsExactly("caller");
            assertThat(stored.getAttrs()).as(when + ": stored Map").containsOnlyKeys("key");
        }

        private void assertFlushedBytesHaveNoCallerChange() throws Exception {
            rows.flush();
            String flushed = new String(Files.readAllBytes(new File(rowsDir, "row-1.json").toPath()),
                    StandardCharsets.UTF_8);
            assertThat(flushed).as("flushed file").contains("caller").doesNotContain("leaked");
        }

        @Test
        @DisplayName("outside a transaction: a change to the caller's List or Map after updateIf reaches neither getById nor the flushed file")
        void updateIfOutsideATransactionStoresADetachedCopy() throws Exception {
            MutableRow caller = new MutableRow("row-1", "after", "caller", "caller");

            assertThat(rows.updateIf(caller, WhereCondition.builder().column("name").value("before").build())).isTrue();
            mutate(caller);

            assertStoredValueHasNoCallerChange("after updateIf");
            assertFlushedBytesHaveNoCallerChange();
        }

        @Test
        @DisplayName("outside a transaction: a change to the caller's List or Map after update(T) reaches neither getById nor the flushed file")
        void updateOutsideATransactionStoresADetachedCopy() throws Exception {
            MutableRow caller = new MutableRow("row-1", "after", "caller", "caller");

            rows.update(caller);
            mutate(caller);

            assertStoredValueHasNoCallerChange("after update(T)");
            assertFlushedBytesHaveNoCallerChange();
        }

        @Test
        @DisplayName("inside a transaction: a change to the caller's List or Map after a staged updateIf reaches neither the staged nor the committed value")
        void stagedUpdateIfStoresADetachedCopy() throws Exception {
            MutableRow caller = new MutableRow("row-1", "after", "caller", "caller");

            rows.transaction(() -> {
                assertThat(rows.updateIf(caller, WhereCondition.builder().column("name").value("before").build())).isTrue();
                mutate(caller);
                assertStoredValueHasNoCallerChange("staged, after updateIf");
                return null;
            });

            assertStoredValueHasNoCallerChange("committed, after updateIf");
            assertFlushedBytesHaveNoCallerChange();
        }

        @Test
        @DisplayName("inside a transaction: a change to the caller's List or Map after a staged update(T) reaches neither the staged nor the committed value")
        void stagedUpdateStoresADetachedCopy() throws Exception {
            MutableRow caller = new MutableRow("row-1", "after", "caller", "caller");

            rows.transaction(() -> {
                rows.update(caller);
                mutate(caller);
                assertStoredValueHasNoCallerChange("staged, after update(T)");
                return null;
            });

            assertStoredValueHasNoCallerChange("committed, after update(T)");
            assertFlushedBytesHaveNoCallerChange();
        }
    }

    /** An entity whose onDelete hook writes a marker field, for {@link DeleteHookIsolationTests}. */
    @Table("marked_rows")
    public static class MarkedRow extends BaseDataEntity<String> {
        static final AtomicInteger ON_DELETE_COUNT = new AtomicInteger();

        @Column("name")
        private String name;
        @Column("marker")
        private String marker;

        public MarkedRow() {
        }

        MarkedRow(String id, String name) {
            setId(id);
            this.name = name;
        }

        public String getMarker() {
            return marker;
        }

        @Override
        public void onDelete() {
            ON_DELETE_COUNT.incrementAndGet();
            marker = "changed-by-onDelete";
        }
    }

    /**
     * onDelete fires on a detached copy of the entry being deleted, so nothing the hook changes
     * on the entity reaches a committed value -- in particular not through a delete that is then
     * rolled back.
     */
    @Nested
    @DisplayName("onDelete runs on a detached copy and never changes a committed value")
    class DeleteHookIsolationTests {

        private SimpleJsonDataOperator<MarkedRow> rows;

        @BeforeEach
        void setUpRows() {
            File rowsDir = new File(storeDir, "marked-rows");
            rowsDir.mkdirs();
            rows = new SimpleJsonDataOperator<>(rowsDir.getAbsolutePath(), MarkedRow.class);
            rows.insert(new MarkedRow("row-1", "kept"));
            MarkedRow.ON_DELETE_COUNT.set(0);
        }

        @Test
        @DisplayName("inside a transaction: a rolled-back delById leaves no onDelete change on the committed entry, and another thread never sees one")
        void rolledBackDeleteLeavesNoHookChange() throws Exception {
            CountDownLatch deleted = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            AtomicReference<Throwable> failure = new AtomicReference<>();
            Thread deleter = new Thread(() -> {
                try {
                    rows.transaction(() -> {
                        rows.delById("row-1");
                        deleted.countDown();
                        release.await(10, TimeUnit.SECONDS);
                        throw new IllegalStateException("roll the delete back");
                    });
                } catch (IllegalStateException expected) {
                    // the scripted rollback
                } catch (Throwable t) {
                    failure.set(t);
                } finally {
                    deleted.countDown();
                }
            }, "delete-hook-deleter");
            deleter.start();
            try {
                assertThat(deleted.await(10, TimeUnit.SECONDS)).isTrue();
                // This thread only reads.
                MarkedRow seen = rows.getById("row-1");
                assertThat(seen).as("committed entry while the delete is staged").isNotNull();
                assertThat(seen.getMarker()).as("onDelete change seen by another thread").isNull();
            } finally {
                release.countDown();
                deleter.join(TimeUnit.SECONDS.toMillis(10));
            }

            assertThat(deleter.isAlive()).isFalse();
            assertThat(failure.get()).isNull();
            assertThat(MarkedRow.ON_DELETE_COUNT.get()).as("onDelete fired at the call").isEqualTo(1);
            MarkedRow afterRollback = rows.getById("row-1");
            assertThat(afterRollback).as("the rolled-back delete left the entry").isNotNull();
            assertThat(afterRollback.getMarker()).as("onDelete change left on the committed entry").isNull();
        }

        @Test
        @DisplayName("outside a transaction: delById fires onDelete exactly once and removes the entry")
        void plainDeleteFiresOnDeleteOnceAndRemoves() {
            assertThat(rows.deleteByIdCounted("row-1")).isEqualTo(1);

            assertThat(MarkedRow.ON_DELETE_COUNT.get()).isEqualTo(1);
            assertThat(rows.getById("row-1")).isNull();
        }
    }
}
