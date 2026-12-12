package com.ultikits.ultitools.abstracts;

import com.ultikits.ultitools.config.convert.ConversionException;
import com.ultikits.ultitools.config.document.ConfigDocument;
import java.lang.reflect.Field;
import java.util.List;
import org.jetbrains.annotations.ApiStatus;

/** Shares the entity's physical setting paths with the structured editor. */
@ApiStatus.Internal
public final class ConfigEntityPaths {
    private ConfigEntityPaths() {
    }

    /** Returns null if the setting is duplicated or its insertion point is ambiguous. */
    public static List<String> resolve(AbstractConfigEntity entity, ConfigDocument document, Field field) {
        ConfigEntitySettings settings = entity.configSettings();
        List<List<String>> readings = document.readings(settings.fieldPath(field));
        if (readings.isEmpty()) {
            return settings.insertKeysIn(document, field);
        }
        return readings.size() == 1 ? readings.get(0) : null;
    }

    /** Converts the file's scalar using the same owner and declared type as entity binding. */
    public static Object bindScalar(AbstractConfigEntity entity, Field field, Object raw) throws ConversionException {
        ConfigEntitySettings settings = entity.configSettings();
        return settings.registry().fromPlain(raw, settings.declaredType(field), entity.configFilePath, settings.keys(field));
    }

    /** Check even settings that the panel cannot edit, since any duplicate prevents reloading. */
    public static boolean hasDuplicates(AbstractConfigEntity entity, ConfigDocument document) {
        ConfigEntitySettings settings = entity.configSettings();
        for (Field field : settings.configEntryFields()) {
            if (settings.heldTwice(document, field)) {
                return true;
            }
        }
        return false;
    }
}
