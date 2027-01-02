package com.ultikits.ultitools.utils;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;

import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;

/** Finds the loaded modules that the argument of an {@code /upm} command names. */
@ApiStatus.Internal
public final class ModuleNames {
    private ModuleNames() {
    }

    /** The loaded modules the argument names; case is ignored only if nothing matches exactly. */
    public static List<UltiToolsPlugin> find(String requested, List<UltiToolsPlugin> modules) {
        List<UltiToolsPlugin> found = exact(requested, modules);
        return !found.isEmpty() ? found : spellings(requested, modules, ModuleNames::declaredName).stream()
                .flatMap(name -> exact(name, modules).stream()).distinct().toList();
    }

    /** The name and the identifier of each of these modules, as a reply lists them. */
    public static List<String> labels(List<UltiToolsPlugin> modules) {
        return modules.stream().map(module -> identifierOf(module) == null
                ? module.getPluginName() : module.getPluginName() + " / " + module.getIdentifyString()).distinct().toList();
    }

    static List<UltiToolsPlugin> exact(String requested, List<UltiToolsPlugin> modules) {
        return exact(requested, modules, ModuleNames::declaredName);
    }

    private static String declaredName(UltiToolsPlugin module) {
        return PluginYmlReader.read(module.getClass()).getName();
    }

    /**
     * The first of these that any module matches: its runtime name, the name its JAR declares, its identifier.
     * Only the identifier ignores case.
     */
    static List<UltiToolsPlugin> exact(String requested, Collection<UltiToolsPlugin> modules,
                                       Function<UltiToolsPlugin, String> declaredName) {
        String identifier = normalize(requested);
        List<Function<UltiToolsPlugin, Boolean>> tests = List.of(
                module -> requested.equals(module.getPluginName()),
                module -> requested.equals(declaredName.apply(module)),
                module -> identifier != null && identifier.equals(identifierOf(module)));
        return tests.stream().map(test -> modules.stream().filter(test::apply).toList())
                .filter(found -> !found.isEmpty()).findFirst().orElse(List.of());
    }

    /** The names that differ from the argument only in case, for an argument that matches nothing exactly. */
    static Set<String> spellings(String requested, Collection<UltiToolsPlugin> modules,
                                 Function<UltiToolsPlugin, String> declaredName) {
        var names = new TreeSet<String>();
        for (UltiToolsPlugin module : modules) {
            if (requested.equalsIgnoreCase(module.getPluginName())) {
                names.add(module.getPluginName());
            } else if (requested.equalsIgnoreCase(declaredName.apply(module))) {
                names.add(declaredName.apply(module));
            }
        }
        return names;
    }

    /**
     * Whether a JAR holds the module with these properties, as far as two copies must not run together. One of them
     * is enough: versions of a module can have different main classes, and modules with one name share their files.
     *
     * @param main       the module's main class, or {@code null} if it is not known
     * @param name       the module's name
     * @param identifier the module's identifier as written, or {@code null}
     */
    public static boolean isSameModule(PluginYmlReader.PluginYmlInfo jar, @Nullable String main, @Nullable String name,
                                       @Nullable String identifier) {
        String normalized = normalize(identifier);
        return main != null && main.equals(jar.getMain()) || name != null && name.equalsIgnoreCase(jar.getName())
                || normalized != null && normalized.equals(normalize(jar.getIdentifyString()));
    }

    static String identifierOf(UltiToolsPlugin module) {
        return normalize(module.getIdentifyString());
    }

    /** An identifier without surrounding space and in lower case, or {@code null} if nothing is left. */
    public static String normalize(String identifier) {
        String normalized = identifier == null ? "" : identifier.trim().toLowerCase(Locale.ROOT);
        return normalized.isEmpty() ? null : normalized;
    }
}
