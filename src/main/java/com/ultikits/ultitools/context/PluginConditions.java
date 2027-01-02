package com.ultikits.ultitools.context;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.bukkit.Bukkit;
import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.annotations.ConditionalOnPlugin;
import com.ultikits.ultitools.compat.ClassBytes;

/**
 * Reads {@link ConditionalOnPlugin} from class files, so a scan can skip a class before the JVM tries
 * to resolve the missing plugin's types.
 * <p>
 * A class also needs the plugins of its superclass and of its enclosing class: it cannot load without
 * the first, and the second is what an author annotates to cover its anonymous and member classes.
 * Create one instance per scan. It keeps names only, never {@code Class} objects, and is discarded
 * with the scan, so it needs no invalidation and cannot hold a module's class loader.
 */
@ApiStatus.Internal
public final class PluginConditions {
    private static final String DESCRIPTOR = ConditionalOnPlugin.class.descriptorString();

    private final ClassLoader loader;
    private final Map<String, Set<String>> requiredByClass = new HashMap<>();

    /** @param loader the loader that the scan uses, so the bytes read here are those it would define */
    public PluginConditions(ClassLoader loader) {
        this.loader = loader;
    }

    /**
     * @param className a binary class name
     * @return the required plugins that are not installed; empty if the scan can load the class
     */
    public List<String> missingPlugins(String className) {
        Set<String> required = requiredPlugins(className.replace('.', '/'));
        if (required.isEmpty()) {
            return List.of();
        }
        var plugins = Bukkit.getPluginManager();
        return required.stream().filter(name -> plugins.getPlugin(name) == null).toList();
    }

    private Set<String> requiredPlugins(String internalName) {
        Set<String> known = requiredByClass.get(internalName);
        if (known != null) {
            return known;
        }
        // Stops the recursion on a malformed class that names itself as its own parent.
        requiredByClass.put(internalName, Set.of());
        Set<String> required = new LinkedHashSet<>();
        ClassBytes.Declaration declared = read(internalName);
        if (declared != null) {
            required.addAll(declared.texts(DESCRIPTOR));
            for (String parent : declared.parents()) {
                required.addAll(requiredPlugins(parent));
            }
        }
        requiredByClass.put(internalName, required);
        return required;
    }

    /** Returns null for a class that cannot be read here; the scan then loads it and reports any failure. */
    private ClassBytes.Declaration read(String internalName) {
        if (internalName.startsWith("java/")) {
            return null;
        }
        try (InputStream input = loader.getResourceAsStream(internalName + ".class")) {
            return input == null ? null : ClassBytes.declaration(input.readAllBytes());
        } catch (IOException | RuntimeException unreadable) {
            // For example a SecurityException from a signed JAR with a changed entry, or a class file the JVM may
            // still accept.
            return null;
        }
    }
}
