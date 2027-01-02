package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.List;
import org.mockito.Mockito;

/** SQL reads a column by its own name, whatever the Java field is called. */
class SqliteReturningFieldNameTest extends ReturningFieldNameContract {
    @Override
    void openStore() {
        store = new SQLiteDataStore();
        Mockito.when(framework.getDataStore()).thenReturn(store);
    }

    @Override
    void seed(Object[]... rows) throws Exception {
        Path database = Files.createDirectories(folder.resolve("sqliteDB")).resolve("Wallets.db");
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             var table = connection.createStatement()) {
            table.execute("CREATE TABLE purse(id TEXT PRIMARY KEY, balance DOUBLE, bonus DOUBLE)");
            for (Object[] row : rows) {
                table.execute("INSERT INTO purse VALUES ('" + row[0] + "'," + row[1] + "," + row[2] + ")");
            }
        }
    }

    @Override
    boolean storesJavaNames() {
        return false;
    }

    @Override
    List<String> dump() {
        return List.of();
    }

    @Override
    long recordedSteps() {
        return 0;
    }
}
