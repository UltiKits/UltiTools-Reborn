package com.ultikits.ultitools.interfaces.impl.data;

import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collection;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Entity;
import org.jetbrains.annotations.ApiStatus;

import com.google.common.reflect.TypeToken;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.annotations.JsonAdapter;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.entities.WhereCondition;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.utils.SecretNames;

/**
 * Rules every storage backend applies to the value of a {@link WhereCondition} before it
 * compares anything (#815, #696): a {@code null} value and a non-finite number (an infinite or NaN
 * {@code double} or {@code float}) are refused with a {@link DataAccessException} carrying
 * {@link ErrorCode#DATA_ENTITY_INVALID}.
 * <p>
 * Neither has a comparison meaning the three backends share. Before 6.4.0 SQLite and MySQL bound
 * such a value as it was (a {@code null} {@code EQUAL} matched no row, a {@code null}
 * {@code INCLUDE} matched the text {@code null}, a NaN matched no row), while JSON threw a raw
 * {@code NullPointerException} or Gson's {@code IllegalArgumentException}. Refusing both on every
 * backend with one typed exception makes the caller's mistake visible instead of letting the same
 * call answer differently per backend.
 * <p>
 * The single exception is the documented meaning of a {@code null} value under {@code EQUAL} in
 * {@code DataOperator#updateIf} ({@code IS NULL}, #640). That caller checks it before calling this
 * class and never passes such a condition here.
 *
 * @since 6.4.0
 */
@ApiStatus.Internal
public final class ConditionValues {

    private static final Logger LOGGER = Logger.getLogger(ConditionValues.class.getName());
    private static final Pattern JSON_TYPE = Pattern.compile("(?i)JSON\\b");

    private ConditionValues() {
        // Static rule only; not instantiated.
    }

    /**
     * Normalize a single-column write or operand only after resolving a Java String field.
     * The caller validates conditions first so non-finite numbers retain their existing policy.
     * The internal JSON operator lives in a subpackage.
     */
    @ApiStatus.Internal
    public static Object forStringField(Field field, Object value, Gson gson) {
        if (value instanceof UUID uuid) {
            return uuid.toString();
        }
        Column column = field.getAnnotation(Column.class);
        // JSON numbers and strings have different types and sort orders in MySQL.
        if (column != null && JSON_TYPE.matcher(column.type().stripLeading()).lookingAt()) {
            return value;
        }
        if (value instanceof Enum<?>) {
            return gson.toJsonTree(value).getAsString();
        }
        return numericText(value);
    }

