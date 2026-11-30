package scripts;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import javax.lang.model.element.Modifier;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.JavacTask;

/** Source-file launcher: java .github/scripts/CheckDemoImports.java [--self-test]. */
public class CheckDemoImports {
    private static final String FRAMEWORK = "com.ultikits.ultitools.";

    public static void main(String[] args) throws IOException {
        if (args.length == 1 && "--self-test".equals(args[0])) {
            selfTest();
        } else if (args.length != 0) {
            throw new IllegalArgumentException("Usage: java .github/scripts/CheckDemoImports.java [--self-test]");
        }
        var api = types(parsePaths(Path.of("src/main/java"), Path.of("testkit/src/main/java")));
        var demo = parsePaths(Path.of("examples/demo-module/src"));
        var violations = violations(api, demo);
        for (String violation : violations) {
            System.err.println(violation);
        }
        if (!violations.isEmpty()) {
            throw new IllegalStateException("Demo imports must use explicit public UltiTools types.");
        }
        System.out.println("Public API import check passed (" + demo.size() + " demo source files).");
    }

    private static List<CompilationUnitTree> parsePaths(Path... roots) throws IOException {
        var paths = new ArrayList<Path>();
        for (Path root : roots) {
            try (Stream<Path> files = Files.walk(root)) {
                paths.addAll(files.filter(Files::isRegularFile)
                        .filter(path -> path.getFileName().toString().endsWith(".java")).sorted().toList());
            }
        }
        if (paths.isEmpty()) {
            throw new IllegalStateException("No Java sources found in the configured source roots.");
        }
        var compiler = ToolProvider.getSystemJavaCompiler();
        try (var files = compiler.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
            return parse(files.getJavaFileObjectsFromPaths(paths));
        }
    }

    private static List<CompilationUnitTree> parse(Iterable<? extends JavaFileObject> sources) throws IOException {
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        var task = (JavacTask) ToolProvider.getSystemJavaCompiler()
                .getTask(null, null, diagnostics, List.of("-proc:none"), null, sources);
        var units = new ArrayList<CompilationUnitTree>();
        task.parse().forEach(units::add);
        for (var diagnostic : diagnostics.getDiagnostics()) {
            if (diagnostic.getKind() == Diagnostic.Kind.ERROR) {
                throw new IllegalStateException(diagnostic.toString());
            }
        }
        return units;
    }

    private static Map<String, Boolean> types(List<CompilationUnitTree> units) {
        var types = new HashMap<String, Boolean>();
        for (var unit : units) {
            String namespace = unit.getPackageName() + ".";
            if (namespace.startsWith(FRAMEWORK)) {
                for (var declaration : unit.getTypeDecls()) {
                    if (declaration instanceof ClassTree type) {
                        indexType(types, namespace, type, true, false);
                    }
                }
            }
        }
        return types;
    }

    private static void indexType(Map<String, Boolean> types, String prefix, ClassTree type,
                                  boolean parentPublic, boolean implicitPublic) {
        String name = prefix + type.getSimpleName();
        var modifiers = type.getModifiers();
        boolean internal = modifiers.getAnnotations().stream().anyMatch(annotation -> switch (annotation.getAnnotationType().toString()) {
            case "ApiStatus.Internal", "org.jetbrains.annotations.ApiStatus.Internal", "Internal" -> true;
            default -> false;
        });
        boolean visible = parentPublic && !internal && (implicitPublic || modifiers.getFlags().contains(Modifier.PUBLIC));
        types.put(name, visible);
        boolean interfaceOwner = type.getKind() == Tree.Kind.INTERFACE || type.getKind() == Tree.Kind.ANNOTATION_TYPE;
        for (var member : type.getMembers()) {
            if (member instanceof ClassTree nested) {
                indexType(types, name + ".", nested, visible, interfaceOwner);
            }
        }
    }

    private static List<String> violations(Map<String, Boolean> api, List<CompilationUnitTree> demo) {
        var result = new ArrayList<String>();
        for (var unit : demo) {
            for (var imported : unit.getImports()) {
                String name = imported.getQualifiedIdentifier().toString();
                if (name.startsWith(FRAMEWORK) && !isAllowed(api, imported, name)) {
                    result.add(unit.getSourceFile().getName() + ": unsupported UltiTools import " + name);
                }
            }
        }
        return result;
    }

    private static boolean isAllowed(Map<String, Boolean> api, ImportTree imported, String name) {
        if (name.endsWith(".*") || name.contains(".internal.")) {
            return false;
        }
        Boolean type = api.get(name);
        if (type != null) {
            return type;
        }
        // A static import can refer to a member of a type rather than to a nested type.
        return imported.isStatic() && Boolean.TRUE.equals(api.get(name.substring(0, name.lastIndexOf('.'))));
    }

    private static void selfTest() throws IOException {
        var api = types(parse(List.of(
                source("Api", "package " + FRAMEWORK + "api; public class Api {"
                        + "@ApiStatus.Internal public static class Secret {} public static final int VALUE = 1; }"),
                source("Hidden", "package " + FRAMEWORK + "api; @Internal public class Hidden {}"),
                source("PrivateType", "package " + FRAMEWORK + "api; class PrivateType {}"),
                source("Implementation", "package " + FRAMEWORK + "internal; public class Implementation {}"))));
        String prefix = FRAMEWORK + "api.";
        var allowed = violations(api, parse(List.of(source("Valid", "import " + prefix + "Api; import static "
                + prefix + "Api.VALUE; import java.util.List; class Valid {}"))));
        var rejected = violations(api, parse(List.of(source("Invalid", "import " + prefix + "Api.Secret; import "
                + prefix + "Hidden; import " + prefix + "PrivateType; import " + prefix + "Missing; import "
                + FRAMEWORK + "internal.Implementation; import " + prefix + "*; class Invalid {}"))));
        if (!allowed.isEmpty() || rejected.size() != 6) {
            throw new IllegalStateException("Import guard self-test failed: " + allowed + "; " + rejected);
        }
        System.out.println("Public API import check self-test passed (2 public imports, 6 rejected imports).");
    }

    private static JavaFileObject source(String name, String text) {
        return new SimpleJavaFileObject(URI.create("string:///" + name + ".java"), JavaFileObject.Kind.SOURCE) {
            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                return text;
            }
        };
    }
}
