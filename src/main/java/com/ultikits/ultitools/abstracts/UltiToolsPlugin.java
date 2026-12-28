package com.ultikits.ultitools.abstracts;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.io.OutputStream;
import java.net.JarURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.internal.ModuleTexts;
import com.ultikits.ultitools.text.internal.TextEngine;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.command.CommandSender;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.ApiStatus;


import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.EnableAutoRegister;
import com.ultikits.ultitools.commands.ReloadReplies;
import com.ultikits.ultitools.config.ConfigOwner;
import com.ultikits.ultitools.config.convert.ConverterRegistry;
import com.ultikits.ultitools.context.BeanRegistry;
import com.ultikits.ultitools.context.MergedAnnotationResolver;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.exceptions.ConfigurationException;
import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.exceptions.PluginModuleException;
import com.ultikits.ultitools.interfaces.Configurable;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.IPlugin;
import com.ultikits.ultitools.interfaces.impl.logger.PluginLogger;
import com.ultikits.ultitools.manager.CommandManager;
import com.ultikits.ultitools.manager.ConfigManager;
import com.ultikits.ultitools.manager.DataScope;
import com.ultikits.ultitools.manager.ListenerManager;
import com.ultikits.ultitools.manager.ModuleApiLevels;
import com.ultikits.ultitools.manager.PluginManager;
import com.ultikits.ultitools.utils.CodeSourceLocations;
import com.ultikits.ultitools.utils.DirectoryModuleDescriptor;
import com.ultikits.ultitools.utils.DependencyUtils;
import com.ultikits.ultitools.utils.FileUtils;
import com.ultikits.ultitools.utils.PluginYmlReader;
import com.ultikits.ultitools.utils.ResourceHashSidecar;
import com.ultikits.ultitools.utils.VersionComparatorUtil;

import lombok.Getter;
import lombok.Setter;

/**
 * Abstract class representing a plugin module.
 *
 * @author wisdomme
 * @version 1.0.0
 */
public abstract class UltiToolsPlugin implements IPlugin, Configurable {
    /** Named logger for module reload outcomes and standalone diagnostics. */
    private static final Logger LOGGER = Logger.getLogger(UltiToolsPlugin.class.getName());

    private final Logger frameworkLogger;
    private TextEngine textEngine;
    private TextEngine.Prepared preparedMessages;
    @Getter
    private final String version;
    @Getter
    private final String pluginName;
    @Getter
    private final List<String> authors;
    @Getter
    private final List<String> loadAfter;
    @Getter
    private final int minUltiToolsVersion;
    @Getter
    private final String mainClass;
    @Getter
    private final String identifyString;
    @Getter
    @Setter
    private String resourceFolderPath;
    private SimpleContainer context;
    private DataScope dataScope;
    // Only needed between resource preparation and the constructor's override check.
    private List<Path> stagedConfigs = new ArrayList<>();

    /**
     * Constructor for UltiToolsPlugin. For module development only.
     */
    protected UltiToolsPlugin() {
        UltiTools framework = requireFramework();
        this.frameworkLogger = resolveFrameworkLogger(framework);
        YamlConfiguration pluginConfig = loadPluginConfiguration();

        if (!pluginConfig.contains("name")) {
            // Reject unnamed modules before they can share sqliteDB/unknown.db.
            // Include the JAR name so the operator can identify the faulty descriptor.
            throw new PluginModuleException(ErrorCode.PLUGIN_LOAD_FAILED,
                    "Module JAR '" + resolveJarFileNameForError() + "' has no 'name:' key in its "
                            + "plugin.yml. Refusing to load rather than silently sharing "
                            + "sqliteDB/unknown.db with other unnamed modules - add a 'name:' key.");
        }

        version = pluginConfig.getString("version", "unknown");
        pluginName = pluginConfig.getString("name");
        authors = pluginConfig.getStringList("authors");
        loadAfter = pluginConfig.getStringList("loadAfter");
        Integer apiLevel = ModuleApiLevels.parse(pluginConfig.getString("api-version"));
        // Direct registration skips JAR admission, so preserve its legacy numeric conversion.
        minUltiToolsVersion = apiLevel != null ? apiLevel : pluginConfig.getInt("api-version", 0);
        mainClass = pluginConfig.getString("main", "unknown");
        identifyString = pluginConfig.getString("identify-string", null);

        resourceFolderPath = framework.getDataFolder().getAbsolutePath() + File.separator + "pluginConfig" + File.separator + this.getPluginName();
        var dependenceManagers = framework.getDependenceManagers();
        if (dependenceManagers != null) {
            textEngine = dependenceManagers.getContext().getBean(TextEngine.class);
            if (textEngine != null) {
                CodeSource source = getClass().getProtectionDomain().getCodeSource();
                preparedMessages = textEngine.prepare(MessageKey.namespaceFor(pluginName), pluginName,
                        source == null ? null : source.getLocation(),
                        new File(resourceFolderPath, "messages").toPath(), pluginConfig.getString("source-language"));
            }
        }
        ConfigManager.claimModuleInitialization(this);
        prepareConfigConverters();
        // Extract bundled config and other resources before binding configuration entities.
        saveResources();
        try{
            initConfig();
        } catch (IOException e) {
            getLogger().error(e);
        } finally {
            stagedConfigs = null;
        }
    }

    /** Publishes an accepted candidate's prepared message catalogue before container assembly. */
    @ApiStatus.Internal
    public final void publishMessageCatalogue() {
        if (textEngine != null && preparedMessages != null) {
            textEngine.publish(preparedMessages, this);
        }
    }

