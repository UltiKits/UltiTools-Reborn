package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonParser;
import com.ultikits.testfixtures.datasteps.Purses;
import com.ultikits.testfixtures.datasteps.Purses.Callback;
import com.ultikits.testfixtures.datasteps.Purses.Chain;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipFile;
import org.junit.jupiter.api.Test;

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

    /** The step replaces only the member that the new class reads. The backup of the step has the row as it was. */
    @Test
    void spentMoneyDoesNotComeBackWithTheFirstName() throws Exception {
        seed(new Object[][]{{"a", 5, 1}});
        run(Chain.BACK_TO_THE_FIRST_NAME::middleRelease);
        restart();
        String stored = "{\"id\":\"a\",\"balance\":5,\"bonus\":1,\"money\":0}";
        Path row = root().resolve("purse/a.json");
        Files.writeString(row, stored);
        run(s -> Chain.BACK_TO_THE_FIRST_NAME.lastRelease(s, Callback.COPIES_UNLESS_ZERO, value -> value));
        restart();
        var members = JsonParser.parseString(Files.readString(row)).getAsJsonObject();
        assertThat(members.keySet()).containsExactlyInAnyOrder("id", "balance", "bonus", "money");
        assertThat(members.get("balance").getAsDouble()).isZero();
        assertThat(members.get("money").getAsDouble()).isZero();
        try (var files = Files.walk(folder.resolve("step-backups"))) {
            assertThat(files.filter(file -> file.endsWith("data.zip")).toList()).anySatisfy(archive -> {
                try (var zip = new ZipFile(archive.toFile())) {
                    assertThat(zip.getInputStream(zip.getEntry("purse/a.json"))).hasContent(stored);
                }
            });
        }
    }

    /** The target class cannot read the text of the other column as a number, so the step stops before its callback. */
    @Test
    void fieldsOfDifferentTypesThatExchangeNamesStop() throws Exception {
        Path row = Files.createDirectories(root().resolve("priced")).resolve("a.json");
        String stored = "{\"id\":\"a\",\"label\":\"gold\",\"price\":5.0}";
        Files.writeString(row, stored);
        assertThatThrownBy(() -> run(Purses::swapPriced)).hasMessageContaining("unreadable JSON rows [a]");
        restart();
        assertThat(row).hasContent(stored);
        assertThat(recordedSteps()).isZero();
    }
}