    /**
     * Refuses a player or another entity, alone or directly inside a container, as the value of a column (#2100).
     * Its text is not an identity, and no stored UUID equals it, so a write would store nonsense and a filter would
     * match the wrong rows. A field whose declared type can hold the object keeps its behavior.
     *
     * @param entity the entity type, which resolves a generic field
     * @param column the column or JSON path, named if {@code field} is {@code null}
     * @param field  the mapped field, or {@code null} if the column has none
     * @throws DataAccessException ({@link ErrorCode#DATA_ENTITY_INVALID}) naming the field and the given type
     */
    public static void requireNoPlayer(Class<?> entity, String column, Field field, Object value) {
        Object player = playerIn(value);
        if (player == null || holds(entity, field, value, player)) {
            return;
        }
        throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID, "Field '"
                + (field == null ? column : field.getName()) + "' cannot take a " + player.getClass().getName()
                + ". A player or entity object is not a stored value. Pass its getUniqueId() instead.");
    }

    /**
     * The same refusal where the value is converted with Gson. A class that names its own adapter is written as that
     * adapter says, except to a String field, whose values are not converted that way.
     */
    public static void requireConvertible(Class<?> entity, String column, Field field, Object value) {
        Object player = playerIn(value);
        boolean adapted = player != null && player.getClass().isAnnotationPresent(JsonAdapter.class);
        if (!adapted || field != null && field.getType() == String.class) {
            requireNoPlayer(entity, column, field, value);
        }
    }

    /** The player or entity that {@code value} is or directly contains, or {@code null}. Deeper levels are not read. */
    static Object playerIn(Object value) {
        Stream<?> parts = switch (value) {
            case Collection<?> items -> items.stream();
            case Map<?, ?> map -> Stream.concat(map.keySet().stream(), map.values().stream());
            case Object[] items -> Arrays.stream(items);
            case Optional<?> item -> item.stream();
            case null, default -> Stream.ofNullable(value);
        };
        return parts.filter(part -> part instanceof OfflinePlayer || part instanceof Entity).findFirst().orElse(null);
    }

    /** Whether the declared type takes the value, and, for a container, one of its element types takes the player. */
    private static boolean holds(Class<?> entity, Field field, Object value, Object player) {
        if (field == null) {
            return false;
        }
        TypeToken<?> declared = TypeToken.of(entity).resolveType(field.getGenericType());
        Class<?> raw = declared.getRawType();
        return raw.isInstance(value) && (raw.isInstance(player)
                || raw.isArray() && raw.getComponentType().isInstance(player)
                || Arrays.stream(raw.getTypeParameters())
                        .anyMatch(element -> declared.resolveType(element).getRawType().isInstance(player)));
    }

    private static Object numericText(Object value) {
        if (isNonFinite(value)) {
            return value;
        }
        if ((value instanceof Double d && d == 0.0) || (value instanceof Float f && f == 0.0f)) {
            return "0.0";
        }
        // BigDecimal.toString() keeps both the scale and any exponent of the supplied value.
        if (value instanceof Number) {
            return value.toString();
        }
        return value;
    }

    /**
     * Refuses a condition whose value cannot be compared on every backend.
     *
     * @param condition a non-empty condition
     * @param store     the table or store name, for the message
     * @throws DataAccessException ({@link ErrorCode#DATA_ENTITY_INVALID}) if the value is
     *                             {@code null}, or a {@code Double} or {@code Float} that is infinite or NaN
     */
    public static void requireComparable(WhereCondition condition, String store) {
        Object value = condition.getValue();
        if (value == null) {
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                    "The condition on column '" + condition.getColumn() + "' of '" + store + "' has a null value, "
                            + "which no backend can compare (" + condition.getComparison() + "). Pass a value; "
                            + "to require an unset column, use updateIf with a null EQUAL value.");
        }
        if (isNonFinite(value)) {
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                    "The condition on column '" + condition.getColumn() + "' of '" + store + "' has the non-finite value "
                            + value + ", which no backend can compare (" + condition.getComparison() + "). "
                            + "Pass a finite number.");
        }
    }

    /**
     * Refuses a non-finite number only; a {@code null} value is left to the caller.
     *
     * @param condition a non-empty condition
     * @param store     the table or store name, for the message
     * @throws DataAccessException ({@link ErrorCode#DATA_ENTITY_INVALID}) if the value is a
     *                             {@code Double} or {@code Float} that is infinite or NaN
     */
    public static void requireFinite(WhereCondition condition, String store) {
        if (condition.getValue() != null) {
            requireComparable(condition, store);
        }
    }

    /**
     * Whether a float or double field would hold a non-finite number after {@code value} is written
     * to it. This includes a finite number, or its text, that is too large for the field.
     *
     * @param value  the value to write
     * @param target the type of the field, or {@code null} if it is not known
     */
    public static boolean isUnstorable(Object value, Class<?> target) {
        if (value == null || isNonFinite(value)) {
            return value != null;
        }
        boolean single = target == float.class || target == Float.class;
        if (!single && target != double.class && target != Double.class) {
            return value instanceof JsonElement tree && holdsNonFinite(tree);
        }
        double number;
        try {
            number = value instanceof Number given ? given.doubleValue() : Double.parseDouble(String.valueOf(value));
        } catch (NumberFormatException notANumber) {
            return isSqliteInfinity(value);
        }
        return !(single ? Float.isFinite((float) number) : Double.isFinite(number));
    }

    /**
     * Whether a stored value cannot be read into its field because it is an infinity. A finite number
     * that is too large for a float field still reads as an infinity, as it always did.
     */
    static boolean isUnreadable(Object stored, Class<?> target) {
        return isNonFinite(stored) || (isSqliteInfinity(stored) && isUnstorable(stored, target));
    }

    /** SQLite writes an infinity to a text column in this form, which Java does not parse. */
    private static boolean isSqliteInfinity(Object value) {
        return "Inf".equals(value) || "-Inf".equals(value);
    }

    /** Whether a non-finite number is anywhere in {@code tree}. */
    public static boolean holdsNonFinite(JsonElement tree) {
        // Not recursive: a tree can be nested more deeply than the stack allows.
        Deque<JsonElement> open = new ArrayDeque<>(List.of(tree));
        while (!open.isEmpty()) {
            JsonElement next = open.pop();
            if (next instanceof JsonArray array) {
                array.forEach(open::push);
            } else if (next instanceof JsonObject object) {
                object.asMap().values().forEach(open::push);
            } else if (next instanceof JsonPrimitive primitive && primitive.isNumber() && isNonFinite(primitive.getAsNumber())) {
                return true;
            }
        }
        return false;
    }

    /** The refusal to write or read a field that {@link #isUnstorable} or {@link #isUnreadable} names. */
    public static DataAccessException notFinite(String field, Object row, String table) {
        return new DataAccessException(ErrorCode.DATA_ENTITY_INVALID, "Field '" + field + "' of row '" + row
                + "' in table '" + table + "' has no finite number: it is NaN, an infinity or too large for the field. "
                + "No storage can keep it. Use a finite number.");
    }

    static DataAccessException unreadable(String field, Object row, String table, RuntimeException cause) {
        String message = field == null
                ? "Row '" + row + "' in table '" + table + "' cannot be read. Correct it in the database."
                : "Field '" + field + "' of row '" + row + "' in table '" + table
                        + "' cannot be read: the stored value does not fit the field. Correct it in the database, "
                        + "or replace it with update(column, value, id).";
        return new DataAccessException(ErrorCode.DATA_ENTITY_INVALID, message, cause);
    }

    /** Conversion errors can include the argument. Only name its type in a write failure. */
    public static DataAccessException unwritable(String field, Object row, String table, Object value) {
        return new DataAccessException(ErrorCode.DATA_ENTITY_INVALID, "Field '" + field + "' of row '" + row
                + "' in table '" + table + "' was not written: the given " + value.getClass().getName()
                + " cannot be read back into the field. Pass a value that the field can hold.");
    }

    public static void reportUnknownName(Set<String> reported, Field field, Object row, String table, String text) {
        boolean last;
        synchronized (reported) {
            if (reported.size() >= UniqueKey.LISTED_ROWS || !reported.add(field.getName() + ":" + text)) {
                return;
            }
            last = reported.size() == UniqueKey.LISTED_ROWS;
        }
        String shown = SecretNames.matches(field.getName()) ? "***"
                : UniqueKey.shorten(text).replaceAll("[\\p{Cntrl}\\u2028\\u2029]", " ");
        LOGGER.warning("Field '" + field.getName() + "' of row '" + row + "' in table '" + table + "' holds '"
                + shown + "', which is no constant of " + field.getType().getName()
                + ". It reads as null, and saving the row keeps the stored text while the field is null. "
                + "This is normal after going back to an older version of the module or plugin. If the constant was "
                + "renamed, its author can add the old name to @SerializedName as an alternate. Other rows with this text "
                + "are not logged." + (last ? " Further texts in this table are not logged." : ""));
    }

    static boolean isNonFinite(Object value) {
        if (value instanceof Double) {
            double d = (Double) value;
            return Double.isNaN(d) || Double.isInfinite(d);
        }
        if (value instanceof Float) {
            float f = (Float) value;
            return Float.isNaN(f) || Float.isInfinite(f);
        }
        return false;
    }
}