    /** Writes this module's framework-owned message references after successful activation. */
    @ApiStatus.Internal
    public final void writeMessageReferences() {
        if (textEngine != null && preparedMessages != null) {
            textEngine.writeModuleReferences(preparedMessages.loaded().catalogue().namespace(), this);
        }
    }

    /** Restores the prior message catalogue when an accepted candidate subsequently fails to load. */
    @ApiStatus.Internal
    public final void rollbackMessagePublication() {
        if (textEngine != null && preparedMessages != null) {
            textEngine.rollback(preparedMessages.loaded().catalogue().namespace(), this);
        }
    }

    /**
     * Loads the plugin configuration from plugin.yml
     * @return the descriptor, or an empty configuration if there is none to read
     * @throws PluginModuleException if the descriptor is malformed
     */
    private YamlConfiguration loadPluginConfiguration() {
        YamlConfiguration admitted = PluginYmlReader.Startup.configuration(getClass());
        if (admitted != null) {
            return admitted;
        }
        try (InputStream inputStream = getInputStream()) {
            if (inputStream == null) {
                getLogger().error("Cannot find plugin.yml in the plugin jar");
                return new YamlConfiguration();
            }
            return PluginYmlReader.load(new InputStreamReader(inputStream, StandardCharsets.UTF_8));
        } catch (InvalidConfigurationException e) {
            throw new PluginModuleException(ErrorCode.PLUGIN_LOAD_FAILED, "The plugin.yml of module class '"
                    + getClass().getName() + "' in '" + resolveJarFileNameForError() + "' is malformed: " + e.getMessage(), e);
        } catch (IOException e) {
            getLogger().error("Failed to load plugin configuration", e);
            return new YamlConfiguration();
        }
    }

    /**
     * Constructor for UltiToolsPlugin. For plugin connector.
     *
     * @param pluginName          the name of the plugin
     * @param version             the version of the plugin
     * @param authors             the authors of the plugin
     * @param loadAfter           the plugins which should be loaded before this plugin
     * @param minUltiToolsVersion the minimum version of UltiTools required by this plugin
     * @param mainClass           the main class of the plugin
     * @param resourceFolderPath  the path to the resource folder
     */
    public UltiToolsPlugin(String pluginName, String version, List<String> authors, List<String> loadAfter, int minUltiToolsVersion, String mainClass, String resourceFolderPath) {
        this.pluginName = pluginName;
        this.version = version;
        this.authors = authors;
        this.loadAfter = loadAfter;
        this.minUltiToolsVersion = minUltiToolsVersion;
        this.mainClass = mainClass;
        this.identifyString = null; // Connector plugins don't have identify-string
        this.resourceFolderPath = resourceFolderPath;
        this.frameworkLogger = resolveFrameworkLogger(UltiTools.getInstance());
        ConfigManager.claimModuleInitialization(this);
        prepareConfigConverters();
        saveResources(false);
        try {
            initConfig();
        } catch (IOException e) {
            // GATE-05 group two (08-21): routed to the typed plugin-module hierarchy -- this
            // constructor failing to complete means the whole connector plugin failed to load.
            throw PluginModuleException.loadFailed(pluginName, e);
        } finally {
            stagedConfigs = null;
        }
    }

    /**
     * Returns the registry for manual bean registration and lookup in this module.
     * Use the registry only while the module is loaded, not after teardown has begun.
     *
     * @return this module's registry, or {@code null} before the framework sets up its container
     * @since 7.6.0
     */
    public BeanRegistry getBeanRegistry() {
        return context;
    }

    /**
     * Returns the container created for this module.
     *
     * @return this module's container
     * @deprecated Use {@link #getBeanRegistry()} for manual bean registration and lookup.
     */
    @Deprecated(since = "7.6.0", forRemoval = true)
    public SimpleContainer getContext() {
        return context;
    }

    /**
     * Injects the IoC container created for this plugin.
     * <p>
     * Called by {@code PluginManager} while a module is being loaded, before
     * {@code registerSelf()} runs. It is not part of the module-facing API — a
     * module that calls it replaces the container the framework already wired up,
     * losing every bean that was injected into it.
     * <p>
     * Deliberately still public: {@code PluginManager} lives in another package, so
     * this cannot be narrowed to package-private, and deleting it outright would
     * remove a public method, which the compatibility policy forbids in a PATCH
     * release. The annotation is a signal to humans and IDEs; it enforces nothing
     * at runtime.
     *
     * @param context the container created for this plugin
     */
    @ApiStatus.Internal
    public void setContext(SimpleContainer context) {
        this.context = context;
        if (textEngine != null) {
            context.registerSingleton(Messages.class.getName(),
                    textEngine.messagesFor(MessageKey.namespaceFor(pluginName)));
        }
    }

    /**
     * Exposes the module's text lookup without making its prepared catalogue visible to other modules.
     * @return an empty result when no module messages service was prepared
     */
    @ApiStatus.Internal
    public final Optional<ModuleTexts> moduleTexts() {
        return textEngine == null || preparedMessages == null ? Optional.empty()
                : Optional.of(new ModuleTexts(textEngine, preparedMessages));
    }

