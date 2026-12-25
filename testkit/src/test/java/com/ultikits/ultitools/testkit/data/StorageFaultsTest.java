package com.ultikits.ultitools.testkit.data;

import static com.ultikits.ultitools.testkit.data.StorageFaults.connectionLost;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.entities.InsertResult;
import com.ultikits.ultitools.entities.ModifyResult;
import com.ultikits.ultitools.entities.WhereCondition;
import com.ultikits.ultitools.exceptions.CommitOutcomeUnknownException;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.testkit.UltiToolsTest;

import fixture.external.ExternalEntry;
import fixture.external.ExternalFixturePlugin;
import fixture.external.ExternalNote;
import fixture.externaldata.SiblingEntry;
import fixture.inprocess.FixtureModule;
import fixture.inprocess.FixtureNote;
import fixture.inprocess.NoteVault;

@UltiToolsTest(value = FixtureModule.class, externalPlugins = ExternalFixturePlugin.class)
class StorageFaultsTest {
    @Autowired private FixtureModule module;
    @Autowired private NoteVault vault;
    private DataOperator<FixtureNote> notes;
    private DataOperator<FixtureModule.Visit> visits;

    @BeforeEach
    void emptyTables() {
        notes = vault.notes();
        visits = module.getDataOperator(FixtureModule.Visit.class);
        notes.getAll().forEach(note -> notes.delById(note.getId()));
        visits.getAll().forEach(visit -> visits.delById(visit.getId()));
    }

    @Test
    void failsOneInsertAndStoresTheNext(StorageFaults faults) {
        faults.on(FixtureNote.class).insert().failWith(connectionLost());

        assertThat(vault.deposit("lost")).isFalse();
        assertThat(notes.getAll()).isEmpty();
        assertThat(vault.deposit("kept")).isTrue();
        assertThat(labels()).containsExactly("kept");
    }

    @Test
    void storesTheRowAndStillReportsFailure(StorageFaults faults) {
        faults.on(FixtureNote.class).insert().applyThenFailWith(connectionLost());

        assertThat(vault.deposit("stored")).isFalse();
        assertThat(labels()).containsExactly("stored");
    }

    @Test
    void insertIfAbsentReportsAnUnknownOutcomeEitherWay(StorageFaults faults) {
        faults.on(FixtureNote.class).insert().failWith(connectionLost());
        faults.on(FixtureNote.class).insert().applyThenFailWith(connectionLost());

        assertThat(notes.insertIfAbsent(new FixtureNote("absent")).outcome()).isEqualTo(InsertResult.Outcome.UNKNOWN);
        assertThat(notes.getAll()).isEmpty();
        assertThat(notes.insertIfAbsent(new FixtureNote("present")).outcome()).isEqualTo(InsertResult.Outcome.UNKNOWN);
        assertThat(labels()).containsExactly("present");
    }

    @Test
    void reportsThePlannedFailureWhenTheDatabaseRefusesTheWrite(StorageFaults faults) {
        var stored = new FixtureNote("stored");
        notes.insert(stored);
        var duplicate = new FixtureNote("duplicate");
        duplicate.setId(stored.getId());

        faults.on(FixtureNote.class).insert().applyThenFailWith(connectionLost());
        assertThat(notes.insertIfAbsent(duplicate).outcome()).isEqualTo(InsertResult.Outcome.UNKNOWN);
        assertThat(notes.insertIfAbsent(duplicate).outcome()).isEqualTo(InsertResult.Outcome.EXISTED);

        faults.on(FixtureNote.class).insert().applyThenFailWith(connectionLost());
        assertThatThrownBy(() -> notes.insert(duplicate)).isInstanceOf(DataAccessException.class)
                .hasStackTraceContaining("PlannedConnectionLoss (SQLState 08006, error code 0)");
        assertThat(labels()).containsExactly("stored");
    }

    @Test
    void failsUpdatesAndDeletes(StorageFaults faults) {
        String id = insert("old");
        var writes = faults.on(FixtureNote.class);

        writes.update().failWith(connectionLost());
        assertThatThrownBy(() -> notes.update("label", "new", id)).isInstanceOf(DataAccessException.class);
        assertThat(labels()).containsExactly("old");

        writes.update().applyThenFailWith(connectionLost());
        assertThatThrownBy(() -> notes.modify(id, note -> true)).isInstanceOf(DataAccessException.class);
        assertThat(notes.modify(id, note -> false)).isEqualTo(ModifyResult.UNCHANGED);

        writes.delete().failWith(connectionLost());
        assertThatThrownBy(() -> notes.deleteById(id)).isInstanceOf(DataAccessException.class);
        assertThat(labels()).containsExactly("old");

        writes.delete().applyThenFailWith(connectionLost());
        assertThatThrownBy(() -> notes.del(WhereCondition.builder().column("label").value("old").build()))
                .isInstanceOf(DataAccessException.class);
        assertThat(notes.getAll()).isEmpty();
    }

