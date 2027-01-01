package com.ultikits.ultitools.manager;

import static com.ultikits.ultitools.manager.ManagerKeys.RELOAD_FILES_NOT_LOADED;
import static com.ultikits.ultitools.manager.ManagerKeys.RELOAD_FILES_REMOVED;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.config.ConfigOwner;
import com.ultikits.ultitools.config.convert.ConverterRegistry;
import com.ultikits.ultitools.config.document.AtomicConfigWriter;
import com.ultikits.ultitools.config.document.ConfigDocument;
import com.ultikits.ultitools.config.document.ConfigLoadResult;
import com.ultikits.ultitools.config.document.OperatorFileWriter;
import com.ultikits.ultitools.config.document.OwnedPaths;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.utils.DependencyUtils;
import com.ultikits.ultitools.exceptions.ConfigurationException;
import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import com.ultikits.ultitools.utils.ModuleScanDiagnostics;
import com.ultikits.ultitools.utils.ReflectionUtil;
import com.ultikits.ultitools.utils.ResourceHashSidecar;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jetbrains.annotations.ApiStatus;

/**
 * @author wisdomme
 * @version 1.0.0
 */
public class ConfigManager {

    private static final Logger LOGGER = Logger.getLogger(ConfigManager.class.getName());
    private static final ThreadLocal<HostInitialization> HOST_INITIALIZATION = new ThreadLocal<>();
    private static final String PREPARED_CONFIG_RESTART = ". This startup uses the prepared configuration. "
            + "Check the file on disk, resolve the problem, and restart.";
    private final Map<Object, Map<String, AbstractConfigEntity>> pluginConfigMap = new IdentityHashMap<>();
    private final ThreadLocal<InitializationBatch> initializationBatch = new ThreadLocal<>();

    private static final int PATHS_LISTED = 10;
    /** The directories each host token registered, so that a reload can bring them up to date with their files. */
    private final Map<Object, Map<File, ConfigDirectory>> configDirectories = new IdentityHashMap<>();
    /** What the last reload of each host token has to report about its directories. */
    private final Map<Object, List<String>> directoryNotes = new IdentityHashMap<>();

    /** The owner a directory was registered with, and the class that loads its files. */
    private record ConfigDirectory(ConfigOwner owner, Class<? extends AbstractConfigEntity> type) { }

    private Map<File, ConfigDirectory> registeredDirectories(ConfigOwner owner) {
        return configDirectories.getOrDefault(owner.key(), Map.of());
    }
    private static String registeredPath(ConfigOwner owner, File file) {
        return file.getPath().replace(owner.configFolder() + File.separator, "").replace('\\', '/');
    }

    private static final class InitializationBatch {
        private final Map<Object, Map<File, ConfigDirectory>> directories = new IdentityHashMap<>();
        private int depth;
        private final Map<Object, Map<String, AbstractConfigEntity>> before = new IdentityHashMap<>();
        private final Set<AbstractConfigEntity> entities = new LinkedHashSet<>();
    }

    @ApiStatus.Internal
    static final class HostInitialization implements AutoCloseable {
        private final HostInitialization previous = HOST_INITIALIZATION.get();
        private final Class<? extends UltiToolsPlugin> moduleType;
        private final Map<Path, byte[]> projected = new LinkedHashMap<>();
        private final Map<Path, BundledConfig> resources = new LinkedHashMap<>();
        private final Map<Path, BasicFileAttributes> extracted = new LinkedHashMap<>();
        private final Map<Path, String> readPaths = new LinkedHashMap<>();
        private final List<PreparedWrite> writes = new ArrayList<>();
        private Object owner;
        private boolean committed;

        private HostInitialization(Object owner, Class<? extends UltiToolsPlugin> moduleType) {
            this.owner = owner;
            this.moduleType = moduleType;
            HOST_INITIALIZATION.set(this);
        }

        private void commit() {
            committed = true;
            Set<Path> abandoned = new HashSet<>();
            Map<File, Map<String, String>> hashes = new LinkedHashMap<>();
            resources.forEach((path, resource) -> {
                try {
                    if (!extracted.containsKey(path)) { resource.extract(); }
                    hashes.computeIfAbsent(resource.root(), unused -> new LinkedHashMap<>())
                            .put(resource.name(), ResourceHashSidecar.sha256(resource.bytes()));
                } catch (IOException | RuntimeException failure) {
                    abandoned.add(path);
                    LOGGER.warning("Could not save bundled configuration to " + path + ": "
                            + failure.getClass().getSimpleName() + PREPARED_CONFIG_RESTART);
                }
            });
            hashes.forEach((root, entries) -> finishMaintenance("record resource hashes in " + root,
                    () -> ResourceHashSidecar.recordAll(root, entries)));
            AtomicConfigWriter.withDirectoryMaintenance(() -> readPaths.forEach((path, fingerprint) ->
                    finishMaintenance("finish configuration file maintenance for " + path,
                            () -> AtomicConfigWriter.finishStartupMaintenance(path, fingerprint))));
            List<Runnable> undoAcknowledgements = new ArrayList<>();
            for (PreparedWrite write : writes) {
                write.publish(abandoned, undoAcknowledgements);
            }
            undoAcknowledgements.reversed().forEach(Runnable::run);
        }

        private static void finishMaintenance(String operation, Runnable action) {
            try {
                action.run();
            } catch (RuntimeException failure) {
                LOGGER.warning("Could not " + operation + ": " + failure.getClass().getSimpleName()
                        + ". Continuing startup and attempting the verified configuration writes.");
            }
        }

        @Override
        public void close() {
            if (!committed) {
                extracted.forEach((path, original) -> {
                    try {
                        resources.get(path).removeIfUnchanged(original);
                    } catch (IOException | RuntimeException failure) {
                        LOGGER.warning("Could not roll back bundled configuration " + path + ": " + failure);
                    }
                });
            }
            if (previous == null) { HOST_INITIALIZATION.remove(); }
            else { HOST_INITIALIZATION.set(previous); }
        }
    }

    private record BundledConfig(File root, String name, Path path, byte[] bytes) {
        private void checkDestination() throws IOException {
            Path base = root.getCanonicalFile().toPath();
            Path destination = path.toFile().getCanonicalFile().toPath();
            if (destination.equals(base) || !destination.startsWith(base)) {
                throw new IOException("Bundled configuration destination escaped its resource folder");
            }
        }

        private void removeIfUnchanged(BasicFileAttributes original) throws IOException {
            checkDestination();
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) { return; }
            var current = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (Objects.equals(original.fileKey(), current.fileKey())
                    && original.lastModifiedTime().equals(current.lastModifiedTime())
                    && current.size() == bytes.length && Arrays.equals(bytes, Files.readAllBytes(path))) {
                Files.delete(path);
            }
        }

        private BasicFileAttributes extract() throws IOException {
            checkDestination();
            Files.createDirectories(path.getParent());
            // Finish the write before publishing. A partial destination would block the next startup.
            Path temporary = Files.createFile(path.resolveSibling(".ultitools-" + UUID.randomUUID() + ".tmp"));
            try {
                Files.write(temporary, bytes);
                var attributes = Files.readAttributes(temporary, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                Files.move(temporary, path);
                return attributes;
            } finally {
                Files.deleteIfExists(temporary);
            }
        }
    }

    private record PreparedWrite(Path path, OperatorFileWriter.Staged write, Consumer<IOException> onFailure) {
        private void publish(Set<Path> abandoned, List<Runnable> undoAcknowledgements) {
            if (abandoned.contains(path)) {
                undoAcknowledgements.add(() -> onFailure.accept(null));
                return;
            }
            IOException writeFailure = null;
            try {
                if (write.commit().applied()) { return; }
                LOGGER.warning("Prepared configuration for " + path + " was not written to disk"
                        + PREPARED_CONFIG_RESTART);
            } catch (IOException failure) {
                writeFailure = failure;
                LOGGER.warning("Configuration initialization write failed: " + path
                        + "; prepared configuration was not fully written to disk: " + failure.getClass().getSimpleName()
                        + "; file will not be overwritten until reload" + PREPARED_CONFIG_RESTART);
            } catch (RuntimeException failure) {
                LOGGER.warning("Configuration initialization write failed: " + path
                        + "; the prepared changes were not applied to disk: " + failure.getClass().getSimpleName()
                        + PREPARED_CONFIG_RESTART);
            }
            abandoned.add(path);
            IOException failure = writeFailure;
            undoAcknowledgements.add(() -> onFailure.accept(failure));
        }
    }

