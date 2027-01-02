package com.ultikits.ultitools.manager;

import java.io.File;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.compat.ScopedValue;
import com.ultikits.ultitools.utils.CodeSourceLocations;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;

/**
 * A framework-issued credential identifying the caller of a {@link com.ultikits.ultitools.interfaces.DataStore}
 * method.
 * <p>
 * Unlike a raw {@link File}, a {@code DataScope} cannot be constructed outside this package: both
 * the constructor and the static factories are package-private, so the only way to obtain one is
 * through {@code PluginManager} (internal modules) or {@code DataStoreManager} / the external
 * plugin registration path (external plugins). {@code UltiTools#getDataStore()}
 * being {@code public} in the published jar is therefore no longer a bypass: a caller outside the
 * framework has no way to mint the token {@code DataStore.getOperator(DataScope, Class)} requires.
 *
 * @author wisdomme
 * @since 6.3.0
 */
public final class DataScope {

    static final ScopedValue<Class<?>> STEP_VIEW = ScopedValue.newInstance();

    private final String pluginName;
    private final File dataFolder;
    private final Set<Class<?>> ownedEntities;
    private final @Nullable String version;

    private final DirectoryScan directoryScan;

    /**
     * Whether the current operator opens this mapping for a declared conversion.
     * @since 7.17.0
     */
    @ApiStatus.Internal
    @ApiStatus.Experimental
    public static boolean isStepView(Class<?> type) {
        return STEP_VIEW.isBound() && type.equals(STEP_VIEW.get());
    }

    /** The class-directory scan actually performed and the registration advice for its caller. */
    record DirectoryScan(Path root, List<String> scanPackages, Function<Class<?>, String> advice) {
        static DirectoryScan forModule(Path root, String... packages) {
            List<String> scanPackages = List.of(packages);
            return new DirectoryScan(root, scanPackages, entity -> "In a class directory, automatic discovery covers only "
                    + "these scan packages and their subpackages: " + String.join(", ", scanPackages)
                    + ". A module JAR is scanned in full. Add the class to @UltiToolsModule(additionalEntities = {"
                    + sourceName(entity) + ".class}), keeping existing entries, "
                    + "or move the entity under one of the listed scan packages.");
        }

        static DirectoryScan forExternal(Path root, String pkg) {
            return new DirectoryScan(root, List.of(pkg), entity -> "In a class directory, automatic discovery covers only "
                    + pkg + " and its subpackages; this entity is outside that package. Use UltiToolsAPI.connect(plugin, "
                    + sourceName(entity) + ".class) or move the entity under " + pkg + ".");
        }

        private static String sourceName(Class<?> entity) {
            String canonical = entity.getCanonicalName();
            if (canonical == null) {
                return entity.getSimpleName();
            }
            String pkg = entity.getPackageName();
            return pkg.isEmpty() ? canonical : canonical.substring(pkg.length() + 1);
        }

        boolean excludesTable(Class<?> entity) {
            String pkg = entity.getPackageName();
            return scanPackages.stream().noneMatch(base -> base.isEmpty() || pkg.equals(base) || pkg.startsWith(base + "."))
                    && CodeSourceLocations.isDefinedInDirectory(entity, root) && entity.isAnnotationPresent(Table.class);
        }
    }

    DataScope(String pluginName, File dataFolder, Set<Class<?>> ownedEntities) {
        this(pluginName, dataFolder, ownedEntities, null);
    }

    DataScope(String pluginName, File dataFolder, Set<Class<?>> ownedEntities, DirectoryScan directoryScan) {
        this(pluginName, dataFolder, ownedEntities, directoryScan, null);
    }

    DataScope(String pluginName, File dataFolder, Set<Class<?>> ownedEntities, DirectoryScan directoryScan,
              @Nullable String version) {
        this.version = version;
        this.directoryScan = directoryScan;
        this.pluginName = pluginName;
        this.dataFolder = dataFolder;
        this.ownedEntities = Collections.unmodifiableSet(new HashSet<>(ownedEntities));
    }

