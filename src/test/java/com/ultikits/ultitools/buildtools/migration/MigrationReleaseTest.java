package com.ultikits.ultitools.buildtools.migration;

import java.io.IOException;
import java.lang.classfile.AttributedElement;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;
import java.lang.reflect.AccessFlag;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import com.fasterxml.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

class MigrationReleaseTest {
    private static final Path REPOSITORY = Path.of(System.getProperty("basedir", "."));
    private static final Path RELEASE = REPOSITORY.resolve("target/migration-baseline/UltiTools-API-7.0.0.jar");
    private static final String BASE_EXECUTOR = "com.ultikits.ultitools.abstracts.command.BaseCommandExecutor";

    @ParameterizedTest(name = "{0}")
    @MethodSource("migrationRows")
    void releasedJarMatchesMigration(Row row) throws IOException {
        try (JarFile release = new JarFile(RELEASE.toFile())) {
            Map<String, JarEntry> classes = release.stream()
                    .filter(entry -> entry.getName().startsWith("com/ultikits/ultitools/"))
                    .filter(entry -> entry.getName().endsWith(".class"))
                    .collect(Collectors.toMap(MigrationReleaseTest::sourceName, Function.identity()));
            assertThat(classes.containsKey(BASE_EXECUTOR))
                    .as("control: the released API JAR contains %s", BASE_EXECUTOR).isTrue();
            switch (row.kind()) {
                case "class", "annotation" -> checkType(row, release, classes.get(row.name()));
                case "method" -> checkMethod(row, release, classes);
                default -> throw new AssertionError("No release evidence check for migration kind: " + row.kind());
            }
        }
    }

    private static void checkType(Row row, JarFile release, JarEntry entry) throws IOException {
        if (row.removed()) {
            assertThat(entry).as("removed type %s", row.name()).isNull();
        } else {
            assertThat(entry).as("deprecated type %s", row.name()).isNotNull();
            ClassModel type = readClass(release, entry);
            assertThat(type.flags().has(AccessFlag.ANNOTATION)).isEqualTo(row.kind().equals("annotation"));
            assertThat(isDeprecated(type)).as("deprecation of %s", row.name()).isTrue();
        }
    }

    private static void checkMethod(Row row, JarFile release, Map<String, JarEntry> classes) throws IOException {
        String[] name = row.name().split("#", -1);
        assertThat(name).hasSize(2).doesNotContain("");
        JarEntry owner = classes.get(name[0]);
        List<MethodModel> methods = owner == null ? List.of() : readClass(release, owner).methods();
        var matches = methods.stream()
                .filter(method -> method.methodName().equalsString(name[1]))
                .filter(method -> !method.flags().has(AccessFlag.SYNTHETIC))
                .toList();
        if (row.removed()) {
            assertThat(matches).as("no remaining overload of %s", row.name()).isEmpty();
        } else {
            assertThat(matches).as("every overload of %s is deprecated", row.name())
                    .isNotEmpty().allMatch(MigrationReleaseTest::isDeprecated);
        }
    }

    private static boolean isDeprecated(AttributedElement element) {
        return element.findAttribute(Attributes.deprecated()).isPresent();
    }

    private static ClassModel readClass(JarFile release, JarEntry entry) throws IOException {
        try (var input = release.getInputStream(entry)) {
            return ClassFile.of().parse(input.readAllBytes());
        }
    }

    private static String sourceName(JarEntry entry) {
        String path = entry.getName();
        return path.substring(0, path.length() - ".class".length()).replace('/', '.').replace('$', '.');
    }

    private static List<Row> migrationRows() throws IOException {
        JsonNode migrations = MigrationPageGenerator.readTable(REPOSITORY).required("migrations");
        return StreamSupport.stream(migrations.spliterator(), false)
                .map(row -> new Row(row.required("oldQualifiedName").asText(),
                        row.required("kind").asText(), row.required("severity").asText()))
                .toList();
    }

    private record Row(String name, String kind, String severity) {
        boolean removed() {
            return "removed".equals(severity);
        }

        @Override
        public String toString() {
            return severity + " " + name;
        }
    }
}
