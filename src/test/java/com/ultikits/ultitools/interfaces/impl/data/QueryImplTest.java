package com.ultikits.ultitools.interfaces.impl.data;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.entities.WhereCondition;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.Query;
import com.ultikits.ultitools.utils.ReflectionUtil;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

@DisplayName("QueryImpl Tests")
class QueryImplTest {

    private DataOperator<TestEntity> operator;
    private Query<TestEntity> query;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        operator = Mockito.mock(DataOperator.class);
        query = new QueryImpl<>(operator);
    }

    @Test
    void rejectsNonFiniteOperandsBeforeReading() {
        for (Query<TestEntity> invalid : List.of(
                new QueryImpl<>(operator).where("score").gt(Float.NEGATIVE_INFINITY),
                new QueryImpl<>(operator).where("score").gte(Double.NaN),
                new QueryImpl<>(operator).where("score").lte(Float.POSITIVE_INFINITY),
                new QueryImpl<>(operator).where("score").ne(Float.NaN).and("score").gt(0),
                new QueryImpl<>(operator).where("score").eq(Double.POSITIVE_INFINITY),
                new QueryImpl<>(operator).where("score").in(List.of(1, Double.NEGATIVE_INFINITY)))) {
            assertThrows(DataAccessException.class, invalid::delete);
        }
        verifyNoInteractions(operator);
    }

    // === Test Entity ===

    @Data
    @EqualsAndHashCode(callSuper = true)
    @NoArgsConstructor
    @AllArgsConstructor
    static class TestEntity extends BaseDataEntity<String> {
        @Column("player_name")
        private String playerName;

        @Column("score")
        private int score;

        @Column("balance")
        private double balance;

        static TestEntity of(String id, String name, int score, double balance) {
            TestEntity e = new TestEntity(name, score, balance);
            e.setId(id);
            return e;
        }
    }

    @Test
    void subclassWinsWithinEachMatchKind() {
        class Child extends TestEntity {
            @Column("player_name")
            private String alias = "child";
            @Column("display_name")
            private String playerName = "fallback";
            private String id = "unmapped";
        }
        Child row = new Child();
        row.setPlayerName("parent");
        row.setId("inherited");
        assertEquals("child", row.alias);
        assertEquals("fallback", row.playerName);
        assertEquals("unmapped", row.id);
        when(operator.getAll()).thenReturn(List.of(row));

        assertEquals(List.of(row), query.where("player_name").in(List.of("child")).list());
        assertEquals(List.of(row), new QueryImpl<>(operator).where("playerName").in(List.of("fallback")).list());
        assertEquals(List.of(row), new QueryImpl<>(operator).where("id").in(List.of("inherited")).list());
    }

    @Test
    void resolvesOncePerConcreteClassAndQuery() {
        class Child extends TestEntity {
            @Column("score") int rank = 3;
        }
        TestEntity parent = TestEntity.of("a", "parent", 2, 1.0);
        TestEntity child = new Child();
        when(operator.getAll()).thenReturn(List.of(parent, child, parent, child));
        try (var scans = mockStatic(ReflectionUtil.class, CALLS_REAL_METHODS)) {
            assertEquals(List.of(child, child), query.where("score").gt(2).orderBy("score").list());
            assertEquals(List.of(child, child), query.list());
            scans.verify(() -> ReflectionUtil.getFields(Child.class));
            scans.verify(() -> ReflectionUtil.getFields(TestEntity.class));
            assertEquals(List.of(parent, parent), new QueryImpl<>(operator).where("score").lt(3).list());
            scans.verify(() -> ReflectionUtil.getFields(Child.class), times(2));
        }
    }

    @Test
    void readsOneSortKeyPerRowAndPreservesTies() {
        AtomicInteger reads = new AtomicInteger();
        class Derived extends TestEntity {
            Derived(String id) {
                setId(id);
            }
            @Override public String getId() {
                reads.incrementAndGet();
                return super.getId();
            }
        }
        var first = new Derived("b");
        var second = new Derived("b");
        var third = new Derived("a");
        when(operator.getAll()).thenReturn(List.of(first, second, third));
        var sorted = query.orderBy("id").list();
        assertEquals(3, reads.get());
        assertSame(third, sorted.get(0));
        assertSame(first, sorted.get(1));
        assertSame(second, sorted.get(2));
    }

    static class NumericRow extends BaseDataEntity<String> {
        @Column("amount")
        private final Number amount;

        NumericRow(Number amount) {
            this.amount = amount;
        }
    }

    @Nested
    class ExactNumericOrdering {
        @SuppressWarnings("unchecked")
        private DataOperator<NumericRow> rows(Number... amounts) {
            DataOperator<NumericRow> source = mock(DataOperator.class);
            List<NumericRow> values = new ArrayList<>();
            for (Number amount : amounts) {
                values.add(new NumericRow(amount));
            }
            when(source.getAll()).thenReturn(values);
            return source;
        }

        private List<Number> amounts(List<NumericRow> rows) {
            List<Number> result = new ArrayList<>();
            for (NumericRow row : rows) {
                result.add(row.amount);
            }
            return result;
        }

        private void assertOrderedPair(Number lower, Number higher) {
            for (DataOperator<NumericRow> source : Arrays.asList(rows(higher, lower), rows(lower, higher))) {
                assertEquals(Collections.singletonList(higher), amounts(new QueryImpl<>(source).where("amount").gt(lower).list()));
                assertEquals(Collections.singletonList(higher), amounts(new QueryImpl<>(source).where("amount").gte(higher).list()));
                assertEquals(Collections.singletonList(lower), amounts(new QueryImpl<>(source).where("amount").lt(higher).list()));
                assertEquals(Collections.singletonList(lower), amounts(new QueryImpl<>(source).where("amount").lte(lower).list()));
                assertEquals(Arrays.asList(lower, higher), amounts(new QueryImpl<>(source).orderBy("amount").list()));
                assertEquals(Arrays.asList(higher, lower), amounts(new QueryImpl<>(source).orderByDesc("amount").list()));
            }
        }

        @Test
        @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // All six operations are asserted by assertOrderedPair.
        void largeIntegralFiltersAndOrderingStayExact() {
            assertOrderedPair(1L << 53, (1L << 53) + 1);
            assertOrderedPair(-(1L << 53) - 1, -(1L << 53));
            assertOrderedPair(Long.MAX_VALUE - 1, Long.MAX_VALUE);
            assertOrderedPair(Long.MIN_VALUE, Long.MIN_VALUE + 1);
        }

        @Test
        @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // All six operations are asserted by assertOrderedPair.
        void bigNumbersAndMixedFiniteNumbersKeepMathematicalOrder() {
            assertOrderedPair(new BigInteger("18446744073709551616"), new BigInteger("18446744073709551617"));
            assertOrderedPair(new BigDecimal("1.00000000000000000001"), new BigDecimal("1.00000000000000000002"));
            assertOrderedPair(9007199254740992.0, 9007199254740993L);
            assertOrderedPair(new BigInteger("9007199254740993"), new BigDecimal("9007199254740993.1"));
            assertOrderedPair(new BigDecimal("0.1"), 0.1d);
            assertOrderedPair(0.1d, 0.1f);
            assertOrderedPair(new BigDecimal("1E+400"), BigInteger.TEN.pow(401));
        }

        @Test
        void exactNumericEqualityRemainsEqualityAcrossTypes() {
            DataOperator<NumericRow> source = rows(1L, 1.0d, new BigDecimal("1.00"), BigInteger.ONE);
            assertTrue(new QueryImpl<>(source).where("amount").gt(1).list().isEmpty());
            assertTrue(new QueryImpl<>(source).where("amount").lt(1).list().isEmpty());
            assertEquals(4, new QueryImpl<>(source).where("amount").gte(1).list().size());
            assertEquals(4, new QueryImpl<>(source).where("amount").lte(1).list().size());
        }

        @Test
        @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // All six operations are asserted by assertOrderedPair.
        void nonFiniteSignedZeroAndUnsupportedNumbersKeepTheirOrder() {
            assertOrderedPair(Double.NEGATIVE_INFINITY, -1L);
            assertOrderedPair(1L, Double.POSITIVE_INFINITY);
            assertOrderedPair(Double.POSITIVE_INFINITY, Double.NaN);
            assertOrderedPair(-0.0d, 0L);
            // AtomicInteger is not Comparable: preserve the existing textual fallback, not numeric coercion.
            assertOrderedPair(new AtomicInteger(10), new AtomicInteger(2));
        }
    }

    // === Helper ===

    private List<TestEntity> sampleData() {
        List<TestEntity> list = new ArrayList<>();
        list.add(TestEntity.of("1", "Alice", 100, 50.0));
        list.add(TestEntity.of("2", "Bob", 200, 30.0));
        list.add(TestEntity.of("3", "Charlie", 150, 80.0));
        list.add(TestEntity.of("4", "Diana", 300, 10.0));
        list.add(TestEntity.of("5", "Eve", 100, 60.0));
        return list;
    }

    // === Equality Conditions (delegated to DataOperator) ===

    @Nested
    @DisplayName("Equality Conditions")
    class EqualityConditions {

        @Test
        @DisplayName("Should delegate eq condition to DataOperator.getAll()")
        void shouldDelegateEqToDataOperator() {
            TestEntity alice = TestEntity.of("1", "Alice", 100, 50.0);
            when(operator.getAll(any(WhereCondition[].class)))
                    .thenReturn(Collections.singletonList(alice));

            List<TestEntity> results = query.where("player_name").eq("Alice").list();

            assertEquals(1, results.size());
            assertEquals("Alice", results.get(0).getPlayerName());
            verify(operator).getAll(any(WhereCondition[].class));
        }

        @Test
        @DisplayName("Should delegate multiple eq conditions")
        void shouldDelegateMultipleEqConditions() {
            TestEntity alice = TestEntity.of("1", "Alice", 100, 50.0);
            when(operator.getAll(any(WhereCondition[].class)))
                    .thenReturn(Collections.singletonList(alice));

            List<TestEntity> results = query
                    .where("player_name").eq("Alice")
                    .and("score").eq(100)
                    .list();

            assertEquals(1, results.size());
            verify(operator).getAll(any(WhereCondition[].class));
        }

        @Test
        @DisplayName("Should return empty list when no matches")
        void shouldReturnEmptyWhenNoMatches() {
            when(operator.getAll(any(WhereCondition[].class)))
                    .thenReturn(Collections.emptyList());

            List<TestEntity> results = query.where("player_name").eq("Nobody").list();

            assertTrue(results.isEmpty());
        }
    }

    // === Non-Equality Operators (in-memory filters) ===

    @Test
    void likeMatchesLegacyRegexOnSeededInputs() {
        Random random = new Random(1710);
        List<TestEntity> rows = new ArrayList<>();
        when(operator.getAll()).thenReturn(rows);
        for (int i = 0; i < 2_000; i++) {
            String pattern = randomText(random);
            Pattern reference = legacyLike(pattern);
            rows.clear();
            for (int j = 0; j < 10; j++) {
                rows.add(TestEntity.of(randomText(random), "", 0, 0));
            }
            // Include a guaranteed match even for patterns with many literals.
            rows.add(TestEntity.of(pattern.replace("%", "\nA").replace("_", "😀"), "", 0, 0));
            List<TestEntity> expected = rows.stream()
                    .filter(row -> reference.matcher(row.getId()).matches()).toList();
            assertEquals(expected, new QueryImpl<>(operator).where("id").like(pattern).list(), pattern);
        }
    }

    private static String randomText(Random random) {
        String[] tokens = {"%", "%%", "_", "a", "A", "b", "ä", "Ä", "😀", "\n", "\r", "\\E", ".*", "[x]", "(+)?", "^$"};
        StringBuilder text = new StringBuilder();
        for (int n = random.nextInt(8); n > 0; n--) {
            text.append(tokens[random.nextInt(tokens.length)]);
        }
        return text.toString();
    }

    // The 7.7.3 implementation, used only on short inputs as a compatibility oracle.
    private static Pattern legacyLike(String pattern) {
        StringBuilder regex = new StringBuilder();
        int start = 0;
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c == '%' || c == '_') {
                regex.append(Pattern.quote(pattern.substring(start, i)));
                regex.append(c == '%' ? ".*" : ".");
                start = i + 1;
            }
        }
        regex.append(Pattern.quote(pattern.substring(start)));
        return Pattern.compile(regex.toString(), Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    }

    @Test
    void likeDoesNotBacktrackAcrossPercentWildcards() {
        TestEntity nearMiss = TestEntity.of("a".repeat(128), "", 0, 0);
        TestEntity match = TestEntity.of("aaaaab", "", 0, 0);
        when(operator.getAll()).thenReturn(List.of(nearMiss, match));
        query.where("id").like("%a%a%a%a%a%b%");
        assertEquals(List.of(match), assertTimeoutPreemptively(Duration.ofSeconds(2), query::list));
    }

    @Test
    void likeFindsOverlappingMatchesAfterSupplementaryCharacters() {
        TestEntity match = TestEntity.of("😀aaaabaaa😀BZ", "", 0, 0);
        TestEntity miss = TestEntity.of("😀aaaabaa😀😀BZ", "", 0, 0);
        when(operator.getAll()).thenReturn(List.of(miss, match));
        assertEquals(List.of(match), query.where("id").like("%aab%%aaa_b%z").list());
    }

    @Test
    void likeRetriesLongNearMissAfterMostRecentPercent() {
        for (int length : List.of(255, 4096)) {
            String run = "a".repeat(length);
            TestEntity miss = TestEntity.of("miss", run, 0, 0);
            TestEntity match = TestEntity.of("match", run.substring(1) + "b", 0, 0);
            when(operator.getAll()).thenReturn(List.of(miss, match));
            String pattern = "%" + "a".repeat(length / 2) + "b%";
            Query<TestEntity> filtered = new QueryImpl<>(operator).where("player_name").like(pattern);
            assertEquals(List.of(match), assertTimeout(Duration.ofSeconds(2), filtered::list));
        }
    }

    @Test
    void likeKeepsMinimumGapsBetweenPartsAndAnchors() {
        TestEntity match = TestEntity.of("x😀ab\n💡z", "", 0, 0);
        TestEntity shortGap = TestEntity.of("x😀ab💡z", "", 0, 0);
        TestEntity overlap = TestEntity.of("xab\n💡z", "", 0, 0);
        when(operator.getAll()).thenReturn(List.of(shortGap, match, overlap));
        assertEquals(List.of(match), query.where("id").like("X%_ab_%_%Z").list());
    }

    @Test
    void filteringManyRejectionsKeepsEncounterOrderAndMutableCopy() {
        TestEntity rejected = TestEntity.of("skip", "", 0, 0);
        TestEntity first = TestEntity.of("z", "", 0, 0);
        TestEntity last = TestEntity.of("a", "", 0, 0);
        List<TestEntity> source = new ArrayList<>(Collections.nCopies(500_000, rejected));
        source.set(10, first);
        source.set(499_999, last);
        when(operator.getAll()).thenReturn(source);
        query.where("id").ne("skip");
        List<TestEntity> result = assertTimeout(Duration.ofSeconds(3), query::list);
        assertEquals(List.of(first, last), result);
        result.add(rejected);
        assertEquals(3, result.size());
        assertEquals(500_000, source.size());
        assertSame(first, source.get(10));
    }

    @Nested
    @DisplayName("Non-Equality Operators")
    class NonEqualityOperators {

        @Test
        @DisplayName("ne() should filter out matching values")
        void neFilterTest() {
            when(operator.getAll()).thenReturn(sampleData());

            List<TestEntity> results = query.where("player_name").ne("Alice").list();

            assertEquals(4, results.size());
            assertTrue(results.stream().noneMatch(e -> "Alice".equals(e.getPlayerName())));
        }

        @Test
        @DisplayName("gt() should return entities with field greater than value")
        void gtFilterTest() {
            when(operator.getAll()).thenReturn(sampleData());

            List<TestEntity> results = query.where("score").gt(150).list();

            assertEquals(2, results.size());
            assertTrue(results.stream().allMatch(e -> e.getScore() > 150));
        }

        @Test
        @DisplayName("lt() should return entities with field less than value")
        void ltFilterTest() {
            when(operator.getAll()).thenReturn(sampleData());

            List<TestEntity> results = query.where("score").lt(150).list();

            assertEquals(2, results.size());
            assertTrue(results.stream().allMatch(e -> e.getScore() < 150));
        }

        @Test
        @DisplayName("gte() should return entities with field >= value")
        void gteFilterTest() {
            when(operator.getAll()).thenReturn(sampleData());

            List<TestEntity> results = query.where("score").gte(150).list();

            assertEquals(3, results.size());
            assertTrue(results.stream().allMatch(e -> e.getScore() >= 150));
        }

        @Test
        @DisplayName("lte() should return entities with field <= value")
        void lteFilterTest() {
            when(operator.getAll()).thenReturn(sampleData());

            List<TestEntity> results = query.where("score").lte(150).list();

            assertEquals(3, results.size());
            assertTrue(results.stream().allMatch(e -> e.getScore() <= 150));
        }

        @Test
        @DisplayName("like() should match SQL LIKE pattern with %")
        void likeFilterTest() {
            when(operator.getAll()).thenReturn(sampleData());

            // Starts with "Al"
            List<TestEntity> results = query.where("player_name").like("Al%").list();

            assertEquals(1, results.size());
            assertEquals("Alice", results.get(0).getPlayerName());
        }

        @Test
        @DisplayName("like() should match contains pattern")
        void likeContainsTest() {
            when(operator.getAll()).thenReturn(sampleData());

            // Contains "li"
            List<TestEntity> results = query.where("player_name").like("%li%").list();

            assertEquals(2, results.size()); // Alice, Charlie
        }

        @Test
        @DisplayName("like() should be case-insensitive")
        void likeCaseInsensitiveTest() {
            when(operator.getAll()).thenReturn(sampleData());

            List<TestEntity> results = query.where("player_name").like("alice").list();

            assertEquals(1, results.size());
            assertEquals("Alice", results.get(0).getPlayerName());
        }

        @Test
        @DisplayName("in() should match values in collection")
        void inFilterTest() {
            when(operator.getAll()).thenReturn(sampleData());

            List<TestEntity> results = query
                    .where("player_name").in(Arrays.asList("Alice", "Bob", "Eve"))
                    .list();

            assertEquals(3, results.size());
        }

        @Test
        @DisplayName("in() with empty collection should return no results")
        void inEmptyCollectionTest() {
            when(operator.getAll()).thenReturn(sampleData());

            List<TestEntity> results = query
                    .where("player_name").in(Collections.emptyList())
                    .list();

            assertTrue(results.isEmpty());
        }
    }

    // === Combined Conditions ===

    @Nested
    @DisplayName("Combined Conditions")
    class CombinedConditions {

        @Test
        @DisplayName("eq + gt should combine equality and range filter")
        void eqPlusGtTest() {
            // eq("score", 100) returns Alice(100) and Eve(100)
            List<TestEntity> eqResults = new ArrayList<>();
            eqResults.add(TestEntity.of("1", "Alice", 100, 50.0));
            eqResults.add(TestEntity.of("5", "Eve", 100, 60.0));
            when(operator.getAll(any(WhereCondition[].class))).thenReturn(eqResults);

            List<TestEntity> results = query
                    .where("score").eq(100)
                    .and("balance").gt(55.0)
                    .list();

            assertEquals(1, results.size());
            assertEquals("Eve", results.get(0).getPlayerName());
        }

        @Test
        @DisplayName("Multiple non-eq filters should all apply (AND logic)")
        void multipleFiltersAndLogicTest() {
            when(operator.getAll()).thenReturn(sampleData());

            List<TestEntity> results = query
                    .where("score").gt(100)
                    .and("balance").lt(50.0)
                    .list();

            // Bob(200, 30.0) and Diana(300, 10.0)
            assertEquals(2, results.size());
            assertTrue(results.stream().allMatch(e -> e.getScore() > 100 && e.getBalance() < 50.0));
        }
    }

    // === Ordering ===

    @Nested
    @DisplayName("Ordering")
    class Ordering {

        @Test
        @DisplayName("orderBy() should sort ascending")
        void orderByAscTest() {
            when(operator.getAll()).thenReturn(sampleData());

            List<TestEntity> results = query.orderBy("score").list();

            assertEquals(5, results.size());
            // scores: 100, 100, 150, 200, 300
            assertTrue(results.get(0).getScore() <= results.get(1).getScore());
            assertTrue(results.get(1).getScore() <= results.get(2).getScore());
            assertTrue(results.get(2).getScore() <= results.get(3).getScore());
            assertTrue(results.get(3).getScore() <= results.get(4).getScore());
        }

        @Test
        @DisplayName("orderByDesc() should sort descending")
        void orderByDescTest() {
            when(operator.getAll()).thenReturn(sampleData());

            List<TestEntity> results = query.orderByDesc("score").list();

            assertEquals(5, results.size());
            assertEquals(300, results.get(0).getScore());
            assertEquals(200, results.get(1).getScore());
            assertEquals(150, results.get(2).getScore());
        }

        @Test
        @DisplayName("orderBy() with String column should sort alphabetically")
        void orderByStringTest() {
            when(operator.getAll()).thenReturn(sampleData());

            List<TestEntity> results = query.orderBy("player_name").list();

            assertEquals("Alice", results.get(0).getPlayerName());
            assertEquals("Bob", results.get(1).getPlayerName());
            assertEquals("Charlie", results.get(2).getPlayerName());
            assertEquals("Diana", results.get(3).getPlayerName());
            assertEquals("Eve", results.get(4).getPlayerName());
        }
    }

    // === Pagination ===

    @Nested
    @DisplayName("Pagination")
    class Pagination {

        @Test
        @DisplayName("limit() should restrict result count")
        void limitTest() {
            when(operator.getAll()).thenReturn(sampleData());

            List<TestEntity> results = query.limit(3).list();

            assertEquals(3, results.size());
        }

        @Test
        @DisplayName("offset() should skip results")
        void offsetTest() {
            when(operator.getAll()).thenReturn(sampleData());

            List<TestEntity> results = query.orderBy("score").offset(2).list();

            assertEquals(3, results.size());
            // After sorting by score: [100,100,150,200,300], offset 2 → [150,200,300]
            assertTrue(results.get(0).getScore() >= 150);
        }

        @Test
        @DisplayName("limit + offset should paginate correctly")
        void limitAndOffsetTest() {
            when(operator.getAll()).thenReturn(sampleData());

            List<TestEntity> results = query
                    .orderBy("score")
                    .offset(1)
                    .limit(2)
                    .list();

            assertEquals(2, results.size());
        }

        @Test
        @DisplayName("offset beyond result size should return empty")
        void offsetBeyondSizeTest() {
            when(operator.getAll()).thenReturn(sampleData());

            List<TestEntity> results = query.offset(100).list();

            assertTrue(results.isEmpty());
        }

        @Test
        @DisplayName("limit(0) should return empty list")
        void limitZeroTest() {
            when(operator.getAll()).thenReturn(sampleData());

            List<TestEntity> results = query.limit(0).list();

            assertTrue(results.isEmpty());
        }
    }

    // === Terminal Operations ===

    @Nested
    @DisplayName("Terminal Operations")
    class TerminalOperations {

        @Test
        @DisplayName("first() should return first matching entity")
        void firstTest() {
            when(operator.getAll()).thenReturn(sampleData());

            TestEntity result = query.orderBy("player_name").first();

            assertNotNull(result);
            assertEquals("Alice", result.getPlayerName());
        }

        @Test
        @DisplayName("first() should return null when no results")
        void firstNullTest() {
            when(operator.getAll()).thenReturn(Collections.emptyList());

            TestEntity result = query.where("player_name").ne("anything").first();

            assertNull(result);
        }

        @Test
        @DisplayName("exists() should return true when results exist")
        void existsTrueTest() {
            when(operator.getAll()).thenReturn(sampleData());

            assertTrue(query.where("score").gt(200).exists());
        }

        @Test
        @DisplayName("exists() should return false when no results")
        void existsFalseTest() {
            when(operator.getAll()).thenReturn(sampleData());

            assertFalse(query.where("score").gt(500).exists());
        }

        @Test
        @DisplayName("exists() with only eq conditions should use DataOperator.exist()")
        void existsDelegatesForEqOnly() {
            when(operator.exist(any(WhereCondition[].class))).thenReturn(true);

            boolean result = query.where("player_name").eq("Alice").exists();

            assertTrue(result);
            verify(operator).exist(any(WhereCondition[].class));
        }

        @Test
        @DisplayName("count() should return number of matching entities")
        void countTest() {
            when(operator.getAll()).thenReturn(sampleData());

            long count = query.where("score").gte(150).count();

            assertEquals(3, count);
        }

        @Test
        @DisplayName("delete() should delete matching entities and return count")
        void deleteTest() {
            when(operator.getAll()).thenReturn(sampleData());
            // This mock does not report affected rows, so delete() checks each row before and
            // after its delById: present, then gone, for both matched rows (#521).
            when(operator.exist(any(WhereCondition[].class))).thenReturn(true, false, true, false);

            int deleted = query.where("score").lt(150).delete();

            assertEquals(2, deleted);
            verify(operator, times(2)).delById(any());
        }

        @Test
        @DisplayName("delete() with no matches should return 0")
        void deleteNoMatchesTest() {
            when(operator.getAll()).thenReturn(sampleData());

            int deleted = query.where("score").gt(500).delete();

            assertEquals(0, deleted);
            verify(operator, never()).delById(any());
        }
    }

    // === Field Resolution ===

    @Nested
    @DisplayName("Field Resolution")
    class FieldResolution {

        @Test
        @DisplayName("Should resolve field by @Column annotation value")
        void resolveByColumnAnnotation() {
            when(operator.getAll()).thenReturn(sampleData());

            // "player_name" is the @Column value, "playerName" is the field name
            List<TestEntity> results = query.where("player_name").ne("Alice").list();

            assertEquals(4, results.size());
        }

        @Test
        @DisplayName("Should resolve field by Java field name")
        void resolveByFieldName() {
            when(operator.getAll()).thenReturn(sampleData());

            // "playerName" is the Java field name
            List<TestEntity> results = query.where("playerName").ne("Alice").list();

            assertEquals(4, results.size());
        }

        @Test
        @DisplayName("Should resolve id field from parent class")
        void resolveIdFromParent() {
            when(operator.getAll()).thenReturn(sampleData());

            List<TestEntity> results = query.where("id").ne("1").list();

            assertEquals(4, results.size());
        }
    }

    // === Edge Cases ===

    @Nested
    @DisplayName("Edge Cases")
    class EdgeCases {

        @Test
        @DisplayName("Query with no conditions should return all records")
        void noConditionsReturnsAll() {
            when(operator.getAll()).thenReturn(sampleData());

            List<TestEntity> results = query.list();

            assertEquals(5, results.size());
        }

        @Test
        @DisplayName("Empty dataset should return empty results")
        void emptyDataset() {
            when(operator.getAll()).thenReturn(Collections.emptyList());

            List<TestEntity> results = query.list();

            assertTrue(results.isEmpty());
        }

        @Test
        @DisplayName("Query should be composable with filter + order + limit")
        void fullCompositionTest() {
            when(operator.getAll()).thenReturn(sampleData());

            List<TestEntity> results = query
                    .where("score").gte(100)
                    .and("balance").gt(20.0)
                    .orderByDesc("balance")
                    .limit(3)
                    .list();

            // Entities with score>=100 AND balance>20: Alice(100,50), Bob(200,30), Charlie(150,80), Eve(100,60)
            // Ordered by balance desc: Charlie(80), Eve(60), Alice(50), Bob(30)
            // Limit 3: Charlie, Eve, Alice
            assertEquals(3, results.size());
            assertEquals("Charlie", results.get(0).getPlayerName());
            assertEquals("Eve", results.get(1).getPlayerName());
            assertEquals("Alice", results.get(2).getPlayerName());
        }

        @Test
        @DisplayName("Numeric comparison across int and double types should work")
        void crossTypeNumericComparison() {
            when(operator.getAll()).thenReturn(sampleData());

            // Compare int field with double value
            List<TestEntity> results = query.where("score").gt(150.0).list();

            assertEquals(2, results.size()); // Bob(200), Diana(300)
        }
    }
}
