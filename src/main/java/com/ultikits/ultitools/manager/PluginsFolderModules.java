package com.ultikits.ultitools.manager;

import static com.ultikits.ultitools.manager.StartProblems.why;
import static com.ultikits.ultitools.text.Arg.string;

import java.io.File;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.logging.Level;

import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.PluginDependency;
import com.ultikits.ultitools.api.ModulePlugin;
import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import com.ultikits.ultitools.utils.ClassLoaderUtils;
import com.ultikits.ultitools.utils.ModuleFileTransactions;
import com.ultikits.ultitools.utils.ModuleNames;
import com.ultikits.ultitools.utils.PluginYmlReader;

/** The modules whose JAR the server loaded from {@code plugins/}, through a {@link ModulePlugin}. */
final class PluginsFolderModules {
    private record Running(UltiToolsPlugin module, File jar) { }

    private final Map<JavaPlugin, Running> running = new ConcurrentHashMap<>();
    private final PluginManager manager;

    PluginsFolderModules(PluginManager manager) {
        this.manager = manager;
    }

    boolean start(JavaPlugin plugin, File jar) {
        ClassLoader loader = plugin.getClass().getClassLoader();
        var attempt = StartProblems.<Class<? extends UltiToolsPlugin>>attempt(() -> admit(jar, loader));
        Class<? extends UltiToolsPlugin> type = attempt.result();
        if (type == null) {
            manager.startProblems.jarFailed(jar, descriptor(jar), attempt.refusal());
            return false;
        }
        if (!PluginManager.moduleRegistration().register(manager, type, loader, jar)) {
            return false;
        }
        manager.pluginList.stream().filter(module -> module.getClass() == type).findFirst()
                .ifPresent(module -> running.put(plugin, new Running(module, jar)));
        List<File> failed = manager.moduleJarIndex.jarsDeclaring(type.getName());
        if (!failed.isEmpty()) {
            var descriptor = descriptor(jar);
            Bukkit.getLogger().log(Level.WARNING, "[UltiTools-API] " + FrameworkMessages.plain(ManagerKeys.MODULE_IN_PLUGINS_INSTEAD_OF_FAILED,
                    string("module", String.valueOf(descriptor.getName())), string("version", String.valueOf(descriptor.getVersion())),
                    string("file", jar.getAbsolutePath()),
                    string("failed_files", String.join(", ", failed.stream().map(File::getAbsolutePath).toList()))));
        }
        return true;
    }

    void stop(JavaPlugin plugin) {
        Running stopped = running.remove(plugin);
        // UltiTools unloads every module itself when it stops first.
        if (stopped != null && ModuleLifecycle.isStillListed(manager, stopped.module())) {
            manager.unregister(stopped.module());
        }
    }

    /** The JAR in {@code plugins/} this module runs from, or {@code null} for a module from the modules folder. */
    @Nullable File jarOf(UltiToolsPlugin module) {
        return running.values().stream().filter(entry -> entry.module() == module).map(Running::jar).findFirst().orElse(null);
    }

    private PluginYmlReader.PluginYmlInfo descriptor(File jar) {
        return manager.moduleJarAdmission.inspect(jar).getMetadata();
    }

    private @Nullable Class<? extends UltiToolsPlugin> admit(File jar, ClassLoader loader) {
        var descriptor = descriptor(jar);
        String name = String.valueOf(descriptor.getName());
        for (UltiToolsPlugin other : manager.pluginList) {
            if (ModuleRegistration.registrationMainClass(other).equals(descriptor.getMain())) {
                return refuse(ErrorCode.MODULE_DUPLICATE_COPY, FrameworkMessages.plain(ManagerKeys.MODULE_IN_PLUGINS_DUPLICATE,
                        string("module", name), string("running_version", String.valueOf(other.getVersion())),
                        string("running_file", fileOf(other)), string("version", String.valueOf(descriptor.getVersion())),
                        string("file", jar.getAbsolutePath())));
            }
        }
        if (descriptor.getBootstrapper() != null) {
            return refuse(ErrorCode.MODULE_BOOTSTRAP_FAILED, FrameworkMessages.plain(ManagerKeys.MODULE_IN_PLUGINS_BOOTSTRAPPER,
                    string("module", name), string("file", jar.getAbsolutePath()), string("folder", modulesFolder())));
        }
        // A throwaway index: /upm uninstall deletes the files the manager's own index names.
        Class<? extends UltiToolsPlugin> type = manager.loadPluginMainClass(jar, new ModuleJarIndex(),
                main -> ClassLoaderUtils.loadClass(main, loader));
        return type != null && reachesDependencies(name, type, loader) ? type : null;
    }

