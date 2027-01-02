package com.ultikits.ultitools.manager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

class JsonReturningFieldNameTest extends ReturningFieldNameContract {
    private Path root() {
        return folder.resolve("jsonDB/Wallets");
    }

    @Override
    void seed(Object[]... rows) throws Exception {
        var table = Files.createDirectories(root().resolve("purse"));
        for (Object[] row : rows) {
            Files.writeString(table.resolve(row[0] + ".json"),
                    "{\"id\":\"" + row[0] + "\",\"balance\":" + row[1] + ",\"bonus\":" + row[2] + "}");
        }
    }

    @Override
    boolean storesJavaNames() {
        return true;
    }

    @Override
    List<String> dump() throws Exception {
        var rows = new ArrayList<String>();
        try (var files = Files.list(root().resolve("purse"))) {
            for (Path file : files.filter(f -> f.toString().endsWith(".json")).sorted().toList()) {
                rows.add(file.getFileName() + " " + Files.readString(file));
            }
        }
        return rows;
    }

    @Override
    long recordedSteps() throws Exception {
        Path history = root().resolve(StepRecord.TABLE);
        if (Files.notExists(history)) {
            return 0;
        }
        try (var files = Files.list(history)) {
            return files.filter(file -> file.toString().endsWith(".json")).count();
        }
    }
}
