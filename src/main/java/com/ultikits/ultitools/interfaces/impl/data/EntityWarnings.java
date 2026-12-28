package com.ultikits.ultitools.interfaces.impl.data;

import com.google.common.collect.MapMaker;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.data.AuditableDataEntity;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.utils.ReflectionUtil;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

/** Each class loader gets a fresh set of diagnostics, even when it reuses a connection pool. */
final class EntityWarnings {
    private static final Logger LOGGER = Logger.getLogger(EntityWarnings.class.getName());
    // Weak identity keys on both levels: never keep a loader, entity class or pool's table state alive.
    private static final Map<ClassLoader, Map<Object, Boolean>> SEEN = new MapMaker().weakKeys().makeMap();

    private EntityWarnings() {}

    private static boolean first(Class<?> type, Object subject) {
        return SEEN.computeIfAbsent(type.getClassLoader(), ignored -> new MapMaker().weakKeys().makeMap())
                .putIfAbsent(subject, true) == null;
    }

    static void fields(Class<?> type) {
        if (!first(type, type)) {
            return;
        }
        List<String> dates = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        for (Field field : ReflectionUtil.getAllFields(type)) {
            Class<?> declaring = field.getDeclaringClass();
            if (declaring == BaseDataEntity.class || declaring == AuditableDataEntity.class) {
                break;
            }
            if (ignored(field)) {
                continue;
            }
            String name = field.getName() + (declaring == type ? "" : " (declared in " + declaring.getName() + ")");
            if (Date.class.isAssignableFrom(field.getType())) {
                dates.add(name);
            }
            if (!field.isAnnotationPresent(Column.class)) {
                missing.add(name);
            }
        }
        warnAboutFields(type, dates, missing);
    }

    private static boolean ignored(Field field) {
        return (field.getModifiers() & (Modifier.STATIC | Modifier.TRANSIENT)) != 0
                || field.isSynthetic() || field.getName().endsWith("$delegate");
    }

    private static void warnAboutFields(Class<?> type, List<String> dates, List<String> missing) {
        if (!dates.isEmpty()) {
            LOGGER.warning(entity(type) + " uses java.util.Date or a subtype for " + dates
                    + ". Default date text can lose milliseconds and the time zone, and text comparisons can give"
                    + " the wrong time order. Use long epoch milliseconds for instants.");
        }
        if (!missing.isEmpty()) {
            LOGGER.warning(entity(type) + " has fields without @Column: " + missing
                    + ". JSON stores them by default. SQLite and MySQL skip them."
                    + " Add @Column to persist them or mark them transient for memory only.");
        }
    }

    private static String entity(Class<?> type) {
        var framework = UltiTools.getInstance();
        var plugins = framework == null ? null : framework.getPluginManager();
        String owner = plugins == null ? null : plugins.findOwningPlugin(type);
        return (owner == null ? "" : "[" + owner + "] ") + type.getName();
    }

    /** The first two SHOW COLUMNS fields are mandatory for reconciliation. The rest are advisory. */
    static boolean requiredInMysql(ResultSet row) {
        try {
            String extra = row.getString("Extra");
            if (extra == null) {
                return false;
            }
            String flags = extra.toUpperCase(Locale.ROOT);
            return "NO".equalsIgnoreCase(row.getString("Null")) && row.getString("Default") == null
                    && !flags.contains("AUTO_INCREMENT") && !flags.contains("GENERATED");
        } catch (SQLException | UnsupportedOperationException unavailable) {
            return false;
        }
    }

    static void requiredColumns(Class<?> type, Object tableState, String table, List<String> names, boolean mysql) {
        if (names.isEmpty() || !first(type, tableState)) {
            return;
        }
        String advice = mysql ? "Check SHOW CREATE TABLE and keep other attributes when making each column nullable"
                + " with ALTER TABLE `" + table + "` MODIFY COLUMN `" + names.getFirst() + "` <existing type> NULL."
                : "Rebuild the SQLite table with nullable columns or drop obsolete columns.";
        LOGGER.warning(entity(type) + " does not map " + table + " columns " + names
                + " (NOT NULL without a default). Inserts may fail. Stop the server and back up the table."
                + " Do not change or drop a column if another entity class uses it."
                + " Dropping a column deletes its values. After a rename, copy them to the new column first. " + advice);
    }
}