    /**
     * Mints a scope for an internal {@link UltiToolsPlugin} module.
     * <p>
     * {@code ownedEntities} is the result of {@code PluginManager}'s scan of the module JAR or class directory (classes carrying {@code @Table}), unioned with anything declared via
     * {@code @UltiToolsModule#additionalEntities()}.
     *
     * @param plugin        the internal plugin module
     * @param ownedEntities the entity classes this plugin owns
     * @param directoryScan actual scan for a class directory, or null for a JAR or unknown location
     * @return a scope identifying that plugin
     */
    static DataScope forPlugin(UltiToolsPlugin plugin, Set<Class<?>> ownedEntities, DirectoryScan directoryScan) {
        return new DataScope(plugin.getPluginName(), UltiTools.getInstance().getDataFolder(),
                ownedEntities, directoryScan);
    }

    /**
     * Mints a scope for an external Bukkit plugin borrowing the framework via
     * {@code UltiToolsAPI.connect(...)}.
     *
     * @param pluginName    the external plugin's name
     * @param dataFolder    the external plugin's own data folder
     * @param ownedEntities the entity classes this plugin owns
     * @return a scope identifying that external plugin
     */
    static DataScope forExternal(String pluginName, File dataFolder, Set<Class<?>> ownedEntities) {
        return new DataScope(pluginName, dataFolder, ownedEntities);
    }

    /**
     * Whether the given entity class belongs to this scope.
     *
     * @param entityClass the entity class to check
     * @return true if this scope owns the entity
     */
    public boolean owns(Class<?> entityClass) {
        return ownedEntities.contains(entityClass);
    }

    /**
     * Builds the refusal for a caller in this scope requesting {@code dataEntity}, which this
     * scope does not own (D-14, D-15). Framework-internal; the single source every
     * {@code getOperator} overload routes through so the refusal is identical regardless of which
     * one a caller reaches. When another loaded module's scope is known to own the entity, the
     * message names it -- "confirmed to belong to another module"; otherwise it says the entity is
     * not registered to the requester and no owner is known -- "not registered to you" (D-15). The
     * message explains explicit registration instead if the module or external plugin class-directory scan excludes
     * an unclaimed table in that directory. Neither route discloses a table name, column
     * name, row count, or file path, so a refusal cannot be used to enumerate another module's
     * schema.
     *
     * @param dataEntity the entity class this scope does not own
     * @return the exception to throw
     */
    public DataAccessException refusalFor(Class<?> dataEntity) {
        String owner = null;
        UltiTools instance = UltiTools.getInstance();
        PluginManager plugins = instance == null ? null : instance.getPluginManager();
        if (plugins != null) {
            owner = plugins.findOwningPlugin(dataEntity);
        }
        String message;
        if (owner != null) {
            message = "Entity " + dataEntity.getName() + " belongs to module '" + owner + "', not '"
                    + pluginName + "' -- use " + owner + "'s exposed service or the EventBus instead.";
        } else if (directoryScan != null && directoryScan.excludesTable(dataEntity)) {
            message = "Entity " + dataEntity.getName() + " is not registered to '" + pluginName
                    + "'. " + directoryScan.advice().apply(dataEntity);
        } else {
            message = "Entity " + dataEntity.getName() + " is not registered to '" + pluginName
                    + "' -- use the owning module's exposed service or the EventBus instead.";
        }
        return new DataAccessException(ErrorCode.ENTITY_NOT_OWNED, message);
    }

    public String getPluginName() {
        return pluginName;
    }

    /** The version of the module or plugin, or {@code null} if it is not known. */
    @ApiStatus.Internal
    public @Nullable String getVersion() {
        return version;
    }

    public File getDataFolder() {
        return dataFolder;
    }

    public Set<Class<?>> getOwnedEntities() {
        return ownedEntities;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof DataScope)) {
            return false;
        }
        DataScope that = (DataScope) o;
        return Objects.equals(pluginName, that.pluginName) && Objects.equals(dataFolder, that.dataFolder);
    }

    @Override
    public int hashCode() {
        return Objects.hash(pluginName, dataFolder);
    }
}
