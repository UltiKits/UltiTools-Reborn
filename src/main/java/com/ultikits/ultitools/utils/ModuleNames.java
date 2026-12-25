package com.ultikits.ultitools.utils;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;

import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;

/** Finds the loaded modules that the argument of an {@code /upm} command names. */
@ApiStatus.Internal
public final class ModuleNames {
    private ModuleNames() {
    }

    /**
     * The first of these that any module matches: its runtime name, the name its JAR declares, its identifier.
     * Only the identifier ignores case.
     */
    static List<UltiToolsPlugin> exact(String requested, Collection<UltiToolsPlugin> modules,
                                       Function<UltiToolsPlugin, String> declaredName) {
        String identifier = PluginInstallUtils.normalizeIdentifyString(requested);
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

    static String identifierOf(UltiToolsPlugin module) {
        return PluginInstallUtils.normalizeIdentifyString(module.getIdentifyString());
    }
}