    /**
     * Injects the {@link DataScope} credential {@code
     * PluginManager} minted for this module (D-17). Called by {@code PluginManager} right after
     * minting, before {@code wireAop} runs -- the same lifecycle point {@link #setContext}
     * documents.
     * <p>
     * Deliberately still public, for the same reason {@link #setContext} is: {@code
     * PluginManager} lives in another package and cannot be narrowed to package-private, and the
     * compatibility policy forbids removing a public method in a PATCH release. The annotation is
     * a signal to humans and IDEs; it enforces nothing at runtime.
     *
     * @param scope the scope minted for this plugin
     * @since 6.3.0
     */
    @ApiStatus.Internal
    public void setDataScope(DataScope scope) {
        this.dataScope = scope;
    }

    private static UltiTools requireFramework() {
        UltiTools framework = UltiTools.getInstance();
        if (framework == null) {
            throw new IllegalStateException("UltiTools is not loaded");
        }
        return framework;
    }

    private static Logger resolveFrameworkLogger(UltiTools framework) {
        return Objects.requireNonNullElse(framework == null ? null : framework.getLogger(), LOGGER);
    }

    /**
     * @return the config manager
     * @throws IllegalStateException if UltiTools is not loaded
     */
    public static ConfigManager getConfigManager() {
        return requireFramework().getConfigManager();
    }

    /**
     * @return the listener manager
     * @throws IllegalStateException if UltiTools is not loaded
     */
    public static ListenerManager getListenerManager() {
        return requireFramework().getListenerManager();
    }

    /**
     * @return the command manager
     * @throws IllegalStateException if UltiTools is not loaded
     */
    public static CommandManager getCommandManager() {
        return requireFramework().getCommandManager();
    }

    /**
     * @return the plugin manager
     * @throws IllegalStateException if UltiTools is not loaded
     */
    public static PluginManager getPluginManager() {
        return requireFramework().getPluginManager();
    }

    /**
     * Prepares converters and checks only enabled auto-config entities before resources are extracted.
     */
    private void prepareConfigConverters() {
        String[] packages = DependencyUtils.getPluginPackages(this);
        ClassLoader loader = this.getClass().getClassLoader();
        ConverterRegistry.prepareModule(this, packages, loader);
        EnableAutoRegister annotation = MergedAnnotationResolver.find(this.getClass(), EnableAutoRegister.class);
        if (annotation != null && annotation.config()) {
            ConverterRegistry.prepareSelectedConfigs(this, packages, loader);
        }
    }

    /**
     * Initializes the configuration entity.
     */
    private void initConfig() throws IOException {
        EnableAutoRegister annotation = MergedAnnotationResolver.find(this.getClass(), EnableAutoRegister.class);
        if (annotation != null && annotation.config()) {
            // CR-01 (#358 Part 1 gate-1 finding): registered as one plugin-scoped batch across
            // every scan package, not once per package with an independent rollback each -
            // otherwise a later package's refusal would leave an earlier package's already-
            // registered entries stranded. See ConfigManager#registerAll(UltiToolsPlugin,
            // String[], ClassLoader)'s own javadoc for the full reasoning.
            getConfigManager().registerAll(
                    this, DependencyUtils.getPluginPackages(this), getClass().getClassLoader()
            );
            // D-06: diff getAllConfigs() against what package-scan auto-registration actually
            // registered. Runs only on this branch - on the config = false branch below,
            // getAllConfigs() is the sole registration path and there is nothing to diff against.
            diffGetAllConfigsOverride();
            return;
        }
        List<AbstractConfigEntity> allConfigs = this.getAllConfigs();
        for (AbstractConfigEntity configEntity : allConfigs) {
            UltiToolsPlugin.getConfigManager().register(this, configEntity);
        }
    }

    /**
     * Diffs a {@link #getAllConfigs()} override against what auto-registration already
     * registered for this module (D-06 / SILENT-18 / #336), called once right after
     * package-scan auto-registration finishes.
     * <p>
     * An empty override (the interface default - the module never wrote {@link #getAllConfigs()})
     * has nothing to compare and nothing to log. A non-empty override whose every {@code
     * configFilePath} was already registered by the package scan is pure redundancy, logged at
     * {@link Level#FINE} only. A non-empty override naming a {@code configFilePath} the scan
     * never registered is real capability loss - #336's warning-only ask cannot tell these two
     * cases apart, so this refuses the module and names every missing entity instead of guessing.
     * <p>
     * A directory-backed entity is the exception to the path comparison. Auto-registration expands
     * a {@code configFilePath} that names a directory on disk, in the staged configuration or by the missing dotless path rule
     * under {@code getResourceFolderPath()} into one registration
     * per direct child file ending in {@code .yml}. An empty directory produces no registrations.
     * The directory itself is never a registered key. An override counts as found only when its annotation names
     * the same directory and the scan selected its class. This uses the same
     * {@link ConverterRegistry#prepareSelectedConfigs} selection over the same scan packages in
     * this module's code source that {@link #initConfig()} uses. An entity class
     * the scan did not select is still refused. This method only reads registrations, the selected
     * classes and whether a path is a directory; it never writes or creates a configuration file.
     *
     * @throws ConfigurationException if the override names a {@code configFilePath} auto-registration
     *                                 never registered
     */
    private void diffGetAllConfigsOverride() {
        List<AbstractConfigEntity> override = this.getAllConfigs();
        if (override.isEmpty()) {
            return;
        }
        Map<String, AbstractConfigEntity> registered = UltiToolsPlugin.getConfigManager().getAllConfigEntities(this);
        Set<String> registeredPaths = registered != null ? registered.keySet() : Collections.<String>emptySet();

        Set<String> overridePaths = new LinkedHashSet<>();
        Set<String> missing = new LinkedHashSet<>();
        // Computed only when a directory-backed override entity needs it.
        Set<Class<?>> selectedByScan = null;
        for (AbstractConfigEntity entity : override) {
            String path = entity.getConfigFilePath();
            overridePaths.add(path);
            if (registeredPaths.contains(path)) {
                continue;
            }
            if (namesConfigDirectory(path, entity.getClass())) {
                if (selectedByScan == null) {
                    selectedByScan = ConverterRegistry.prepareSelectedConfigs(this,
                            DependencyUtils.getPluginPackages(this), getClass().getClassLoader());
                }
                if (selectedByScan.contains(entity.getClass())) {
                    continue;
                }
            }
            missing.add(path);
        }

        if (missing.isEmpty()) {
            getLogger().debug("getAllConfigs() override registers " + overridePaths.size()
                    + " entit" + (overridePaths.size() == 1 ? "y" : "ies")
                    + " already found by package-scan auto-registration - the override adds nothing.");
            return;
        }

        List<String> violations = new ArrayList<>();
        for (String path : missing) {
            violations.add("getAllConfigs() registers '" + path
                    + "' but package-scan auto-registration never found it - the entity is lost");
        }
        throw ConfigurationException.validationFailed(getPluginName(), "getAllConfigs() override", violations);
    }

