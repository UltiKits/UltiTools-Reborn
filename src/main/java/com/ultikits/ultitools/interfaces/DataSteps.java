package com.ultikits.ultitools.interfaces;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.function.BiPredicate;
import org.jetbrains.annotations.ApiStatus;

/**
 * Implement on the module main class or on the JavaPlugin passed to UltiToolsAPI.connect.
 * Steps run in declaration order before unique tables open and before component scanning.
 * Keep published steps, their ids, and their historical classes forever. Only append steps.
 * An unknown recorded step blocks loading. Framework versions through 7.16 do not check
 * these records, so restore matching data before downgrading the framework.
 * <p>
 * Each step commits separately. If duplicate values still prevent a unique table from
 * opening, loading fails and committed steps stay committed. Use a plain target class
 * for conversion and declare the unique constraint on a subclass mapped to the same table.
 * Stop all servers sharing a database before upgrading. A MySQL lock only covers one instance.
 * <p>
 * Once steps are published, keep the plugin name, and do not turn a module into an external
 * plugin or back. MySQL hosts share one database, so a host under another name is refused
 * if the same step is already recorded for the same table.
 *
 * @since 7.17.0
 */
@ApiStatus.Experimental
public interface DataSteps {
    /**
     * Register conversions synchronously. Do not access storage or services here.
     * @since 7.17.0
     */
    @ApiStatus.Experimental
    void declare(Steps steps);

    /**
     * Mark each historical source class, including intermediate targets.
     * @since 7.17.0
     */
    @ApiStatus.Experimental
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.TYPE)
    @interface Previous { }

    /**
     * Mark a nullable, non-key {@code @Column} on a {@link Previous} class when a skipped
     * version may have introduced it. Use a reference type. A missing SQL column is
     * added empty and reads as null. Existing columns are read normally. Omit fields
     * the first conversion does not need from its historical source altogether. On JSON,
     * also mark a field that can be missing from every stored row.
     * @since 7.17.0
     */
    @ApiStatus.Experimental
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.FIELD)
    @interface OptionalColumn { }

    /**
     * Conversions for this module or external plugin.
     * @since 7.17.0
     */
    @ApiStatus.Experimental
    interface Steps {
        /**
         * Convert each row in one table, preserving its string id. Register both classes as
         * plain table entities without unique constraints. The next source for this table must
         * be this target. Only the final target omits {@link Previous}.
         * A missing table on a new install counts as completed without creating it.
         * Use a new column name when changing types. Both mappings must be readable
         * before the callback runs. See {@link OptionalColumn} for skipped versions.
         * JSON stores a field under its Java name or Gson's {@code @SerializedName}, not under
         * its {@code @Column} name. Keep that name in every historical class and the current one.
         * Once a step is released, do not change it in the target class either. Servers that completed
         * the step store the value there and would read nothing. Correct the callback instead.
         * The step stops and changes no row if no JSON row has a required source field, or if a
         * row holds a column under a name that only an earlier class of the chain reads. If
         * only the target class uses another name, the callback can copy the value. The step then
         * stops only at a row that stores a value while the new field keeps its initial one, even
         * if the callback chose it. A row that already stores the initial value converts. Values are
         * compared as JSON, so the order of a set or an array counts. If the name was used
         * before, by an older class or for another column in the source, a different value that
         * the row still holds under it is out of date. The field then starts with its initial
         * value, and the same rules apply. A column
         * that no class of the chain declares cannot be checked, so declare it before you rename
         * its Java field. Do not reuse a JSON name for another column. Fields of the target class
         * that a JSON row lacks are stored with their initial value, even if the row is skipped.
         * Use boxed types for nullable columns and value equality for custom fields.
         * Use ASCII table identifiers starting with a letter or underscore and containing
         * only letters, digits and underscores. The name ultitools_data_steps is reserved.
         * @param id stable unique name of up to 96 ASCII letters, digits, dots, underscores
         *           or hyphens, starting with a letter or digit
         * @param change read the old row and edit the second argument, initially the stored
         *               target. Return true to write changed columns or false to skip. Throw to
         *               abort this step. Avoid external effects, which cannot roll back.
         * @since 7.17.0
         */
        @ApiStatus.Experimental
        <O extends BaseDataEntity<String>, N extends BaseDataEntity<String>>
        Step convert(String id, Class<O> from, Class<N> to, BiPredicate<O, N> change);
    }

    /**
     * Options for the newly declared step.
     * @since 7.17.0
     */
    @ApiStatus.Experimental
    interface Step {
        /**
         * Allow completion even when the table has rows but none changes.
         * @return this step
         * @since 7.17.0
         */
        @ApiStatus.Experimental
        Step mayChangeNothing();
    }
}
