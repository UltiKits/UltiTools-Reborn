package com.ultikits.ultitools.interfaces.impl.data.json;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.ultikits.ultitools.interfaces.impl.data.json.JsonCheckpointWorkTest.Row;

/** Kill a JVM with the real journal, files and workers still open. No finally block gets to run there. */
class JsonCheckpointProcessTest {
    @TempDir Path root;

    @ParameterizedTest
    @ValueSource(strings = {
            "checkpoint.captured", "checkpoint.recordWritten", "checkpoint.recordForced",
            "checkpoint.renamed", "checkpoint.directoryForced", "parallel.beforeForce", "parallel.afterForce",
            "checkpoint.entityTempWritten", "checkpoint.betweenEntityFiles", "parallel.secondBatch",
            "checkpoint.tableDirsForced", "checkpoint.betweenTruncations", "beforeLastTruncation",
            "checkpoint.truncated"
    })
    void processDeathAtCheckpointRecoversTheEntireSnapshot(String point) throws Exception {
        killWriterAt(point);
        boolean committed = switch (point) {
            case "checkpoint.captured", "checkpoint.recordWritten", "checkpoint.recordForced" -> false;
            default -> true;
        };
        var rows = open(root);
        assertThat(rows.getById("transaction").amount).isEqualTo(committed ? 2 : 1);
        assertThat(rows.getById("second").amount).isEqualTo(3);
        if (committed) {
            assertThat(rows.getById("removed")).isNull();
            for (int i = 0; i < 16; i++) {
                assertThat(rows.getById("r" + i).amount).isEqualTo(i);
            }
        } else {
            assertThat(rows.getById("removed").amount).isZero();
        }
        int count = committed ? 18 : 3;
        assertThat(rows.getAll()).hasSize(count);
        assertThat(root.resolve("rows")).isDirectoryContaining("glob:**.json");
        try (var files = Files.list(root.resolve("rows"))) {
            assertThat(files.toList()).hasSize(count).allMatch(path -> path.toString().endsWith(".json"));
        }
        Path journal = root.resolve("rows.ultitools-journal");
        assertThat(journal.resolve("tmp")).isEmptyDirectory();
        assertThat(journal).isDirectoryNotContaining("glob:**.commit").isDirectoryNotContaining("glob:**.tmp");
        assertThat(open(root).getAll()).hasSize(count);
    }

    private void killWriterAt(String point) throws Exception {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        // The test JVM runs only this helper, with a JUnit directory and a literal checkpoint step.
        // nosemgrep: java_inject_rule-CommandInjection, java.lang.security.audit.command-injection-process-builder.command-injection-process-builder
        Process child = new ProcessBuilder(java, "-cp", classpath, Writer.class.getName(), root.toString(), point)
                .inheritIO().start();
        try {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            while (!Files.exists(root.resolve("ready")) && System.nanoTime() < deadline) {
                assertThat(child.waitFor(20, TimeUnit.MILLISECONDS)).as("exited before %s", point).isFalse();
            }
            assertThat(root.resolve("ready")).as(point).isRegularFile();
            assertThat(child.isAlive()).isTrue();
        } finally {
            child.destroyForcibly();
            assertThat(child.waitFor(10, TimeUnit.SECONDS)).as("writer stopped").isTrue();
        }
    }

    private static SimpleJsonDataOperator<Row> open(Path root) {
        return new SimpleJsonDataOperator<>(root.resolve("rows").toString(), Row.class);
    }

    static class Writer {
        public static void main(String[] args) {
            Path root = Path.of(args[0]);
            String point = args[1];
            var rows = open(root);
            rows.insert(new Row("removed", 0));
            rows.flush();
            rows.transaction(() -> rows.insert(new Row("transaction", 1)));
            rows.transaction(() -> rows.insert(new Row("second", 3)));
            rows.update("amount", 2L, "transaction");
            rows.delById("removed");
            for (int i = 0; i < 16; i++) {
                rows.insert(new Row("r" + i, i));
            }

            JsonIdentity.installStepHook(step -> pause(root, point, step));
            AtomicInteger truncations = new AtomicInteger();
            JsonJournal.installStepHook(step -> {
                if (step.equals("checkpoint.betweenTruncations") && truncations.incrementAndGet() == 2) {
                    pause(root, point, "beforeLastTruncation");
                }
                pause(root, point, step);
            });
            AtomicInteger forces = new AtomicInteger();
            JsonJournal.installEntityForcer(channel -> {
                int index = forces.incrementAndGet();
                if (index == 1) {
                    pause(root, point, "parallel.beforeForce");
                }
                channel.force(true);
                if (index == 1) {
                    pause(root, point, "parallel.afterForce");
                }
                if (index == 9) {
                    pause(root, point, "parallel.secondBatch");
                }
            });
            rows.flush();
            throw new AssertionError("Did not reach " + point);
        }

        private static void pause(Path root, String point, String step) {
            if (point.equals(step)) {
                try {
                    Files.createFile(root.resolve("ready"));
                    new CountDownLatch(1).await(45, TimeUnit.SECONDS);
                } catch (IOException | InterruptedException ex) {
                    throw new AssertionError(ex);
                }
                throw new AssertionError("Parent did not kill the writer");
            }
        }
    }
}
