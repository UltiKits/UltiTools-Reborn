package com.ultikits.ultitools.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.junit.jupiter.api.Test;

import com.ultikits.ultitools.utils.ModuleContent;
import com.ultikits.ultitools.utils.ModuleContentKind;

class LedgerContentAnswersTest {
    @Test
    void countsSameNamedTagsFromDifferentRegistriesWithoutCountingDuplicateDeclarations() {
        var itemTag = new ContentEntry("tag/minecraft:item", "demo:same");
        var enchantmentTag = new ContentEntry("tag/minecraft:enchantment", "demo:same");
        var entries = List.of(itemTag, enchantmentTag, itemTag);
        var row = new ContributionLedger.Row("demo", true, "2026-12-10T00:00:00Z", null, entries, List.of());

        assertThat(ContentCounts.of(entries).tags()).isEqualTo(2);
        assertThat(LedgerContentAnswers.build(Map.of("Demo", row), Set.of(), false, mock(Logger.class))
                .contentOf(null, "Demo").kinds()).containsExactly(new ModuleContentKind("tag", 2));
    }

    @Test
    void malformedRowIsReportedOnceWithTheModuleAndReasonBeforeQueries() {
        Logger logger = mock(Logger.class);
        // Not the row: Java 21 cannot redefine a record with an annotated component type.
        var entry = mock(ContentEntry.class);
        var broken = new ContributionLedger.Row("demo", true, "2026-12-10T00:00:00Z", null, List.of(entry), List.of());
        var failure = new IllegalStateException("record cannot be read");
        when(entry.kind()).thenThrow(failure);
        var answers = LedgerContentAnswers.build(Map.of("Broken", broken), Set.of(), false, logger);
        verify(logger).log(eq(Level.WARNING), contains("module 'Broken': java.lang.IllegalStateException: record cannot be read"),
                eq(failure));
        assertThat(answers.contentOf(null, "Broken")).isEqualTo(ModuleContent.unknown());
        assertThat(answers.contentOf("broken", "Missing")).isEqualTo(ModuleContent.unknown());
        verifyNoMoreInteractions(logger);
    }

    @Test
    void invalidCountsAreDroppedBeforeConstructingTheAnswer() {
        Logger logger = mock(Logger.class);
        var result = LedgerContentAnswers.bounded("Demo", Map.of("zero", 0, "negative", -1, "tag", 2), logger);
        assertThat(result.kinds()).containsExactly(new ModuleContentKind("tag", 2));
        verifyNoInteractions(logger);
    }
}