    /**
     * @param configFilePath a {@code configFilePath} from a {@link #getAllConfigs()} override
     * @param type the override entity class
     * @return whether the override and annotation name the same on-disk or staged directory
     */
    private boolean namesConfigDirectory(String configFilePath, Class<?> type) {
        String folder = getResourceFolderPath();
        if (configFilePath == null || folder == null) { return false; }
        File file = new File(folder, configFilePath);
        Path directory = file.toPath().toAbsolutePath().normalize();
        ConfigEntity annotation = type.getAnnotation(ConfigEntity.class);
        if (annotation == null || !directory.equals(new File(folder, annotation.value()).toPath().toAbsolutePath().normalize())) {
            return false;
        }
        if (file.isDirectory()) { return true; }
        if (ConfigOwner.missingDirectory(file, stagedConfigs == null ? List.of() : stagedConfigs)) { return true; }
        if (file.exists() || stagedConfigs == null) { return false; }
        return stagedConfigs.stream().anyMatch(path -> !path.equals(directory) && path.startsWith(directory));
    }

    private InputStream getInputStream() throws IOException {
        CodeSource src = this.getClass().getProtectionDomain().getCodeSource();
        File source = CodeSourceLocations.toFile(src.getLocation());
        if (source.isDirectory()) {
            return Files.newInputStream(DirectoryModuleDescriptor.require(getClass(), source.toPath()));
        }
        URL fileUrl = source.toURI().toURL();
        URL url = new URL("jar:" + fileUrl.toExternalForm() + "!/plugin.yml");
        JarURLConnection jarConnection = (JarURLConnection) url.openConnection();
        return jarConnection.getInputStream();
    }

    /**
     * Best-effort resolution of this module's own JAR file name, for the {@code name:}-missing
     * refusal message only. Never throws -- falls back to the class name if the code source is
     * unavailable (e.g. when running from unpacked classes in a test).
     *
     * @return the JAR file name, or this class's name if it cannot be determined
     */
    private String resolveJarFileNameForError() {
        try {
            CodeSource src = this.getClass().getProtectionDomain().getCodeSource();
            if (src != null && src.getLocation() != null) {
                return CodeSourceLocations.toFile(src.getLocation()).getName();
            }
        } catch (Exception ignored) {
            // Best effort only - fall through to the class-name fallback below.
        }
        return this.getClass().getName();
    }

    protected final String getConfigFolder() {
        return this.resourceFolderPath;
    }

    protected final File getConfigFile(String path) {
        return new File(getConfigFolder() + File.separator + path);
    }

    /** Adapts the module even during constructor-time registration, before its host is assembled. */
    @ApiStatus.Internal
    public static ConfigOwner configOwner(UltiToolsPlugin module) {
        return module == null ? null : ConfigOwner.forModule(module, module::getConfigFile);
    }

    public <T extends AbstractConfigEntity> T getConfig(Class<T> configType) {
        return getConfigManager().getConfigEntity(this, configType);
    }

    public <T extends AbstractConfigEntity> T getConfig(String path, Class<T> configType) {
        return getConfigManager().getConfigEntity(this, path, configType);
    }

    public <T extends AbstractConfigEntity> List<T> getConfigs(Class<T> configType) {
        return getConfigManager().getConfigEntities(this, configType);
    }

