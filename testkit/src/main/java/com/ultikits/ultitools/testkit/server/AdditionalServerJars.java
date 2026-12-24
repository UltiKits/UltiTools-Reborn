package com.ultikits.ultitools.testkit.server;

import org.yaml.snakeyaml.error.YAMLException;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

/** Resolves the explicitly listed dependencies without starting a server or loading their classes. */
final class AdditionalServerJars {
    private static final Pattern COORDINATE = Pattern.compile("[A-Za-z0-9_][A-Za-z0-9_.-]*:[A-Za-z0-9_][A-Za-z0-9_.-]*");

    private static final Pattern WEB_URL = Pattern.compile("(?i)https?://.*");
    private static final Pattern PINNED_URL = Pattern.compile("([^#]+)#sha256=([0-9a-fA-F]{64})");

    private static final String FRAMEWORK_COORDINATE = "com.ultikits:UltiTools-API";
    private static final String MODULE_BASE = "com/ultikits/ultitools/abstracts/UltiToolsPlugin";
    private static final Pattern INTEGER_LEVEL = Pattern.compile("[+-]?[0-9]+");

    private AdditionalServerJars() {
    }

    static List<Jar> resolve(ClassLoader loader, Path directory, List<String> values, Path framework, Path project)
            throws IOException, URISyntaxException {
        var inputs = new HashSet<String>();
        var jars = new ArrayList<Jar>();
        for (String value : values) {
            if (!inputs.add(value)) {
                throw duplicate(value);
            }
            if (FRAMEWORK_COORDINATE.equals(value)) {
                throw ServerDiagnostic.ADDITIONAL_ALREADY_STAGED.failure("alsoInstall '" + value
                        + "' identifies the framework JAR, which is already installed.");
            }
            Path path = resolvePath(loader, directory, value);
            if (Files.isSameFile(path, framework) || Files.isSameFile(path, project)) {
                throw ServerDiagnostic.ADDITIONAL_ALREADY_STAGED.failure("alsoInstall '" + value + "' identifies " + path);
            }
            for (Jar existing : jars) {
                if (Files.isSameFile(path, existing.path())) {
                    throw duplicate(value);
                }
            }
            jars.add(new Jar(path, isModule(path)));
        }
        return List.copyOf(jars);
    }

    private static Path resolvePath(ClassLoader loader, Path directory, String value) throws IOException, URISyntaxException {
        if (WEB_URL.matcher(value).matches()) {
            return resolveUrl(value);
        }
        if (value.contains("/") || value.contains("\\") || value.endsWith(".jar")) {
            return resolveFile(directory, value);
        }
        return resolveCoordinate(loader, value);
    }

    private static Path resolveUrl(String value) throws IOException {
        var pinned = PINNED_URL.matcher(value);
        if (!pinned.matches() || !PaperDownload.isWebUrl(pinned.group(1))) {
            throw ServerDiagnostic.ADDITIONAL_NOT_FOUND.failure("An alsoInstall URL needs the form"
                    + " https://host/plugin.jar#sha256=<64 hex digits>, without credentials: '"
                    + value.replaceFirst("//.*@", "//***@") + "'.");
        }
        return PaperDownload.defaults(ServerProperties.paperCacheDirectory())
                .resolveAdditional(URI.create(pinned.group(1)), pinned.group(2).toLowerCase(Locale.ROOT));
    }

    private static Path resolveFile(Path directory, String value) {
        if (value.contains("\\") && !directory.getFileSystem().getSeparator().equals("\\")) {
            throw ServerDiagnostic.ADDITIONAL_NOT_FOUND.failure("Use '/' as the path separator in alsoInstall on non-Windows systems: '"
                    + value + "'.");
        }
        Path path;
        try {
            path = directory.resolve(value).toAbsolutePath().normalize();
        } catch (IllegalArgumentException invalid) {
            throw ServerDiagnostic.ADDITIONAL_NOT_FOUND.failure("Invalid alsoInstall JAR path: '" + value + "'.", invalid);
        }
        if (!ServerArtifacts.isJar(path)) {
            throw ServerDiagnostic.ADDITIONAL_NOT_FOUND.failure("No JAR at alsoInstall path " + path + ".");
        }
        return path;
    }

    private static Path resolveCoordinate(ClassLoader loader, String value) throws IOException, URISyntaxException {
        if (!COORDINATE.matcher(value).matches()) {
            throw ServerDiagnostic.ADDITIONAL_NOT_FOUND.failure("Unrecognised alsoInstall value '" + value + "'.");
        }
        String marker = "META-INF/maven/" + value.replace(':', '/') + "/pom.properties";
        var matches = ServerArtifacts.classpathJars(loader, marker).stream().filter(ServerArtifacts::isJar).toList();
        if (matches.isEmpty()) {
            throw ServerDiagnostic.ADDITIONAL_NOT_FOUND.failure("No test classpath JAR contains " + marker + ".");
        }
        if (matches.size() != 1) {
            throw ServerDiagnostic.ADDITIONAL_AMBIGUOUS.failure("alsoInstall '" + value + "' matches " + matches + ".");
        }
        return matches.getFirst();
    }

    private static boolean isModule(Path path) {
        try (var jar = new ZipFile(path.toFile())) {
            Object bukkit = ServerArtifacts.readDescriptor(jar, ServerArtifacts.BUKKIT_DESCRIPTOR);
            Object apiLevel = ServerArtifacts.yamlValue(bukkit, "api-version");
            if (INTEGER_LEVEL.matcher(String.valueOf(apiLevel).strip()).matches()
                    || ServerArtifacts.yamlValue(bukkit, "main") instanceof String main && extendsModuleBase(jar, main)) {
                return true;
            }
            if (ServerArtifacts.hasIdentity(bukkit)
                    || ServerArtifacts.hasIdentity(ServerArtifacts.readDescriptor(jar, ServerArtifacts.PAPER_DESCRIPTOR))) {
                return false;
            }
        } catch (IOException | YAMLException invalid) {
            throw ServerDiagnostic.ADDITIONAL_DESCRIPTOR.failure("Cannot read the plugin descriptor in " + path + ".", invalid);
        }
        throw ServerDiagnostic.ADDITIONAL_DESCRIPTOR.failure("No recognisable root plugin descriptor in " + path + ".");
    }

    private static boolean extendsModuleBase(ZipFile jar, String main) throws IOException {
        // An older module may not declare an API level. Inspect its packaged hierarchy without loading classes.
        var visited = new HashSet<String>();
        String name = main.strip().replace('.', '/');
        while (!MODULE_BASE.equals(name) && visited.add(name)) {
            var entry = jar.getEntry(name + ".class");
            if (entry == null || entry.isDirectory()) {
                return false;
            }
            try (var bytes = jar.getInputStream(entry)) {
                var superclass = ClassFile.of().parse(bytes.readAllBytes()).superclass();
                if (superclass.isEmpty()) {
                    return false;
                }
                name = superclass.get().asInternalName();
            } catch (IllegalArgumentException invalidClass) {
                return false;
            }
        }
        return MODULE_BASE.equals(name);
    }

    private static ServerDiagnostic.Failure duplicate(String value) {
        return ServerDiagnostic.ADDITIONAL_DUPLICATE.failure("alsoInstall '" + value + "' repeats an additional JAR.");
    }

    record Jar(Path path, boolean module) {
    }
}
