package com.ultikits.ultitools.testkit.doubles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.interfaces.DataOperator;

import fixture.external.ExternalEntry;
import fixture.inprocess.FixtureNote;

/** The data contract on the test database, and what is particular to it. */
class TestDatabaseTest extends AbstractDataOperatorContract {
    private final TestDatabase database = new TestDatabase();

    @Override
    <T extends BaseDataEntity<String>> DataOperator<T> operator(Class<T> entity) {
        return database.operator(entity);
    }

    @AfterEach
    void close() {
        database.close();
    }

    @Test
    void entitiesOfOneDatabaseShareATransactionAndDatabasesAreSeparate() {
        var notes = operator(FixtureNote.class);
        var entries = database.operator(ExternalEntry.class);
        assertThat(database.operator(FixtureNote.class)).isSameAs(notes);

        assertThatThrownBy(() -> notes.transaction(() -> {
            notes.insert(new FixtureNote("map"));
            entries.insert(new ExternalEntry());
            throw new IllegalStateException("stop");
        })).hasMessage("stop");
        assertThat(notes.getAll()).isEmpty();
        assertThat(entries.getAll()).isEmpty();

        notes.insert(new FixtureNote("map"));
        try (var other = new TestDatabase()) {
            assertThat(other.operator(FixtureNote.class).getAll()).isEmpty();
        }
        assertThat(notes.getAll()).hasSize(1);
    }

    @Test
    void anotherThreadSeesTheSameRows() {
        var notes = operator(FixtureNote.class);
        CompletableFuture.runAsync(() -> notes.insert(new FixtureNote("map"))).join();
        assertThat(notes.getAll()).extracting(FixtureNote::getLabel).containsExactly("map");
    }

    @Test
    void aClosedDatabaseRefusesWorkAndLeavesNoFiles() {
        var notes = operator(FixtureNote.class);
        notes.insert(new FixtureNote("map"));
        assertThat(database.folder).isNotEmptyDirectory();

        database.close();
        assertThatThrownBy(notes::getAll).isInstanceOf(DataAccessException.class);
        assertThat(database.folder).doesNotExist();
    }
}
