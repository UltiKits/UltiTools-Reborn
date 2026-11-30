package com.ultikits.ultitools.testkit.internal;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.CREATE_NEW;
import static java.nio.file.StandardOpenOption.WRITE;

import com.google.common.reflect.TypeToken;
import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.config.convert.ConversionException;
import com.ultikits.ultitools.config.convert.ConverterRegistry;
import com.ultikits.ultitools.config.document.ConfigDocument;
import com.ultikits.ultitools.config.document.ConfigParseException;
import com.ultikits.ultitools.testkit.config.ConfigOverride;

/** Prepares test-owned YAML before the real framework binds and validates module configuration. */
final class ConfigOverrides {
    private ConfigOverrides() {
    }

    /** Reads bundled defaults without modifying them; only creates new files in the fresh mock plugin data folder. */
    static void stage(Path dataFolder, Map<Class<? extends UltiToolsPlugin>, ModuleDefaults> modules,
                      List<ConfigOverride> overrides) {
        Map<Path, PendingFile> pending = new LinkedHashMap<>();
        for (ConfigOverride override : overrides) {
            ModuleDefaults module = modules.get(override.module());
            if (module == null) {
                throw badKey(override, "The module is not in @UltiToolsTest.");
            }
            Path moduleName = relativePath(override, module.name());
            if (moduleName.getNameCount() != 1) {
                throw badKey(override, "The module name must be a single directory name.");
            }
            Field field = declaredField(override);
            String file = field == null ? override.file() : override.entity().getAnnotation(ConfigEntity.class).value();
            Path relative = relativePath(override, file);
            Path source = module.resources().resolve(relative);
            Path target = dataFolder.resolve("pluginConfig").resolve(moduleName).resolve(relative);
            PendingFile document = pending.computeIfAbsent(target, unused -> new PendingFile(loadDefaults(source, file)));
            document.add(override, field, file);
        }
        pending.forEach((target, document) -> document.write(dataFolder, target));
    }

    private static Path relativePath(ConfigOverride override, String path) {
        if (path != null && !path.isBlank()) {
            try {
                Path relative = Path.of(path);
                if (!relative.isAbsolute() && relative.equals(relative.normalize()) && !relative.startsWith("..")) {
                    return relative;
                }
            } catch (InvalidPathException ignored) {
                // Use the same diagnostic as for a path outside the module.
            }
        }
        throw badKey(override, "The module name and config file must use relative paths within the test directory.");
    }

