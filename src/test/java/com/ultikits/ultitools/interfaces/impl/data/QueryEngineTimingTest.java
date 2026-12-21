package com.ultikits.ultitools.interfaces.impl.data;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataOperator;
import com.ultikits.ultitools.manager.DataSourceTransactionManager;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

/** Opt-in measurements only. Regression tests count calls, independent of machine speed. */
@EnabledIfSystemProperty(named = "query.timings", matches = "true")
class QueryEngineTimingTest {
    @Table("timing")
    static class Row extends BaseDataEntity<String> {
        @Column("label") String group;
        @Column("amount") double amount;
    }

    @Test
    void timings(@TempDir File directory) throws Exception {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl("jdbc:sqlite:" + new File(directory, "timings.db").getAbsolutePath());
        config.setMaximumPoolSize(1);
        config.addDataSourceProperty("journal_mode", "WAL");
        config.addDataSourceProperty("synchronous", "NORMAL");
        try (var pool = new HikariDataSource(config)) {
            var rows = new SQLiteDataOperator<>(pool, Row.class);
            rows.setTransactionManager(new DataSourceTransactionManager(pool));
            var random = new Random(780);
            List<Row> base = new ArrayList<>();
            List<Row> deletes = new ArrayList<>();
            for (int i = 0; i < 11000; i++) {
                var row = new Row();
                row.setId("r" + i);
                row.group = i < 10000 ? "base" : "delete";
                row.amount = random.nextDouble();
                (i < 10000 ? base : deletes).add(row);
            }
            rows.insertAll(base);
            for (int i = 0; i < 7; i++) {
                rows.insertAll(deletes);
                long start = System.nanoTime();
                long count = rows.query().where("label").eq("base").count();
                long counted = System.nanoTime();
                var first = rows.query().where("label").eq("base").first();
                long read = System.nanoTime();
                var sorted = rows.query().where("amount").gte(0.0).orderByDesc("amount").list();
                long ordered = System.nanoTime();
                int removed = rows.query().where("label").eq("delete").delete();
                long end = System.nanoTime();
                System.out.printf("Round %d count=%.3f first=%.3f sort=%.3f delete=%.3f ms%n",
                        i, (counted - start) / 1e6, (read - counted) / 1e6,
                        (ordered - read) / 1e6, (end - ordered) / 1e6);
                assertThat(count).isEqualTo(10000);
                assertThat(first.group).isEqualTo("base");
                assertThat(sorted).hasSize(11000);
                assertThat(removed).isEqualTo(1000);
            }
        }
    }
}
