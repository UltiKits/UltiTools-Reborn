package scripts;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import javax.lang.model.element.Modifier;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreeScanner;

/**
 * Source-file launcher: java .github/scripts/CheckDemoImports.java [--self-test].
 * This is a type-reference check, not a member resolver: member-level {@code @ApiStatus.Internal}
 * annotations on methods and fields are not checked.
 */
public class CheckDemoImports {
    private static final String FRAMEWORK = "com.ultikits.ultitools.";

    // Public extension points explicitly documented in websocket/package-info.java.
    private static final Set<String> PACKAGE_EXCEPTIONS = Set.of(
            FRAMEWORK + "websocket.PanelResponderRegistry", FRAMEWORK + "websocket.SensitiveCommandRegistry",
            FRAMEWORK + "websocket.CloudPlayerLinks");

    public static void main(String[] args) throws IOException {
        if (args.length == 1 && "--self-test".equals(args[0])) {
            selfTest();
        } else if (args.length != 0) {
            throw new IllegalArgumentException("Usage: java .github/scripts/CheckDemoImports.java [--self-test]");
        }
        var api = types(parsePaths(Path.of("src/main/java"), Path.of("testkit/src/main/java")));
        var demo = parsePaths(Path.of("examples/demo-module/src"), Path.of("examples/external-plugin/src"));
        var violations = violations(api, demo);
        for (String violation : violations) {
            System.err.println(violation);
        }
        if (!violations.isEmpty()) {
            throw new IllegalStateException("Example sources must name only public UltiTools types.");
        }
        System.out.println("Explicit UltiTools type references checked in " + demo.size()
                + " example files; inferred types are not checked.");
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
        var internalPackages = new HashSet<String>();
        for (var unit : units) {
            if (isInternal(unit.getPackageAnnotations())) {
                internalPackages.add(unit.getPackageName().toString() + ".");
            }
        }
        var types = new HashMap<String, Boolean>();
        for (var unit : units) {
            String namespace = unit.getPackageName() + ".";
            if (namespace.startsWith(FRAMEWORK)) {
                for (var declaration : unit.getTypeDecls()) {
                    if (declaration instanceof ClassTree type) {
                        boolean publicPackage = !internalPackages.contains(namespace)
                                || PACKAGE_EXCEPTIONS.contains(namespace + type.getSimpleName());
                        indexType(types, namespace, type, publicPackage, false);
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
        boolean visible = parentPublic && !isInternal(modifiers.getAnnotations())
                && (implicitPublic || modifiers.getFlags().contains(Modifier.PUBLIC));
        types.put(name, visible);
        boolean interfaceOwner = type.getKind() == Tree.Kind.INTERFACE || type.getKind() == Tree.Kind.ANNOTATION_TYPE;
        for (var member : type.getMembers()) {
            if (member instanceof ClassTree nested) {
                indexType(types, name + ".", nested, visible, interfaceOwner);
            }
        }
    }

    private static boolean isInternal(List<? extends AnnotationTree> annotations) {
        return annotations.stream().anyMatch(annotation -> switch (annotation.getAnnotationType().toString()) {
            case "ApiStatus.Internal", "org.jetbrains.annotations.ApiStatus.Internal", "Internal" -> true;
            default -> false;
        });
    }

    private static List<String> violations(Map<String, Boolean> api, List<CompilationUnitTree> demo) {
        var result = new ArrayList<String>();
        for (var unit : demo) {
            if ((unit.getPackageName() + ".").startsWith(FRAMEWORK)) {
                result.add(unit.getSourceFile().getName() + ": example must not declare a framework package "
                        + unit.getPackageName());
            }
            for (var imported : unit.getImports()) {
                String name = imported.getQualifiedIdentifier().toString();
                if (name.startsWith(FRAMEWORK) && !isAllowed(api, imported, name)) {
                    result.add(unit.getSourceFile().getName() + ": unsupported UltiTools import " + name);
                }
            }
            // Walk from an expression toward its owner until we reach the longest indexed type.
            new TreeScanner<Void, Void>() {
                @Override
                public Void visitMemberSelect(MemberSelectTree selection, Void unused) {
                    String name = selection.toString();
                    Boolean visible = api.get(name);
                    if (visible == null) {
                        return super.visitMemberSelect(selection, unused);
                    }
                    if (!visible || name.contains(".internal.")) {
                        result.add(unit.getSourceFile().getName() + ": unsupported UltiTools type " + name);
                    }
                    return null;
                }
            }.scan(unit.getTypeDecls(), null);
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
                source("Peer", "package " + FRAMEWORK + "websocket; public class Peer {}"),
                source("PanelResponderRegistry", "package " + FRAMEWORK + "websocket; public class PanelResponderRegistry {}"),
                source("package-info", "@ApiStatus.Internal package " + FRAMEWORK + "websocket;"),
                source("PrivateType", "package " + FRAMEWORK + "api; class PrivateType {}"),
                source("Implementation", "package " + FRAMEWORK + "internal; public class Implementation {}"))));
        String prefix = FRAMEWORK + "api.";
        var allowed = violations(api, parse(List.of(source("Valid", "import " + prefix + "Api; import static "
                + prefix + "Api.VALUE; import java.util.List; class Valid {}"))));
        var rejected = violations(api, parse(List.of(source("Invalid", "import " + prefix + "Api.Secret; import "
                + prefix + "Hidden; import " + prefix + "PrivateType; import " + prefix + "Missing; import "
                + FRAMEWORK + "internal.Implementation; import " + prefix + "*; class Invalid {}"))));
        String socket = FRAMEWORK + "websocket.";
        var internalPackage = violations(api, parse(List.of(source("PackageUse",
                "import " + socket + "Peer; class PackageUse {}"))));
        var documentedType = violations(api, parse(List.of(source("PublicUse",
                "import " + socket + "PanelResponderRegistry; class PublicUse {}"))));
        var qualified = violations(api, parse(List.of(source("Qualified",
                "class Qualified { Object value = " + prefix + "Api.Secret.class; }"))));
        if (internalPackage.size() != 1 || !documentedType.isEmpty() || qualified.size() != 1) {
            throw new IllegalStateException("Package, exception and qualified checks: "
                    + internalPackage + ", " + documentedType + ", " + qualified);
        }
        if (!allowed.isEmpty() || rejected.size() != 6) {
            throw new IllegalStateException("Import guard self-test failed: " + allowed + "; " + rejected);
        }
        System.out.println("Explicit type reference self-test passed.");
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
