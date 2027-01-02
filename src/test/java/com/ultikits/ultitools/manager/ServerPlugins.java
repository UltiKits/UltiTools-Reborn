package com.ultikits.ultitools.manager;

import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.ModuleClassLoader;
import io.papermc.paper.plugin.configuration.PluginMeta;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.bukkit.Bukkit;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.plugin.java.JavaPlugin;
import org.mockbukkit.mockbukkit.MockBukkit;

/** Plugins that are not modules, each with a JAR and a class loader of its own, on the mocked server. */
final class ServerPlugins {
    private ServerPlugins() { }

    /** @return the class loader of the new plugin */
    static ClassLoader add(Path folder, String name, Map<String, byte[]> classes, String... dependencies) throws Exception {
        String type = "org.example." + name.toLowerCase(Locale.ROOT) + "." + name;
        var files = new TreeMap<>(classes);
        files.putAll(NewerServer.compile(folder, "package " + type.substring(0, type.lastIndexOf('.')) + "; public class " + name
                + " extends " + JavaPlugin.class.getName() + " { }"));
        Path jar = folder.resolve(name + "-plugin.jar");
        write(jar, files);
        var loader = new URLClassLoader(new URL[]{jar.toUri().toURL()}, ServerPlugins.class.getClassLoader());
        var plugin = (JavaPlugin) mock(loader.loadClass(type));
        PluginMeta meta = mock(PluginMeta.class);
        when(meta.getPluginDependencies()).thenReturn(List.of(dependencies));
        doReturn(name).when(plugin).getName();
        doReturn(meta).when(plugin).getPluginMeta();
        doReturn(new PluginDescriptionFile(name, "1.0", type)).when(plugin).getDescription();
        MockBukkit.getMock().getPluginManager().registerLoadedPlugin(plugin);
        return loader;
    }

    private static void write(Path jar, Map<String, byte[]> files) throws IOException {
        try (var out = new JarOutputStream(Files.newOutputStream(jar))) {
            for (var file : files.entrySet()) {
                out.putNextEntry(new JarEntry(file.getKey()));
                out.write(file.getValue());
            }
        }
    }

    /** Gives the modules the classes of the plugins they declare, as UltiTools does when it is enabled. */
    @SuppressWarnings("PMD.AvoidAccessibilityAlteration") // UltiTools calls it from the package of the loader.
    static void join(ModuleClassLoader loader, ModuleJarAdmission admission) throws Exception {
        var join = ModuleClassLoader.class.getDeclaredMethod("addDeclaredDependencies", ModuleJarAdmission.class, Function.class);
        join.setAccessible(true);
        Function<String, ClassLoader> find = name -> {
            var plugin = Bukkit.getPluginManager().getPlugin(name);
            return plugin == null ? null : plugin.getClass().getClassLoader();
        };
        join.invoke(loader, admission, find);
    }
}