    static HostInitialization beginModuleInitialization(Class<? extends UltiToolsPlugin> type) {
        return new HostInitialization(null, type);
    }

    static HostInitialization beginExternalInitialization(Object owner) {
        return new HostInitialization(owner, null);
    }

    // Entity registration is complete here. Use the actual bound paths, including directory entries.
    static void extractUnboundConfigs(UltiToolsPlugin module, List<AbstractConfigEntity> entities) {
        HostInitialization startup = startupFor(module);
        if (startup == null || startup.resources.isEmpty()) { return; }
        var owner = UltiToolsPlugin.configOwner(module);
        Set<Path> bound = new HashSet<>();
        for (var entity : entities) {
            bound.add(startupPath(owner.configFile(entity.getConfigFilePath()).toPath()));
        }
        startup.resources.forEach((path, resource) -> {
            if (bound.contains(path)) { return; }
            try {
                startup.extracted.put(path, resource.extract());
                startup.projected.remove(path);
            } catch (IOException | RuntimeException failure) {
                LOGGER.warning("Could not extract bundled configuration " + path + ": " + failure);
            }
        });
    }

    static void commitHostInitialization(Object owner) {
        HostInitialization startup = startupFor(owner);
        if (startup != null) { startup.commit(); }
    }
    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    private static HostInitialization startupFor(Object owner) {
        for (HostInitialization startup = HOST_INITIALIZATION.get(); startup != null; startup = startup.previous) {
            // Use identity: an overridden equals could match another host's batch.
            if (startup.owner == owner && !startup.committed) { return startup; }
        }
        return null;
    }

    /** Claims a framework constructor scope at most once, before extracting the module's resources. */
    @ApiStatus.Internal
    public static void claimModuleInitialization(UltiToolsPlugin module) {
        HostInitialization startup = HOST_INITIALIZATION.get();
        if (startup != null && startup.owner == null && startup.moduleType == module.getClass()) {
            startup.owner = module;
        }
    }

    /** Retains a missing bundled config for the same initialization that would have bound it from disk. */
    @ApiStatus.Internal
    public static boolean prepareBundledConfig(UltiToolsPlugin module, String name, File root, Path file,
            InputStream input) throws IOException {
        HostInitialization startup = startupFor(module);
        if (startup == null) { return false; }
        Path path = startupPath(file);
        if (!startup.projected.containsKey(path)) {
            byte[] bytes = input.readAllBytes();
            startup.projected.put(path, bytes);
            startup.resources.put(path, new BundledConfig(root, name, file.toAbsolutePath(), bytes));
        }
        return true;
    }

    /** Both hosts register their configuration entities before component discovery. */
    @ApiStatus.Internal
    public static String conditionalPath(ConfigOwner owner, String file, String key, ConfigDocument document) {
        UltiTools framework = UltiTools.getInstance();
        ConfigManager manager = framework == null ? null : framework.getConfigManager();
        if (manager == null) { return key; }
        var entities = manager.getAllConfigEntitiesForOwner(owner);
        var entity = entities == null ? null : entities.get(file);
        return entity == null ? key : com.ultikits.ultitools.abstracts.ConfigEntityPaths.sourceName(entity, document, key);
    }

    /** A copy prepared by this same host startup is not evidence of a previous successful startup. */
    @ApiStatus.Internal
    public static boolean hasPreparedWrite(ConfigOwner owner, String file) {
        HostInitialization startup = startupFor(owner.key());
        if (startup == null) { return false; }
        Path path = startupPath(owner.configFile(file).toPath());
        return startup.writes.stream().anyMatch(write -> write.path().equals(path));
    }

    /** Reads exactly the verified bytes available to this owner at startup, not its in-memory field defaults. */
    @ApiStatus.Internal
    public static ConfigLoadResult readStartupConfig(ConfigOwner owner, Path file) {
        HostInitialization startup = startupFor(owner.key());
        if (startup == null) { return ConfigDocument.load(file); }
        byte[] projected = startup.projected.get(startupPath(file));
        var loaded = ConfigDocument.loadForStartup(file, projected);
        startup.readPaths.putIfAbsent(file, loaded.fingerprint());
        return loaded;
    }

    /** Runs the normal gate. A staged write captures its failure handler before advancing the prepared view. */
    @ApiStatus.Internal
    public static OperatorFileWriter.Result writeStartupConfig(ConfigOwner owner, Path file, OwnedPaths owned,
            String expected, Consumer<ConfigDocument> edit, Supplier<Consumer<IOException>> prepareFailureHandler) throws IOException {
        HostInitialization startup = startupFor(owner.key());
        if (startup == null) { return OperatorFileWriter.write(file, owned, expected, edit); }
        Path path = startupPath(file);
        return OperatorFileWriter.prepareStartupWrite(file, owned, expected, edit, startup.projected.get(path),
                (bytes, write) -> {
                    var prepared = new PreparedWrite(path, write, prepareFailureHandler.get());
                    startup.projected.put(path, bytes);
                    startup.writes.add(prepared);
                });
    }

    private static Path startupPath(Path path) {
        return path.toAbsolutePath().normalize();
    }

    private boolean isConfigDirectory(ConfigOwner owner, File file, AbstractConfigEntity entity) {
        // A registered directory that is gone has no entries. It never becomes a single file of that name.
        if (file.isDirectory() || registeredDirectories(owner).containsKey(file)) { return true; }
        HostInitialization startup = startupFor(owner.key());
        String entityPath = entity.getConfigFilePath();
        if (entityPath != null && startupPath(file.toPath()).equals(startupPath(new File(owner.configFolder(), entityPath).toPath()))
                && ConfigOwner.missingDirectory(file, startup == null ? Set.of() : startup.projected.keySet())) { return true; }
        if (startup == null || file.exists()) { return false; }
        Path folder = startupPath(file.toPath());
        return startup.projected.keySet().stream().anyMatch(path -> !path.equals(folder) && path.startsWith(folder));
    }

    // Compare the spelling in the listing even when the old path still opens the renamed file.
    private static boolean missingEntry(Set<String> names, File file, LinkOption... options) {
        String name = file.getName();
        return !names.contains(name) && (Files.notExists(file.toPath(), options)
                || names.stream().anyMatch(name::equalsIgnoreCase));
    }