    /**
     * Saves this module's configuration registered at {@code path} through {@link AbstractConfigEntity#save()}: only the
     * settings the module changed since the last load or save are written, and only where the file still holds the
     * value the module started from; every other byte of the file stays as the operator left it, and a change that
     * cannot be written stays in memory and is named in one warning. It cannot overwrite operator content: a value the
     * operator edited, deleted or wrote unusably is never written over (maintainer decision 2026-10-04). Use it for a
     * change the operator asked for through the module, or for shipped text re-rendered after a language switch.
     * <p>
     * If no entity is registered for {@code path} in this module, this method throws
     * {@link IllegalStateException} naming the module and path without creating, registering or
     * writing a file, even if the file already exists on disk. Register the entity first, or call
     * {@link AbstractConfigEntity#save()} on an entity you hold. Call this method on the server thread.
     *
     * @param path       the registered configuration file path, for example {@code config/config.yml}
     * @param configType the configuration entity class
     * @param <T>        the configuration entity type
     * @throws IOException           if publishing the verified file fails
     * @throws IllegalStateException if no configuration entity is registered for {@code path} in this module,
     *                               or if the server is running and this is called off the server thread
     * @throws ClassCastException    if the registered entity is not an instance of {@code configType};
     *                               the message names the module, path, expected type and actual type
     */
    public <T extends AbstractConfigEntity> void saveConfig(String path, Class<T> configType) throws IOException {
        AbstractConfigEntity entity = getConfigManager().getConfigEntity(this, path, AbstractConfigEntity.class);
        if (entity == null) {
            throw new IllegalStateException(new Diagnostic(ErrorCode.CONFIG_ENTITY_PATH_UNREGISTERED,
                    "No configuration entity is registered for path '" + path + "' in module '" + getPluginName()
                            + "' (attempted save)").render());
        }
        if (!configType.isInstance(entity)) {
            throw new ClassCastException(new Diagnostic(ErrorCode.CONFIG_ENTITY_TYPE_MISMATCH,
                    "Wrong configuration entity type for path '" + path + "' in module '" + getPluginName()
                            + "': expected " + configType.getName() + " but found " + entity.getClass().getName()).render());
        }
        entity.save();
    }

    private void saveResources() {
        saveResources(true);
    }

    /**
     * Extracts missing bundled resources and configuration into {@link #resourceFolderPath}.
     * Validates each destination before writing, leaves existing files intact, and records the
     * hashes of extracted files in a single batch for later configuration ownership checks.
     *
     * @param hasModuleDescriptor whether metadata comes from a module descriptor; connectors
     *                            supply metadata directly and extract from their own code source
     */
    private void saveResources(boolean hasModuleDescriptor) {
        CodeSource src = this.getClass().getProtectionDomain().getCodeSource();
        File source = CodeSourceLocations.toFile(src.getLocation());
        boolean directory = source.isDirectory();
        Map<String, String> hashesToRecord = new LinkedHashMap<>();
        try {
            if (directory) {
                Path resourceRoot = source.toPath();
                if (hasModuleDescriptor) {
                    resourceRoot = DirectoryModuleDescriptor.require(getClass(), resourceRoot).getParent();
                }
                saveDirectoryResources(resourceRoot.toRealPath(), hashesToRecord);
            } else {
                saveJarResources(source, hashesToRecord);
            }
        } catch (IOException e) {
            getLogger().error(e, directory ? "Failed to save resources from directory" : "Failed to save resources from jar");
        } finally {
            // Record once for the whole pass, even if a later entry fails after earlier copies succeeded.
            ResourceHashSidecar.recordAll(new File(resourceFolderPath), hashesToRecord);
        }
    }

    private void saveJarResources(File source, Map<String, String> hashesToRecord) throws IOException {
        try (JarFile jarFile = new JarFile(source)) {
            Enumeration<JarEntry> entries = jarFile.entries();
            while (entries.hasMoreElements()) {
                JarEntry jarEntry = entries.nextElement();
                String fileName = jarEntry.getName();
                if (jarEntry.isDirectory() || !isBundledResource(fileName)) {
                    continue;
                }
                try (InputStream inputStream = jarFile.getInputStream(jarEntry)) {
                    if (inputStream == null) {
                        throw new IllegalArgumentException("The embedded resource '" + fileName + "' cannot be found in " + fileName);
                    }
                    saveResource(fileName, inputStream, false, hashesToRecord);
                }
            }
        }
    }

