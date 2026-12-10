package com.ultikits.ultitools.utils;

import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * Turns a module's {@code CodeSource.getLocation()} URL into the {@link File} it names. Message
 * catalogue loading and module resource extraction use this same resolver for JAR paths and
 * exploded class directories, including paths with spaces or non-ASCII characters.
 * <p>
 * Internal to the framework; not a public API.
 *
 * @since 6.3.0
 */
@ApiStatus.Internal
public final class CodeSourceLocations {

    private CodeSourceLocations() {
    }

    /**
     * Finds the first usable code location from the runtime class through its superclasses.
     * A normal Paper plugin has its own location, so its JAR remains the result without
     * visiting any superclass. A generated subclass may have no CodeSource or a CodeSource
     * without a location; both allow the search to continue, stopping before the Paper API.
     *
     * @param runtimeClass the plugin's runtime class
     * @return the nearest non-null code location, or null if none exists
     */
    public static @Nullable URL findOnSuperclassChain(Class<?> runtimeClass) {
        var type = findLocatedClass(runtimeClass);
        return type == null ? null : type.getProtectionDomain().getCodeSource().getLocation();
    }

    /**
     * Returns the class that owns the location, so directory scans can also use its defining loader.
     * If several classes have a location, the closest one to the runtime class wins, including the
     * runtime class itself.
     */
    public static @Nullable Class<?> findLocatedClass(Class<?> runtimeClass) {
        for (Class<?> type = runtimeClass; type != null && type != JavaPlugin.class; type = type.getSuperclass()) {
            var source = type.getProtectionDomain().getCodeSource();
            if (source != null && source.getLocation() != null) {
                return type;
            }
        }
        return null;
    }

    /**
     * Resolves a code-source URL as a {@link File}, decoding percent escapes through the URL's
     * {@link java.net.URI}. {@link URL#getPath()} does not decode: a server installed under a path
     * with a space or a non-ASCII character yields {@code %20}/{@code %E6...} escapes that name no
     * file, so {@code new File(url.getPath())} finds nothing there. URI decoding, unlike
     * {@code URLDecoder}, also leaves a literal {@code '+'} in a folder name as a plus sign.
     * <p>
     * Falls back to the raw-path rule the framework used before (the URL's undecoded path, with a
     * leading character dropped when the path is not empty and does not start with {@code '/'}) in
     * two cases, so resolving a location never adds a failure path where reading the raw path never
     * failed:
     * <ul>
     *   <li>{@link URISyntaxException} -- the URL is not a valid URI at all, for example an
     *       unescaped space in a hand-built {@code file:} URL;</li>
     *   <li>{@link IllegalArgumentException} -- {@link File#File(java.net.URI)} rejects a URI with
     *       an authority component, a query or a fragment, or an opaque URI.</li>
     * </ul>
     *
     * @param location the {@code CodeSource.getLocation()} URL, never {@code null}
     * @return the location as a {@link File}; never {@code null}
     */
    public static File toFile(URL location) {
        try {
            return new File(location.toURI());
        } catch (URISyntaxException | IllegalArgumentException notAFileUri) {
            String rawPath = location.getPath();
            return new File(rawPath.isEmpty() || rawPath.startsWith("/") ? rawPath : rawPath.substring(1));
        }
    }

    /** Checks the defining (not inherited) code source against a normalized scan root. */
    public static boolean isDefinedInDirectory(Class<?> entity, Path directory) {
        return directory.equals(directoryOf(entity));
    }

    /** Returns the defining class directory, or null for a JAR or an unavailable code source. */
    public static @Nullable Path directoryOf(Class<?> type) {
        try {
            var source = type.getProtectionDomain().getCodeSource();
            URL location = source == null ? null : source.getLocation();
            if (location == null || !"file".equals(location.getProtocol())) {
                return null;
            }
            File file = toFile(location);
            return file.isDirectory() ? file.toPath().toAbsolutePath().normalize() : null;
        } catch (SecurityException denied) {
            return null;
        }
    }

    /**
     * Resolves a dotted package against a normalized class directory. The returned path need not
     * exist; component discovery may fall back to another root, whereas entity ownership may not.
     * Returns null if the requested path would leave the class directory.
     */
    public static @Nullable Path packageDirectory(Path codeRoot, String basePackage) {
        Path subtree = codeRoot.resolve(basePackage.replace('.', '/')).normalize();
        return subtree.startsWith(codeRoot) ? subtree : null;
    }

    /**
     * Returns true if the file name or slash-separated JAR entry names a {@code .class} file other
     * than a package descriptor ({@code package-info.class}) or module descriptor ({@code module-info.class}).
     * Callers apply their own {@code META-INF} rule.
     */
    public static boolean isCandidateClassFile(String name) {
        String fileName = name.substring(name.lastIndexOf('/') + 1);
        return fileName.endsWith(".class")
                && !fileName.equals("package-info.class") && !fileName.equals("module-info.class");
    }

    /**
     * Enumerates binary class names rooted at {@code codeRoot}, visiting only {@code subtree}.
     * Excludes package descriptors ({@code package-info.class}), module descriptors ({@code module-info.class}),
     * and entries under the root {@code META-INF} directory.
     * The caller closes the returned stream. Names are candidates only: for source-local discovery,
     * compare the resolved class's {@link #directoryOf(Class)} with {@code codeRoot}.
     */
    public static Stream<String> classNamesInDirectory(Path codeRoot, Path subtree) throws IOException {
        return Files.find(subtree, Integer.MAX_VALUE, (path, attrs) ->
                        attrs.isRegularFile() && isCandidateClassFile(path.getFileName().toString()))
                .map(codeRoot::relativize)
                .filter(path -> !path.startsWith("META-INF"))
                .map(path -> {
                    String relative = path.toString();
                    return relative.substring(0, relative.length() - ".class".length()).replace(File.separatorChar, '.');
                });
    }
}
