package com.ultikits.ultitools.interfaces.impl.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.google.gson.JsonParser;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.interfaces.impl.data.DeclaredIndexTest.Warnings;
import com.ultikits.ultitools.interfaces.impl.data.json.SimpleJsonDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataStore;
import com.ultikits.ultitools.manager.DataScopes;
import com.ultikits.ultitools.manager.OwedItemRow;
import com.ultikits.ultitools.manager.PluginManager;
import com.ultikits.ultitools.manager.PlayerToggleRow;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.Date;
import java.util.UUID;
import org.apache.commons.dbutils.QueryRunner;
import org.apache.commons.dbutils.handlers.ScalarHandler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EntityWarningsTest {
    @TempDir Path folder;

    @Table("events")
    static class Event extends BaseDataEntity<String> {
        @Column("created") Date created;
        @Column("recorded") Timestamp recorded;
    }

    @Test
    void defaultDateAndTimestampTextLosesMillisecondsOnDisk() throws Exception {
        var event = new Event();
        event.setId("sample");
        event.created = new Date(1700000000123L);
        event.recorded = new Timestamp(event.created.getTime());
        var json = new SimpleJsonDataOperator<>(folder.resolve("events").toString(), Event.class);
        json.insert(event);
        json.flush();
        var row = JsonParser.parseString(Files.readString(folder.resolve("events/sample.json"))).getAsJsonObject();
        String text = row.get("created").getAsString();
        assertThat(row.get("recorded").getAsString()).isEqualTo(text);
        Event loaded = new SimpleJsonDataOperator<>(folder.resolve("events").toString(), Event.class).getById("sample");
        assertThat(loaded.created.getTime()).isEqualTo(1700000000000L);
        assertThat(loaded.recorded.getTime()).isEqualTo(1700000000000L);
        try (var pool = RelationalTestEngines.realSqlite(folder.toFile())) {
            new SQLiteDataOperator<>(pool, Event.class).insert(event);
            var sql = new QueryRunner(pool);
            assertThat(sql.query("SELECT created FROM events", new ScalarHandler<String>())).isEqualTo(text);
            assertThat(sql.query("SELECT recorded FROM events", new ScalarHandler<String>())).isEqualTo(text);
        }
    }

    @Table("dates")
    static class Dates extends BaseDataEntity<String> {
        @Column("start_date") Date startDate;
        @Column("end_date") Timestamp endDate;
    }

    @Test
    void jsonReportsBothDateTypesOnceEvenIfSqlOpensLater() {
        try (var pool = RelationalTestEngines.realSqlite(folder.toFile()); var warnings = new Warnings()) {
            new SimpleJsonDataOperator<>(folder.resolve("dates").toString(), Dates.class);
            assertThat(warnings.messages).singleElement().asString()
                    .contains(Dates.class.getName(), "startDate", "endDate", "Date", "long", "milliseconds");
            new SQLiteDataOperator<>(pool, Dates.class);
            assertThat(warnings.messages).hasSize(1);
        }
    }

    @Table("members")
    static class Member extends BaseDataEntity<String> {
        @Column("nick") String name;
        static Date shared;
        transient Date scratch;
        Date cache$delegate;
    }

    static abstract class Parent extends Member {
        @Column("created_at") Date inherited;
        int kills;
    }

    @Table("profiles")
    static class Profile extends Parent {
        String label;
        int visits;
    }

    @Test
    void mysqlReportsInheritedFieldsOnceAndNamesTheirDeclaringClass() {
        try (var pool = RelationalTestEngines.h2MysqlMode(UUID.randomUUID().toString()); var warnings = new Warnings()) {
            new MysqlDataOperator<>(pool, Profile.class);
            new MysqlDataOperator<>(pool, Profile.class);
            assertThat(warnings.messages).hasSize(2).allSatisfy(message ->
                    assertThat(message).contains(Profile.class.getName(), Parent.class.getName())
                            .doesNotContain("shared", "scratch", "cache$delegate", "BaseDataEntity"));
            assertThat(warnings.messages).anySatisfy(message ->
                    assertThat(message).contains("inherited", "Date").doesNotContain("kills"));
            assertThat(warnings.messages).anySatisfy(message ->
                    assertThat(message).contains("kills", "label", "visits", "@Column", "transient", "JSON")
                            .doesNotContain("inherited"));
        }
    }

    @Table("entries")
    static class Entry extends BaseDataEntity<String> {
        Timestamp whenWritten;
    }

    @Test
    void namesTheRegisteredOwnerForBothWarnings() {
        try (var framework = mockStatic(UltiTools.class); var warnings = new Warnings()) {
            var tools = mock(UltiTools.class);
            var plugins = mock(PluginManager.class);
            framework.when(UltiTools::getInstance).thenReturn(tools);
            when(tools.getPluginManager()).thenReturn(plugins);
            when(plugins.findOwningPlugin(Entry.class)).thenReturn("CalendarProbe");
            new SimpleJsonDataOperator<>(folder.resolve("entries").toString(), Entry.class);
            assertThat(warnings.messages).hasSize(2).allSatisfy(message ->
                    assertThat(message).contains("CalendarProbe", Entry.class.getName(), "whenWritten"));
        }
    }

    @Table("calendar")
    public static class CalendarEntry extends BaseDataEntity<String> {
        String label;
    }

    private static class ReplacementLoader extends ClassLoader {
        @SuppressWarnings("unchecked")
        Class<? extends BaseDataEntity<String>> replacement() throws java.io.IOException {
            String name = CalendarEntry.class.getName();
            try (var stream = CalendarEntry.class.getResourceAsStream("/" + name.replace('.', '/') + ".class")) {
                byte[] bytes = java.util.Objects.requireNonNull(stream).readAllBytes();
                return (Class<? extends BaseDataEntity<String>>) defineClass(name, bytes, 0, bytes.length);
            }
        }
    }

    @Test
    void aReloadedClassCanWarnAgainInTheSamePool() throws Exception {
        try (var pool = RelationalTestEngines.realSqlite(folder.toFile()); var warnings = new Warnings()) {
            new QueryRunner(pool).update("CREATE TABLE calendar (id TEXT PRIMARY KEY, previous TEXT NOT NULL)");
            for (int version = 0; version < 2; version++) {
                var type = new ReplacementLoader().replacement();
                new SQLiteDataOperator<>(pool, type);
                new SQLiteDataOperator<>(pool, type);
            }
            assertThat(warnings.messages).hasSize(4);
            assertThat(warnings.messages).filteredOn(message -> message.contains("previous")).hasSize(2);
            assertThat(warnings.messages).filteredOn(message -> message.contains("label")).hasSize(2);
        }
    }

    @Test
    void mysqlSkipsUnavailableDetailsAndGeneratedValues() throws SQLException {
        var row = mock(ResultSet.class);
        when(row.getString("Null")).thenReturn("NO");
        when(row.getString("Extra")).thenReturn("", "STORED GENERATED", "VIRTUAL GENERATED", "auto_increment")
                .thenThrow(new SQLException("unavailable"));
        assertThat(EntityWarnings.requiredInMysql(row)).isTrue();
        for (int i = 0; i < 4; i++) {
            assertThat(EntityWarnings.requiredInMysql(row)).isFalse();
        }
    }

    @Test
    void openingStillWorksWithoutSqlitePragmas() throws SQLException {
        try (var pool = RelationalTestEngines.h2MysqlMode(UUID.randomUUID().toString())) {
            new QueryRunner(pool).update("CREATE TABLE members (id VARCHAR(255) PRIMARY KEY, nick TEXT, old_code INT)");
            assertThat(new SQLiteDataOperator<>(pool, Member.class).getAll()).isEmpty();
        }
    }

    @Test
    void ordinaryEntitiesAndFrameworkRowsStayQuiet() {
        try (var pool = RelationalTestEngines.realSqlite(folder.toFile()); var warnings = new Warnings()) {
            new SQLiteDataOperator<>(pool, Member.class);
            new SQLiteDataOperator<>(pool, PlayerToggleRow.class);
            new SQLiteDataOperator<>(pool, OwedItemRow.class);
            assertThat(warnings.messages).isEmpty();
        }
    }

    @Table("members")
    static class MemberView extends Member {}

    @Test
    void sqliteTransactionRechecksAndASecondViewShareTheTableWarning() throws Exception {
        var scope = DataScopes.of("CalendarProbe", folder.toFile(), Member.class, MemberView.class, PlayerToggleRow.class);
        var store = new SQLiteDataStore();
        try (var warnings = new Warnings()) {
            var anchor = store.getOperator(scope, PlayerToggleRow.class);
            new QueryRunner(store.getDataSource(scope)).update(
                    "CREATE TABLE members (id TEXT PRIMARY KEY, nick TEXT, old_name TEXT NOT NULL)");
            var retained = anchor.transaction(() -> store.getOperator(scope, Member.class));
            anchor.transaction(() -> retained.getById("a"));
            assertThat(retained.getAll()).isEmpty();
            store.getOperator(scope, MemberView.class);
            assertThat(warnings.messages).singleElement().asString().contains("members", "old_name", "another entity class");
        } finally {
            store.destroyAllOperators();
        }
    }

    @Test
    void sqliteWarnsAboutNullButNotTheStringNullAsADefault() throws SQLException {
        try (var pool = RelationalTestEngines.realSqlite(folder.toFile()); var warnings = new Warnings()) {
            new QueryRunner(pool).update("CREATE TABLE members (id TEXT PRIMARY KEY, nick TEXT, "
                    + "required_value TEXT NOT NULL DEFAULT null, literal TEXT NOT NULL DEFAULT 'NULL')");
            new SQLiteDataOperator<>(pool, Member.class);
            assertThat(warnings.messages).singleElement().asString()
                    .contains("members", "required_value").doesNotContain("literal");
        }
    }

    @Test
    void sqliteNamesOnlyUnmappedRequiredColumnsOnceAndLeavesTheTableAlone() throws SQLException {
        try (var pool = RelationalTestEngines.realSqlite(folder.toFile()); var warnings = new Warnings()) {
            var sql = new QueryRunner(pool);
            String ddl = "CREATE TABLE members (id TEXT UNIQUE NOT NULL, NICK TEXT NOT NULL, "
                    + "serial INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, old_name TEXT NOT NULL, "
                    + "old_code INTEGER NOT NULL, optional TEXT, filled TEXT NOT NULL DEFAULT 'ok', "
                    + "computed TEXT GENERATED ALWAYS AS (old_name) STORED NOT NULL)";
            sql.update(ddl);
            sql.update("INSERT INTO members(id, nick, old_name, old_code) VALUES ('a', 'b', 'c', 7)");
            new SQLiteDataOperator<>(pool, Member.class);
            new SQLiteDataOperator<>(pool, Member.class);
            assertThat(warnings.messages).singleElement().asString()
                    .contains(Member.class.getName(), "members", "old_name", "old_code", "NOT NULL", "SQLite")
                    .doesNotContain("NICK", "serial", "optional", "filled", "computed");
            assertThat(sql.query("SELECT sql FROM sqlite_master WHERE name='members'", new ScalarHandler<String>()))
                    .isEqualTo(ddl);
            assertThat(sql.query("SELECT old_name FROM members", new ScalarHandler<String>())).isEqualTo("c");
        }
    }
}