    private static Field declaredField(ConfigOverride override) {
        boolean hasFile = !override.file().isBlank();
        boolean hasEntity = override.entity() != AbstractConfigEntity.class;
        if (hasFile == hasEntity) {
            throw badKey(override, "Specify either a bundled file or an @ConfigEntity type, not both.");
        }
        if (!hasEntity) {
            return null;
        }
        if (override.entity().getAnnotation(ConfigEntity.class) == null) {
            throw badKey(override, "The selected config type has no @ConfigEntity annotation.");
        }
        for (Class<?> type = override.entity(); type != AbstractConfigEntity.class; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                ConfigEntry entry = field.getAnnotation(ConfigEntry.class);
                if (entry != null && !Modifier.isStatic(field.getModifiers())
                        && override.key().equals(entry.path().isEmpty() ? field.getName() : entry.path())) {
                    return field;
                }
            }
        }
        throw badKey(override, "The selected config entity does not declare this key.");
    }

    private static ConfigDocument loadDefaults(Path source, String file) {
        var result = ConfigDocument.load(source);
        return switch (result.state()) {
            case LOADED -> result.document();
            case ABSENT -> ConfigDocument.empty();
            default -> throw InProcessDiagnostic.CONFIG_FILES.failure("Could not read bundled defaults for '" + file + "'.", null);
        };
    }

    private static Object parseValue(ConfigOverride override) {
        try {
            // A one-element flow sequence preserves YAML types and rejects extra values or keys.
            var parsed = ConfigDocument.parse("value: [" + override.value() + "]").toPlain();
            if (parsed.size() == 1 && parsed.get("value") instanceof List<?> values && values.size() == 1) {
                return values.getFirst();
            }
        } catch (ConfigParseException ignored) {
            // Do not include the supplied literal (which could be sensitive) in the diagnostic.
        }
        throw badValue(override, "Expected exactly one YAML flow value.");
    }

    private static boolean compatible(Object defaultValue, Object value) {
        if (defaultValue instanceof Map<?, ?>) {
            return value instanceof Map<?, ?>;
        }
        if (defaultValue instanceof List<?>) {
            return value instanceof List<?>;
        }
        if (defaultValue instanceof Double || defaultValue instanceof Float || defaultValue instanceof BigDecimal) {
            return value instanceof Number;
        }
        if (defaultValue instanceof Number) {
            return value instanceof Number && !(value instanceof Double || value instanceof Float || value instanceof BigDecimal);
        }
        return defaultValue == null || defaultValue.getClass().isInstance(value);
    }

    private static void checkFieldType(ConfigOverride override, Field field, String file, List<String> key, Object value) {
        try {
            var type = TypeToken.of(override.entity()).resolveType(field.getGenericType()).getType();
            var result = ConverterRegistry.framework().fromPlainResult(value, type, file, key, field.getAnnotation(ConfigEntry.class));
            if (result.failures().isEmpty() && (result.value() != null || !field.getType().isPrimitive())) {
                return;
            }
        } catch (ConversionException ignored) {
            // The exception may carry the supplied value. Report only the expected type.
        }
        throw badValue(override, "Expected a value compatible with " + field.getGenericType().getTypeName() + ".");
    }

    private static InProcessDiagnostic.Failure badKey(ConfigOverride override, String detail) {
        return InProcessDiagnostic.CONFIG_KEY.failure(location(override) + detail, null);
    }

    private static InProcessDiagnostic.Failure badValue(ConfigOverride override, String detail) {
        return InProcessDiagnostic.CONFIG_VALUE.failure(location(override) + detail, null);
    }

    private static String location(ConfigOverride override) {
        String config = override.file().isEmpty() ? override.entity().getSimpleName() : override.file();
        return "Module " + override.module().getName() + ", config '" + config + "', key '" + override.key() + "': ";
    }

    record ModuleDefaults(String name, Path resources) { }

    private record PendingFile(ConfigDocument defaults, Map<List<String>, Object> changes) {
        private PendingFile(ConfigDocument defaults) {
            this(defaults, new LinkedHashMap<>());
        }

        void add(ConfigOverride override, Field field, String file) {
            var segments = Arrays.asList(override.key().split("\\.", -1));
            if (segments.stream().anyMatch(String::isBlank)) {
                throw badKey(override, "Use a non-empty dotted key.");
            }
            var paths = defaults.readings(override.key());
            if (paths.size() > 1 || (paths.isEmpty() && field == null)) {
                throw badKey(override, "The key must identify one setting in the selected defaults.");
            }
            var key = paths.isEmpty() ? insertionPath(override, segments) : paths.getFirst();
            if (changes.keySet().stream().anyMatch(prior -> overlaps(prior, key))) {
                throw badKey(override, "Two overrides cannot replace the same or overlapping settings.");
            }
            Object value = parseValue(override);
            Object original = defaults.get(key);
            if (original == null && field != null) {
                checkFieldType(override, field, file, key, value);
            } else if (!compatible(original, value)) {
                throw badValue(override, "Expected a YAML value of the same kind as the bundled default.");
            }
            changes.put(key, value);
        }

        private List<String> insertionPath(ConfigOverride override, List<String> segments) {
            var sections = defaults.heldSections(override.key());
            if (sections.size() > 1) {
                throw badKey(override, "The parent section occurs in multiple forms.");
            }
            List<String> path = segments;
            if (!sections.isEmpty()) {
                var section = sections.getFirst();
                String suffix = override.key().substring(String.join(".", section).length() + 1);
                path = new ArrayList<>(section);
                path.addAll(Arrays.asList(suffix.split("\\.")));
            }
            for (int length = 1; length < path.size(); length++) {
                Object parent = defaults.get(path.subList(0, length));
                if (parent != null && !(parent instanceof Map<?, ?>)) {
                    throw badKey(override, "The setting would replace a non-mapping parent key.");
                }
            }
            return path;
        }

        private static boolean overlaps(List<String> first, List<String> second) {
            int size = Math.min(first.size(), second.size());
            return first.subList(0, size).equals(second.subList(0, size));
        }

        void write(Path dataFolder, Path target) {
            changes.forEach(defaults::set);
            try {
                Path directory = dataFolder;
                if (!Files.isDirectory(directory, NOFOLLOW_LINKS)) {
                    throw new IOException("Missing or linked mock plugin data directory");
                }
                for (Path segment : dataFolder.relativize(target.getParent())) {
                    directory = directory.resolve(segment);
                    if (!Files.isDirectory(directory, NOFOLLOW_LINKS)) {
                        Files.createDirectory(directory);
                    }
                }
                Files.writeString(target, defaults.render(), WRITE, CREATE_NEW);
            } catch (IOException failure) {
                throw InProcessDiagnostic.CONFIG_FILES.failure("Could not create temporary config '"
                        + dataFolder.relativize(target) + "'; no existing file is replaced.", failure);
            }
        }
    }
}
