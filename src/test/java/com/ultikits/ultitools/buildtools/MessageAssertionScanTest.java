package com.ultikits.ultitools.buildtools;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreeScanner;
import com.sun.source.util.Trees;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import javax.tools.JavaFileObject;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * AssertJ's {@code hasMessageContaining(text, args...)} passes the later arguments to {@code String.format}.
 * Without a placeholder in the first text they are ignored, so the assertion checks less than it says.
 * The scan covers every AssertJ assertion whose expected text has such an overload, except
 * {@code isEqualTo}: by name alone it cannot be told from {@code isEqualTo(number, offset)}.
 */
class MessageAssertionScanTest {
    private static final Set<String> FORMATTING_ASSERTIONS =
            Set.of("hasMessage", "hasMessageContaining", "hasMessageStartingWith", "hasMessageEndingWith",
                    "withMessage", "withMessageContaining", "withMessageStartingWith", "withMessageEndingWith",
                    "hasRootCauseMessage", "hasStackTraceContaining", "withStackTraceContaining",
                    "hasToString", "doesNotHaveToString");

    @Test
    void messageAssertionsCheckEveryExpectedText() throws IOException {
        List<Path> sources = new ArrayList<>();
        for (String root : List.of("src/test/java", "testkit/src/test/java")) {
            List<Path> found = javaFiles(Path.of(root));
            assertThat(found).as("positive control: test sources under %s", root).isNotEmpty();
            sources.addAll(found);
        }
        assertThat(scan(sources)).as("use hasMessageContainingAll(...) for several texts, "
                + "or String.formatted(...) for a message with placeholders").isEmpty();
    }

    @Test
    void severalArgumentsAreFoundAndSingleTextsAreNot(@TempDir Path directory) throws IOException {
        Path source = Files.writeString(directory.resolve("Sample.java"), """
                class Sample {
                    void sample(String name) {
                        failure().hasMessageContaining("first", "second");
                        failure().hasMessageContaining(
                                "first" + name,
                                name);
                        failure().withMessageContaining(name, "second");
                        failure().hasStackTraceContaining("first", "second");
                        failure().hasMessageContaining("one, text" + String.join(",", name, name));
                        failure().hasMessageContainingAll("first", "second");
                        // failure().hasMessageContaining("first", "second");
                    }
                }
                """);
        assertThat(scan(List.of(source))).containsExactly(
                source + ":3", source + ":4", source + ":7", source + ":8");
    }

    private static List<Path> javaFiles(Path root) throws IOException {
        try (var paths = Files.walk(root)) {
            return paths.filter(path -> path.toString().endsWith(".java")).sorted().toList();
        }
    }

    private static List<String> scan(List<Path> sources) throws IOException {
        List<String> violations = new ArrayList<>();
        var compiler = ToolProvider.getSystemJavaCompiler();
        try (var files = compiler.getStandardFileManager(null, null, null)) {
            Iterable<? extends JavaFileObject> inputs = files.getJavaFileObjectsFromPaths(sources);
            JavacTask task = (JavacTask) compiler.getTask(null, files, null, List.of("-proc:none"), null, inputs);
            var positions = Trees.instance(task).getSourcePositions();
            for (var unit : task.parse()) {
                new TreeScanner<Void, Void>() {
                    @Override
                    public Void visitMethodInvocation(MethodInvocationTree call, Void unused) {
                        if (call.getArguments().size() > 1 && call.getMethodSelect() instanceof MemberSelectTree method
                                && FORMATTING_ASSERTIONS.contains(method.getIdentifier().toString())) {
                            long line = unit.getLineMap().getLineNumber(positions.getEndPosition(unit, method));
                            violations.add(Path.of(unit.getSourceFile().getName()) + ":" + line);
                        }
                        return super.visitMethodInvocation(call, unused);
                    }
                }.scan(unit, null);
            }
        }
        return violations;
    }
}
