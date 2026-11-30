package com.ultikits.ultitools.testkit.server;

import com.ultikits.ultitools.manager.ModuleApiLevels;
import com.ultikits.ultitools.testkit.server.UltiToolsServerTest.ProjectKind;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

import java.io.IOException;
import java.net.JarURLConnection;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipFile;

/** Finds Maven's resolved artifacts, rather than guessing from the repository or scanning the build directory. */
record ServerArtifacts(Path framework, Path project, String externalPluginName, List<AdditionalServerJars.Jar> additional) {
    static final String MODULE_JAR_PROPERTY = "ultitools.test.moduleJar";
    private static final String FRAMEWORK_CLASS = "com/ultikits/ultitools/UltiTools.class";
    private static final String FRAMEWORK_NAME = "UltiTools";
    static final String PAPER_DESCRIPTOR = "paper-plugin.yml";
    static final String BUKKIT_DESCRIPTOR = "plugin.yml";

    ServerArtifacts(Path framework, Path module) {
        this(framework, module, null);
    }

    ServerArtifacts(Path framework, Path project, String externalPluginName) {
        this(framework, project, externalPluginName, List.of());
    }

    static ServerArtifacts resolve(ClassLoader loader, Path projectDirectory, String projectOverride, ProjectKind kind) {
        return resolve(loader, projectDirectory, projectOverride, kind, List.of());
    }

    static ServerArtifacts resolve(ClassLoader loader, Path projectDirectory, String projectOverride, ProjectKind kind,
                                   List<String> alsoInstall) {
        Path target = projectDirectory.resolve("target").toAbsolutePath().normalize();
        try {
            Set<Path> frameworks = classpathJars(loader, FRAMEWORK_CLASS);
            frameworks.removeIf(path -> !hasDescriptor(path, PAPER_DESCRIPTOR));
            Path framework = only(frameworks, "resolved UltiTools-API", null);
            boolean external = kind == ProjectKind.EXTERNAL_PLUGIN;
            String role = external ? "external plugin" : "module";
            Path project;
            if (projectOverride != null) {
                project = projectDirectory.resolve(projectOverride).toAbsolutePath().normalize();
                if (projectOverride.isBlank() || project.equals(framework) || !isJar(project)
                        || (!external && !hasDescriptor(project, BUKKIT_DESCRIPTOR))) {
                    throw ServerDiagnostic.ARTIFACT.failure(MODULE_JAR_PROPERTY + " does not point to a built "
                            + role + " JAR: " + project);
                }
            } else {
                // Failsafe puts the actual packaged project artifact on the test classpath after package.
                Set<Path> projects = classpathJars(loader, BUKKIT_DESCRIPTOR);
                if (external) {
                    projects.addAll(classpathJars(loader, PAPER_DESCRIPTOR));
                }
                projects.removeIf(path -> path.equals(framework) || !path.startsWith(target)
                        || path.startsWith(target.resolve("ultitools-server")));
                project = only(projects, "built " + role + " under " + target, "No matching Maven Failsafe artifact was selected.");
            }
            return new ServerArtifacts(framework, project, external ? externalName(project) : null,
                    AdditionalServerJars.resolve(loader, projectDirectory, alsoInstall, framework, project));
        } catch (IOException | URISyntaxException | IllegalArgumentException failure) {
            throw ServerDiagnostic.ARTIFACT.failure("Could not locate the runtime JARs: " + failure.getMessage(), failure);
        }
    }

    void stageProject(Path plugins) throws IOException {
        Path destination = installDirectory(plugins, externalPluginName == null);
        Files.copy(project, destination.resolve(project.getFileName()));
    }

    void stageAdditional(Path plugins) throws IOException {
        for (var jar : additional) {
            Path destination = installDirectory(plugins, jar.module());
            String name = jar.path().getFileName().toString();
            Path target = destination.resolve(name);
            // Different artifacts can share a basename. Preserve both without replacing an installed JAR.
            for (int index = 1; Files.exists(target); index++) {
                target = destination.resolve("also-install-" + index + "-" + name);
            }
            Files.copy(jar.path(), target);
        }
    }