    private boolean reachesDependencies(String name, Class<?> type, ClassLoader loader) {
        PluginDependency declared = type.getAnnotation(PluginDependency.class);
        if (declared == null) {
            return true;
        }
        for (String required : declared.depends()) {
            UltiToolsPlugin module = running(required);
            if (module == null) {
                refuse(ErrorCode.PLUGIN_DEPENDENCY_ERROR, FrameworkMessages.plain(ManagerKeys.MODULE_IN_PLUGINS_DEPENDENCY_MISSING,
                        string("module", name), string("dependency", required)));
                return false;
            }
            if (!reaches(loader, module)) {
                refuse(ErrorCode.PLUGIN_DEPENDENCY_ERROR, FrameworkMessages.plain(ManagerKeys.MODULE_IN_PLUGINS_DEPENDENCY_UNREACHABLE,
                        string("module", name), string("dependency", required), string("file", fileOf(module))));
                return false;
            }
        }
        for (String optional : declared.softDepends()) {
            UltiToolsPlugin module = running(optional);
            if (module != null && !reaches(loader, module)) {
                Bukkit.getLogger().log(Level.WARNING, new Diagnostic(ErrorCode.PLUGIN_DEPENDENCY_ERROR,
                        FrameworkMessages.plain(ManagerKeys.MODULE_IN_PLUGINS_SOFT_DEPENDENCY_UNREACHABLE,
                                string("module", name), string("dependency", optional), string("file", fileOf(module)))).render());
            }
        }
        return true;
    }

    private static boolean reaches(ClassLoader loader, UltiToolsPlugin module) {
        try {
            return loader.loadClass(module.getClass().getName()) == module.getClass();
        } catch (ClassNotFoundException | LinkageError unreachable) {
            return false;
        }
    }

    private @Nullable UltiToolsPlugin running(String declaredName) {
        return manager.pluginList.stream().filter(module -> declaredName.equals(module.getClass().getSimpleName())
                || declaredName.equals(module.getPluginName())).findFirst().orElse(null);
    }

    /** What to add when a module in the modules folder requires a module that is in {@code plugins/}; empty otherwise. */
    static String hintForMissing(String declaredName) {
        File jar = find(descriptor -> {
            String main = String.valueOf(descriptor.getMain());
            return declaredName.equals(descriptor.getName())
                    || declaredName.equals(main.substring(Math.max(main.lastIndexOf('.'), main.lastIndexOf('$')) + 1));
        });
        return jar == null ? "" : " " + FrameworkMessages.plain(ManagerKeys.MODULE_IN_PLUGINS_NEEDED_BY_FOLDER_MODULE,
                string("dependency", declaredName), string("file", jar.getAbsolutePath()), string("folder", modulesFolder()));
    }

    static @Nullable File find(String identifier, String name) {
        return find(descriptor -> {
            String declared = ModuleNames.normalize(descriptor.getIdentifyString());
            return declared == null ? name.equals(descriptor.getName()) : declared.equals(identifier);
        });
    }

    private static @Nullable File find(Predicate<PluginYmlReader.PluginYmlInfo> wanted) {
        return Bukkit.getServer() == null ? null : Arrays.stream(Bukkit.getPluginManager().getPlugins())
                .filter(ModulePlugin.class::isInstance).map(plugin -> ModuleEntityDiscovery.resolveOwnJarFile(plugin.getClass()))
                .filter(jar -> jar != null && wanted.test(PluginYmlReader.readFromJarFile(jar))).findFirst().orElse(null);
    }

    private static String fileOf(UltiToolsPlugin module) {
        File jar = ModuleEntityDiscovery.resolveOwnJarFile(module.getClass());
        return jar == null ? module.getClass().getName() : jar.getAbsolutePath();
    }

    private static String modulesFolder() {
        return ModuleFileTransactions.modulesFolder(UltiTools.getInstance().getDataFolder()).getAbsolutePath();
    }

    /** The message already tells what to do, so the general advice of the code is left out. */
    private static <T> @Nullable T refuse(ErrorCode code, String message) {
        Bukkit.getLogger().log(Level.WARNING, why(new Diagnostic(code, message)).headline());
        return null;
    }
}