    @Test
    void failsTheCommitOfATransactionalMethod(StorageFaults faults) {
        faults.on(FixtureNote.class).commit().failWith(connectionLost());
        assertCommitFails(() -> vault.depositWithVisit("rolled back"));
        assertThat(notes.getAll()).isEmpty();
        assertThat(visits.getAll()).isEmpty();

        faults.on(FixtureNote.class).commit().applyThenFailWith(connectionLost());
        assertCommitFails(() -> vault.depositWithVisit("committed"));
        assertThat(labels()).containsExactly("committed");
        assertThat(visits.getAll()).hasSize(1);
    }

    @Test
    void failsTheCommitOfAWriteTransaction(StorageFaults faults) {
        faults.on(FixtureNote.class).commit().failWith(connectionLost());
        assertCommitFails(() -> notes.writeTransaction(() -> notes.insert(new FixtureNote("rolled back"))));
        assertThat(notes.getAll()).isEmpty();

        faults.on(FixtureNote.class).commit().applyThenFailWith(connectionLost());
        assertCommitFails(() -> notes.writeTransaction(() -> notes.insert(new FixtureNote("committed"))));
        assertThat(labels()).containsExactly("committed");
    }

    @Test
    void commitFaultWaitsForATransactionThatWroteToTheTable(StorageFaults faults) {
        faults.on(FixtureNote.class).commit().failWith(connectionLost());

        visits.insertAll(List.of(new FixtureModule.Visit()));
        // This transaction writes to the table but never commits, so the next one on its connection is untouched too.
        assertThatThrownBy(() -> notes.transaction(() -> {
            notes.insert(new FixtureNote("rolled back"));
            throw new IllegalArgumentException("stop");
        })).isInstanceOf(IllegalArgumentException.class);
        visits.insertAll(List.of(new FixtureModule.Visit()));
        assertThat(visits.getAll()).hasSize(2);

        assertCommitFails(() -> notes.insertAll(List.of(new FixtureNote("batch"))));
        assertThat(notes.getAll()).isEmpty();
    }

    @Test
    void aLostConnectionLosesTheWholeTransaction(StorageFaults faults) {
        faults.on(FixtureModule.Visit.class).insert().failWith(connectionLost());

        assertThatThrownBy(() -> vault.depositWithVisit("lost")).isInstanceOf(DataAccessException.class);
        assertThat(notes.getAll()).isEmpty();
        assertThat(visits.getAll()).isEmpty();
    }

    @Test
    void anotherFailureLeavesTheConnectionUsable(StorageFaults faults) {
        var full = new SQLException("database or disk is full", null, 13);
        faults.on(FixtureNote.class).insert().failWith(full);

        notes.transaction(() -> {
            assertThatThrownBy(() -> notes.insert(new FixtureNote("refused")))
                    .isInstanceOf(DataAccessException.class)
                    .hasStackTraceContaining("SQLException (SQLState null, error code 13)");
            notes.insert(new FixtureNote("second try"));
        });
        assertThat(labels()).containsExactly("second try");
    }

    @Test
    void addressesAConnectedExternalPluginsOwnDatabase(StorageFaults faults, ServerMock server) {
        var plugin = (ExternalFixturePlugin) server.getPluginManager().getPlugin("KitExternalFixture");
        var entries = UltiToolsAPI.getDataOperator(plugin, ExternalEntry.class);

        faults.on(ExternalEntry.class).insert().applyThenFailWith(connectionLost());
        assertThatThrownBy(() -> entries.insert(new ExternalEntry())).isInstanceOf(DataAccessException.class);
        assertThat(entries.getAll()).hasSize(1);

        faults.on(ExternalEntry.class).commit().failWith(connectionLost());
        assertCommitFails(() -> entries.insertAll(List.of(new ExternalEntry())));
        assertThat(entries.getAll()).hasSize(1);
    }

    @Test
    void breaksOnlyTheDatabaseOfTheEntitysOwner(StorageFaults faults, ServerMock server) {
        var plugin = (ExternalFixturePlugin) server.getPluginManager().getPlugin("KitExternalFixture");
        var theirs = UltiToolsAPI.getDataOperator(plugin, ExternalNote.class);
        assertThat(ExternalNote.class.getAnnotation(Table.class).value())
                .isEqualTo(FixtureNote.class.getAnnotation(Table.class).value());
        faults.on(ExternalNote.class).insert().failWith(connectionLost());

        assertThat(vault.deposit("module")).isTrue();
        assertThatThrownBy(() -> theirs.insert(new ExternalNote())).isInstanceOf(DataAccessException.class);
        assertThat(theirs.getAll()).isEmpty();
        assertThat(labels()).containsExactly("module");
    }

    @Test
    void refusesAnEntityThatNobodyRegistered(StorageFaults faults) {
        assertThatThrownBy(() -> faults.on(SiblingEntry.class))
                .isInstanceOf(IllegalStateException.class).hasCauseInstanceOf(DataAccessException.class)
                .hasMessageContaining("[ULTI-TEST-INPROC-023] What happened: No listed module or connected external plugin owns "
                        + SiblingEntry.class.getName() + ".");
    }

    private String insert(String label) {
        var note = new FixtureNote(label);
        notes.insert(note);
        return note.getId();
    }

    private List<String> labels() {
        return notes.getAll().stream().map(FixtureNote::getLabel).toList();
    }

    private static void assertCommitFails(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(CommitOutcomeUnknownException.class,
                failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.TRANSACTION_FAILED));
    }
}
