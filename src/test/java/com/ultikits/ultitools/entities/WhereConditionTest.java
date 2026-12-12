package com.ultikits.ultitools.entities;

import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WhereConditionTest {

    @Test
    void testBuilder() {
        WhereCondition condition = WhereCondition.builder()
                .column("name")
                .value("test")
                .comparison(Comparison.EQUAL)
                .build();

        assertEquals("name", condition.getColumn());
        assertEquals("test", condition.getValue());
        assertEquals(Comparison.EQUAL, condition.getComparison());
        assertFalse(condition.isEmpty());
    }

    @Test
    void testEmpty() {
        WhereCondition condition = WhereCondition.empty();
        assertTrue(condition.isEmpty());
    }

    @Test
    void testComparisonDefaultsToEqualWhenUnspecified() {
        // WIRE-04: every WhereCondition must carry a non-null Comparison so relational
        // builders never have to null-check it. Pins WhereCondition.comparison's
        // @Builder.Default rather than assuming it stays that way.
        WhereCondition condition = WhereCondition.builder().column("name").value("test").build();
        assertEquals(Comparison.EQUAL, condition.getComparison());
    }

    @Test
    void builderRejectsNullComparisonBeforeStorageAccess() {
        DataAccessException failure = assertThrows(DataAccessException.class,
                () -> WhereCondition.builder().column("name").value("test").comparison(null).build());
        assertEquals(ErrorCode.DATA_ENTITY_INVALID, failure.getErrorCode());
    }

    @Test
    void testStaticFactoriesMatchBuilder() {
        // Every factory must carry all three parts of the condition, not just the comparison:
        // a factory that silently dropped column or value would still pass a comparison-only
        // assertion while building a condition that queries the wrong column.
        WhereCondition eq = WhereCondition.eq("name", "test");
        assertEquals("name", eq.getColumn());
        assertEquals("test", eq.getValue());
        assertEquals(Comparison.EQUAL, eq.getComparison());

        WhereCondition gt = WhereCondition.gt("age", 18);
        assertEquals("age", gt.getColumn());
        assertEquals(18, gt.getValue());
        assertEquals(Comparison.GREATER, gt.getComparison());

        WhereCondition lt = WhereCondition.lt("age", 18);
        assertEquals("age", lt.getColumn());
        assertEquals(18, lt.getValue());
        assertEquals(Comparison.LESS, lt.getComparison());

        WhereCondition contains = WhereCondition.contains("name", "es");
        assertEquals("name", contains.getColumn());
        assertEquals("es", contains.getValue());
        assertEquals(Comparison.INCLUDE, contains.getComparison());

        WhereCondition startsWith = WhereCondition.startsWith("name", "te");
        assertEquals("name", startsWith.getColumn());
        assertEquals("te", startsWith.getValue());
        assertEquals(Comparison.STARTSWITH, startsWith.getComparison());

        WhereCondition endsWith = WhereCondition.endsWith("name", "st");
        assertEquals("name", endsWith.getColumn());
        assertEquals("st", endsWith.getValue());
        assertEquals(Comparison.ENDSWITH, endsWith.getComparison());
    }

    @Test
    void testSetters() {
        WhereCondition condition = WhereCondition.builder().build();
        condition.setColumn("age");
        condition.setValue(18);
        condition.setComparison(Comparison.GREATER);
        condition.setEmpty(false);

        assertEquals("age", condition.getColumn());
        assertEquals(18, condition.getValue());
        assertEquals(Comparison.GREATER, condition.getComparison());
        assertFalse(condition.isEmpty());
    }
}
