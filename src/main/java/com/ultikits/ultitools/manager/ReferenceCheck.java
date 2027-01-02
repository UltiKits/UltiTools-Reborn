package com.ultikits.ultitools.manager;

import static com.ultikits.ultitools.text.Arg.number;
import static com.ultikits.ultitools.text.Arg.string;
import static com.ultikits.ultitools.text.Arg.text;

import com.google.common.collect.MapMaker;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.compat.BackgroundThreads;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import io.papermc.paper.plugin.configuration.PluginMeta;
import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.logging.Level;
import java.util.stream.Stream;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

/** Warns about each running module that uses something this server does not have, without making the start wait for it. */
final class ReferenceCheck {
    private static final int EXAMPLES = 3;

    private final Map<UltiToolsPlugin, Text> found = new MapMaker().weakKeys().makeMap();
    private final PluginManager manager;
    private final Executor background;

    ReferenceCheck(PluginManager manager) {
        this(manager, task -> BackgroundThreads.named("UltiTools module check").start(task));
    }

    ReferenceCheck(PluginManager manager, Executor background) {
        this.manager = manager;
        this.background = background;
    }

    /** @param plugins the names of the plugins whose classes these modules can use */
    void start(List<UltiToolsPlugin> modules, Collection<String> plugins) {
        if (modules.isEmpty()) {
            return;
        }
        try {
            List<ClassLoader> others = loadersOf(plugins);
            background.execute(() -> {
                var references = new ModuleReferences(others);
                modules.forEach(module -> check(module, references));
            });
        } catch (RuntimeException | Error failure) { // NOPMD - also when no thread is left
            ignore(failure);
        }
    }

    /** The loaders of these plugins and of those that they depend on themselves, because a class can come from there too. */
    private static List<ClassLoader> loadersOf(Collection<String> plugins) {
        var names = new ArrayList<>(plugins);
        Set<ClassLoader> loaders = new LinkedHashSet<>();
        for (int i = 0; i < names.size(); i++) {
            Plugin plugin = Bukkit.getPluginManager().getPlugin(names.get(i));
            if (plugin != null) {
                loaders.add(plugin.getClass().getClassLoader());
                PluginMeta meta = plugin.getPluginMeta();
                Stream.concat(meta.getPluginDependencies().stream(), meta.getPluginSoftDependencies().stream())
                        .filter(name -> !names.contains(name)).distinct().forEach(names::add);
            }
        }
        return List.copyOf(loaders);
    }

    /** What the log said about this module, or {@code null}. */
    @Nullable Text of(UltiToolsPlugin module) {
        return found.get(module);
    }

    private void check(UltiToolsPlugin module, ModuleReferences references) {
        try {
            File jar = ModuleEntityDiscovery.resolveOwnJarFile(module.getClass());
            var missing = jar == null ? null : references.missing(jar, module.getClass().getName(), module.getClass().getClassLoader());
            if (missing != null && ModuleLifecycle.isStillListed(manager, module)) {
                Text warning = describe(module, missing);
                found.put(module, warning);
                Bukkit.getLogger().log(Level.WARNING, "[UltiTools-API] " + FrameworkMessages.plain(warning));
            }
        } catch (Exception | Error failure) { // NOPMD - a module runs just as well without this check
            ignore(failure);
        }
    }

    private static void ignore(Throwable failure) {
        Bukkit.getLogger().log(Level.FINE, "[UltiTools-API] Could not check what a module uses", failure);
    }

    private static Text describe(UltiToolsPlugin module, ModuleReferences.Missing missing) {
        List<String> names = missing.names();
        return Text.of(ManagerKeys.MODULE_MISSING_ON_SERVER, string("module", module.getPluginName()),
                string("version", String.valueOf(module.getVersion())), number("count", names.size()),
                string("server", server()), string("ultitools", UltiTools.getInstance().getDescription().getVersion()),
                string("examples", String.join(", ", names.stream().distinct().limit(EXAMPLES).toList())
                        + (names.size() > EXAMPLES ? ", ..." : "")),
                text("built_with", missing.builtWith() == null ? Text.plain("")
                        : Text.of(ManagerKeys.MODULE_MISSING_BUILT_WITH, string("version", missing.builtWith()))),
                text("advice", missing.server() ? advice() : Text.of(ManagerKeys.MODULE_MISSING_ADVICE_ULTITOOLS)));
    }

    /** What to do about a module or plugin that needs something this server does not have. */
    static Text advice() {
        return Text.of(ManagerKeys.MODULE_MISSING_ADVICE, string("server", server()));
    }

    private static String server() {
        return Bukkit.getName() + " " + Bukkit.getMinecraftVersion();
    }
}
