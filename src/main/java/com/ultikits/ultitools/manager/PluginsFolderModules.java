package com.ultikits.ultitools.manager;

import static com.ultikits.ultitools.text.Arg.string;

import java.io.File;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.stream.Stream;

import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.PluginDependency;
import com.ultikits.ultitools.api.ModulePlugin;
import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import com.ultikits.ultitools.utils.ClassLoaderUtils;
import com.ultikits.ultitools.utils.ModuleFileTransactions;
import com.ultikits.ultitools.utils.ModuleNames;
import com.ultikits.ultitools.utils.PluginYmlReader;

import io.papermc.paper.plugin.configuration.PluginMeta;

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
        var descriptor = descriptor(jar);
        warnAboutPaperDescriptor(plugin, descriptor, jar);
        if (!PluginManager.moduleRegistration().register(manager, type, loader, jar)) {
            return false;
        }
        manager.pluginList.stream().filter(module -> module.getClass() == type).findFirst()
                .ifPresent(module -> {
                    running.put(plugin, new Running(module, jar));
                    PluginMeta server = plugin.getPluginMeta();
                    manager.referenceCheck.start(List.of(module), Stream.concat(server.getPluginDependencies().stream(),
                            server.getPluginSoftDependencies().stream()).toList());
                });
        if (!plugin.isEnabled()) {
            // The module disabled its own plugin while it started, before stop could find it.
            stop(plugin);
            return false;
        }
        // None of these runs, or this copy would have been refused.
        List<File> failed = manager.moduleJarIndex.jars().stream().filter(other -> ModuleNames.isSameModule(descriptor(other),
                descriptor.getMain(), descriptor.getName(), descriptor.getIdentifyString())).toList();
        if (!failed.isEmpty()) {
            warn(FrameworkMessages.plain(ManagerKeys.MODULE_IN_PLUGINS_INSTEAD_OF_FAILED,
                    string("module", String.valueOf(descriptor.getName())), string("version", String.valueOf(descriptor.getVersion())),
                    string("file", jar.getAbsolutePath()),
                    string("failed_files", String.join(", ", failed.stream().map(File::getAbsolutePath).toList()))));
        }
        return true;
    }

    /** The module follows its own plugin.yml, the server follows paper-plugin.yml: says where the two disagree. */
    private static void warnAboutPaperDescriptor(JavaPlugin plugin, PluginYmlReader.PluginYmlInfo module, File jar) {
        PluginMeta server = plugin.getPluginMeta();
        String name = String.valueOf(module.getName());
        // The server does not accept every name that a module can have.
        boolean otherName = name.matches("[\\w .-]+") && !name.replace(' ', '_').equals(server.getName().replace(' ', '_'));
        if (otherName || module.getVersion() != null && !module.getVersion().equals(server.getVersion())) {
            warn(FrameworkMessages.plain(ManagerKeys.MODULE_IN_PLUGINS_DESCRIPTORS_DIFFER, string("file", jar.getAbsolutePath()),
                    string("module", name), string("version", String.valueOf(module.getVersion())),
                    string("paper_name", server.getName()), string("paper_version", server.getVersion())));
        }
        Stream.concat(module.getDepend().stream(), module.getSoftDepend().stream()).distinct()
                .filter(used -> !server.getPluginDependencies().contains(used) && !server.getPluginSoftDependencies().contains(used))
                .filter(used -> plugin.getServer().getPluginManager().getPlugin(used) != null)
                .forEach(used -> warn(FrameworkMessages.plain(ManagerKeys.MODULE_IN_PLUGINS_PLUGIN_NOT_LISTED,
                        string("module", name), string("plugin", used))));
    }

    void stop(JavaPlugin plugin) {
        Running stopped = running.get(plugin);
        try {
            // UltiTools unloads every module itself when it stops first.
            if (stopped != null && ModuleLifecycle.isStillListed(manager, stopped.module())) {
                manager.unregister(stopped.module());
            }
        } finally {
            running.remove(plugin);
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
            if (ModuleNames.isSameModule(descriptor, ModuleRegistration.registrationMainClass(other), other.getPluginName(),
                    other.getIdentifyString())) {
                return refuse(ErrorCode.MODULE_DUPLICATE_COPY, FrameworkMessages.plain(ManagerKeys.MODULE_IN_PLUGINS_DUPLICATE,
                        string("module", name), string("running_version", String.valueOf(other.getVersion())),
                        string("running_file", fileOf(other)), string("version", String.valueOf(descriptor.getVersion())),
                        string("file", jar.getAbsolutePath())), null);
            }
        }
        if (descriptor.getBootstrapper() != null) {
            return refuse(ErrorCode.MODULE_BOOTSTRAP_FAILED, FrameworkMessages.plain(ManagerKeys.MODULE_IN_PLUGINS_BOOTSTRAPPER,
                    string("module", name), string("file", jar.getAbsolutePath()), string("folder", modulesFolder())),
                    StartProblems.adviceAbove());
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
                File installed = inPlugins(required);
                boolean later = installed != null && !manager.startProblems.hasFailed(installed);
                refuse(ErrorCode.PLUGIN_DEPENDENCY_ERROR, FrameworkMessages.plain(later
                                ? ManagerKeys.MODULE_IN_PLUGINS_DEPENDENCY_NOT_YET : ManagerKeys.MODULE_IN_PLUGINS_DEPENDENCY_MISSING,
                        string("module", name), string("dependency", required)), later ? StartProblems.adviceAbove() : null);
                return false;
            }
            if (!reaches(loader, module)) {
                refuse(ErrorCode.PLUGIN_DEPENDENCY_ERROR, FrameworkMessages.plain(ManagerKeys.MODULE_IN_PLUGINS_DEPENDENCY_UNREACHABLE,
                        string("module", name), string("dependency", required), string("file", fileOf(module))),
                        StartProblems.adviceAbove());
                return false;
            }
        }
        for (String optional : declared.softDepends()) {
            UltiToolsPlugin module = running(optional);
            File notStarted = module == null ? inPlugins(optional) : null;
            if (notStarted != null) {
                Bukkit.getLogger().log(Level.WARNING, new Diagnostic(ErrorCode.PLUGIN_DEPENDENCY_ERROR,
                        FrameworkMessages.plain(ManagerKeys.MODULE_IN_PLUGINS_SOFT_DEPENDENCY_NOT_STARTED,
                                string("module", name), string("dependency", optional),
                                string("file", notStarted.getAbsolutePath()))).render());
            } else if (module != null && !reaches(loader, module)) {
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
        File jar = inPlugins(declaredName);
        return jar == null ? "" : " " + FrameworkMessages.plain(ManagerKeys.MODULE_IN_PLUGINS_NEEDED_BY_FOLDER_MODULE,
                string("dependency", declaredName), string("file", jar.getAbsolutePath()), string("folder", modulesFolder()));
    }

    /** The file in {@code plugins/} of a module that another one names as a dependency, whether or not it started. */
    private static @Nullable File inPlugins(String declaredName) {
        return find(descriptor -> {
            String main = String.valueOf(descriptor.getMain());
            return declaredName.equals(descriptor.getName())
                    || declaredName.equals(main.substring(Math.max(main.lastIndexOf('.'), main.lastIndexOf('$')) + 1));
        });
    }

    static @Nullable File find(String identifier, String name) {
        return find(descriptor -> ModuleNames.isSameModule(descriptor, null, name, identifier));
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

    private static void warn(String message) {
        Bukkit.getLogger().log(Level.WARNING, "[UltiTools-API] " + message);
    }

    /**
     * The message already tells what to do, so the log leaves out the general advice of the code.
     *
     * @param advice what the list of problems says below the message, or {@code null} for the general advice
     */
    private static <T> @Nullable T refuse(ErrorCode code, String message, @Nullable Text advice) {
        var refusal = new Diagnostic(code, message);
        StartProblems.remember(new StartProblems.Refusal(refusal, null, advice));
        Bukkit.getLogger().log(Level.WARNING, refusal.headline());
        return null;
    }
}
