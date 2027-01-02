package com.ultikits.ultitools.buildtools.migration;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

import net.bytebuddy.jar.asm.AnnotationVisitor;
import net.bytebuddy.jar.asm.ClassReader;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import com.fasterxml.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

class MigrationReleaseTest {
    private static final Path REPOSITORY = Path.of(System.getProperty("basedir", "."));
    private static final Path FIXTURES = REPOSITORY.resolve("target/migration-baseline");
    private static final List<String> LEGACY_VERSIONS = List.of("6.1.1", "6.2.5", "6.3.2", "6.5.0");
    private static final String BASE_EXECUTOR = "com.ultikits.ultitools.abstracts.command.BaseCommandExecutor";
    private static final String INTERNAL = "Lorg/jetbrains/annotations/ApiStatus$Internal;";
    private static final Pattern TYPE_REFERENCE = Pattern.compile("\\b(?:[\\w$]+\\.)*[A-Z][\\w$]*\\b");

    @ParameterizedTest(name = "{0}")
    @MethodSource("migrationRows")
    void releasedJarMatchesMigration(Row row) throws IOException {
        try (JarFile release = openRelease("7.0.0")) {
            Map<String, JarEntry> classes = frameworkClasses(release);
            assertThat(classes.containsKey(BASE_EXECUTOR))
                    .as("control: the released API JAR contains %s", BASE_EXECUTOR).isTrue();
            switch (row.kind()) {
                case "class", "annotation" -> checkType(row, release, classes.get(row.name()));
                case "method" -> checkMethod(row, release, classes);
                default -> throw new AssertionError("No release evidence check for migration kind: " + row.kind());
            }
            checkReplacement(row, release, classes);
        }
    }

    @Test
    void everyOldNameExistedInAReleasedSixXJar() throws IOException {
        List<Row> rows = migrationRows();
        Set<Row> found = new HashSet<>();
        for (String version : LEGACY_VERSIONS) {
            try (JarFile release = openRelease(version)) {
                Map<String, JarEntry> classes = frameworkClasses(release);
                for (Row row : rows) {
                    int separator = row.name().indexOf('#');
                    if (separator < 0 ? classes.containsKey(row.name()) : !matchingMethods(row, release, classes).isEmpty()) {
                        found.add(row);
                    }
                }
            }
        }
        assertThat(found).as("old names found in a released 6.x JAR").containsExactlyInAnyOrderElementsOf(rows);
    }

    private static void checkReplacement(Row row, JarFile release, Map<String, JarEntry> classes) throws IOException {
        Set<String> references = new HashSet<>();
        TYPE_REFERENCE.matcher(row.replacement()).results().forEach(match -> {
            String name = match.group().replace('$', '.');
            while (!name.isEmpty() && Character.isUpperCase(name.charAt(name.lastIndexOf('.') + 1))) {
                references.add(name);
                int dot = name.lastIndexOf('.');
                name = dot < 0 ? "" : name.substring(0, dot);
            }
        });
        for (var entry : classes.entrySet()) {
            // Nested types must include their owner in prose: e.g. Start alone is also an ordinary word.
            boolean nested = entry.getValue().getName().contains("$");
            if (references.stream().anyMatch(name -> (!nested || name.contains("."))
                    && (entry.getKey().equals(name) || entry.getKey().endsWith("." + name)))) {
                assertThat(readClass(release, entry.getValue()).internal).as("replacement for %s must not name internal type %s", row.name(), entry.getKey())
                        .isFalse();
            }
        }
    }

    private static JarFile openRelease(String version) throws IOException {
        return new JarFile(FIXTURES.resolve("UltiTools-API-" + version + ".jar").toFile());
    }

    private static Map<String, JarEntry> frameworkClasses(JarFile release) {
        return release.stream()
                .filter(entry -> entry.getName().startsWith("com/ultikits/ultitools/"))
                .filter(entry -> entry.getName().endsWith(".class"))
                .collect(Collectors.toMap(MigrationReleaseTest::sourceName, Function.identity()));
    }

    private static void checkType(Row row, JarFile release, JarEntry entry) throws IOException {
        if (row.removed()) {
            assertThat(entry).as("removed type %s", row.name()).isNull();
        } else {
            assertThat(entry).as("deprecated type %s", row.name()).isNotNull();
            ReleasedClass type = readClass(release, entry);
            assertThat(has(type.access, Opcodes.ACC_ANNOTATION)).isEqualTo(row.kind().equals("annotation"));
            assertThat(has(type.access, Opcodes.ACC_DEPRECATED)).as("deprecation of %s", row.name()).isTrue();
        }
    }

    private static List<Integer> matchingMethods(Row row, JarFile release, Map<String, JarEntry> classes)
            throws IOException {
        String[] name = row.name().split("#", -1);
        assertThat(name).hasSize(2).doesNotContain("");
        JarEntry owner = classes.get(name[0]);
        List<Map.Entry<String, Integer>> methods = owner == null ? List.of() : readClass(release, owner).methods;
        return methods.stream().filter(method -> method.getKey().equals(name[1])).map(Map.Entry::getValue)
                .filter(access -> !has(access, Opcodes.ACC_SYNTHETIC)).toList();
    }

    private static void checkMethod(Row row, JarFile release, Map<String, JarEntry> classes) throws IOException {
        List<Integer> matches = matchingMethods(row, release, classes);
        if (row.removed()) {
            assertThat(matches).as("no remaining overload of %s", row.name()).isEmpty();
        } else {
            assertThat(matches).as("every overload of %s is deprecated", row.name())
                    .isNotEmpty().allMatch(access -> has(access, Opcodes.ACC_DEPRECATED));
        }
    }

    private static boolean has(int access, int flag) {
        return (access & flag) != 0;
    }

    private static ReleasedClass readClass(JarFile release, JarEntry entry) throws IOException {
        try (var input = release.getInputStream(entry)) {
            var type = new ReleasedClass();
            new ClassReader(input).accept(type, ClassReader.SKIP_CODE);
            return type;
        }
    }

    /** ASM reports the Deprecated attribute as an access flag. */
    private static final class ReleasedClass extends ClassVisitor {
        private int access;
        private boolean internal;
        private final List<Map.Entry<String, Integer>> methods = new ArrayList<>();

        ReleasedClass() {
            super(Opcodes.ASM9);
        }

        @Override
        public void visit(int version, int flags, String name, String signature, String superclass, String[] interfaces) {
            access = flags;
        }

        @Override
        public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            internal |= descriptor.equals(INTERNAL);
            return null;
        }

        @Override
        public MethodVisitor visitMethod(int flags, String name, String descriptor, String signature, String[] exceptions) {
            methods.add(Map.entry(name, flags));
            return null;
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
                        row.required("kind").asText(), row.required("severity").asText(),
                        row.required("replacement").asText()))
                .toList();
    }

    private record Row(String name, String kind, String severity, String replacement) {
        boolean removed() {
            return "removed".equals(severity);
        }

        @Override
        public String toString() {
            return severity + " " + name;
        }
    }
}
