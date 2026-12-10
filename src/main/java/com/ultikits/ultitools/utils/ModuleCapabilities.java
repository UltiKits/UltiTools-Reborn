package com.ultikits.ultitools.utils;

import com.ultikits.ultitools.websocket.PanelResponderRegistry;
import org.jetbrains.annotations.ApiStatus;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The {@code modules:<id>@<X.Y.Z>} capability names an UltiCloud protocol v2 {@code hello} declares
 * for the modules and external plugins that answer {@code module.request}; internal, not for module use.
 *
 * <p>One name is produced per module owning at least one responder, and none for a module that owns
 * none — the gateway sends a module's request only to a plugin that declared that module's
 * capability (D-24, contract answer 11). The id is the module's UltiCloud identifier -- its
 * catalogue identifier, which is its {@code identify-string} lower-cased ({@link ModuleIds}), not its
 * {@code plugin.yml} name ({@link PanelResponderRegistry#moduleIdentifierOf(String)}; 22-26 fix round,
 * backend contract answer of 2026-10-27). A module whose identifier cannot be derived is skipped with
 * one WARNING rather than mangled into something the gateway would route wrongly. An external plugin uses
 * its normalized {@code plugin.yml} name instead of a catalogue identifier.</p>
 *
 * <p>The version is supplied by the caller from the module's own {@code plugin.yml} version and cut
 * to its first three numeric parts, so {@code 1.2.0-beta} becomes {@code 1.2.0}, {@code 2} becomes
 * {@code 2.0.0}, and a version with no digits at all becomes {@code 0.0.0}. The list is sorted by id
 * so repeated calls and repeated connections declare exactly the same names in the same order.</p>
 *
 * <p>The contract caps a {@code hello} at 64 capability names in total, which the framework's own
 * capabilities also draw from. This class never returns more than 64; the caller that adds the
 * framework's own capabilities keeps the combined list within the cap.</p>
 *
 * <p>{@code hello} also caps one capability name at 96 characters. A module name long enough to
 * push {@code modules:<id>@<version>} past that would make the whole {@code hello} schema-invalid,
 * and the gateway answers an invalid frame with a 4400 close — every panel feature down because of
 * one module's name. Such a module is skipped with one WARNING naming it, exactly like a name that
 * cannot form an identifier.</p>
 *
 * @since 6.3.1
 */
@ApiStatus.Internal
final class ModuleCapabilities {

    /** The contract's {@code capabilitiesMaxItems}; the framework's own names share this cap. */
    static final int MAX_NAMES = 64;
    /** The contract's {@code hello} limit on one capability name. */
    static final int MAX_CAPABILITY_LENGTH = 96;
    private static final String NAME_PREFIX = "modules:";
    private static final Pattern VERSION_CORE = Pattern.compile("[vV]?([0-9]+)(?:\\.([0-9]+))?(?:\\.([0-9]+))?");

    private static final Logger LOGGER = Logger.getLogger(ModuleCapabilities.class.getName());

    private ModuleCapabilities() {
    }

    /**
     * The capability names to declare for every module that currently owns a responder.
     *
     * @param registry            the registry holding module responders
     * @param moduleVersionByName the module's own plugin version by owner module name, as recorded
     *                            in its {@code plugin.yml}; a {@code null} result is treated as a
     *                            version with no digits
     * @return an unmodifiable list sorted by module id, at most {@link #MAX_NAMES} long; empty when
     *         no module owns a responder
     */
    static List<String> names(PanelResponderRegistry registry, Function<String, String> moduleVersionByName) {
        return names(registry, moduleVersionByName, Map.of(), LOGGER::warning);
    }

    private static List<String> names(PanelResponderRegistry registry, Function<String, String> moduleVersionByName,
                                      Map<?, ?> externalVersions, Consumer<String> warn) {
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(moduleVersionByName, "moduleVersionByName");
        Map<String, Declaration> namesById = new TreeMap<>();
        for (String owner : registry.ownerModules()) {
            String id = registry.moduleIdentifierOf(owner);
            String name = validatedName(owner, id, moduleVersionByName, externalVersions, warn);
            if (name == null) {
                continue;
            }
            Declaration first = namesById.putIfAbsent(id, new Declaration(owner, name));
            if (first != null && (externalVersions.containsKey(owner) || externalVersions.containsKey(first.owner()))) {
                warn.accept("UltiCloud: responder owner '" + owner + "' collides with '" + first.owner()
                        + "' on module identifier '" + id + "'; the hello keeps '" + first.owner() + "'.");
            }
        }
        List<String> names = new ArrayList<>();
        for (Declaration declaration : namesById.values()) {
            if (names.size() >= MAX_NAMES) {
                warn.accept("UltiCloud: only the first " + MAX_NAMES + " module capability names are declared;"
                        + " the protocol accepts no more in one hello.");
                break;
            }
            names.add(declaration.name());
        }
        return Collections.unmodifiableList(names);
    }

    private static String validatedName(String owner, String id, Function<String, String> moduleVersionByName,
                                        Map<?, ?> externalVersions, Consumer<String> warn) {
        if (id == null) {
            warn.accept("UltiCloud: module '" + owner + "' cannot form a protocol module identifier;"
                    + " its responders are not declared to the panel.");
            return null;
        }
        String pluginVersion = moduleVersionByName.apply(owner);
        if (pluginVersion == null && externalVersions.get(owner) instanceof String externalVersion) {
            pluginVersion = externalVersion;
        }
        String name = NAME_PREFIX + id + "@" + version(pluginVersion);
        if (name.length() > MAX_CAPABILITY_LENGTH) {
            warn.accept("UltiCloud: capability name for module '" + owner + "' exceeds the protocol's "
                    + MAX_CAPABILITY_LENGTH + "-character limit; its responders are not declared to the panel.");
            return null;
        }
        if (!ContractPrimitives.CAPABILITY.matcher(name).matches() || !ContractPrimitives.isModuleCapability(name)) {
            warn.accept("UltiCloud: capability name for module '" + owner + "' is not contract-valid"
                    + " and was not declared.");
            return null;
        }
        return name;
    }

    private record Declaration(String owner, String name) {
    }

    static final class WarningTracker {
        private final AtomicReference<Set<String>> active = new AtomicReference<>(Set.of());

        List<String> names(PanelResponderRegistry registry, Function<String, String> moduleVersionByName,
                           Map<?, ?> externalVersions) {
            Set<String> warnings = new LinkedHashSet<>();
            List<String> names = ModuleCapabilities.names(registry, moduleVersionByName, externalVersions, warnings::add);
            Set<String> previous = active.getAndSet(warnings);
            warnings.stream().filter(warning -> !previous.contains(warning)).forEach(LOGGER::warning);
            return names;
        }
    }

    /**
     * The leading dotted numeric parts of a plugin version after an optional {@code v} prefix,
     * padded with zeros to a full {@code X.Y.Z}. Leading zeros inside a part are dropped, so
     * {@code 01.2} is {@code 1.2.0}: the contract's semver core forbids them.
     */
    static String version(String pluginVersion) {
        String[] parts = new String[3];
        if (pluginVersion != null) {
            Matcher matcher = VERSION_CORE.matcher(pluginVersion);
            if (matcher.lookingAt()) {
                for (int index = 0; index < parts.length; index++) {
                    String part = matcher.group(index + 1);
                    if (part != null) {
                        parts[index] = withoutLeadingZeros(part);
                    }
                }
            }
        }
        StringBuilder version = new StringBuilder();
        for (int index = 0; index < parts.length; index++) {
            if (index > 0) {
                version.append('.');
            }
            version.append(parts[index] == null ? "0" : parts[index]);
        }
        return version.toString();
    }

    private static String withoutLeadingZeros(String digits) {
        int start = 0;
        while (start < digits.length() - 1 && digits.charAt(start) == '0') {
            start++;
        }
        return digits.substring(start);
    }
}
