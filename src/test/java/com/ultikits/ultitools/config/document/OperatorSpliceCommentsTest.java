package com.ultikits.ultitools.config.document;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.ultikits.ultitools.config.OperatorFiles;

class OperatorSpliceCommentsTest extends OperatorFileWriterTestFixture {
    private static final String NOTE = "# pear: 2 (off)";
    private static final String SECTION = "prices:\n  apple: 1\n  " + NOTE + "\n";
    private static final String PORT = "port: 1\n";

    @Test
    void repeatedMapGrowthDoesNotMultiplyTheDisabledEntry() throws Exception {
        Path file = Files.writeString(tempDir.resolve("prices.yml"), SECTION + PORT);
        var prices = new LinkedHashMap<>(Map.of("apple", 1));
        for (String key : List.of("kiwi", "plum", "fig")) {
            prices.put(key, 3);
            write(file, "prices", prices);
        }
        assertThat(read(file)).isEqualTo(SECTION + PORT);
        assertThat(warnings).hasSize(3).allSatisfy(w -> assertThat(w.getMessage()).contains("prices", "line 3"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " 7", " true", " 2026-12-27", " [a, b]", " {a: 1}"})
    void replacingWithMultilineTextKeepsTheInlineNote(String scalar) throws Exception {
        String note = "# shown on join, max 2 lines";
        String after = writeAndRead("motd:" + scalar + " " + note + "\n" + PORT, "motd", "Hello\nWorld");
        assertThat(after).containsOnlyOnce(note);
    }

    static Stream<Arguments> shapes() {
        var add = new LinkedHashMap<>(Map.of("apple", 1));
        add.put("kiwi", 3);
        return Stream.of(
                Arguments.of("add", SECTION + PORT, add),
                Arguments.of("remove", "prices:\n  kiwi: 3\n  apple: 1\n  # end\n" + PORT, Map.of("apple", 1)),
                Arguments.of("edit", SECTION + PORT, Map.of("apple", 9)),
                Arguments.of("section to scalar", "prices: # hdr\n\n  # blk\n  apple: 1\n\n  # tail\n" + PORT, 7),
                Arguments.of("section beside unrelated drift",
                        "prices:\n  # inside\n  apple: 1 # price\nother: 007\n" + PORT, 7),
                Arguments.of("flow to block", "prices: {apple: 1} # unit\n" + PORT, "Hello\nWorld"),
                Arguments.of("last key", PORT + SECTION, add),
                Arguments.of("footer", SECTION + "# footer\n", add),
                Arguments.of("deeper", SECTION.replace("  #", "    #") + PORT, add),
                Arguments.of("shallower", SECTION.replace("  #", "#") + PORT, add),
                Arguments.of("CRLF", (SECTION + PORT).replace("\n", "\r\n"), add));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("shapes")
    void keepsCommentsOrRefuses(String name, String text, Object value) throws Exception {
        String after = writeAndRead(text, "prices", value);
        assertThat(comments(text)).as(name).isNotEmpty().allSatisfy(note -> assertThat(after).containsOnlyOnce(note));
    }

    @Test
    void randomMapGrowthRetainsAllEntriesAndNotes() throws Exception {
        var random = new Random(2244);
        for (int i = 0; i < 100; i++) {
            var values = new LinkedHashMap<String, Integer>();
            var text = new StringBuilder("prices:\n");
            int size = random.nextInt(1, 7);
            for (int n = 0; n < size; n++) {
                values.put("item" + n, n);
                text.append("  item").append(n).append(": ").append(n).append(" # price ").append(n).append('\n');
            }
            text.append(" ".repeat(random.nextInt(5))).append(NOTE).append('\n');
            if (random.nextBoolean()) {
                text.append(PORT);
            }
            values.put("kiwi", 3);
            String original = text.toString().replace("\n", random.nextBoolean() ? "\r\n" : "\n");
            String after = writeAndRead(original, "prices", values);
            assertThat(comments(original)).as(original).hasSize(size + 1)
                    .allSatisfy(note -> assertThat(after).containsOnlyOnce(note));
        }
    }

    private static List<String> comments(String text) {
        return text.lines().filter(line -> line.contains("#")).map(line -> line.substring(line.indexOf('#'))).toList();
    }

    private String writeAndRead(String original, String key, Object value) throws Exception {
        Path file = Files.writeString(tempDir.resolve("test.yml"), original);
        var result = write(file, key, value);
        String after = read(file);
        if (result == OperatorFiles.WriteResult.WRITTEN) {
            assertThat(ConfigDocument.parse(after).toPlain()).containsEntry(key, value);
        }
        return after;
    }

    private static OperatorFiles.WriteResult write(Path file, String key, Object value) throws Exception {
        String before = read(file);
        var result = OperatorFiles.write(OperatorFiles.read(file.toFile()), Map.of(List.of(key), value));
        if (result != OperatorFiles.WriteResult.WRITTEN) {
            assertThat(result).isEqualTo(OperatorFiles.WriteResult.REFUSED);
            assertThat(read(file)).isEqualTo(before);
        }
        return result;
    }
}
