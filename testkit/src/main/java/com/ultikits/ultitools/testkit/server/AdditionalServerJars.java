package com.ultikits.ultitools.testkit.server;

import org.yaml.snakeyaml.error.YAMLException;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

/** Resolves the explicitly listed dependencies without starting a server or loading their classes. */
final class AdditionalServerJars {
    private static final Pattern COORDINATE = Pattern.compile("[A-Za-z0-9_][A-Za-z0-9_.-]*:[A-Za-z0-9_][A-Za-z0-9_.-]*");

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
        if (value.contains("/") || value.contains("\\") || value.endsWith(".jar")) {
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
            if (ServerArtifacts.isModuleDescriptor(bukkit)) {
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

    private static ServerDiagnostic.Failure duplicate(String value) {
        return ServerDiagnostic.ADDITIONAL_DUPLICATE.failure("alsoInstall '" + value + "' repeats an additional JAR.");
    }

    record Jar(Path path, boolean module) {
    }
}