    private void saveDirectoryResources(Path source, Map<String, String> hashesToRecord) throws IOException {
        // Like JAR entries, resource names are relative to the resource root and use '/'.
        // Files.find does not follow links inside that root.
        try (var files = Files.find(source, Integer.MAX_VALUE, (path, attributes) -> attributes.isRegularFile())) {
            var entries = files.iterator();
            while (entries.hasNext()) {
                Path entry = entries.next();
                String fileName = source.relativize(entry).toString().replace(File.separatorChar, '/');
                if (!isBundledResource(fileName)) {
                    continue;
                }
                try (InputStream inputStream = Files.newInputStream(entry)) {
                    saveResource(fileName, inputStream, true, hashesToRecord);
                }
            }
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    private static boolean isBundledResource(String name) {
        return (name.startsWith("res") || name.startsWith("config")) && name.contains(".");
    }

    /**
     * Copies a default only to a missing destination inside the module's resource folder. The
     * directory path uses {@code Files.copy} without replacement, so it cannot overwrite a file
     * the operator has written, even if the file appears after the existence check.
     */
    private void saveResource(String fileName, InputStream inputStream, boolean directory,
                              Map<String, String> hashesToRecord) throws IOException {
        File outFile = new File(resourceFolderPath, fileName);
        String canonicalDest = outFile.getCanonicalPath();
        String canonicalBase = new File(resourceFolderPath).getCanonicalPath() + File.separator;
        if (!canonicalDest.startsWith(canonicalBase)) {
            getLogger().warn((directory ? "Skipping directory resource with path traversal: "
                    : "Skipping jar entry with path traversal: ") + fileName);
            return;
        }
        try {
            if (outFile.exists()) {
                return;
            }
            if (fileName.startsWith("config") && ConfigManager.prepareBundledConfig(this, fileName,
                    new File(resourceFolderPath), outFile.toPath(), inputStream)) {
                stagedConfigs.add(outFile.toPath().toAbsolutePath().normalize());
                return;
            }
            if (directory) {
                Path destination = outFile.toPath();
                Files.createDirectories(destination.getParent());
                Files.copy(inputStream, destination);
            } else {
                FileUtils.touch(outFile);
                try (OutputStream out = Files.newOutputStream(outFile.toPath())) {
                    byte[] buf = new byte[1024];
                    int len;
                    while ((len = inputStream.read(buf)) > 0) {
                        out.write(buf, 0, len);
                    }
                }
            }
            hashesToRecord.put(fileName, ResourceHashSidecar.sha256(outFile));
        } catch (IOException | UncheckedIOException ex) {
            // Hashing can also fail after a successful copy; do not prevent later resources from loading.
            frameworkLogger.log(Level.WARNING, "Could not save " + outFile.getName() + " to " + outFile);
        }
    }

    /**
     * Gets data operator. Refuses outright if {@code dataClazz} is not registered to this module
     * (D-14) -- checked against the same {@link DataScope} minted
     * for this module at load, via the same refusal {@code DataStore.getOperator(DataScope,
     * Class)} builds, so the exception type, error code, and message shape are identical
     * regardless of which entry point a caller reaches.
     * <p>
     * <strong>02-13 (CR-03):</strong> before this, {@code dataScope.owns(...)} was checked here
     * inline and this method then delegated to the deprecated {@code getOperator(UltiToolsPlugin,
     * Class)} overload directly -- so {@code DataStore.getOperator(DataScope, Class)}, the method
     * D-17/02-07 built specifically as the credential-typed supported path, had zero real callers
     * anywhere in the framework. This now routes through it, so production actually uses the path
     * it was built for. {@code dataScope} is non-null by the time any module calls this (set by
     * {@code PluginManager} right after minting, before {@code registerSelf()} runs). A bare
     * instance constructed outside the normal {@code PluginManager} load flow has no scope and is
     * refused with {@code ENTITY_NOT_OWNED}; before 6.4.0 it fell back to the deprecated {@code
     * DataStore.getOperator(UltiToolsPlugin, Class)} overload, which was removed in 6.4.0.
     *
     * @param dataClazz the class of the data entity
     * @param <T>       the type of the data entity
     * @return the data operator
     * @throws com.ultikits.ultitools.exceptions.DataAccessException if {@code dataClazz} is not
     *         registered to this module, or this module was not loaded by the framework and so
     *         holds no data scope, or if another caller is initializing the same
     *         MySQL or SQLite operator. In the latter case, retry after initialization finishes.
     * @throws IllegalStateException if this module has a data scope but UltiTools is not loaded
     */
    public final <T extends BaseDataEntity<String>> DataOperator<T> getDataOperator(Class<T> dataClazz) {
        if (dataScope == null) {
            throw new com.ultikits.ultitools.exceptions.DataAccessException(ErrorCode.ENTITY_NOT_OWNED,
                    "Module '" + getPluginName() + "' has no data scope -- it was not loaded by the "
                            + "UltiTools plugin manager, so it cannot request a data operator for "
                            + dataClazz.getName() + ".");
        }
        return requireFramework().getDataStore().getOperator(dataScope, dataClazz);
    }

    /**
     * @param plugin the plugin to be checked
     * @return whether the plugin is newer than the given plugin
     */
    public boolean isNewerVersionThan(UltiToolsPlugin plugin) {
        if (plugin == null || plugin.getVersion() == null || this.getVersion() == null) {
            return false;
        }
        return VersionComparatorUtil.compare(this.getVersion(), plugin.getVersion()) > 0;
    }

    /**
     * Enables this module by default. Override to do startup work or to refuse startup.
     * <p>
     * This default is sugar for the common "nothing to do at startup" module: it returns
     * {@code true}. A module that needs to fail startup, acquire resources or register something
     * the framework does not scan still overrides this method and returns {@code false} (or
     * throws) on failure. {@link #unregisterSelf()} remains the matching teardown hook.
     * <p>
     * The {@code throws IOException} clause is kept for source compatibility with modules
     * compiled against {@link IPlugin}; an override may omit it.
     * <p>
     * The method itself is not new -- {@link IPlugin#registerSelf()} declares it without a body,
     * and modules have overridden it since before 7.3.0. What is new in 7.3.0 is this default
     * implementation, which lets a module that has no startup work leave the method alone.
     * @return {@code true}
     * @since 7.3.0 (default implementation)
     */
    @Override
    public boolean registerSelf() throws IOException {
        return true;
    }

    /**
     * Extension point for a module's own unload cleanup.
     * <p>
     * Called by {@link #unregisterSelf()} <em>before</em> the framework unregisters this
     * plugin's commands and listeners (D-02), so the module's own beans are still alive
     * while this runs. {@link #unregisterSelf()} is {@code final} and always calls this
     * hook and the framework's own unregistration afterward -- a module cannot skip either
     * by overriding {@link #unregisterSelf()} itself, because that is no longer possible
     * (D-01). The default body does nothing; override this method, not
     * {@link #unregisterSelf()}, to add cleanup work.
     * <p>
     * This hook may throw anything: an unchecked exception, an {@link Error}, or a checked
     * exception it does not declare (Lombok {@code @SneakyThrows}, or a rethrow helper). Whatever
     * it throws, {@link #unregisterSelf()} still unregisters this module's own commands and
     * listeners before the exception propagates -- a throwing
     * hook is surfaced to the caller, not swallowed, but it cannot skip the framework's own
     * cleanup the way an unguarded {@code super} call could. The exception reaches the caller
     * unchanged: the same instance, of the same type, never wrapped. If a cleanup step also
     * fails, that failure does not replace this hook's own exception: it is attached to it via
     * {@link Throwable#addSuppressed} instead, so the module author's own failure is always the
     * one that propagates and is never silently lost behind a secondary framework failure (Codex
     * review on #457, issue #484).
     */
    // The empty body IS the design: it is what keeps every existing module unaffected --
    // a module with no unload work needs no override at all (PMD.UncommentedEmptyMethodBody,
    // matching CommandValidator#onComplete's established precedent for this exact shape).
    @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
    protected void onUnregister() {
    }

    /**
     * Unloads this module's own registrations: runs {@link #onUnregister()}, then unregisters this
     * module's commands, then its listeners. {@code final}, so a module cannot skip either cleanup step.
     * <p>
     * Every step runs whatever an earlier step threw, including a checked exception the hook does not
     * declare. When a step failed, the first failure, in that order, is rethrown afterwards as the same
     * instance and type, never wrapped; every later failure is attached to it via
     * {@link Throwable#addSuppressed}. A checked exception therefore reaches the caller although this
     * method declares none.
     */
    @Override
    public final void unregisterSelf() {
        // Every step below runs regardless of an earlier step's failure (Codex review on #457:
        // "Run listener cleanup even if command cleanup throws") -- a single flat try/finally
        // would let CommandManager.unregisterAll(this) throwing skip
        // ListenerManager.unregisterAll(this) entirely. But running every step is not enough on
        // its own: plain finally-block semantics also let a LATER step's exception silently
        // replace an EARLIER one, discarding it (Codex review on #457, issue #484: "Preserve the
        // hook failure when cleanup also throws"). So failures are collected instead -- the
        // FIRST one, in source order (hook, then command cleanup, then listener cleanup), is the
        // one that propagates, and every later failure is attached to it via addSuppressed()
        // rather than overwriting it.
        Throwable failure = runUnregisterStep(null, this::onUnregister);
        failure = runUnregisterStep(failure, () -> getCommandManager().unregisterAll(this));
        failure = runUnregisterStep(failure, () -> getListenerManager().unregisterAll(this));
        failure = runUnregisterStep(failure, () -> {
            if (textEngine != null) {
                textEngine.withdraw(MessageKey.namespaceFor(pluginName), this);
            }
        });
        if (failure instanceof RuntimeException) {
            throw (RuntimeException) failure;
        } else if (failure instanceof Error) {
            throw (Error) failure;
        } else if (failure != null) {
            // A checked exception the hook threw without declaring it: rethrown as itself, not wrapped,
            // so the caller sees the hook's own exception -- as performReload() does for onReload().
            rethrowUnchanged(failure);
        }
    }

    /**
     * Runs one {@link #unregisterSelf()} cleanup step, collecting any failure onto {@code
     * previousFailure} instead of letting it replace or be replaced by another step's failure.
     * <p>
     * {@link #onUnregister()}, {@code CommandManager#unregisterAll} and {@code
     * ListenerManager#unregisterAll} declare no checked exceptions, but module code can still throw
     * one without declaring it (Lombok {@code @SneakyThrows}, or a rethrow helper). Catching only
     * {@code RuntimeException | Error} let such an exception escape this barrier and skip every
     * later step, leaving the module's commands and listeners registered after its unload. So this
     * catches {@code Exception | Error}: every {@link Throwable} a step can really throw (this is a
     * deliberate cleanup barrier, not a broad catch: {@code unregisterSelf()} always runs every
     * remaining step and always rethrows exactly one collected failure unchanged, per its own
     * javadoc).
     *
     * @param previousFailure the failure already collected from an earlier step, or {@code null}
     *                        if every earlier step (if any) succeeded
     * @param step            the cleanup step to run
     * @return {@code previousFailure}, with {@code step}'s own failure (if any) attached to it
     *     via {@link Throwable#addSuppressed}; or, if {@code previousFailure} was {@code null},
     *     {@code step}'s own failure, or {@code null} if {@code step} completed normally
     */
    // Deliberate cleanup barrier, also for checked exceptions a step throws without declaring them -- see javadoc above.
    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    private static Throwable runUnregisterStep(Throwable previousFailure, Runnable step) {
        try {
            step.run();
        } catch (Exception | Error e) {
            if (previousFailure == null) {
                return e;
            }
            previousFailure.addSuppressed(e);
        }
        return previousFailure;
    }

    /**
     * Throws {@code failure} itself -- the same instance, of its own type, unwrapped -- although it may
     * be a checked exception this method's callers do not declare. {@link #unregisterSelf()} uses it to
     * hand a hook's undeclared checked exception to its caller unchanged.
     *
     * @param failure the collected failure to rethrow
     * @param <T>     inferred as an unchecked type at the call site, so no {@code throws} clause is needed
     * @throws T always: {@code failure}
     */
    @SuppressWarnings("unchecked")
    private static <T extends Throwable> void rethrowUnchanged(Throwable failure) throws T {
        throw (T) failure;
    }

    /**
     * Extension point for a module's own reload work.
     * <p>
     * Called by {@link #reloadSelf()} <em>after</em> the framework's own reload steps -- config
     * reload, config-bound timing refresh (#531), language-catalogue refresh and
     * {@code @ConditionalOnConfig} drift report (D-02) -- so a real-work override sees the
     * already-reloaded configuration rather than the stale one. The framework-owned per-module
     * reload line (D-03) is logged only after this hook returned; if it throws, a failure line
     * naming the module is logged instead and the exception propagates to the caller (#509).
     * {@link #reloadSelf()} is
     * {@code final} and always runs its own steps first; a module cannot skip them by
     * overriding {@link #reloadSelf()} itself, because that is no longer possible (D-01). The
     * default body does nothing; override this method, not {@link #reloadSelf()}, to add reload
     * work.
     */
    // The empty body IS the design: it is what keeps every existing module unaffected --
    // a module with no reload work needs no override at all (PMD.UncommentedEmptyMethodBody,
    // matching CommandValidator#onComplete's established precedent for this exact shape).
    @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
    protected void onReload() {
    }

    /**
     * Extension point for a module's own reload work, with a way to report a partial reload
     * (#529).
     * <p>
     * Called by {@link #reloadSelf()} and {@link #reloadWithReport()} at the point {@link
     * #onReload()} is documented to run, with a fresh {@link ReloadReport}. A module that reloads
     * only part of what it should records each part that did not reload with {@link
     * ReloadReport#partial(String)} and returns normally; the framework then reports the reload
     * as partial, naming those parts, instead of as a success. The default body calls {@link
     * #onReload()}, so a module that overrides only that method behaves exactly as before 6.3.0.
     * Override one of the two, not both: an override of this method replaces the call to
     * {@link #onReload()} unless it calls {@code super.onReload(report)}.
     *
     * @param report the report for this reload, to record the parts that did not reload
     * @since 6.3.0
     */
    protected void onReload(ReloadReport report) {
        onReload();
    }

    /**
     * Reload this module's configuration and message catalogue overrides.
     * <p>
     * Also reports (but does not act on) any {@code @ConditionalOnConfig} drift: the condition
     * is evaluated once, at component-scan time during startup, so a reload can only log that a
     * watched key has changed direction since then -- it never registers, unregisters, or
     * rebuilds anything (issue #392, D-01). Right after the configuration reload, and only if it
     * succeeded, the module's config-bound {@code @Scheduled} tasks, {@code @CmdCD} cooldowns and
     * {@code @EnabledBy} settings pick up their reloaded values (#531; see
     * {@code PluginManager#applyReloadedConfigBindings});
     * a value that step refuses and keeps, or a part of it that fails, is recorded in the
     * {@link ReloadReport} as a part that did not reload (#595).
     * {@code final} and always runs its own steps, then calls {@link #onReload()} -- a module can
     * no longer skip any of this by overriding {@code reloadSelf()} itself, because that override
     * point no longer exists (D-01). The hook it calls is {@link #onReload(ReloadReport)}, whose
     * default body calls {@link #onReload()}.
     * <p>
     * Only when every step and the hook returned does it log one framework-owned line naming this
     * module (D-03): an INFO success line, or a WARNING naming the parts that did not reload when
     * the hook recorded any in its {@link ReloadReport} (#529). If anything throws, it logs one
     * SEVERE line naming the module and the cause instead, never the success line, and rethrows the
     * failure unchanged, so a caller can report it -- {@code /ul reload <name>} replies failure, and
     * a full {@code /ul reload} carries on with the next module and names this one in its summary
     * (#509).
     * <p>
     * The signature is unchanged since 6.2; {@link #reloadWithReport()} runs the same reload and
     * returns the report.
     */
    @Override
    public final void reloadSelf() {
        performReload();
    }

    /**
     * Reloads this module exactly as {@link #reloadSelf()} does, and returns what its reload hook
     * reported (#529).
     * <p>
     * {@code /ul reload} and {@code /ul reload <name>} call this to tell the operator which parts
     * of a module did not reload. A module's own reload command can call it for the same reason.
     *
     * @return the report of this reload, never {@code null}; empty when every part reloaded
     * @throws RuntimeException whatever a reload step or the module's hook threw, after it was logged
     *                          (a checked exception the hook threw without declaring it propagates
     *                          unchanged in the same way)
     * @throws Error            whatever a reload step or the module's hook threw, after it was logged
     * @since 6.3.0
     */
    public final ReloadReport reloadWithReport() {
        return performReload();
    }

    /**
     * Reloads this module as {@link #reloadWithReport()} does and tells {@code sender} the outcome with the
     * messages of {@code /ul reload <name>}, in the sender's language. Use it for a module's own reload command:
     * <pre>{@code
     * @CmdMapping(format = "reload", permission = "mymodule.reload")
     * public void reload(@CmdSender CommandSender sender) {
     *     plugin.reloadAndReply(sender);
     * }
     * }</pre>
     * A failure is logged and replied, not thrown. The console gets no reply for a partial reload, because the log
     * line above it already names the parts. Call it on the server thread; on another thread nothing is reloaded and
     * the reply says so.
     *
     * @param sender receives the reply
     * @since 7.10.0
     */
    public void reloadAndReply(CommandSender sender) {
        ReloadReplies.reload(sender, getPluginName(), getPluginName(), this::reloadWithReport, false);
    }

    private ReloadReport performReload() {
        return PluginManager.reloadHost(configOwner(this), this::reloadMessageOverrides, this::onReload);
    }

    private void reloadMessageOverrides() {
        if (textEngine != null) {
            textEngine.reloadOverrides(MessageKey.namespaceFor(pluginName));
        }
    }

    /**
     * Returns a module logger that does not depend on the live framework instance after construction.
     *
     * @return plugin logger
     */
    public PluginLogger getLogger() {
        return new PluginLogger(this.pluginName, frameworkLogger);
    }
}