    private static Path installDirectory(Path plugins, boolean module) throws IOException {
        return module ? Files.createDirectories(plugins.resolve("UltiTools/plugins")) : plugins;
    }

    static boolean isModuleDescriptor(Object descriptor) {
        return hasIdentity(descriptor) && ModuleApiLevels.isLoadable(ModuleApiLevels.parse(
                String.valueOf(yamlValue(descriptor, "api-version"))));
    }

    static boolean hasIdentity(Object descriptor) {
        return yamlValue(descriptor, "name") instanceof String name && !name.isBlank()
                && yamlValue(descriptor, "main") instanceof String main && !main.isBlank();
    }

    static Object readDescriptor(ZipFile jar, String path) throws IOException {
        var entry = jar.getEntry(path);
        if (entry == null || entry.isDirectory()) {
            return null;
        }
        var options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        try (var input = jar.getInputStream(entry)) {
            return new Yaml(new SafeConstructor(options)).load(input);
        }
    }

    private static String externalName(Path project) throws IOException {
        try (var jar = new ZipFile(project.toFile())) {
            // Paper prefers paper-plugin.yml when both descriptor files are present.
            var entry = jar.getEntry(PAPER_DESCRIPTOR);
            if (entry == null) {
                entry = jar.getEntry(BUKKIT_DESCRIPTOR);
            }
            if (entry == null || entry.isDirectory()) {
                throw ServerDiagnostic.ARTIFACT.failure("External plugin JAR has no root paper-plugin.yml or plugin.yml: " + project);
            }
            String descriptor = entry.getName();
            Object content;
            try {
                content = readDescriptor(jar, descriptor);
            } catch (YAMLException invalid) {
                throw ServerDiagnostic.ARTIFACT.failure("Invalid " + descriptor + " in " + project + ": " + invalid.getMessage(), invalid);
            }
            Object rawName = yamlValue(content, "name");
            if (!(rawName instanceof String name) || name.isBlank() || name.contains("\n") || name.contains("\r")) {
                throw ServerDiagnostic.ARTIFACT.failure(descriptor + " in " + project + " needs a non-blank single-line name.");
            }
            String problem = externalDependencyProblem(content, PAPER_DESCRIPTOR.equals(descriptor));
            if (problem != null) {
                throw ServerDiagnostic.EXTERNAL_DEPENDENCY.failure("External plugin '" + name + "' in " + descriptor
                        + " " + problem + ": " + project);
            }
            return name;
        }
    }

    private static String externalDependencyProblem(Object descriptor, boolean paper) {
        if (!paper) {
            return yamlValue(descriptor, "depend") instanceof List<?> dependencies && dependencies.contains(FRAMEWORK_NAME)
                    ? null : "needs depend: [UltiTools]";
        }
        Object server = yamlValue(yamlValue(descriptor, "dependencies"), "server");
        if (!(yamlValue(server, FRAMEWORK_NAME) instanceof Map<?, ?> dependency)) {
            return "needs dependencies.server.UltiTools";
        }
        if (!Boolean.TRUE.equals(dependency.containsKey("required") ? dependency.get("required") : Boolean.TRUE)) {
            return "needs required: true under dependencies.server.UltiTools";
        }
        if (!"BEFORE".equals(dependency.get("load"))) {
            return "needs load: BEFORE under dependencies.server.UltiTools";
        }
        if (!Boolean.TRUE.equals(dependency.containsKey("join-classpath") ? dependency.get("join-classpath") : Boolean.TRUE)) {
            return "needs join-classpath: true under dependencies.server.UltiTools";
        }
        return null;
    }

    private static Object yamlValue(Object node, String key) {
        return node instanceof Map<?, ?> map ? map.get(key) : null;
    }

    static Set<Path> classpathJars(ClassLoader loader, String entry) throws IOException, URISyntaxException {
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

    static boolean isJar(Path path) {
        return Files.isRegularFile(path) && path.getFileName().toString().endsWith(".jar");
    }

    private static boolean hasDescriptor(Path jar, String descriptor) {
        if (!isJar(jar)) {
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
