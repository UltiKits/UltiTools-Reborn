package com.ultikits.ultitools.testkit.server;

import java.io.IOException;
import java.net.JarURLConnection;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.zip.ZipFile;

/** Finds Maven's resolved artifacts, rather than guessing from the repository or scanning the build directory. */
record ServerArtifacts(Path framework, Path module) {
    static final String MODULE_JAR_PROPERTY = "ultitools.test.moduleJar";
    private static final String FRAMEWORK_CLASS = "com/ultikits/ultitools/UltiTools.class";

    static ServerArtifacts resolve(ClassLoader loader, Path projectDirectory, String moduleOverride) {
        Path target = projectDirectory.resolve("target").toAbsolutePath().normalize();
        try {
            Set<Path> frameworks = classpathJars(loader, FRAMEWORK_CLASS);
            frameworks.removeIf(path -> !hasDescriptor(path, "paper-plugin.yml"));
            Path framework = only(frameworks, "resolved UltiTools-API", null);
            Path module;
            if (moduleOverride != null) {
                module = projectDirectory.resolve(moduleOverride).toAbsolutePath().normalize();
                if (moduleOverride.isBlank() || !hasDescriptor(module, "plugin.yml")) {
                    throw ServerDiagnostic.ARTIFACT.failure(MODULE_JAR_PROPERTY + " does not point to a built module JAR with plugin.yml: " + module);
                }
            } else {
                // Failsafe puts the actual packaged project artifact on the test classpath after package.
                Set<Path> modules = classpathJars(loader, "plugin.yml");
                modules.removeIf(path -> !path.startsWith(target) || path.startsWith(target.resolve("ultitools-server")));
                module = only(modules, "built module under " + target, "No matching Maven Failsafe artifact was selected.");
            }
            return new ServerArtifacts(framework, module);
        } catch (IOException | URISyntaxException | IllegalArgumentException failure) {
            throw ServerDiagnostic.ARTIFACT.failure("Could not locate the runtime JARs: " + failure.getMessage(), failure);
        }
    }

    private static Set<Path> classpathJars(ClassLoader loader, String entry) throws IOException, URISyntaxException {
        var jars = new LinkedHashSet<Path>();
        var urls = loader.getResources(entry);
        while (urls.hasMoreElements()) {
            URL url = urls.nextElement();
            if ("jar".equals(url.getProtocol()) && url.openConnection() instanceof JarURLConnection connection) {
                URL jar = connection.getJarFileURL();
                if ("file".equals(jar.getProtocol())) {
                    Path path = Path.of(jar.toURI()).toAbsolutePath().normalize();
                    if (Files.isRegularFile(path)) {
                        jars.add(path);
                    }
                }
            }
        }
        return jars;
    }

    private static boolean hasDescriptor(Path jar, String descriptor) {
        if (!Files.isRegularFile(jar) || !jar.getFileName().toString().endsWith(".jar")) {
            return false;
        }
        try (var file = new ZipFile(jar.toFile())) {
            var entry = file.getEntry(descriptor);
            return entry != null && !entry.isDirectory();
        } catch (IOException invalidJar) {
            return false;
        }
    }

    private static Path only(Set<Path> jars, String role, String hint) {
        if (jars.size() != 1) {
            throw ServerDiagnostic.ARTIFACT.failure("Expected exactly one " + role + " JAR on the test classpath, found "
                    + jars.size() + ": " + jars + (hint == null ? "" : " " + hint));
        }
        return jars.iterator().next();
    }
}
