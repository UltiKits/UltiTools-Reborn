package com.ultikits.ultitools.testkit.doubles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.entities.WhereCondition;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.interfaces.DataOperator;

import fixture.inprocess.FixtureLink;
import fixture.inprocess.FixtureModule;
import fixture.inprocess.FixtureNote;

/** Holds for the test database's operator and for the one a module gets from the running framework. */
abstract class AbstractDataOperatorContract {
    private DataOperator<FixtureNote> notes;

    abstract <T extends BaseDataEntity<String>> DataOperator<T> operator(Class<T> entity);

    @BeforeEach
    void startEmpty() {
        notes = operator(FixtureNote.class);
        notes.getAll().forEach(note -> notes.delById(note.getId()));
    }

    private static FixtureNote note(String id, String label) {
        var note = new FixtureNote(label);
        note.setId(id);
        return note;
    }

    @Test
    void insertGivesAnIdAndReadsReturnCopies() {
        var note = new FixtureNote("map");
        notes.insert(note);

        assertThat(note.getId()).isNotBlank();
        var read = notes.findById(note.getId()).orElseThrow();
        assertThat(read).isNotSameAs(note).extracting(FixtureNote::getLabel).isEqualTo("map");
        assertThat(notes.findById("absent")).isEmpty();
    }

    @Test
    void aSecondRowWithTheSameIdIsRefused() {
        notes.insert(note("1", "map"));

        assertThatThrownBy(() -> notes.insert(note("1", "compass"))).isInstanceOf(DataAccessException.class);
        assertThat(notes.getAll()).extracting(FixtureNote::getLabel).containsExactly("map");
    }

    @Test
    void queriesFilterSortAndLimit() {
        notes.insertAll(List.of(note("1", "map"), note("2", "Mast"), note("3", "bell"), note("4", "book")));

        assertThat(notes.query().where("label").like("ma%").orderBy("label").list())
                .extracting(FixtureNote::getLabel).containsExactly("Mast", "map");
        assertThat(notes.query().orderByDesc("label").limit(2).list())
                .extracting(FixtureNote::getLabel).containsExactly("map", "book");
        assertThat(notes.query().where("label").in(List.of("bell", "book")).delete()).isEqualTo(2);
        assertThat(notes.query().count()).isEqualTo(2);
        assertThatThrownBy(() -> notes.query().where("lable").eq("map").list()).isInstanceOf(DataAccessException.class);
    }

    @Test
    void conditionalAndCountedUpdatesReportWhatTheyDid() {
        notes.insert(note("1", "map"));
        var unchanged = WhereCondition.builder().column("label").value("map").build();

        assertThat(notes.updateIf(note("1", "compass"), unchanged)).isTrue();
        assertThat(notes.updateIf(note("1", "bell"), unchanged)).isFalse();
        assertThat(notes.updateCounted(note("absent", "bell"))).isZero();
        assertThat(notes.getById("1").getLabel()).isEqualTo("compass");
    }

    @Test
    void aFailedTransactionOrBatchStoresNothing() {
        var failure = new IllegalStateException("stop");
        assertThatThrownBy(() -> notes.transaction(() -> {
            notes.insert(note("1", "map"));
            assertThat(notes.getById("1")).isNotNull();
            throw failure;
        })).isSameAs(failure);
        assertThat(notes.getAll()).isEmpty();

        assertThatThrownBy(() -> notes.insertAll(List.of(note("2", "map"), note("2", "bell"))))
                .isInstanceOf(DataAccessException.class);
        assertThat(notes.getAll()).isEmpty();
    }

    @Test
    void anEntityCanReadAnotherTableWhileItIsLoaded() {
        notes.insert(note("1", "map"));
        FixtureLink.readNotesFrom(notes);
        var links = operator(FixtureLink.class);
        links.insert(new FixtureLink("1"));

        assertThat(links.getAll()).extracting(FixtureLink::getLabel).containsExactly("map");
        assertThat(links.query().where("note_id").eq("1").list()).extracting(FixtureLink::getLabel).containsExactly("map");
    }

    @Test
    void anOperatorCanBeFirstUsedInsideATransaction() throws Exception {
        // No other test here uses this entity, so its table does not exist yet.
        long stored = notes.transaction(() -> {
            var visits = operator(FixtureModule.Visit.class);
            visits.insert(new FixtureModule.Visit());
            return visits.query().count();
        });
        assertThat(stored).isEqualTo(1);
        assertThat(operator(FixtureModule.Visit.class).getAll()).hasSize(1);
    }
}
