package com.ultikits.ultitools.utils;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;

import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.exceptions.PluginModuleException;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** Selects the descriptor and resource root for a module defined in a class directory. */
@ApiStatus.Internal
public final class DirectoryModuleDescriptor {
    private static final String DESCRIPTOR = "plugin.yml";

    private DirectoryModuleDescriptor() {
    }

    /**
     * Finds the co-located descriptor, or a unique classpath file declaring this module as {@code main:}.
     *
     * @param moduleClass the module's entry class
     * @param classes the directory defining that class
     * @return the selected descriptor, or null if none matches
     * @throws IOException if the class loader cannot enumerate descriptors
     * @throws PluginModuleException if more than one split descriptor matches
     * @since 7.5.0
     */
    public static @Nullable Path find(Class<?> moduleClass, Path classes) throws IOException {
        return find(moduleClass, classes, DESCRIPTOR);
    }

    /** Applies the search of {@link #find(Class, Path)} to another descriptor name, such as {@code paper-plugin.yml}. */
    public static @Nullable Path find(Class<?> moduleClass, Path classes, String descriptorName) throws IOException {
        Path descriptor = classes.resolve(descriptorName);
        if (!Files.notExists(descriptor)) {
            return descriptor;
        }

        String main = moduleClass.getName();
        var resources = moduleClass.getClassLoader().getResources(descriptorName);
        Path match = null;
        while (resources.hasMoreElements()) {
            var resource = resources.nextElement();
            if (!"file".equals(resource.getProtocol())) {
                continue;
            }
            Path candidate = CodeSourceLocations.toFile(resource).toPath();
            if (!declaresModuleMain(candidate, main)) {
                continue;
            }
            if (match != null) {
                throw new PluginModuleException(ErrorCode.PLUGIN_LOAD_FAILED,
                        "Multiple file-based " + descriptorName + " descriptors declare module class '" + main + "' as 'main:'.");
            }
            match = candidate;
        }
        return match;
    }

    /**
     * Requires the same descriptor for construction and bundled resource extraction.
     *
     * @param moduleClass the module's entry class
     * @param classes the directory defining that class
     * @return the selected descriptor
     * @throws IOException if the class loader cannot enumerate descriptors
     * @throws PluginModuleException if no unique descriptor is available
     * @since 7.5.0
     */
    public static Path require(Class<?> moduleClass, Path classes) throws IOException {
        Path descriptor = find(moduleClass, classes);
        if (descriptor == null) {
            throw new PluginModuleException(ErrorCode.PLUGIN_LOAD_FAILED,
                    "No matching file-based plugin.yml for module class '" + moduleClass.getName()
                            + "'; cannot read the module name. Declare this class as 'main:' in one descriptor.");
        }
        return descriptor;
    }

    private static boolean declaresModuleMain(Path candidate, String moduleClass) {
        if (!Files.isRegularFile(candidate)) {
            return false;
        }
        try (var reader = new InputStreamReader(Files.newInputStream(candidate))) {
            YamlConfiguration configuration = new YamlConfiguration();
            configuration.load(reader);
            return moduleClass.equals(configuration.getString("main"));
        } catch (IOException | InvalidConfigurationException ignored) {
            return false;
        }
    }
}
