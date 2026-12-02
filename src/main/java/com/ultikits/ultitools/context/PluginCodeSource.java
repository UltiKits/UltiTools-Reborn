package com.ultikits.ultitools.context;

import java.io.IOException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.JarFile;

import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import com.ultikits.ultitools.utils.CodeSourceLocations;

/**
 * The resolved JAR or class directory of a plugin. Internal to the framework; not a public API.
 *
 * @since 7.2.0
 */
@ApiStatus.Internal
public final class PluginCodeSource {

    private static final String CLASS_EXTENSION = ".class";

    private final Path path;
    private final boolean directory;

    private PluginCodeSource(Path path, boolean directory) {
        this.path = path;
        this.directory = directory;
    }

    /**
     * Resolves the first located class in the plugin's runtime superclass chain, before the Paper API.
     * A generated subclass with no location inherits its author's scan source.
     *
     * @param runtimeClass the plugin's runtime class
     * @return the plugin's local JAR or directory, or null if no local source is available
     */
    public static @Nullable PluginCodeSource resolve(Class<?> runtimeClass) {
        Path path = localPath(CodeSourceLocations.findOnSuperclassChain(runtimeClass));
        return path == null ? null : fromPath(path);
    }

    /** Resolves an explicit local scan root, without consulting a class loader. */
    public static @Nullable PluginCodeSource fromPath(Path root) {
        Path path = root.toAbsolutePath().normalize();
        if (Files.isDirectory(path)) {
            return new PluginCodeSource(path, true);
        }
        return Files.isRegularFile(path) ? new PluginCodeSource(path, false) : null;
    }

    /** @return the normalized location of this source */
    public Path path() {
        return path;
    }

    /** @return whether this source is a compiled class directory rather than a JAR */
    public boolean isDirectory() {
        return directory;
    }

    /**
     * Lists binary class names in the package and its subpackages from this source alone.
     * An empty package scans the whole source. Descriptors and entries under {@code META-INF} are excluded.
     *
     * @param basePackage a dotted package name or the empty string
     * @return candidate class names in unspecified order, without loading the classes
     * @throws IOException if the source cannot be read
     */
    public List<String> classNames(String basePackage) throws IOException {
        return directory ? directoryClassNames(basePackage) : jarClassNames(basePackage);
    }

    /**
     * Tests the candidate's defining location, without looking at its superclass chain.
     *
     * @param candidate the resolved class to check
     * @return whether the class was defined in this source
     */
    public boolean defines(Class<?> candidate) {
        var source = candidate.getProtectionDomain().getCodeSource();
        return source != null && path.equals(localPath(source.getLocation()));
    }

    private List<String> directoryClassNames(String basePackage) throws IOException {
        Path subtree = CodeSourceLocations.packageDirectory(path, basePackage);
        if (subtree == null || !Files.isDirectory(subtree)) {
            return List.of();
        }
        for (Path current = subtree; !current.equals(path); current = current.getParent()) {
            if (Files.isSymbolicLink(current)) {
                return List.of();
            }
        }
        try (var names = CodeSourceLocations.classNamesInDirectory(path, subtree)) {
            return names.toList();
        }
    }

    private List<String> jarClassNames(String basePackage) throws IOException {
        String prefix = basePackage.isEmpty() ? "" : basePackage.replace('.', '/') + "/";
        List<String> names = new ArrayList<>();
        try (JarFile jar = new JarFile(path.toFile())) {
            var entries = jar.entries();
            while (entries.hasMoreElements()) {
                String entry = entries.nextElement().getName();
                if (entry.startsWith(prefix) && !entry.startsWith("META-INF/")
                        && CodeSourceLocations.isCandidateClassFile(entry)) {
                    names.add(entry.substring(0, entry.length() - CLASS_EXTENSION.length()).replace('/', '.'));
                }
            }
        }
        return List.copyOf(names);
    }

    private static @Nullable Path localPath(@Nullable URL location) {
        if (location == null || !"file".equals(location.getProtocol())) {
            return null;
        }
        return CodeSourceLocations.toFile(location).toPath().toAbsolutePath().normalize();
    }
}