    Set<String> configDirectoryEntries(ConfigOwner owner, File file) {
        Set<String> entries = new LinkedHashSet<>();
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children == null) {
                throw new ConfigurationException(ErrorCode.CONFIG_LOAD_FAILED, "Cannot list the configuration directory '"
                        + registeredPath(owner, file) + "'. Check that the server may read it.");
            }
            Arrays.stream(children).filter(File::isFile).map(File::getName).forEach(entries::add);
        }
        HostInitialization startup = startupFor(owner.key());
        if (startup != null) {
            Path folder = startupPath(file.toPath());
            for (Path path : startup.projected.keySet()) {
                if (!folder.equals(path.getParent())) { continue; }
                File projected = new File(file, path.getFileName().toString());
                if (!projected.exists()) { entries.add(projected.getName()); }
            }
        }
        return entries;
    }

    /** Shared refusal guard, checked before any configuration monitor or registry access.
     * @param plugin module, possibly absent for an uninitialized entity
     * @param operation operation name or entity path
     * @return whether the current caller may perform the operation
     */
    @org.jetbrains.annotations.ApiStatus.Internal
    public static boolean permitsConfigThread(UltiToolsPlugin plugin, String operation) {
        return permitsConfigThreadForOwner(UltiToolsPlugin.configOwner(plugin), operation);
    }

    /** Shared refusal guard for configuration operations on either kind of host. */
    @org.jetbrains.annotations.ApiStatus.Internal
    public static boolean permitsConfigThreadForOwner(ConfigOwner owner, String operation) {
        if (org.bukkit.Bukkit.getServer() == null || org.bukkit.Bukkit.isPrimaryThread()) { return true; }
        org.bukkit.Bukkit.getLogger().log(Level.WARNING, new Diagnostic(ErrorCode.CONFIG_OPERATION_WRONG_THREAD,
                "Configuration " + operation + " for " + (owner == null ? "module" : owner.kindLabel()) + " '"
                        + (owner == null ? "<uninitialized>" : owner.name()) + "' called off the server thread ("
                        + Thread.currentThread().getName() + "); operation refused").render());
        return false;
    }

    private static void requireConfigThread(ConfigOwner owner, String operation) {
        if (!permitsConfigThreadForOwner(owner, operation)) {
            throw new IllegalStateException(new Diagnostic(ErrorCode.CONFIG_OPERATION_WRONG_THREAD,
                    "Configuration " + operation + " requires the server thread").render());
        }
    }

    private void beginBatch(Object ownerKey) {
        InitializationBatch batch = initializationBatch.get();
        if (batch == null) { batch = new InitializationBatch(); initializationBatch.set(batch); }
        batch.depth++;
        batch.before.computeIfAbsent(ownerKey, this::snapshotRegisteredEntities);
    }

    private void endBatch(boolean accepted) {
        InitializationBatch batch = initializationBatch.get();
        if (batch == null) { return; }
        if (!accepted) {
            initializationBatch.remove();
            batch.entities.forEach(AbstractConfigEntity::discardInitializationWrite);
            batch.before.forEach(this::rollBackRegisteredEntities);
            return;
        }
        if (--batch.depth != 0) { return; }
        initializationBatch.remove();
        batch.directories.forEach((key, directories) ->
                configDirectories.computeIfAbsent(key, unused -> new HashMap<>()).putAll(directories));
        for (AbstractConfigEntity entity : batch.entities) {
            try { entity.flushInitializationWrite(); }
            catch (IOException failure) {
                java.util.logging.Logger.getLogger(ConfigManager.class.getName()).warning(
                        com.ultikits.ultitools.abstracts.ConfigEntityPaths.ownerLabel(entity)
                        + ": Configuration initialization write failed: " + entity.getConfigFilePath()
                        + "; file will not be overwritten until reload: " + failure.getClass().getSimpleName());
            }
        }
    }

    /**
     * Registers a configuration entity. Registering a directory again drops missing files,
     * loads new files and replaces instances of a different class. Instances of the same
     * class keep their values and receive future reloads. If a file is deleted and recreated
     * between calls, it looks like an ordinary edit. Call {@link AbstractConfigEntity#reload()}
     * on the retained instance to read the replacement.
     * As of 7.14.1, {@code /ul reload} also picks up additions and removals in registered directories.
     * Registering the same directory and class again leaves out new files that cannot be loaded and logs a warning.
     *
     * @param ultiToolsPlugin UltiTools module
     * @param configEntity    Config entity
     */
    public void register(UltiToolsPlugin ultiToolsPlugin, AbstractConfigEntity configEntity) throws IOException {
        registerForOwner(UltiToolsPlugin.configOwner(ultiToolsPlugin), configEntity, () -> prepareConverters(ultiToolsPlugin));
    }

    void registerForOwner(ConfigOwner owner, AbstractConfigEntity configEntity) throws IOException {
        registerForOwner(owner, configEntity, () -> ConverterRegistry.forOwner(owner));
    }

    private void registerForOwner(ConfigOwner owner, AbstractConfigEntity configEntity,
            Supplier<ConverterRegistry> converterRegistry) throws IOException {
        if (!permitsConfigThreadForOwner(owner, "register")) { return; }
        ConfigEntity annotation = ReflectionUtil.getAnnotation(configEntity.getClass(), ConfigEntity.class);
        boolean directory = annotation != null && isConfigDirectory(owner,
                new File(owner.configFolder(), annotation.value()), configEntity);
        if (!directory) { registerImmediate(owner, configEntity, converterRegistry); return; }
        registerBatch(owner.key(), () -> registerImmediate(owner, configEntity, converterRegistry));
    }

    private void registerBatch(Object ownerKey, Runnable registration) {
        AtomicConfigWriter.withDirectoryMaintenance(() -> {
            beginBatch(ownerKey);
            boolean accepted = false;
            try { registration.run(); accepted = true; }
            finally { endBatch(accepted); }
        });
    }

    private void registerImmediate(ConfigOwner owner, AbstractConfigEntity configEntity,
            Supplier<ConverterRegistry> converterRegistry) {
        ConfigEntity annotation = ReflectionUtil.getAnnotation(configEntity.getClass(), ConfigEntity.class);
        if (annotation == null) {
            return;
        }
        if (annotation.value().isEmpty()) {
            return;
        }
        ConverterRegistry registry = converterRegistry.get();
        registry.checkEntityFieldsForOwner(configEntity.getClass(), owner, annotation.value());
        File folder = owner.configFolder();
        File file = new File(folder, annotation.value());
        if (isConfigDirectory(owner, file, configEntity)) {
            // #358 Part 1: a directory config expands to one entity per matching file in the
            // loop below - a later file's refusal must not leave an earlier file's entity
            // stranded in pluginConfigMap. Snapshot what this plugin already held before this
            // call and roll back to exactly that snapshot on any refusal, so this directory's
            // registration is all-or-nothing rather than a half-populated map.
            Map<String, AbstractConfigEntity> registeredBeforeThisCall = snapshotRegisteredEntities(owner.key());
            Set<String> entries = configDirectoryEntries(owner, file);
            for (String path : registeredBeforeThisCall.keySet()) {
                File registered = new File(folder, path);
                // Staged defaults can exist only in entries. An unreadable path is not proof of deletion.
                if (path.endsWith(".yml") && file.equals(registered.getParentFile())
                        && missingEntry(entries, registered, LinkOption.NOFOLLOW_LINKS)) {
                    pluginConfigMap.get(owner.key()).remove(path);
                }
            }
            ConfigDirectory known = registeredDirectories(owner).get(file);
            boolean again = known != null && known.type() == configEntity.getClass();
            Map<Level, Map<String, Integer>> notices = new LinkedHashMap<>();
            for (String name : entries) {
                if (!name.endsWith(".yml")) {
                    continue;
                }
                // Gate-1 review finding (line 62): constructing abstractConfigEntity used to sit
                // OUTSIDE this try block, so a path-dependent constructor failure on a LATER file
                // (ReflectionUtil.newInstance wraps a reflective constructor failure as a
                // RuntimeException) escaped this loop without ever reaching the catch below -
                // every earlier file's entity stayed registered, un-rolled-back. Construction is
                // now inside the guarded region too.
                try {
                    String path = registeredPath(owner, new File(file, name));
                    AbstractConfigEntity existing = registeredBeforeThisCall.get(path);
                    if (existing != null && existing.getClass() == configEntity.getClass()) {
                        continue;
                    }
                    if (existing == null && again) {
                        loadNewFile(known, path); // as a reload does: a refused file must not fail the module's onReload
                        continue;
                    }
                    var entry = ReflectionUtil.newInstance(configEntity.getClass(), path);
                    addConfigEntity(owner, entry, registry, deferred -> entry.initForOwner(owner, deferred,
                            (level, message) -> notices.computeIfAbsent(level, ignored -> new LinkedHashMap<>())
                                    .merge(message, 1, Integer::sum)));
                } catch (RuntimeException e) {
                    rollBackRegisteredEntities(owner.key(), registeredBeforeThisCall);
                    throw e;
                }
            }
            notices.forEach((level, messages) -> messages.forEach((message, count) -> LOGGER.log(level,
                    owner.diagnosticLabel() + ", directory '" + annotation.value() + "', " + count + " files: " + message)));
            ConfigDirectory previous = initializationBatch.get().directories.computeIfAbsent(owner.key(), unused -> new HashMap<>())
                    .put(file, new ConfigDirectory(owner, configEntity.getClass()));
            HostInitialization startup = startupFor(owner.key());
            if (previous == null && known == null
                    && ConfigOwner.missingDirectory(file, startup == null ? Set.of() : startup.projected.keySet())) {
                LOGGER.info(owner.diagnosticLabel() + ": treating missing configuration path '" + annotation.value()
                        + "' as an empty directory.");
            }
        } else {
            addConfigEntity(owner, configEntity, registry, deferred -> configEntity.initForOwner(owner, deferred));
        }
    }

    private ConverterRegistry prepareConverters(UltiToolsPlugin plugin) {
        if (ConverterRegistry.hasModule(plugin)) {
            return ConverterRegistry.forModule(plugin);
        }
        return ConverterRegistry.prepareModule(plugin, DependencyUtils.getPluginPackages(plugin),
                plugin.getClass().getClassLoader());
    }

    @FunctionalInterface
    private interface Initializer {
        void initialize(boolean deferred) throws IOException;
    }

    private void addConfigEntity(ConfigOwner owner, AbstractConfigEntity configEntity, ConverterRegistry registry,
            Initializer initializer) {
        registry.checkEntityFieldsForOwner(configEntity.getClass(), owner, configEntity.getConfigFilePath());
        try {
            InitializationBatch batch = initializationBatch.get();
            if (batch != null) { batch.entities.add(configEntity); }
            initializer.initialize(batch != null);
        } catch (IOException e) {
            UltiTools.getInstance().getLogger().log(Level.WARNING, owner.diagnosticLabel() + ": Configuration initialization failed! File path: " + configEntity.getConfigFilePath());
        }
        Map<String, AbstractConfigEntity> configMap = pluginConfigMap.computeIfAbsent(owner.key(), unused -> new HashMap<>());
        configMap.put(configEntity.getConfigFilePath(), configEntity);
    }

    /**
     * Snapshots the complete config-file-path-to-entity mapping {@code ownerKey} already
     * holds in {@link #pluginConfigMap}, before a caller is about to register a batch of entities
     * in one call. Used by {@link #register(UltiToolsPlugin, AbstractConfigEntity)}'s directory
     * branch, {@link #registerAll(UltiToolsPlugin, String, ClassLoader)}, and {@link
     * #registerAll(UltiToolsPlugin, String[], ClassLoader)} to restore precisely what existed
     * before this call, on a refusal, without touching anything a prior call already committed
     * (#358 Part 1).
     * <p>
     * Gate-1 review finding: an earlier version of this snapshot captured only the KEY set, and
     * {@link #rollBackRegisteredEntities} retained those keys via {@code retainAll} rather than
     * restoring their values. That is correct only when a batch never replaces an already-
     * registered path with a different entity instance before failing - but a supported flow
     * (e.g. {@code registerAll} scanning a path a module also registered directly via {@code
     * getAllConfigs()}) can do exactly that, per {@code ConfigManagerDualPathRegistrationTest}.
     * Capturing entity VALUES, not just keys, is what lets a rollback actually restore the
     * original entity rather than silently keeping whatever replaced it.
     *
     * @param ownerKey the token whose current registrations to snapshot
     * @return a defensive copy of the currently-registered path-to-entity map, or an empty map
     *         if none
     */
    private Map<String, AbstractConfigEntity> snapshotRegisteredEntities(Object ownerKey) {
        Map<String, AbstractConfigEntity> configMap = pluginConfigMap.get(ownerKey);
        return configMap == null ? Collections.emptyMap() : new HashMap<>(configMap);
    }

    /**
     * Restores {@code ownerKey}'s entry in {@link #pluginConfigMap} to exactly {@code
     * entitiesToRestore} - not just the same key set, but the same path-to-entity VALUES, so a
     * path this call replaced with a different entity before failing is restored to the entity
     * that was actually there before the call started (see {@link
     * #snapshotRegisteredEntities}'s javadoc for why key-only retention was insufficient). The
     * cleanup half of #358 Part 1's all-or-nothing registration.
     *
     * @param ownerKey the token whose registrations to roll back
     * @param entitiesToRestore the path-to-entity map to restore, as captured before this call
     *                          started
     */
    private void rollBackRegisteredEntities(Object ownerKey, Map<String, AbstractConfigEntity> entitiesToRestore) {
        if (entitiesToRestore.isEmpty()) {
            pluginConfigMap.remove(ownerKey);
            return;
        }
        Map<String, AbstractConfigEntity> configMap = pluginConfigMap.computeIfAbsent(ownerKey, unused -> new HashMap<>());
        configMap.clear();
        configMap.putAll(entitiesToRestore);
    }

    /**
     * Register the config entities in the specified package found in the module's own code source.
     *
     * @param plugin      UltiTools module
     * @param packageName Package name
     * @param classLoader Class loader for resolving candidates, not a source of scan roots
     */
    public void registerAll(UltiToolsPlugin plugin, String packageName, ClassLoader classLoader) {
        if (!permitsConfigThread(plugin, "registerAll")) { return; }
        ConfigOwner owner = UltiToolsPlugin.configOwner(plugin);
        registerScannedConfigs(owner, () -> ConverterRegistry.prepareSelectedConfigs(
                plugin, new String[]{packageName}, classLoader), entity -> register(plugin, entity));
    }

    List<AbstractConfigEntity> registerAllForOwner(ConfigOwner owner, String[] packages, ClassLoader loader) {
        Set<Class<?>> classes = ConverterRegistry.prepareSelectedConfigsForOwner(owner, packages, loader);
        if (classes.isEmpty()) {
            return List.of();
        }
        requireConfigThread(owner, "registerAll");
        registerScannedConfigs(owner, () -> classes, entity -> registerForOwner(owner, entity));
        return List.copyOf(snapshotRegisteredEntities(owner.key()).values());
    }

    @FunctionalInterface
    private interface ConfigRegistrar {
        void register(AbstractConfigEntity entity) throws IOException;
    }

    private void registerScannedConfigs(ConfigOwner owner, Supplier<Set<Class<?>>> select, ConfigRegistrar registrar) {
        try {
            registerBatch(owner.key(), () -> {
                for (Class<?> candidate : select.get()) { registerScannedConfig(owner, candidate, registrar); }
            });
        } finally {
            ModuleScanDiagnostics.emitSummary(owner.diagnosticLabel());
        }
    }

    private static void registerScannedConfig(ConfigOwner owner, Class<?> candidate, ConfigRegistrar registrar) {
        String path = candidate.getAnnotation(ConfigEntity.class).value();
        AbstractConfigEntity entity;
        try {
            entity = instantiateScannedConfig(candidate, path);
        } catch (LinkageError failure) {
            ModuleScanDiagnostics.recordSkippedClass(owner.diagnosticLabel(), candidate.getName(), failure);
            return;
        } catch (InstantiationException | InvocationTargetException | IllegalAccessException | NoSuchMethodException failure) {
            throw ConfigurationException.unconstructable(candidate.getName(), failure);
        }
        try {
            registrar.register(entity);
        } catch (IOException failure) {
            throw ConfigurationException.loadFailed(path, failure);
        }
    }

    static void bindConfigTypes(SimpleContainer context, List<AbstractConfigEntity> entities) {
        for (var entity : entities) {
            bindConfigType(context, entity);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T extends AbstractConfigEntity> void bindConfigType(SimpleContainer context, T entity) {
        context.registerType((Class<T>) entity.getClass(), entity);
    }

    static void bindNamedConfigs(SimpleContainer context, List<AbstractConfigEntity> entities) {
        for (var entity : entities) {
            String name = entity.getClass().getSimpleName();
            context.registerSingleton(Character.toLowerCase(name.charAt(0)) + name.substring(1), entity);
        }
    }

    private static AbstractConfigEntity instantiateScannedConfig(Class<?> configClass, String path)
            throws InstantiationException, InvocationTargetException, IllegalAccessException, NoSuchMethodException {
        try {
            return (AbstractConfigEntity) configClass.getDeclaredConstructor(String.class).newInstance(path);
        } catch (NoSuchMethodException missingPathConstructor) {
            return (AbstractConfigEntity) configClass.getDeclaredConstructor().newInstance();
        }
    }

    /**
     * Registers {@code @ConfigEntity} classes from the module's own code source across multiple
     * scan packages as one atomic batch (CR-01, #358 Part 1 gate-1 finding).
     * <p>
     * A sequence of single-package calls would leave previously committed registrations in place
     * if a later package failed. This overload rolls back the whole batch, including writes
     * buffered during initialization, if any package fails.
     *
     * @param plugin       UltiTools module
     * @param packageNames every package name to scan, in the order {@code
     *                     DependencyUtils.getPluginPackages} returns them
     * @param classLoader  Class loader for resolving candidates, not a source of scan roots
     */
    public void registerAll(UltiToolsPlugin plugin, String[] packageNames, ClassLoader classLoader) {
        if (!permitsConfigThread(plugin, "registerAll")) { return; }
        registerBatch(plugin, () -> registerAllPackages(plugin, packageNames, classLoader));
    }

    private void registerAllPackages(UltiToolsPlugin plugin, String[] packageNames, ClassLoader classLoader) {
        ConverterRegistry.prepareSelectedConfigs(plugin, packageNames, classLoader);
        Map<String, AbstractConfigEntity> registeredBeforeThisPlugin = snapshotRegisteredEntities(plugin);
        try {
            for (String packageName : packageNames) {
                registerAll(plugin, packageName, classLoader);
            }
        } catch (RuntimeException e) {
            rollBackRegisteredEntities(plugin, registeredBeforeThisPlugin);
            throw e;
        }
    }

    /**
     * Get config entity.
     *
     * @param plugin UltiTools module
     * @param type   Config entity type
     * @param <T>    Config entity type
     * @return Config entity
     */
    public <T extends AbstractConfigEntity> T getConfigEntity(UltiToolsPlugin plugin, Class<T> type) {
        Map<String, AbstractConfigEntity> configMap = registeredForOwner(UltiToolsPlugin.configOwner(plugin), "getConfigEntity");
        if (configMap == null) {
            return null;
        }
        for (AbstractConfigEntity configEntity : configMap.values()) {
            if (type.isInstance(configEntity)) {
                return type.cast(configEntity);
            }
        }
        return null;
    }

    /**
     * Get config entity by path.
     *
     * @param plugin UltiTools module
     * @param path   Config entity path
     * @param type   Config entity type
     * @param <T>    Config entity type
     * @return the entity registered for {@code path}, or {@code null} if none is registered
     *         (a registered entity of another type throws {@link ClassCastException})
     */
    public <T extends AbstractConfigEntity> T getConfigEntity(UltiToolsPlugin plugin, String path, Class<T> type) {
        Map<String, AbstractConfigEntity> configMap = registeredForOwner(UltiToolsPlugin.configOwner(plugin), "getConfigEntity " + path);
        if (configMap == null) {
            return null;
        }
        AbstractConfigEntity configEntity = configMap.get(path);
        if (configEntity == null) {
            return null;
        }
        return type.cast(configEntity);
    }

    /**
     * Get all config entities by type.
     *
     * @param plugin UltiTools module
     * @param type   Config entity type
     * @param <T>    Config entity type
     * @return Config entity list
     */
    public <T extends AbstractConfigEntity> List<T> getConfigEntities(UltiToolsPlugin plugin, Class<T> type) {
        return getConfigEntitiesForOwner(UltiToolsPlugin.configOwner(plugin), type);
    }

    <T extends AbstractConfigEntity> List<T> getConfigEntitiesForOwner(ConfigOwner owner, Class<T> type) {
        Map<String, AbstractConfigEntity> configMap = registeredForOwner(owner, "getConfigEntities");
        if (configMap == null) {
            return Collections.emptyList();
        }
        List<T> configs = new ArrayList<>();
        for (AbstractConfigEntity configEntity : configMap.values()) {
            if (type.isInstance(configEntity)) {
                configs.add(type.cast(configEntity));
            }
        }
        return configs;
    }

    /**
     * Get all config entities for a plugin.
     *
     * @param plugin UltiTools module
     * @return All config entities
     */
    public Map<String, AbstractConfigEntity> getAllConfigEntities(UltiToolsPlugin plugin) {
        return getAllConfigEntitiesForOwner(UltiToolsPlugin.configOwner(plugin));
    }

    Map<String, AbstractConfigEntity> getAllConfigEntitiesForOwner(ConfigOwner owner) {
        Map<String, AbstractConfigEntity> registered = registeredForOwner(owner, "getAllConfigEntities");
        return registered == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(registered));
    }

    private Map<String, AbstractConfigEntity> registeredForOwner(ConfigOwner owner, String operation) {
        requireConfigThread(owner, operation);
        return owner == null ? null : pluginConfigMap.get(owner.key());
    }

    /** Releases one module's configuration entities after unload.
     * @param plugin unloaded module instance
     */
    @org.jetbrains.annotations.ApiStatus.Internal
    public void unregisterAll(UltiToolsPlugin plugin) {
        unregisterAllForOwner(UltiToolsPlugin.configOwner(plugin));
    }

    void unregisterAllForOwner(ConfigOwner owner) {
        if (!permitsConfigThreadForOwner(owner, "unregisterAll") || owner == null) { return; }
        pluginConfigMap.remove(owner.key());
        configDirectories.remove(owner.key());
        directoryNotes.remove(owner.key());
    }

    Set<UltiToolsPlugin> registeredOwners(Class<?> moduleClass) {
        requireConfigThread(null, "registeredOwners");
        Set<UltiToolsPlugin> owners = Collections.newSetFromMap(new IdentityHashMap<>());
        for (var registry : List.of(pluginConfigMap, configDirectories)) {
            for (Object key : registry.keySet()) {
                if (key instanceof UltiToolsPlugin owner && owner.getClass() == moduleClass) { owners.add(owner); }
            }
        }
        return owners;
    }

    List<String> unsavedPaths(UltiToolsPlugin plugin) {
        Map<String, AbstractConfigEntity> entities = registeredForOwner(UltiToolsPlugin.configOwner(plugin), "unsavedPaths");
        List<String> paths = new ArrayList<>();
        if (entities != null) {
            for (String path : new TreeSet<>(entities.keySet())) {
                for (String key : entities.get(path).unsavedEntryPaths()) { paths.add(path + ":" + key); }
            }
        }
        return paths;
    }

    /**
     * Reload all configs.
     * As of 7.14.1, first update each registered directory. Drop entries whose files are gone, load new
     * {@code .yml} files and warn about new files that could not be loaded. If the reload fails, restore
     * the previous list of configurations.
     * <p>
     * Since 6.3.0 (#589) a configuration that fails to reload is not logged and skipped: the failure
     * propagates, so the module's reload reports it ({@code /ul reload <name>} replies that the module
     * did not reload, naming the file and the cause). A configuration whose file cannot be read or
     * parsed throws {@link ConfigurationException} from its own {@code reload()}; an
     * {@link IOException} is rethrown as a {@link ConfigurationException} naming the file. The first
     * failure stops the remaining configurations of this module, as a validation failure always has;
     * the failed one keeps its running values.
     *
     * @param plugin UltiTools module
     * @throws ConfigurationException if a configuration fails to reload
     */
    public void reloadConfigs(UltiToolsPlugin plugin) {
        reloadConfigsForOwner(UltiToolsPlugin.configOwner(plugin));
    }

    void reloadConfigsForOwner(ConfigOwner owner) {
        if (!permitsConfigThreadForOwner(owner, "reloadConfigs") || owner == null) { return; }
        if (!configDirectories.containsKey(owner.key())) {
            var entities = pluginConfigMap.get(owner.key());
            if (entities != null) { AtomicConfigWriter.withDirectoryMaintenance(() -> reloadEntities(entities.values())); }
            return;
        }
        directoryNotes.remove(owner.key());
        AtomicConfigWriter.withDirectoryMaintenance(() -> reloadHost(owner));
    }

    /** Brings the registered directories up to date with their files, then reloads the configurations that remain. */
    private void reloadHost(ConfigOwner owner) {
        Map<String, AbstractConfigEntity> before = snapshotRegisteredEntities(owner.key());
        Set<String> refused = new TreeSet<>();
        Map<String, AbstractConfigEntity> now;
        boolean reloaded = false;
        try {
            // First, so that the change listeners of the remaining configurations already see the new list.
            new TreeMap<>(registeredDirectories(owner)).forEach((folder, directory) -> readAgain(folder, directory, refused));
            now = snapshotRegisteredEntities(owner.key());
            reloadEntities(now.keySet().stream().filter(before::containsKey).map(now::get).toList());
            reloaded = true;
        } finally {
            if (!reloaded) { rollBackRegisteredEntities(owner.key(), before); }
        }
        Set<String> removed = new TreeSet<>(before.keySet());
        removed.removeAll(now.keySet());
        Set<String> added = new TreeSet<>(now.keySet());
        added.removeAll(before.keySet());
        if (!added.isEmpty()) { LOGGER.info(owner.diagnosticLabel() + " loaded new configuration files: " + listed(added)); }
        noteDirectories(owner, RELOAD_FILES_REMOVED, removed);
        noteDirectories(owner, RELOAD_FILES_NOT_LOADED, refused);
        // Without this, dropping the only file or loading the first one would run no @OnConfigChange method.
        removed.forEach(path -> BeanReloadHooks.configReloaded(owner, before.get(path)));
        added.forEach(path -> BeanReloadHooks.configReloaded(owner, now.get(path)));
    }

    /** Drops the entries of one registered directory whose file is gone and loads the files that have no entry. */
    private void readAgain(File folder, ConfigDirectory directory, Set<String> refused) {
        ConfigOwner owner = directory.owner();
        Set<String> entries = configDirectoryEntries(owner, folder);
        Map<String, AbstractConfigEntity> registered = snapshotRegisteredEntities(owner.key());
        registered.forEach((path, entity) -> {
            File file = new File(owner.configFolder(), path);
            // Follows a link, as the load does. A path that cannot be checked is not proof of deletion.
            if (entity.getClass() == directory.type() && folder.equals(file.getParentFile())
                    && missingEntry(entries, file)) {
                pluginConfigMap.get(owner.key()).remove(path);
            }
        });
        for (String name : entries) {
            String path = registeredPath(owner, new File(folder, name));
            if (path.endsWith(".yml") && !registered.containsKey(path) && !loadNewFile(directory, path)) { refused.add(path); }
        }
    }

    /** Loads one file that appeared after its directory was registered. A file that cannot be loaded is left out. */
    @SuppressWarnings("PMD.AvoidCatchingGenericException") // one new file's failure must not stop the others
    private boolean loadNewFile(ConfigDirectory directory, String path) {
        ConfigOwner owner = directory.owner();
        String detail;
        try {
            AbstractConfigEntity entity = ReflectionUtil.newInstance(directory.type(), path);
            addConfigEntity(owner, entity, ConverterRegistry.forOwner(owner),
                    deferred -> entity.initForOwner(owner, deferred, null));
            if (!entity.isLastLoadUnparseable() || entity.isProtectedByFailedInitializationWrite()) { return true; }
            pluginConfigMap.get(owner.key()).remove(path); // the load has logged why the file cannot be read
            return false;
        } catch (ConfigurationException failure) {
            detail = newFileFailureDetail(owner, failure);
        } catch (RuntimeException failure) {
            Throwable cause = failure;
            // A module can supply a cycle or a throwing getCause().
            for (int depth = 0; depth < 32; depth++) {
                Throwable next = Diagnostic.causeOf(cause);
                if (next == null) { break; }
                cause = next;
            }
            // A third-party exception message can quote file contents.
            detail = cause.getClass().getName();
        }
        LOGGER.warning(owner.diagnosticLabel() + " did not load the new configuration file '" + path
                + "' and runs without it. Fix the file, then run /ul reload; no restart is needed. Cause: " + detail);
        return false;
    }

    /** A new file is initialized as at startup, but the warning already names its host and explains how to retry. */
    private static String newFileFailureDetail(ConfigOwner owner, ConfigurationException failure) {
        String detail = Diagnostic.descriptionOf(failure);
        if (detail == null) { return failure.getClass().getName(); }
        String prefix = owner.diagnosticLabel() + " refused to load: ";
        if (detail.startsWith(prefix)) { detail = detail.substring(prefix.length()); }
        String startupAdvice = " - fix the value(s) and restart.";
        if (detail.endsWith(startupAdvice)) {
            return detail.substring(0, detail.length() - startupAdvice.length()) + ".";
        }
        if (detail.endsWith("Keep one form of each setting and restart.")) {
            return detail.substring(0, detail.length() - " and restart.".length()) + ".";
        }
        return detail;
    }

    private void noteDirectories(ConfigOwner owner, MessageKey key, Set<String> paths) {
        if (!paths.isEmpty()) {
            String note = FrameworkMessages.plain(key, Arg.string("files", listed(paths)));
            directoryNotes.computeIfAbsent(owner.key(), unused -> new ArrayList<>()).add(note);
            if (RELOAD_FILES_REMOVED.equals(key) && !BeanReloadHooks.isDeferringFor(owner)) {
                LOGGER.info(owner.diagnosticLabel() + " " + note);
            }
        }
    }

    private static String listed(Set<String> paths) {
        String first = String.join(", ", paths.stream().limit(PATHS_LISTED).toList());
        return paths.size() <= PATHS_LISTED ? first : first + ", +" + (paths.size() - PATHS_LISTED);
    }

    /** What the owner's directories and configurations have to report about their last load, one line each. */
    List<String> loadWarningsForOwner(ConfigOwner owner) {
        List<String> warnings = new ArrayList<>(directoryNotes.getOrDefault(owner.key(), List.of()));
        snapshotRegisteredEntities(owner.key()).values().forEach(entity -> warnings.addAll(entity.loadWarnings()));
        return warnings;
    }

    private static void reloadEntities(Collection<AbstractConfigEntity> entities) {
        for (AbstractConfigEntity configEntity : entities) {
            try {
                configEntity.reload();
            } catch (IOException e) {
                throw new ConfigurationException(ErrorCode.CONFIG_LOAD_FAILED,
                        "Cannot reload " + configEntity.getConfigFilePath() + ": " + e.getClass().getSimpleName(), e);
            }
        }
    }

    /**
     * Rewrites the framework comment lines of every configuration of {@code plugin} in the module's current
     * language (#594), through {@link AbstractConfigEntity#refreshFrameworkComments()}: a comment-only write
     * through the config write gate, owning only the comment lines the framework identifies as its own, never a
     * value, a key or another comment line. The module's reload calls this right after it rebuilds the module's
     * language, which happens after {@link #reloadConfigs} read the files, and before the module's own reload
     * hook. One entity's failure is one warning naming its file and the failure's class, and the others still run.
     *
     * @param plugin UltiTools module
     * @since 6.3.0
     */
    @org.jetbrains.annotations.ApiStatus.Internal
    public void refreshFrameworkComments(UltiToolsPlugin plugin) {
        refreshFrameworkCommentsForOwner(UltiToolsPlugin.configOwner(plugin));
    }

    void refreshFrameworkCommentsForOwner(ConfigOwner owner) {
        if (!permitsConfigThreadForOwner(owner, "refreshFrameworkComments") || owner == null) { return; }
        Map<String, AbstractConfigEntity> configMap = pluginConfigMap.get(owner.key());
        if (configMap == null) {
            return;
        }
        AtomicConfigWriter.withDirectoryMaintenance(() -> refreshComments(owner, configMap.values()));
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException") // one entity's failure must not stop the others or the reload
    private static void refreshComments(ConfigOwner owner, Collection<AbstractConfigEntity> entities) {
        for (AbstractConfigEntity configEntity : entities) {
            try {
                configEntity.refreshFrameworkComments();
            } catch (RuntimeException failure) {
                // Values are deliberately omitted: the failure's message may quote file content.
                UltiTools.getInstance().getLogger().log(Level.WARNING, owner.diagnosticLabel() + ": Cannot refresh comments in "
                        + configEntity.getConfigFilePath() + ": " + failure.getClass().getSimpleName()
                        + "; the file keeps its comments");
            }
        }
    }

    /**
     * Writes nothing; reports, as {@link #reportUnsavedAtStop()} does, every registered configuration that holds module
     * changes never saved.
     * <p>
     * Until 6.3.0 this saved every changed configuration at server stop. As of 6.3.0 nothing writes configuration at
     * server stop, module unload or module replacement (maintainer decision of 2026-10-04, "what code may write, by file
     * type": no shutdown save of whole entities), because a lifecycle event is not an operator's request to write and a
     * whole-entity save at stop could write over what the operator changed on disk. A module persists a change when it
     * makes it: {@link AbstractConfigEntity#save()} for a change the operator asked for through the module (it writes
     * only what the module changed, where the file still holds what was read), or
     * {@link AbstractConfigEntity#saveOperatorChange(String...)} to write exactly the settings an operator's command names.
     *
     * @deprecated as of 6.3.0 this writes nothing; persist changes with {@link AbstractConfigEntity#save()} or
     *             {@link AbstractConfigEntity#saveOperatorChange(String...)} when they are made
     */
    @Deprecated(since = "6.3.0")
    public void saveAll() {
        reportUnsavedAtStop();
    }

    /**
     * Reports, at server stop, every registered configuration that holds module changes never saved: one WARNING per
     * configuration names its file and the changed entry keys, never a value, and says they are not written. Nothing is
     * written - no configuration file is touched at server stop (maintainer decision of 2026-10-04). A configuration whose
     * file could not be read or parsed the last time it was loaded is named once instead, as before (#510).
     * <p>
     * Framework-internal: {@code UltiTools#onDisable()} calls it for configurations still registered after every module
     * was unloaded; each module's own configurations are reported once, just before their release, during its unload at
     * stop. Registry access runs on the server thread; one entity's failure is logged and the others are still reported.
     *
     * @since 6.3.0
     */
    @org.jetbrains.annotations.ApiStatus.Internal
    public void reportUnsavedAtStop() {
        if (!permitsConfigThread(null, "reportUnsavedAtStop")) { return; }
        pluginConfigMap.forEach((key, configs) -> {
            if (key instanceof UltiToolsPlugin module) { reportUnsaved(UltiToolsPlugin.configOwner(module), configs); }
        });
    }

    // At shutdown and at a normal unload or uninstall (17-65 review round 1 R65-I5): reports this exact owner's
    // never-saved changes, after its unload hook and before its release. Writes nothing (maintainer decision
    // 2026-10-04); the name is historical.
    void saveForShutdown(UltiToolsPlugin plugin) {
        reportUnsavedForOwner(UltiToolsPlugin.configOwner(plugin));
    }

    void reportUnsavedForOwner(ConfigOwner owner) {
        if (!permitsConfigThreadForOwner(owner, "saveForShutdown") || owner == null) { return; }
        Map<String, AbstractConfigEntity> entities = pluginConfigMap.get(owner.key());
        if (entities != null) { reportUnsaved(owner, entities); }
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException") // one entity's failure must not stop the others' reports
    private void reportUnsaved(ConfigOwner owner, Map<String, AbstractConfigEntity> configMap) {
        String lifecycleEnd = owner.key() instanceof UltiToolsPlugin ? "unloaded" : "disconnected";
        for (AbstractConfigEntity config : configMap.values()) {
            try {
                synchronized (config) {
                    if (config.isLastLoadUnparseable()) {
                        warnProtectedFileLeftAlone(owner, config);
                        continue;
                    }
                    if (!config.isModifiedSinceSnapshot()) {
                        continue;
                    }
                    List<String> keys = new ArrayList<>();
                    for (String key : config.unsavedEntryPaths()) { keys.add("'" + key + "'"); }
                    File file = new File(owner.configFolder(), config.getConfigFilePath());
                    // Values are deliberately omitted: any key may hold a credential.
                    UltiTools.getInstance().getLogger().log(Level.WARNING, new Diagnostic(ErrorCode.CONFIG_UNSAVED_CHANGES_DROPPED,
                            "Configuration file '" + file.getAbsolutePath() + "' holds " + owner.kindLabel() + " '" + owner.name()
                                    + "' changes that were never saved; they are not written and are dropped as the"
                                    + " " + owner.kindLabel() + " is " + lifecycleEnd + ": " + String.join(", ", keys)).render());
                }
            } catch (RuntimeException e) {
                UltiTools.getInstance().getLogger().log(Level.WARNING,
                        owner.diagnosticLabel() + ": Cannot report unsaved configuration changes: " + config.getConfigFilePath(), e);
            }
        }
    }

    /**
     * Logs, at server stop, that a configuration file was left alone because the framework could not
     * read or parse it when it last loaded it (#510) or could not write it at startup (#1812), and that any
     * in-memory change to that configuration was therefore not written.
     *
     * @param owner the configuration owner
     * @param config the entity that was skipped
     */
    private void warnProtectedFileLeftAlone(ConfigOwner owner, AbstractConfigEntity config) {
        File file = new File(owner.configFolder(), config.getConfigFilePath());
        if (config.isProtectedByFailedInitializationWrite()) {
            UltiTools.getInstance().getLogger().log(Level.WARNING, "Configuration file "
                    + file.getAbsolutePath() + " could not be written when it was last loaded, so nothing further was"
                    + " written to it and " + owner.kindLabel() + " " + owner.name() + "'s in-memory changes to this"
                    + " configuration were not saved. Check that the server may write to the file and its folder,"
                    + " then reload or restart.");
            return;
        }
        UltiTools.getInstance().getLogger().log(Level.WARNING, "Configuration file "
                + file.getAbsolutePath() + " could not be read or parsed when it was last loaded, so it was left"
                + " untouched and " + owner.kindLabel() + " " + owner.name() + "'s in-memory changes to this"
                + " configuration were not saved. Fix the file or its permissions, then reload or restart.");
    }

    /**
     * Builds a JSON string from all config entities using the provided extractor function.
     *
     * @param extractor function to extract JsonObject from config entity
     * @return JSON string
     */
    private String buildJsonFromConfigs(Function<AbstractConfigEntity, JsonObject> extractor) {
        Gson gson = new Gson();
        Map<String, Map<String, JsonObject>> res = new HashMap<>();
        for (Map.Entry<Object, Map<String, AbstractConfigEntity>> entry : pluginConfigMap.entrySet()) {
            if (!(entry.getKey() instanceof UltiToolsPlugin module)) { continue; }
            String name = UltiToolsPlugin.configOwner(module).name();
            Map<String, JsonObject> stringStringMap = res.computeIfAbsent(name, unused -> new HashMap<>());
            for (Map.Entry<String, AbstractConfigEntity> entityEntry : entry.getValue().entrySet()) {
                stringStringMap.put(entityEntry.getKey(), extractor.apply(entityEntry.getValue()));
            }
        }
        return gson.toJson(res);
    }

    /**
     * Get all comments.
     *
     * @return all comments
     */
    public final String getComments() {
        requireConfigThread(null, "getComments");
        return buildJsonFromConfigs(AbstractConfigEntity::getComments);
    }

    /**
     * Cast config to JSON format.
     *
     * @return config in JSON format
     */
    public final String toJson() {
        requireConfigThread(null, "toJson");
        return buildJsonFromConfigs(AbstractConfigEntity::toJsonObject);
    }

    /**
     * Load config from JSON string.
     *
     * <p>
     * Since 6.3.0, a value violating its {@code @Range}/{@code @NotEmpty}/{@code @Size}/
     * {@code @Pattern} constraint refuses with {@link com.ultikits.ultitools.exceptions.ConfigurationException}
     * instead of being written - the operator's file is not modified for that config entity
     * (SILENT-14).
     * <p>
     * Every touched entity is validated before persistence. All changed files are staged before
     * any replacement; effective and raw acknowledgments advance only after every commit succeeds.
     * An I/O or preparation refusal restores attempted files and every entity checkpoint, discards
     * temporaries, and rethrows the original failure. Recovery failures are attached as suppressed
     * exceptions: persistently unavailable storage can prevent restoration and is not reported as success.
     * This is in-process recovery, not crash-safe multi-file storage; a JVM crash between moves remains
     * outside this guarantee (UltiKits/UltiTools-Reborn#545).
     *
     * @param json JSON string
     * @throws IOException              if staging or replacement fails; recovery failures are suppressed
     * @throws com.ultikits.ultitools.exceptions.ConfigurationException if a value violates its
     *                                 validation constraint - nothing in this call's batch is
     *                                 persisted when this is thrown, since validation runs to
     *                                 completion across the whole batch before persistence starts
     */
    public final void loadFromJson(String json) throws IOException {
        requireConfigThread(null, "loadFromJson");
        Gson gson = new Gson();
        Type mapType = new TypeToken<Map<String, Map<String, JsonObject>>>() {}.getType();
        Map<String, Map<String, JsonObject>> parseObject = gson.fromJson(json, mapType);

        // Phase one: collect every (entity, payload) pair this batch touches, in the same
        // traversal order the pre-CR-02 implementation applied them in, and validate each
        // WITHOUT persisting - a refusal here must not have written anything for ANY entity yet.
        List<AbstractConfigEntity> touchedEntities = new ArrayList<>();
        List<JsonObject> touchedPayloads = new ArrayList<>();
        Map<AbstractConfigEntity, String> ownerNames = new IdentityHashMap<>();
        for (String pluginName : parseObject.keySet()) {
            for (Map.Entry<Object, Map<String, AbstractConfigEntity>> entry : pluginConfigMap.entrySet()) {
                if (!(entry.getKey() instanceof UltiToolsPlugin module)
                        || !UltiToolsPlugin.configOwner(module).name().equals(pluginName)) {
                    continue;
                }
                Map<String, AbstractConfigEntity> configEntityMap = entry.getValue();
                Map<String, JsonObject> pluginParseData = parseObject.get(pluginName);
                for (String configPath : configEntityMap.keySet()) {
                    if (pluginParseData.containsKey(configPath)) {
                        AbstractConfigEntity config = configEntityMap.get(configPath);
                        JsonObject payload = pluginParseData.get(configPath);
                        touchedEntities.add(config);
                        touchedPayloads.add(payload);
                        ownerNames.put(config, pluginName);
                    }
                }
            }
        }

        List<AbstractConfigEntity> monitors = new ArrayList<>(new LinkedHashSet<>(touchedEntities));
        monitors.sort(Comparator.comparing((AbstractConfigEntity entity) -> ownerNames.get(entity))
                .thenComparing(AbstractConfigEntity::getConfigFilePath));
        withPanelMonitors(monitors, 0, touchedEntities, touchedPayloads);
    }

    private void withPanelMonitors(List<AbstractConfigEntity> monitors, int index,
            List<AbstractConfigEntity> entities, List<JsonObject> payloads) throws IOException {
        if (index < monitors.size()) {
            synchronized (monitors.get(index)) { withPanelMonitors(monitors, index + 1, entities, payloads); }
            return;
        }
        persistPanelBatch(entities, payloads);
    }

    private void persistPanelBatch(List<AbstractConfigEntity> touchedEntities, List<JsonObject> touchedPayloads) throws IOException {
        for (int i = 0; i < touchedEntities.size(); i++) {
            touchedEntities.get(i).validateProposedProperties(touchedPayloads.get(i));
        }
        List<AbstractConfigEntity.PanelWrite> writes = new ArrayList<>();
        try {
            for (int i = 0; i < touchedEntities.size(); i++) {
                AbstractConfigEntity.PanelWrite write = touchedEntities.get(i).preparePanelWrite(touchedPayloads.get(i));
                if (write != null) { writes.add(write); }
            }
            for (AbstractConfigEntity.PanelWrite write : writes) { write.commit(); }
        } catch (IOException | RuntimeException failure) {
            for (int i = writes.size() - 1; i >= 0; i--) {
                try { writes.get(i).rollback(); }
                catch (IOException | RuntimeException recovery) { failure.addSuppressed(recovery); }
            }
            throw failure;
        } finally {
            for (AbstractConfigEntity.PanelWrite write : writes) { write.discard(); }
        }
        for (AbstractConfigEntity.PanelWrite write : writes) { write.acknowledge(); }
    }

    /**
     * Load a single config file from a JSON string.
     *
     * <p>{@link #loadFromJson(String)} accepts the full nested structure
     * {@code {pluginName: {configPath: {key: value}}}} -- the same shape {@link #toJson()}
     * produces. This method accepts just the innermost layer -- one config file's own
     * {@code {key: value}} map -- and writes it to whichever file {@code configFilePath}
     * names. The panel uses this narrower shape when pushing a single config by filename;
     * see issue #236.
     *
     * <p>A config path is unique within a single plugin (it is the inner key of
     * {@code pluginConfigMap}), but may collide across plugins. Both "not found" and
     * "matched more than one" throw rather than silently doing nothing -- "the caller
     * thinks it wrote something and nothing actually happened" was exactly the original
     * defect on this path.
     *
     * <p>
     * Since 6.3.0, a value violating its {@code @Range}/{@code @NotEmpty}/{@code @Size}/
     * {@code @Pattern} constraint refuses with {@link com.ultikits.ultitools.exceptions.ConfigurationException}
     * instead of being written - the operator's file is not modified (SILENT-14).
     *
     * @param configFilePath config file path as registered, e.g. {@code config/lang.yml}
     * @param json           JSON object of that file's entries
     * @throws IOException if the path is blank, unknown, ambiguous, or the JSON is not an object,
     *                     or if saving fails
     * @throws com.ultikits.ultitools.exceptions.ConfigurationException if a value violates its
     *                                 validation constraint
     * @since 6.2.5
     */
    public final void loadFromJson(String configFilePath, String json) throws IOException {
        requireConfigThread(null, "loadFromJson for file '" + configFilePath + "'");
        if (configFilePath == null || configFilePath.trim().isEmpty()) {
            throw new IOException("Config file path is required");
        }
        JsonObject properties;
        try {
            properties = new Gson().fromJson(json, JsonObject.class);
        } catch (RuntimeException e) {
            throw new IOException("Config content is not valid JSON: " + configFilePath, e);
        }
        if (properties == null) {
            throw new IOException("Config content is not a JSON object: " + configFilePath);
        }

        List<AbstractConfigEntity> matches = new ArrayList<>();
        for (Map.Entry<Object, Map<String, AbstractConfigEntity>> entry : pluginConfigMap.entrySet()) {
            if (!(entry.getKey() instanceof UltiToolsPlugin)) { continue; }
            AbstractConfigEntity entity = entry.getValue().get(configFilePath);
            if (entity != null) {
                matches.add(entity);
            }
        }
        if (matches.isEmpty()) {
            throw new IOException(new Diagnostic(ErrorCode.CONFIG_ENTITY_PATH_UNREGISTERED,
                    "No registered config matches path '" + configFilePath + "'").render());
        }
        if (matches.size() > 1) {
            throw new IOException(new Diagnostic(ErrorCode.CONFIG_ENTITY_PATH_AMBIGUOUS,
                    "Config path '" + configFilePath + "' is ambiguous across plugins").render());
        }
        matches.get(0).updateProperties(properties);
    }
}
