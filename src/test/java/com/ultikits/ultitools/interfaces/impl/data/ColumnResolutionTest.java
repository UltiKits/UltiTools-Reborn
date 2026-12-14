package com.ultikits.ultitools.interfaces.impl.data;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.impl.data.json.SimpleJsonDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataOperator;
import com.ultikits.ultitools.utils.MockBukkitHelper;

@ExtendWith(MockBukkitHelper.ServerStateExtension.class)
class ColumnResolutionTest {
    @Table("parents")
    static class Parent extends BaseDataEntity<String> {
        @Column("player_name")
        String previous;
    }

    @Table("players")
    static class Player extends Parent {
        @Column("player_name")
        String current;

        Player(String id, String current, String previous) {
            setId(id);
            this.current = current;
            this.previous = previous;
        }
    }

    @Test
    void jsonUsesChildColumn(@TempDir Path dir) throws Exception {
        var rows = new SimpleJsonDataOperator<>(Files.createDirectory(dir.resolve("players")).toString(), Player.class);
        checkChild(rows);
        assertEquals("zulu", rows.getById("1").current);
    }

    @Test
    void jsonIgnoresColumnCase(@TempDir Path dir) throws Exception {
        var rows = new SimpleJsonDataOperator<>(Files.createDirectory(dir.resolve("players")).toString(), Player.class);
        rows.insert(new Player("1", "zulu", "alpha"));
        rows.insert(new Player("2", "alpha", "zulu"));

        assertSoftly(check -> {
            check.assertThat(rows.query().where("Player_Name").eq("alpha").list())
                    .extracting(Player::getId).containsExactly("2");
            check.assertThat(rows.query().where("Player_Name").in(List.of("alpha")).list())
                    .extracting(Player::getId).containsExactly("2");
            check.assertThat(rows.query().where("Player_Name").gt("middle").list())
                    .extracting(Player::getId).containsExactly("1");
            check.assertThat(rows.query().orderBy("Player_Name").list())
                    .extracting(Player::getId).containsExactly("2", "1");
            check.assertThat(rows.query().orderByDesc("PLAYER_NAME").list())
                    .extracting(Player::getId).containsExactly("1", "2");
            check.assertThat(rows.query().where("current").in(List.of("alpha")).list()).hasSize(1);
            check.assertThatThrownBy(() -> rows.query().where("Current").in(List.of("alpha")).list())
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("Unknown column 'Current'");
            check.assertThat(rows.query().where("Player_Name").in(List.of("alpha")).delete()).isOne();
            check.assertThat(rows.getAll()).extracting(Player::getId).containsExactly("1");
        });
    }

    @Test
    void sqliteUsesChildColumn(@TempDir Path dir) throws Exception {
        try (var pool = RelationalTestEngines.realSqlite(dir.toFile())) {
            var rows = new SQLiteDataOperator<>(pool, Player.class);
            checkChild(rows);
            assertEquals("zulu", rows.getById("1").current);
        }
    }

    private void checkChild(DataOperator<Player> rows) throws IllegalAccessException {
        rows.insert(new Player("1", "zulu", "alpha"));
        Player second = new Player("2", "beta", "zulu");
        rows.insert(second);
        second.current = "alpha";
        rows.update(second);

        assertSoftly(check -> {
            check.assertThat(rows.query().where("player_name").eq("alpha").list())
                    .extracting(Player::getId).containsExactly("2");
            check.assertThat(rows.query().where("player_name").in(List.of("alpha")).list())
                    .extracting(Player::getId).containsExactly("2");
            check.assertThat(rows.query().orderBy("player_name").list())
                    .extracting(p -> p.current).containsExactly("alpha", "zulu");
            check.assertThat(rows.query().where("player_name").eq("alpha").delete()).isOne();
            check.assertThat(rows.getAll()).extracting(Player::getId).containsExactly("1");
        });
    }

    @Table("conflicting_ids")
    static class ConflictingId extends BaseDataEntity<String> {
        @Column("id")
        String externalId;
    }

    @Test
    void jsonRejectsConflictingIdBeforeReadsOrDeletes(@TempDir Path dir) {
        assertThatThrownBy(() -> new SimpleJsonDataOperator<>(dir.toString(), ConflictingId.class))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContainingAll("ConflictingId.externalId", "BaseDataEntity.id");
    }

    @Test
    void sqliteRejectsConflictingIdBeforeReadsOrDeletes(@TempDir Path dir) {
        try (var pool = RelationalTestEngines.realSqlite(dir.toFile())) {
            assertThatThrownBy(() -> new SQLiteDataOperator<>(pool, ConflictingId.class))
                    .isInstanceOf(DataAccessException.class)
                    .hasMessageContainingAll("ConflictingId.externalId", "BaseDataEntity.id");
        }
    }

    static class PreviousScore extends BaseDataEntity<String> {
        @Column("score")
        int previous;
    }

    @Table("scores")
    static class Score extends PreviousScore {
        @Column("Score")
        int current;
    }

    @Test
    void sqliteRejectsColumnsDifferingOnlyInCase(@TempDir Path dir) {
        try (var pool = RelationalTestEngines.realSqlite(dir.toFile())) {
            assertThatThrownBy(() -> new SQLiteDataOperator<>(pool, Score.class))
                    .isInstanceOf(DataAccessException.class)
                    .hasMessageContainingAll("Score.current", "PreviousScore.previous", "score", "Score");

            var rows = new SQLiteDataOperator<>(pool, Player.class);
            assertThatThrownBy(() -> rows.query().where("Player_Name").eq("alpha").list())
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("Unknown column");
        }
    }

    @Test
    void sqliteWritesUseTheRegisteredParentMapping(@TempDir Path dir) throws IllegalAccessException {
        try (var pool = RelationalTestEngines.realSqlite(dir.toFile())) {
            var rows = new SQLiteDataOperator<>(pool, Parent.class);
            Player child = new Player("1", "child", "parent");
            SoftAssertions check = new SoftAssertions();
            rows.insert(child);
            check.assertThat(rows.getById("1").previous).isEqualTo("parent");
            child.previous = "updated";
            rows.update(child);
            check.assertThat(rows.getById("1").previous).isEqualTo("updated");
            child.previous = "conditional";
            assertTrue(rows.updateIf(child));
            check.assertThat(rows.getById("1").previous).isEqualTo("conditional");
            child.previous = "batch";
            rows.updateAll(List.of(child));
            check.assertThat(rows.getById("1").previous).isEqualTo("batch");
            check.assertAll();
        }
    }
}
