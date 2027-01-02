package com.ultikits.ultitools;

import static com.ultikits.ultitools.utils.CommonUtils.getUltiToolsUUID;
import static com.ultikits.ultitools.utils.PluginInitiationUtils.stopWebsocket;

import static com.ultikits.ultitools.UltiToolsKeys.*;

import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import org.jetbrains.annotations.Nullable;
import com.ultikits.ultitools.commands.CoreCommandKeys;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import com.ultikits.ultitools.scheduling.internal.FrameworkScheduling;
import java.time.Duration;
import com.ultikits.ultitools.utils.PluginYmlReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.bootstrap.BootstrapResult;
import com.ultikits.ultitools.bootstrap.ModuleClassPath;
import com.ultikits.ultitools.commands.CloudLoginCommand;
import com.ultikits.ultitools.commands.PluginInstallCommands;
import com.ultikits.ultitools.compat.BackgroundThreads;
import com.ultikits.ultitools.commands.tabcomplete.TabCompletionManager;
import com.ultikits.ultitools.commands.UltiToolsCommands;
import com.ultikits.ultitools.compat.FileChecks;
import com.ultikits.ultitools.config.document.ConfigDocument;
import com.ultikits.ultitools.config.document.ConfigLoadResult;
import com.ultikits.ultitools.config.document.ConfigParseException;
import com.ultikits.ultitools.config.document.OperatorFileWriter;
import com.ultikits.ultitools.config.document.OwnedPaths;
import com.ultikits.ultitools.entities.Capability;
import com.ultikits.ultitools.exceptions.ConfigurationException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.exceptions.PluginModuleException;
import com.ultikits.ultitools.handler.ConsoleMirror;
import com.ultikits.ultitools.handler.ServerLogRedaction;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.interfaces.impl.data.DataKeys;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataStore;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataStore;
import com.ultikits.ultitools.listeners.PendingChangesJoinListener;
import com.ultikits.ultitools.listeners.PlayerJoinListener;
import com.ultikits.ultitools.manager.CommandExecutionManager;
import com.ultikits.ultitools.manager.CommandManager;
import com.ultikits.ultitools.manager.ConfigManager;
import com.ultikits.ultitools.manager.DataSnapshots;
import com.ultikits.ultitools.manager.DataStoreManager;
import com.ultikits.ultitools.manager.DependenceManagers;
import com.ultikits.ultitools.manager.ErrorReportCollector;
import com.ultikits.ultitools.manager.FileOperationManager;
import com.ultikits.ultitools.manager.ListenerManager;
import com.ultikits.ultitools.manager.EarlyLogCapture;
import com.ultikits.ultitools.manager.LogStreamManager;
import com.ultikits.ultitools.manager.ModuleJarAdmission;
import com.ultikits.ultitools.manager.PlayerEventManager;
import com.ultikits.ultitools.manager.PluginManager;
import com.ultikits.ultitools.manager.ReloadLines;
import com.ultikits.ultitools.manager.RemoteActionLog;
import com.ultikits.ultitools.manager.ServerMonitorManager;
import com.ultikits.ultitools.manager.ServerPropertiesManager;
import com.ultikits.ultitools.manager.UpdateManager;
import com.ultikits.ultitools.listeners.UpdateJoinListener;
import com.ultikits.ultitools.events.EventBus;
import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.text.internal.ConfiguredLocaleResolver;
import com.ultikits.ultitools.text.internal.TextEngine;
import com.ultikits.ultitools.text.internal.VanillaNames;
import com.ultikits.ultitools.ui.dialog.layout.LayoutFonts;
import com.ultikits.ultitools.utils.CloudOutboxListener;
import com.ultikits.ultitools.utils.Metrics;
import com.ultikits.ultitools.utils.CloudAuthManager;
import com.ultikits.ultitools.utils.CloudFeatures;
import com.ultikits.ultitools.utils.LegacyLangFolderNotice;
import com.ultikits.ultitools.utils.ModuleFileTransactions;
import com.ultikits.ultitools.utils.PluginInitiationUtils;
import com.ultikits.ultitools.utils.PluginInstallUtils;
import com.ultikits.ultitools.utils.ScheduledTasks;
import com.ultikits.ultitools.utils.ServerRoot;
import com.ultikits.ultitools.websocket.CloudPlayerLinks;
import com.ultikits.ultitools.websocket.PanelResponderRegistry;
import com.ultikits.ultitools.websocket.SensitiveCommandRegistry;

import lombok.Getter;
import lombok.Setter;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

/**
 * UltiTools plugin main class.
 * Do not subclass this entry point in a module or external plugin. It is non-final only for test tooling.
 * Public API types use {@link ApiStatus.NonExtendable} to document this contract. The framework's
 * {@code @Final} is enforced only for scanned module classes; this entry point is not scanned.
 *
 * @author wisdommen, qianmo
 * @version 6.0.7
 */
@ApiStatus.NonExtendable
public class UltiTools extends JavaPlugin {
    private static final Pattern VERSION_PATTERN = Pattern.compile(
            "^(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)(?:-[0-9A-Za-z]+)*$");

    /** D-03: the operator-editable blocklist's shipped default commands. */
    private static final List<String> DEFAULT_COMMAND_BLOCKLIST = Collections.unmodifiableList(Arrays.asList(
            "op", "deop", "stop", "restart", "reload", "ban-ip", "pardon-ip", "whitelist", "save-off", "save-all",
            "execute", "return", "function"));
    private static final List<String> COMMAND_BLOCKLIST_COMMENT = Arrays.asList(
            "Commands the panel may never execute remotely. Fully operator-editable — add or remove entries freely.",
            "面板永远不允许远程执行的命令列表。完全由操作员编辑——可自由增删。");

    /** D-15: the default editable-root set — plugin configs and historical logs. */
    private static final List<String> DEFAULT_EDITABLE_ROOTS = Collections.unmodifiableList(
            Arrays.asList("plugins", "logs"));
    private static final List<String> EDITABLE_ROOTS_COMMENT = Arrays.asList(
            "Directories the panel's file API may read/write/delete within, subject to the capability switches above.",
            "面板文件 API 可以在其中读取/写入/删除的目录，仍受上方能力开关约束。",
            "Edit this file (UltiTools' own config.yml) on the server: "
                    + "the panel can read it but never write or delete it.",
            "本文件（UltiTools 自己的 config.yml）要在服务器上本地编辑：面板可以读取，但不能写入或删除。");

    private static final List<String> ACTION_LOG_SIZE_COMMENT = Arrays.asList(
            "Rotation size (bytes) for the active file, "
                    + "plugins/UltiTools/security/action.log.0, before it rolls to the next generation.",
            "action.log.0（当前活跃文件）的单文件轮转大小（字节），超过后滚动到下一代。");
    private static final List<String> ACTION_LOG_FILES_COMMENT = Arrays.asList(
            "Number of rotated action.log.<generation> files to keep (generation 0 is always active).",
            "保留的 action.log.<代数> 文件数量（代数 0 始终是当前活跃文件）。");

    // The six constants above are declared here, at the top of the class alongside the other
    // static final constants, rather than at their original position (immediately before
    // migrateCapabilitiesConfig()/migrateKeyIfAbsent(), the only methods that use them) — so that
    // they precede all methods (PMD FieldDeclarationsShouldBeAtStartOfClass). The instance-field
    // block below used to violate this rule around getVersionWrapper() (an accessor method that
    // sat between two fields); that method was removed in 6.3.0 (GEN-04) along with the
    // VersionWrapper cluster it belonged to, so the block is contiguous again as of this change.
    private static volatile UltiTools ultiTools;
    private Integer pluginVersion;
    @Getter
    private final ListenerManager listenerManager = new ListenerManager();
    @Getter
    private final CommandManager commandManager = new CommandManager();
    @Getter
    private DependenceManagers dependenceManagers;
    private URLClassLoader ultiToolsClassLoader;
    private final BootstrapResult bootstrap;
    /** The consumed in-process handover, absent when starting on Paper. */
    private @Nullable BootstrapResult testModuleBoot;
    /** The bStats instance started by this enable; shut down on disable so its scheduler thread ends. */
    private @Nullable Metrics metrics;
    private @Nullable DataSnapshots dataSnapshots;
    private @Nullable VanillaNames itemNames;
    /**
     * The module update and removal transactions of this start (#505): applied before the module
     * class loader is built, decided after the modules load.
     */
    private ModuleFileTransactions moduleFileTransactions;

    /**
     * @return the active snapshot service for mandatory data step backups
     * @since 7.17.0
     */
    @ApiStatus.Internal
    @ApiStatus.Experimental
    public DataSnapshots getDataSnapshots() {
        return dataSnapshots;
    }

    /** @return the journal that also recorded the decisions of this start */
    @ApiStatus.Internal
    public ModuleFileTransactions getModuleFileTransactions() {
        return moduleFileTransactions;
    }
    /** Metadata and minimum-API decisions shared by this start's class path and discovery. */
    private ModuleJarAdmission moduleJarAdmission;
    @Getter
    private PluginManager pluginManager;
    @Getter
    private ConfigManager configManager;
    @Getter
    @Setter
    private DataStore dataStore;
    @Getter
    private ServerMonitorManager serverMonitorManager;
    @Getter
    private CommandExecutionManager commandExecutionManager;
    @Getter
    private FileOperationManager fileOperationManager;
    @Getter
    private LogStreamManager logStreamManager;
    @Getter
    private PlayerEventManager playerEventManager;
    @Getter
    private ServerPropertiesManager serverPropertiesManager;
    @Getter
    private UpdateManager updateManager;
    @Getter
    private EventBus eventBus;
    @Getter
    private ErrorReportCollector errorReportCollector;
    /**
     * The single accessor {@code PluginInitiationUtils}'s capability gate and every WebSocket
     * manager use to append action-log lines — {@code getRemoteActionLog()} (generated by
     * {@link Getter} above).
     */
    // PMD.FieldDeclarationsShouldBeAtStartOfClass: deliberately grouped with its sibling manager
    // fields (language ... errorReportCollector above). This block previously violated the rule
    // because getVersionWrapper() (a method) sat between two of these fields; that method was
    // removed in 6.3.0 (GEN-04) along with the VersionWrapper cluster, so the field block is now
    // contiguous. The @SuppressWarnings below is left in place pending re-verification by the
    // Codacy gate itself rather than removed on inference — this comment no longer claims a live
    // violation, only records why the annotation exists.
    @Getter
    @SuppressWarnings("PMD.FieldDeclarationsShouldBeAtStartOfClass")
    private RemoteActionLog remoteActionLog;
    /**
     * The table of commands whose arguments reach neither UltiCloud nor, as of 7.10.0 and unless the operator turns it
     * off, the server's own {@code issued server command} line, reached via
     * {@code getSensitiveCommandRegistry()} (generated by {@link Getter} above). Modules and external plugins register
     * their secret-carrying commands and aliases here from their enable hooks; the log stream, error
     * reports and player events consult it on their way to the cloud (see
     * {@link SensitiveCommandRegistry}). Final and created with the plugin instance, before the early
     * log capture and before any module loads, so it exists for every caller whether or not the server
     * is linked; it starts with the framework's own {@code ulticloud} command only (as of 6.4.0, see
     * {@link SensitiveCommandRegistry#withFrameworkCommands()}) and is never replaced, so no registration is lost
     * across a reload.
     *
     * @since 6.3.1
     */
    // PMD.FieldDeclarationsShouldBeAtStartOfClass: same rationale as remoteActionLog above.
    @Getter
    @SuppressWarnings("PMD.FieldDeclarationsShouldBeAtStartOfClass")
    private final SensitiveCommandRegistry sensitiveCommandRegistry = SensitiveCommandRegistry.withFrameworkCommands();
    /**
     * The single-owner registry a module uses to claim a request/response responder for a panel
     * message type the framework itself does not own (WIRE-16, D-26/D-27), reached via
     * {@code getPanelResponderRegistry()} (generated by {@link Getter} above) from both
     * the protocol v2 {@code module.request} handler and
     * {@code PluginManager}'s two module-unload sites. Created exactly once per enable, by
     * {@link #initPanelResponderRegistry()}, which {@link #onEnable()} calls immediately before
     * module loading: a module may claim a responder from {@code registerSelf()} or a
     * {@code @PostConstruct} method, and {@code PluginManager} attributes that claim to the loading
     * module only while this registry exists. It is never replaced while the framework is enabled,
     * so no claim made during start-up is lost; {@link #onDisable()} shuts it down. Not gated by any
     * {@link Capability}, since the registry itself holds no data and starts no collection; what
     * flows through it is already gated at the dispatch table it sits behind.
     */
    // PMD.FieldDeclarationsShouldBeAtStartOfClass: same rationale as remoteActionLog above.
    @Getter
    @SuppressWarnings("PMD.FieldDeclarationsShouldBeAtStartOfClass")
    private PanelResponderRegistry panelResponderRegistry;
    /**
     * The inbound UltiCloud features of this enable (plan 22-21): created once by {@link #onEnable()} before any
     * module loads, so a module can set its player-link handler while it enables, and stopped by
     * {@link #onDisable()} after every module has been unloaded. Reached through {@link #getCloudPlayerLinks()}.
     */
    // PMD.FieldDeclarationsShouldBeAtStartOfClass: same rationale as remoteActionLog above.
    @SuppressWarnings("PMD.FieldDeclarationsShouldBeAtStartOfClass")
    private CloudFeatures cloudFeatures;
    /** The tasks this server runs on a schedule, with or without a panel connection; created by each enable. */
    // PMD.FieldDeclarationsShouldBeAtStartOfClass: same rationale as remoteActionLog above.
    @SuppressWarnings("PMD.FieldDeclarationsShouldBeAtStartOfClass")
    private ScheduledTasks scheduledTasks;
    /** Set by {@link #onLoad()} when {@code config.yml} exists but cannot be read; the framework then does not start. */
    @SuppressWarnings("PMD.FieldDeclarationsShouldBeAtStartOfClass") // Same rationale as remoteActionLog above.
    private @Nullable Text configProblem;
    /** Set by {@link #onLoad()} when {@code config.yml} is missing and cannot be created; the defaults then apply. */
    @SuppressWarnings("PMD.FieldDeclarationsShouldBeAtStartOfClass") // Same rationale as remoteActionLog above.
    private @Nullable IOException configNotCreated;

    /**
     * Receives the one module-set decision made by the Paper bootstrapper.
     *
     * @param bootstrap this start's internal bootstrap result, not a module-facing API
     */
    @ApiStatus.Internal
    public UltiTools(BootstrapResult bootstrap) {
        this.bootstrap = bootstrap;
    }

    private void stopScheduledTasks() {
        if (scheduledTasks != null) {
            scheduledTasks.close();
        }
    }

    /** @return the scheduled tasks of this server; stopped, not null, after a disable */
    @ApiStatus.Internal
    public ScheduledTasks getScheduledTasks() {
        return scheduledTasks;
    }

    /** @return whether this plugin was prepared through the in-process test boot entry */
    @ApiStatus.Internal
    public boolean isTestBoot() {
        return bootstrap.isTestBoot();
    }

    /**
     * The UltiCloud player-link API (as of 6.3.1): one object for the whole time the framework is enabled. It works
     * before, during and between connections -- a create while the server is not connected completes with
     * {@link CloudPlayerLinks.Failure#NOT_CONNECTED} -- and the handler a module sets on it stays registered across
     * every reconnect until the module removes it or is unloaded.
     *
     * @return the player-link API; never {@code null} once the framework has enabled
     * @since 6.3.1
     */
    public CloudPlayerLinks getCloudPlayerLinks() {
        CloudFeatures features = cloudFeatures;
        return features == null ? null : features.playerLinks();
    }

    /**
     * Returns the current UltiTools instance. After a normal disable it is cleared, not retained.
     *
     * @return the current instance, or {@code null} before onLoad publishes it and after disable
     */
    public static UltiTools getInstance() {
        return ultiTools;
    }

    /**
     * Gets the module API level of the running UltiTools, the number a module's {@code api-version} is compared with.
     * Before 7.10.0 it is the version without its dots (7.9.0 is 790). As of 7.10.0 it is
     * {@code major * 10000 + minor * 100 + patch} (7.10.0 is 71000, 8.0.0 is 80000).
     *
     * @return the module API level of the running UltiTools version
     * @throws IllegalStateException if UltiTools is not loaded
     */
    public static synchronized int getPluginVersion() {
        UltiTools instance = getInstance();
        if (instance == null) {
            throw new IllegalStateException("UltiTools is not loaded");
        }
        if (instance.pluginVersion == null) {
            instance.pluginVersion = parsePluginVersion(loadEnv(instance).getString("version"));
        }
        return instance.pluginVersion;
    }

    /**
     * The only conversion from a framework version to its module API level; {@link #getPluginVersion()} describes it.
     * A later version always has a higher level. Versions that would break that order, or exceed the catalogue's
     * maximum level of 99999, are refused: a minor or patch above 9 before 7.10.0 or above 99 from there on, and any
     * major above 9. The release scripts refuse the same versions, and both sides test against
     * {@code api-level-cases.csv}.
     */
    static int parsePluginVersion(String versionString) {
        if (versionString == null || versionString.trim().isEmpty()) {
            throw new IllegalArgumentException("Plugin version is missing");
        }
        Matcher matcher = VERSION_PATTERN.matcher(versionString.trim());
        if (!matcher.matches()) {
            throw new IllegalArgumentException("Invalid plugin version: " + versionString);
        }
        try {
            int major = Integer.parseInt(matcher.group(1));
            int minor = Integer.parseInt(matcher.group(2));
            int patch = Integer.parseInt(matcher.group(3));
            boolean twoDigitParts = major > 7 || major == 7 && minor > 9;
            int maxPart = twoDigitParts ? 99 : 9;
            if (major > 9 || minor > maxPart || patch > maxPart) {
                throw new IllegalArgumentException("Plugin version has no module API level: " + versionString);
            }
            return twoDigitParts ? major * 10_000 + minor * 100 + patch : major * 100 + minor * 10 + patch;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid plugin version: " + versionString, e);
        }
    }

    /**
     * Retrieves the YAML configuration object containing environment variables.
     *
     * @return the YAML configuration object
     * @throws IllegalStateException if UltiTools is not loaded
     */
    public static YamlConfiguration getEnv() {
        UltiTools instance = getInstance();
        if (instance == null) {
            throw new IllegalStateException("UltiTools is not loaded");
        }
        return loadEnv(instance);
    }

    private static YamlConfiguration loadEnv(UltiTools instance) {
        YamlConfiguration config = new YamlConfiguration();
        try {
            Reader envReader = instance.getTextResource("env.yml");
            if (envReader == null) {
                // GATE-05 group two (08-21): routed to the typed configuration hierarchy.
                throw new ConfigurationException(ErrorCode.CONFIG_LOAD_FAILED, "env.yml not found in resources!");
            }
            config.load(envReader);
        } catch (IOException | InvalidConfigurationException e) {
            // GATE-05 group two (08-21): routed to the typed configuration hierarchy.
            throw ConfigurationException.loadFailed("env.yml", e);
        }
        return config;
    }

    @Override
    public void onLoad() {
        String bundledBy = PluginYmlReader.readFromJarFile(getFile()).getName();
        if (bundledBy != null) {
            getLogger().severe("Plugin " + bundledBy + " bundles UltiTools-API in its JAR. Rebuild it with "
                    + "provided (Maven) or compileOnly (Gradle) and install UltiTools separately.");
        }
        saveDefaultConfig();
        configNotCreated = createMissingConfig();
        // Before the first getConfig(), which gives every setting of an unreadable file its default and logs its content.
        configProblem = FrameworkConfigFile.read(configFile()).problem();
        if (configProblem != null) {
            return; // onEnable reports it and disables the plugin; nothing may ask for a setting before that.
        }
        ultiTools = this;
        // #487: keep what the server logs from here on until the panel's log stream starts, so the
        // early boot reaches the panel too; released if the stream does not start in time. Not
        // attached at all when the logs capability is off (D-12).
        EarlyLogCapture.startIfLogsEnabled(getConfig().getStringList("ultipanel.logging.excluded-loggers"));
        // #571: onEnable schedules the capture's release, but it never runs when onLoad throws; the
        // capture would then stay on the root logger, holding records and this class loader, until
        // the next log line after its limit. Released here before the failure leaves onLoad.
        try {
            errorReportCollector = CloudFeatures.newErrorReportCollector();
            refreshErrorCapture();
            refreshServerLogRedaction();
            // Plugin classloader initialization
            URL serverJar = ModuleClassPath.serverJarOf(getLogger());
            try {
                if (serverJar != null) {
                    File serverFile = new File(serverJar.toURI());
                    String name = serverFile.getName().split("\\.jar")[0];
                    getLogger().info("Server Jar detected: " + name);
                }
            } catch (URISyntaxException e) {
                // GATE-05 group two (08-21): routed to the typed plugin-module hierarchy -- this is
                // the core plugin itself failing during its own onLoad, the same category as a
                // module's own load failure.
                throw PluginModuleException.loadFailed("UltiTools", e);
            }
        } catch (RuntimeException | Error failure) {
            releaseStartUpLogging(failure);
            throw failure;
        }
    }

    /**
     * Tries once more to create a {@code config.yml} that {@link #saveDefaultConfig()} left missing, because that method
     * only logs its failure and does not pass on the reason.
     */
    private @Nullable IOException createMissingConfig() {
        Path file = configFile().toPath();
        if (!FileChecks.notExists(file, LinkOption.NOFOLLOW_LINKS)) {
            return null;
        }
        try (InputStream defaults = getResource("config.yml")) {
            if (defaults != null) {
                Files.createDirectories(getDataFolder().toPath());
                Files.copy(defaults, file);
            }
            return null;
        } catch (IOException failure) {
            // Another program may have created the file meanwhile; its settings are then the ones in use.
            return FileChecks.notExists(file, LinkOption.NOFOLLOW_LINKS) ? failure : null;
        }
    }

    /** Warns that the settings are not the owner's, once the language is known (#2020). */
    private void reportMissingConfig() {
        if (configNotCreated != null) {
            getLogger().warning(FrameworkMessages.plain(STARTUP_CONFIG_DEFAULTS, Arg.string("file", configFile().getPath()),
                    Arg.string("error", configNotCreated.toString()),
                    Arg.string("store", String.valueOf(getConfig().getString("datasource.type")))));
        }
    }

    private File configFile() {
        return new File(getDataFolder(), "config.yml");
    }

    /**
     * Logs the refused start in English and Chinese, because the language setting is in the file, and then what the
     * bootstrap did at this start, which a later start does not report again.
     */
    private void reportUnreadableConfig() {
        try (var engine = new TextEngine(new ConfiguredLocaleResolver(() -> null, () -> null, getLogger()), getLogger(),
                UltiTools.class.getProtectionDomain().getCodeSource().getLocation(),
                getDataFolder().toPath().resolve("messages"))) {
            var messages = engine.messagesFor(MessageKey.FRAMEWORK_NAMESPACE);
            var lines = List.of(Text.of(STARTUP_CONFIG_REFUSED, Arg.string("file", configFile().getPath()),
                    Arg.text("reason", configProblem)), Text.of(STARTUP_REFUSED_EFFECT), Text.of(STARTUP_CONFIG_REFUSED_FIX));
            for (Locale locale : List.of(Locale.ENGLISH, Locale.CHINESE)) {
                lines.forEach(line -> getLogger().severe(
                        PlainTextComponentSerializer.plainText().serialize(messages.render(line, locale))));
            }
            FrameworkMessages.using(messages, engine.fallback(), () -> bootstrap.reportContent(getLogger()));
            moduleFileTransactions.flushReports(getLogger(), messages);
        }
    }

    private void refreshErrorCapture() {
        if (errorReportCollector != null) {
            errorReportCollector.loadConfiguration();
            LogStreamManager.startErrorCapture(this);
        }
    }

    /** Applies the operator's switch for redacting registered commands in the server's own log; on by default. */
    private void refreshServerLogRedaction() {
        var config = getConfig();
        if (config == null || config.getBoolean("logging.redact-sensitive-commands", true)) {
            ServerLogRedaction.install();
        } else {
            ServerLogRedaction.uninstall();
        }
    }

    /**
     * Detaches start-up log and error capture and removes the console mirror and the server log redaction after
     * {@link #onLoad()} failed (#571). Cleanup failures are added to {@code failure} as suppressed, so the original
     * exception is the one the server reports.
     */
    // PMD.AvoidCatchingGenericException: the cleanup must not replace the onLoad failure.
    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    private static void releaseStartUpLogging(Throwable failure) {
        try {
            LogStreamManager.reset();
        } catch (RuntimeException | LinkageError cleanupFailure) {
            failure.addSuppressed(cleanupFailure);
        }
        try {
            ServerLogRedaction.uninstall();
        } catch (RuntimeException | LinkageError cleanupFailure) {
            failure.addSuppressed(cleanupFailure);
        }
        try {
            EarlyLogCapture.release();
        } catch (RuntimeException | LinkageError cleanupFailure) {
            failure.addSuppressed(cleanupFailure);
        }
    }

    @Override
    public void onEnable() {
        CommandRuntime.beginEnable();
        // #621: inbound panel work is accepted again (cleared first in onDisable).
        PluginInitiationUtils.startAcceptingPanelMessages();
        // Paper bootstrap already applied file transactions and decided this start's module set.
        // Reports still wait for the language, and update observation still follows module loading.
        consumeBootstrap(bootstrap);
        if (configProblem != null) {
            reportUnreadableConfig();
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        this.eventBus = new EventBus();

        if (!initDependencies()) {
            moduleFileTransactions.flushReports(getLogger(), null);
            return;
        }
        initializeTextFallback();
        reportMissingConfig();
        LegacyLangFolderNotice.report(getDataFolder(), getLogger());
        bootstrap.reportContent(getLogger());
        moduleFileTransactions.flushReports(getLogger(), CommandRuntime.messages());
        // Before the data store: a start that it stops must still show the settings that its message names (#2445).
        migrateCapabilitiesConfig();
        if (!initDataStore()) {
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        dataSnapshots = DataSnapshots.start(this);
        if (!isTestBoot()) {
            itemNames = VanillaNames.start(getDataFolder().toPath().resolve("item-names"), Bukkit.getMinecraftVersion(),
                    () -> VanillaNames.enabled(getConfig()), LayoutFonts::drawable, getLogger());
        }
        // The panel responder registry must exist before any module loads, because a module
        // may claim a responder while it loads. Created after the dependency check, so an early
        // return above creates nothing.
        initPanelResponderRegistry();
        if (errorReportCollector == null) {
            errorReportCollector = CloudFeatures.newErrorReportCollector();
        }
        errorReportCollector.init();
        logStreamManager = LogStreamManager.getInstance();
        // Plan 22-21 (S-60): the player-link API exists before the modules that set its handler load.
        cloudFeatures = CloudFeatures.start(this);
        // Injectable by type before any module or external plugin container uses this one as its parent.
        dependenceManagers.getContext().registerSingleton("cloudPlayerLinks", cloudFeatures.playerLinks());
        dependenceManagers.getContext().registerSingleton("sensitiveCommandRegistry", sensitiveCommandRegistry);
        registerModuleDependencyLoaders();
        initPluginModules();
        initWebSocketManagers();
        scheduledTasks = ScheduledTasks.start(this);
        if (!isTestBoot()) {
            metrics = startMetrics(this, 8652, getLogger());
        }

        boolean loginSuccess = !isTestBoot() && attemptCloudLogin();
        if (loginSuccess) {
            // Explicitly arms the cloud-connection state machine. initWebSocket() itself no
            // longer sets this flag -- it is reused by reinitWebSocket, and setting it there
            // would let an in-flight reconnect resurrect a state machine that logout just tore
            // down.
            PluginInitiationUtils.enableCloud();
            initWebSocket();
        }

        registerCommands();
        commandManager.registerInternalListeners();
        Bukkit.getServer().getPluginManager().registerEvents(new PlayerJoinListener(), this);
        Bukkit.getServer().getPluginManager().registerEvents(new PendingChangesJoinListener(moduleFileTransactions), this);
        PluginInstallUtils.initializeCatalogueUrl();
        // Plan 22-07 (S-16): registered once for the plugin's whole enabled lifetime, beside the
        // join listener above; whether an event is captured is decided per event, on the current
        // session, so an unlinked server writes no state file.
        Bukkit.getServer().getPluginManager().registerEvents(new CloudOutboxListener(), this);
        scheduleStartupMessages();
        releaseEarlyLogCapture(loginSuccess);
    }

    /**
     * Releases the early log capture (#487) when the panel's log stream cannot start soon: without
     * a cloud login no connection opens until an operator logs in, which may never happen.
     * Otherwise it is released once its time is up, even on a server that logs nothing more.
     */
    private void releaseEarlyLogCapture(boolean loginSuccess) {
        if (!loginSuccess) {
            EarlyLogCapture.release();
            return;
        }
        FrameworkScheduling.scheduler().global().runLater(
                Duration.ofMillis(EarlyLogCapture.RELEASE_AFTER_MS + 1000L), EarlyLogCapture::releaseIfExpired);
    }

    // Package-private lifecycle seam: validate before accessing a failed handover's resources.
    void consumeBootstrap(BootstrapResult prepared) {
        if (prepared.classPathFailure() != null) {
            throw new PluginModuleException(ErrorCode.PLUGIN_LOAD_FAILED,
                    "Failed to initialize plugin module loading", prepared.classPathFailure());
        }
        moduleFileTransactions = prepared.transactions();
        moduleJarAdmission = prepared.admission();
        ultiToolsClassLoader = prepared.classLoader();
        prepared.beginEnable();
        testModuleBoot = prepared.isTestBoot() ? prepared : null;
    }

    private boolean initDependencies() {
        try {
            dependenceManagers = new DependenceManagers(this, ultiToolsClassLoader);
            return true;
        } catch (Exception | NoClassDefFoundError error) {
            getLogger().log(Level.SEVERE, "Failed to initialize dependence managers", error);
            getServer().getPluginManager().disablePlugin(this);
            return false;
        }
    }

    /** Refreshes the server's message locale at startup and after a full configuration reload. */
    private void initializeTextFallback() {
        DependenceManagers managers = getDependenceManagers();
        if (managers != null && managers.getContext() != null) {
            TextEngine engine = managers.getContext().getBean(TextEngine.class);
            if (engine != null) {
                engine.reloadLocaleConfiguration();
            }
        }
    }

    /**
     * Selects the configured data store. When it cannot be used, no store is selected, unless the operator allowed the
     * json store to take its place.
     *
     * @return whether a store was selected; without one the framework must not start
     */
    private boolean initDataStore() {
        configManager = new ConfigManager();
        String storeType = getConfig().getString("datasource.type");
        boolean mysqlEnabled = getConfig().getBoolean("mysql.enable");
        boolean mysqlAvailable = mysqlEnabled && registerMysql("mysql".equals(storeType) ? 3 : 1);
        DataStoreManager.register(new SQLiteDataStore());
        DataStore selected = DataStoreManager.getDatastore(storeType);
        // The lookup answers a type it does not know with a registered json store, so compare what it returned.
        if (selected == null || !selected.getStoreType().equals(storeType == null ? "json" : storeType)) {
            selected = getConfig().getBoolean("datasource.allow-json-fallback")
                    ? DataStoreManager.getDatastore("json") : null;
        }
        dataStore = selected;
        DataStoreManager.reportBackendSelection(getLogger(), storeType, mysqlEnabled, mysqlAvailable,
                selected == null ? null : selected.getStoreType());
        return selected != null;
    }

    /** HikariCP waits one second after a failed connection before it reports it, which spaces the attempts. */
    private boolean registerMysql(int attempts) {
        for (int attempt = 0; attempt < attempts; attempt++) {
            MysqlDataStore mysql = openMysql();
            if (mysql != null && mysql.getDataSource() != null) {
                DataStoreManager.register(mysql);
                return true;
            }
        }
        return false;
    }

    /**
     * Opens the MySQL pool within {@code mysql.connectionTimeout} plus two seconds. The driver applies that timeout to
     * the login only: a server that stops answering after it holds the driver for {@code mysql.socketTimeout}.
     * Interrupting a virtual thread closes the socket it waits on, so from Java 24 the attempt ends here instead of later.
     *
     * @return the store, whose data source is {@code null} after a failed connection, or {@code null} without an answer
     */
    private @Nullable MysqlDataStore openMysql() {
        int connectionTimeout = getConfig().getInt("mysql.connectionTimeout", 3000);
        // HikariCP reads 0 as no limit.
        Duration limit = Duration.ofMillis((connectionTimeout == 0 ? Integer.MAX_VALUE : connectionTimeout) + 2000L);
        var opened = new CompletableFuture<MysqlDataStore>();
        Thread worker = BackgroundThreads.named("ultitools-mysql-startup")
                .uncaughtExceptionHandler((thread, failure) -> opened.completeExceptionally(failure)).start(() -> {
            MysqlDataStore store = new MysqlDataStore();
            if (!opened.complete(store) && store.getDataSource() != null) {
                store.destroyAllOperators();
            }
        });
        try {
            if (!worker.join(limit)) {
                worker.interrupt();
                // Enough for the closed socket to be reported. A host name lookup cannot be interrupted.
                worker.join(Duration.ofMillis(500));
            }
        } catch (InterruptedException interrupted) {
            worker.interrupt();
            Thread.currentThread().interrupt();
        }
        if (opened.complete(null)) {
            getLogger().log(Level.SEVERE, FrameworkMessages.plain(DataKeys.DATA_MYSQL_CONNECTION_FAILED,
                    Arg.string("error", "not connected within " + limit.toMillis() + " ms")));
        }
        return opened.join();
    }

    /**
     * Creates the panel responder registry, once per enable, before any module loads. Nothing
     * else assigns {@link #panelResponderRegistry}; see the field javadoc.
     */
    private void initPanelResponderRegistry() {
        // Constructed unconditionally — not gated by any Capability (WIRE-16).
        panelResponderRegistry = new PanelResponderRegistry();
    }

    // Package-private seam for dependency lookup; onEnable keeps the startup steps explicit.
    void registerModuleDependencyLoaders() {
        bootstrap.classLoader().addDeclaredDependencies(moduleJarAdmission, name -> {
            Plugin dependency = Bukkit.getPluginManager().getPlugin(name);
            return dependency == null || dependency.equals(this) ? null : dependency.getClass().getClassLoader();
        });
    }

    void initPluginModules() {
        pluginManager = testModuleBoot == null ? new PluginManager(moduleJarAdmission) : PluginManager.forTestBoot(testModuleBoot);
        File file = ModuleFileTransactions.modulesFolder(getDataFolder());
        if (!file.exists()) {
            //noinspection ResultOfMethodCallIgnored
            file.mkdirs();
        }
        Throwable loadFailure = null;
        try {
            loadModulesThenObserve(moduleFileTransactions, () -> pluginManager.init(ultiToolsClassLoader),
                    pluginManager::getPluginList);
        } catch (IOException e) {
            // The loading subsystem itself failed before it identified an individual module.
            var failure = new PluginModuleException(ErrorCode.PLUGIN_LOAD_FAILED,
                    "Failed to initialize plugin module loading", e);
            loadFailure = failure;
            throw failure;
        } catch (RuntimeException | Error failure) {
            loadFailure = failure;
            throw failure;
        } finally {
            try {
                moduleFileTransactions.flushReports(getLogger(), messagesIfAvailable());
            } catch (RuntimeException | Error reportFailure) {
                if (loadFailure == null) {
                    throw reportFailure;
                }
                // Throwable does not override equals, so this is the identity check addSuppressed needs.
                if (!loadFailure.equals(reportFailure)) {
                    loadFailure.addSuppressed(reportFailure);
                }
            }
        }
    }

    private static Messages messagesIfAvailable() {
        try {
            return CommandRuntime.messages();
        } catch (IllegalStateException unavailable) {
            // Transaction reports have a plain key-and-arguments fallback when no engine is bound.
            return null;
        }
    }

    /** The module loading step {@link #loadModulesThenObserve} wraps. */
    @FunctionalInterface
    interface ModuleLoad {
        void run() throws IOException;
    }

    /**
     * Loads the modules, then decides every update applied at this start from what loaded (#505).
     * A load that throws counts as "not loaded" for every one of them.
     *
     * @param transactions this start's transactions
     * @param load         the module loading step
     * @param loaded       the modules loaded, read after {@code load} returns
     * @throws IOException when {@code load} does
     */
    static void loadModulesThenObserve(ModuleFileTransactions transactions, ModuleLoad load,
                                       Supplier<List<UltiToolsPlugin>> loaded)
            throws IOException {
        boolean completed = false;
        try {
            load.run();
            completed = true;
        } finally {
            transactions.observeAfterLoad(
                    completed ? loaded.get() : Collections.<UltiToolsPlugin>emptyList(),
                    ModuleFileTransactions::codeSourceOf);
        }
    }

    /**
     * Adds every setting of the shipped {@code config.yml} that the framework's own file is missing, invoked from
     * {@link #onEnable()} after {@link #saveDefaultConfig()} (called in {@link #onLoad()}) and before
     * {@link #initDataStore()}, which can end the start. Reloads {@link #getConfig()} only when the file was written, so
     * the data store, the modules and every manager constructed afterward see the merged file; when the write is refused
     * nothing is reloaded and the jar's {@code config.yml}, which {@link #getConfig()} uses as its defaults, answers for
     * the missing keys.
     * A failed write never stops the start. It would fail for the next section too, so it ends the migration.
     */
    private void migrateCapabilitiesConfig() {
        File file = configFile();
        boolean changed = false;
        try {
            changed = migrateCapabilitiesConfig(file, getLogger());
            for (String section : incompleteSections(file)) {
                changed |= migrateShippedSection(file, getLogger(), section);
            }
        } catch (IOException failure) {
            warnSettingsNotAdded(file, failure.toString());
        } catch (RuntimeException failure) {
            // The message of a YAML failure can quote the operator's values, so only its class is named.
            warnSettingsNotAdded(file, failure.getClass().getSimpleName());
        }
        if (changed) {
            reloadConfig();
        }
    }

    private void warnSettingsNotAdded(File file, String reason) {
        getLogger().warning("Not all missing settings could be added to " + file.getAbsolutePath() + ": " + reason
                + ". Your existing settings are unchanged, and the built-in defaults answer for the missing ones."
                + " The next start tries again.");
    }

    /**
     * The top-level sections and keys of the shipped {@code config.yml} that lack a setting in the operator's file, in
     * file order. Read in one pass, because on most starts nothing is missing.
     */
    private static List<String> incompleteSections(File configFile) {
        ConfigLoadResult loaded = ConfigDocument.load(configFile.toPath());
        YamlConfiguration server = loaded.state() == ConfigLoadResult.State.LOADED
                ? bukkitReading(configFile, loaded.fingerprint()) : null;
        if (server == null || server.getKeys(false).isEmpty()) {
            return List.of();
        }
        ConfigDocument shipped = shippedConfig();
        return shipped.toPlain().keySet().stream()
                .filter(section -> !missingSettings(loaded.document(), server, shipped, section).isEmpty()).toList();
    }

    /**
     * Adds every key of one top-level section of the shipped {@code config.yml} that the operator's file is missing,
     * with its shipped value and comments. The keys come from the shipped file, so a key added there needs no list here.
     * The write follows the rules of {@link #migrateCapabilitiesConfig(File, Logger)}, which runs first and has already
     * reported a file that cannot be read. It is a separate write, so that a section that cannot be completed does not
     * keep the other keys out.
     *
     * @return {@code true} if the file was written
     */
    private static boolean migrateShippedSection(File configFile, Logger logger, String section) throws IOException {
        ConfigLoadResult loaded = ConfigDocument.load(configFile.toPath());
        if (loaded.state() != ConfigLoadResult.State.LOADED) {
            return false;
        }
        YamlConfiguration server = bukkitReading(configFile, loaded.fingerprint());
        if (server == null || server.getKeys(false).isEmpty()) {
            return false;
        }
        ConfigDocument shipped = shippedConfig();
        Map<List<String>, Object> missing = missingSettings(loaded.document(), server, shipped, section);
        Map<List<String>, List<String>> comments = new LinkedHashMap<>();
        for (List<String> path : missing.keySet()) {
            for (int length = 1; length <= path.size(); length++) {
                List<String> key = path.subList(0, length);
                if (!loaded.document().contains(key)) {
                    comments.putIfAbsent(key, shippedComment(shipped, key));
                }
            }
        }
        return insertMissing(configFile, logger, section, loaded, server, missing, comments);
    }

    /** The shipped settings at or below a top-level key that neither reading of the operator's file holds. */
    private static Map<List<String>, Object> missingSettings(ConfigDocument document, YamlConfiguration server,
                                                             ConfigDocument shipped, String section) {
        Map<List<String>, Object> settings = new LinkedHashMap<>();
        collectSettings(List.of(section), shipped.get(List.of(section)), settings);
        settings.keySet().removeIf(path -> document.contains(path) || server.contains(String.join(".", path))
                || insideWrittenValue(document, path));
        return settings;
    }

    /** The settings at or below {@code path}, in file order. An empty section, such as colors, is a value. */
    private static void collectSettings(List<String> path, Object value, Map<List<String>, Object> settings) {
        if (value instanceof Map<?, ?> section && !section.isEmpty()) {
            section.forEach((key, child) -> {
                List<String> below = new ArrayList<>(path);
                below.add(key.toString());
                collectSettings(below, child, settings);
            });
        } else {
            settings.put(path, value);
        }
    }

    /** Whether the operator wrote a value, or nothing, where {@code path} needs a section. It stays as written. */
    private static boolean insideWrittenValue(ConfigDocument document, List<String> path) {
        for (int length = 1; length < path.size(); length++) {
            List<String> parent = path.subList(0, length);
            if (document.contains(parent) && !(document.get(parent) instanceof Map)) {
                return true;
            }
        }
        return false;
    }

    private static ConfigDocument shippedConfig() {
        try (InputStream shipped = UltiTools.class.getResourceAsStream("/config.yml")) {
            return ConfigDocument.parse(new String(shipped.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException | ConfigParseException unreadable) {
            throw new IllegalStateException("The config.yml in the UltiTools JAR cannot be read", unreadable);
        }
    }

    /** The comment lines directly above a shipped key. What stands before a blank line belongs to the key before it. */
    private static List<String> shippedComment(ConfigDocument shipped, List<String> path) {
        List<String> lines = shipped.blockComment(path);
        return lines.subList(lines.lastIndexOf(null) + 1, lines.size());
    }

    /**
     * The migration itself, taking explicit inputs rather than reading {@code this} - the same test-seam shape
     * {@link #parsePluginVersion(String)} already uses, so it is callable from a plain JUnit test with no live server.
     * <p>
     * <b>Why it cannot overwrite operator content</b> (maintainer decisions of 2026-10-04: "operator-written
     * configuration is never overwritten" and "what code may write, by file type" - a shipped file gets missing keys
     * and the framework's own comments, insert only; UltiKits/UltiTools-Reborn#605). The file is read through
     * {@link ConfigDocument#load(java.nio.file.Path)}; only keys absent from it are inserted, each with its comment, and
     * the write goes through the config write gate ({@link OperatorFileWriter}) owning exactly those keys: every other
     * byte of the file - values, hex numbers, dotted keys, quoting, layout, comments - must come out byte-identical, and
     * the file must still hold the bytes read. Otherwise nothing is written and the gate logs one WARNING naming the
     * keys and the reason. A key the operator set, even to an explicit null, is never touched. A file that cannot be read
     * or parsed is never written (logged at SEVERE, as before).
     * <p>
     * The server reads this file through Bukkit's {@link YamlConfiguration}, which splits a flat dotted key
     * ({@code ultipanel.capabilities.logs: false}) into a path, while the document layer keeps it one whole key. So a key
     * counts as present when either reading holds it, and the edit is first rendered and read the way Bukkit reads it:
     * if any value Bukkit reads for an existing key would change - a nested section added after a flat dotted key
     * replaces it - nothing is written, and one WARNING names the file and that key, never a value (PR #611 local Codex
     * run 2).
     *
     * @param configFile the {@code config.yml} file to migrate
     * @param logger     where to log a load or write failure
     * @return {@code true} if the file was written
     * @throws IOException if the file cannot be written
     */
    private static boolean migrateCapabilitiesConfig(File configFile, Logger logger) throws IOException {
        ConfigLoadResult loaded = ConfigDocument.load(configFile.toPath());
        if (loaded.state() != ConfigLoadResult.State.LOADED) {
            logger.log(Level.SEVERE, "Cannot load " + configFile.getAbsolutePath() + " for capability migration: "
                    + migrationLoadFailure(loaded) + "; the file is not written.");
            return false;
        }

        ConfigDocument document = loaded.document();
        YamlConfiguration server = bukkitReading(configFile, loaded.fingerprint());
        if (server == null) {
            logger.warning("Configuration file " + configFile.getAbsolutePath() + " was not written: capability migration"
                    + " could not read the file again unchanged and parse it as the server does. The built-in defaults"
                    + " answer for the missing keys; the file is unchanged. The next start retries the migration.");
            return false;
        }
        if (server.getKeys(false).isEmpty()) {
            return false; // A file with only comments sets nothing and stays as the operator left it (#2008).
        }
        Map<List<String>, Object> missing = new LinkedHashMap<>();
        Map<List<String>, List<String>> comments = new LinkedHashMap<>();
        for (Capability capability : Capability.values()) {
            if (capability.getConfigKey() == null) {
                continue; // NONE — never written to config.yml
            }
            addIfAbsent(document, server, missing, comments, capability.getConfigPath(), capability.getDefaultEnabled(),
                    capability.getCommentLines());
        }
        addIfAbsent(document, server, missing, comments, "ultipanel.commands.blocklist",
                DEFAULT_COMMAND_BLOCKLIST, COMMAND_BLOCKLIST_COMMENT);
        addIfAbsent(document, server, missing, comments, "ultipanel.files.editable-roots",
                DEFAULT_EDITABLE_ROOTS, EDITABLE_ROOTS_COMMENT);
        addIfAbsent(document, server, missing, comments, "ultipanel.logging.action-log.max-size-bytes",
                1_048_576, ACTION_LOG_SIZE_COMMENT);
        addIfAbsent(document, server, missing, comments, "ultipanel.logging.action-log.max-files",
                5, ACTION_LOG_FILES_COMMENT);
        return insertMissing(configFile, logger, "capability", loaded, server, missing, comments);
    }

    /**
     * Writes the missing keys through the config write gate, or nothing when the server would then read an existing key
     * differently.
     *
     * @param keys     what the keys are, for the log
     * @param comments the comment of each missing key, and of each section the keys create
     * @return {@code true} if the file was written
     */
    private static boolean insertMissing(File configFile, Logger logger, String keys, ConfigLoadResult loaded,
                                         YamlConfiguration server, Map<List<String>, Object> missing,
                                         Map<List<String>, List<String>> comments) throws IOException {
        if (missing.isEmpty()) {
            return false;
        }

        OwnedPaths.Builder owned = OwnedPaths.builder();
        for (List<String> path : missing.keySet()) {
            owned.value(path);
        }
        java.util.function.Consumer<ConfigDocument> insert = candidate -> {
            for (Map.Entry<List<String>, Object> entry : missing.entrySet()) {
                if (entry.getValue() == null) {
                    candidate.addWithoutValue(entry.getKey());
                } else {
                    candidate.set(entry.getKey(), entry.getValue());
                }
            }
            comments.forEach(candidate::setFrameworkComment);
        };
        String changed = keyBukkitWouldReadDifferently(configFile, loaded.fingerprint(), server, insert);
        if (changed != null) {
            // #826: the whole file stays neutral; a named key also says why, with examples covering both
            // layouts that produce it, so neither is reported as if it were the other.
            String why = "the whole file".equals(changed)
                    ? " Inserting the missing keys could not be verified to preserve how the server reads the"
                    + " existing file."
                    : " Inserting the missing keys would change how the server reads '" + changed + "' (for"
                    + " example, the same setting written both as one dotted key and as a nested section, or a value"
                    + " where the inserted keys need a section).";
            logger.warning("Configuration file " + configFile.getAbsolutePath() + " was not written: " + keys
                    + " migration validation failed for '" + changed + "'." + why + " The built-in defaults answer"
                    + " for the missing keys; the file is unchanged.");
            return false;
        }
        OperatorFileWriter.Result result = OperatorFileWriter.write(configFile.toPath(), owned.build(),
                loaded.fingerprint(), insert);
        return result.outcome() == OperatorFileWriter.Outcome.WRITTEN;
    }

    /** Only failure categories and numeric locations: parser messages and throwable chains can quote operator values. */
    private static String migrationLoadFailure(ConfigLoadResult loaded) {
        if (loaded.state() == ConfigLoadResult.State.ABSENT) {
            return "the file is absent";
        }
        if (loaded.state() == ConfigLoadResult.State.UNREADABLE) {
            return "the file is unreadable (" + (loaded.cause() == null ? "I/O failure"
                    : loaded.cause().getClass().getSimpleName()) + ")";
        }
        return loaded.safeParserLocation();
    }

    /**
     * Records {@code dottedPath} (framework keys, no key contains a dot) as missing when neither the document nor the
     * server's Bukkit reading of the same bytes holds it (a flat dotted key is present only in the latter).
     */
    private static void addIfAbsent(ConfigDocument document, YamlConfiguration server, Map<List<String>, Object> missing,
                                    Map<List<String>, List<String>> comments, String dottedPath, Object value,
                                    List<String> commentLines) {
        List<String> path = Arrays.asList(dottedPath.split("\\."));
        if (!document.contains(path) && !server.contains(dottedPath)) {
            missing.put(path, value);
            comments.put(path, commentLines);
        }
    }

    /**
     * The file as the server reads it - Bukkit's {@link YamlConfiguration} over the same bytes the document was loaded
     * from - or {@code null} when those bytes cannot be read again unchanged or Bukkit cannot parse them (nothing is
     * written then; the next start tries again).
     */
    private static YamlConfiguration bukkitReading(File configFile, String fingerprint) {
        String text = textIfUnchanged(configFile, fingerprint);
        if (text == null) {
            return null;
        }
        YamlConfiguration reading = new YamlConfiguration();
        try {
            reading.loadFromString(text);
        } catch (InvalidConfigurationException | RuntimeException unparseable) {
            return null;
        }
        return reading;
    }

    /** The file's text when its bytes still have {@code fingerprint}, else {@code null}. */
    private static String textIfUnchanged(File configFile, String fingerprint) {
        ConfigLoadResult again = ConfigDocument.load(configFile.toPath());
        if (again.state() != ConfigLoadResult.State.LOADED || !again.fingerprint().equals(fingerprint)) {
            return null;
        }
        try {
            return new String(java.nio.file.Files.readAllBytes(configFile.toPath()), StandardCharsets.UTF_8);
        } catch (IOException unreadable) {
            return null;
        }
    }

    /**
     * Renders {@code insert} on a fresh copy of the file and reads the result the way the server does: the first key
     * whose value Bukkit would read differently than {@code before} does, or {@code null} when every existing key reads
     * the same. A file that changed meanwhile, or a rendering Bukkit cannot read, names the whole file.
     */
    private static String keyBukkitWouldReadDifferently(File configFile, String fingerprint, YamlConfiguration before,
                                                        java.util.function.Consumer<ConfigDocument> insert) {
        ConfigLoadResult fresh = ConfigDocument.load(configFile.toPath());
        if (fresh.state() != ConfigLoadResult.State.LOADED || !fresh.fingerprint().equals(fingerprint)) {
            return "the whole file";
        }
        ConfigDocument candidate = fresh.document();
        YamlConfiguration after = new YamlConfiguration();
        try {
            insert.accept(candidate);
            after.loadFromString(candidate.render());
        } catch (InvalidConfigurationException | RuntimeException unreadable) {
            return "the whole file";
        }
        for (String key : before.getKeys(true)) {
            Object was = before.get(key);
            if (!(was instanceof org.bukkit.configuration.ConfigurationSection)
                    && !java.util.Objects.equals(was, after.get(key))) {
                return key;
            }
        }
        return null;
    }

    /**
     * Starts bStats metrics only when its shared file allows it without being written over.
     * <p>
     * <b>Why it cannot overwrite operator content</b> (maintainer foundational rule of 2026-10-04: a file an operator
     * may edit is never overwritten automatically; inventory B3, UltiKits/UltiTools-Reborn#606). The vendored
     * {@link Metrics} - not edited - saves its defaults over {@code plugins/bStats/config.yml}, a file shared by every
     * bStats plugin on the server, whenever it cannot read {@code serverUuid}; on a server an unparseable file loads as
     * empty, so its content would be replaced. This guard reads the file without writing it and constructs
     * {@code Metrics} only when the file is absent (bStats then creates it) or already holds {@code serverUuid} (bStats
     * then writes nothing). A file that cannot be read or parsed, or one without {@code serverUuid}, is left
     * byte-identical: one line names the file and the reason, never a value, and UltiTools' metrics stay off for this
     * run.
     *
     * @param plugin    the plugin bStats reports for; its data folder's parent holds {@code bStats/config.yml}
     * @param serviceId the bStats service id
     * @param logger    where the refusal line goes
     * @return the started metrics, or {@code null} when the shared file was left alone
     */
    static Metrics startMetrics(JavaPlugin plugin, int serviceId, Logger logger) {
        File shared = new File(new File(plugin.getDataFolder().getParentFile(), "bStats"), "config.yml");
        String refusal = bStatsFileRefusal(shared);
        if (refusal != null) {
            logger.warning("bStats metrics are off for this run: " + shared.getPath() + " " + refusal
                    + "; UltiTools leaves the file as it is.");
            return null;
        }
        return new Metrics(plugin, serviceId);
    }

    /** Why {@code shared} must not be handed to bStats, or {@code null}; reads only. */
    private static String bStatsFileRefusal(File shared) {
        if (!shared.exists()) {
            return null;
        }
        String text;
        try {
            text = new String(java.nio.file.Files.readAllBytes(shared.toPath()), StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException unreadable) {
            return "cannot be read (" + unreadable.getClass().getSimpleName() + ")";
        }
        YamlConfiguration config = new YamlConfiguration();
        try {
            config.loadFromString(text);
        } catch (InvalidConfigurationException | RuntimeException unparseable) {
            return "cannot be parsed";
        }
        return config.isSet("serverUuid") ? null : "has no serverUuid";
    }

    private void initWebSocketManagers() {
        serverMonitorManager = new ServerMonitorManager();
        commandExecutionManager = new CommandExecutionManager();
        fileOperationManager = new FileOperationManager();
        playerEventManager = new PlayerEventManager();
        serverPropertiesManager = new ServerPropertiesManager(ServerRoot.workingDirectory());
        // Constructed unconditionally, gated by no Capability — D-32.
        remoteActionLog = new RemoteActionLog();
        remoteActionLog.init(getDataFolder());
        // The panel responder registry is not created here: modules need it while they load, which
        // happens before this method runs (see initPanelResponderRegistry).
    }

    private boolean attemptCloudLogin() {
        // Loads only the per-server credential; the connection starts separately, asynchronously.
        return PluginInitiationUtils.resumeSavedCredentialOnStartup();
    }

    private void initWebSocket() {
        try {
            PluginInitiationUtils.initWebsocket();
        } catch (Exception e) {
            getLogger().log(Level.WARNING, "UltiCloud connection could not be started: " + e.getClass().getSimpleName());
        }
    }

    private void registerCommands() {
        Bukkit.getServicesManager().register(
                PluginManager.class,
                this.pluginManager,
                this,
                ServicePriority.Normal
        );

        CommandManager commandManager = getCommandManager();
        commandManager.registerCoreCommand(new UltiToolsCommands());
        commandManager.registerCoreCommand(new PluginInstallCommands());
        commandManager.registerCoreCommand(new CloudLoginCommand());
        pluginManager.startPlayerSettings(getLifecycleManager(), getConfig());
    }

    private void scheduleStartupMessages() {
        FrameworkScheduling.scheduler().global().run(() -> {
            CloudAuthManager.CloudStatus status = CloudAuthManager.status();
            if (status.isLinked()) {
                String name = status.getServerName();
                getLogger().log(Level.INFO, "UltiCloud: linked as "
                        + (name == null ? FrameworkMessages.plain(CoreCommandKeys.ULTICLOUD_STATUS_UNNAMED) : name)
                        + " (server ID " + status.getServerId() + "); connecting.");
            } else {
                getLogger().log(Level.INFO, "UltiCloud: Not linked. Use /ulticloud login to link this server.");
            }
            getLogger().log(Level.INFO, FrameworkMessages.plain(STARTUP_DATA_STORE,
                    Arg.string("store", String.valueOf(dataStore.getStoreType()))));
            getLogger().log(Level.INFO, FrameworkMessages.plain(STARTUP_ENABLED,
                    Arg.string("version", String.valueOf(getEnv().getString("version")))));
            try {
                // Keep this call: it creates and saves the UUID if one does not exist.
                getUltiToolsUUID();
            } catch (IOException e) {
                getLogger().log(Level.WARNING, FrameworkMessages.plain(STARTUP_SERVER_UUID_FAILED,
                        Arg.string("error", String.valueOf(e.getMessage()))));
            }

            if (!isTestBoot()) {
                // Start the async update check; onDisable stops it (D19-032).
                updateManager = new UpdateManager(getLogger());
                updateManager.start(UltiTools.this);

                // Register join listener for OP notifications
                Bukkit.getPluginManager().registerEvents(new UpdateJoinListener(updateManager), UltiTools.this);
            }
        });
    }

    @Override
    public void onDisable() {
        DisableSteps steps = new DisableSteps();
        // #621: the very first step -- from here an inbound panel message, a completing handshake
        // and every scheduler hand-off from the WebSocket thread is dropped with one FINE line,
        // instead of scheduling a task the scheduler refuses for a disabled plugin.
        steps.run("stop accepting panel messages", PluginInitiationUtils::stopAcceptingPanelMessages);
        // Before the action log closes: a countdown that ends here is recorded as cancelled.
        steps.run("stop the scheduled tasks", this::stopScheduledTasks);
        if (moduleFileTransactions != null) {
            steps.run("retry data update confirmations", moduleFileTransactions::retryDataConfirmations);
        }
        // Core executors are constructed outside the root container. Drain them while every
        // framework service is still available; module/root drains reuse this remaining allowance.
        steps.run("begin command shutdown", CommandRuntime::beginShutdown);
        steps.run("wait for core async commands", () -> getCommandManager().awaitCoreAsyncCommands());
        // Phase 19 D19-032, the same shape of race: the start-up update check runs on an async task
        // that can still be looking things up now. Stopping it cancels the task if it has not
        // started; a running check makes no further lookup and logs nothing at INFO or above, and
        // what it throws once this plugin's JAR closes stays at FINE. Not waited for: an HTTP call
        // cannot be interrupted, and waiting could hold the shutdown for the 30-second read timeout.
        if (updateManager != null) {
            steps.run("stop the update check", updateManager::stop);
        }
        // Stop this enable's independent background scheduler before tearing down services.
        if (metrics != null) {
            steps.run("shut down metrics", metrics::shutdown);
            metrics = null;
        }
        if (dataSnapshots != null) {
            steps.run("stop the data snapshots", dataSnapshots::close);
            dataSnapshots = null;
        }
        if (itemNames != null) {
            steps.run("stop loading item names", itemNames::close);
            itemNames = null;
        }
        shutdownFrameworkServices(steps);

        steps.run("stop credential schedulers", PluginInitiationUtils::stopCredentialSchedulers);
        steps.run("stop the WebSocket", () -> stopWebsocket());
        if (pluginManager != null) {
            steps.run("close the plugin manager", pluginManager::close);
            // After every host's own teardown code, which may clear inventories. The server saves the players later.
            steps.run("give back what was taken from players", pluginManager::giveBackHolds);
            steps.run("store player settings", pluginManager::finishPlayerToggles);
        }
        // Plan 22-21: after the modules unloaded (each releases its player-link handler); the field is kept, so a late
        // call still reaches a stopped API that answers NOT_CONNECTED.
        if (cloudFeatures != null) {
            steps.run("shut down cloud features", cloudFeatures::shutdown);
        }
        if (dependenceManagers != null) {
            steps.run("close the root container", dependenceManagers::closeContext);
        }
        if (pluginManager != null) {
            steps.run("store items owed to players", pluginManager::finishOwedItems);
        }
        steps.run("close the command manager", () -> getCommandManager().close());
        steps.run("close data stores", DataStoreManager::close);
        if (configManager != null) {
            // Writes nothing: names, once, configuration changes still registered that were never saved (17-65).
            steps.run("report unsaved configuration", configManager::reportUnsavedAtStop);
        }
        steps.run("unregister Bukkit services", () -> Bukkit.getServicesManager().unregisterAll(this));
        if (ultiToolsClassLoader != null) {
            steps.run("close the module classloader", ultiToolsClassLoader::close);
        }
        // Keep the current instance available to all teardown steps above.
        if (ultiTools == this) {
            steps.run("reset tab completion", TabCompletionManager::reset);
            steps.run("reset log streaming", LogStreamManager::reset);
            steps.run("uninstall server log redaction", ServerLogRedaction::uninstall);
            ultiTools = null;
        }
        steps.rethrowFatalFailure();
    }

    /** Keeps the existing service shutdown order separate from the remaining module teardown. */
    private void shutdownFrameworkServices(DisableSteps steps) {
        steps.run("release early log capture", EarlyLogCapture::release);
        steps.run("uninstall console mirroring", ConsoleMirror::uninstall);
        if (eventBus != null) {
            steps.run("shut down the event bus", eventBus::shutdown);
        }
        if (errorReportCollector != null) {
            steps.run("shut down error reporting", errorReportCollector::shutdown);
        }
        if (logStreamManager != null) {
            steps.run("shut down log streaming", logStreamManager::shutdown);
        }
        // Detach this enable's FileHandler before another enable installs its replacement.
        if (remoteActionLog != null) {
            steps.run("shut down the remote action log", remoteActionLog::shutdown);
        }
        // Stop the registry's timeout executor rather than leaking it across reloads.
        if (panelResponderRegistry != null) {
            steps.run("shut down panel responders", panelResponderRegistry::shutdown);
        }
    }

    private final class DisableSteps {
        private VirtualMachineError firstFatalFailure;

        private void run(String step, DisableStep action) {
            try {
                action.run();
            } catch (VirtualMachineError fatal) {
                if (firstFatalFailure == null) {
                    firstFatalFailure = fatal;
                }
                logFailure(step, fatal);
            } catch (IOException | RuntimeException | Error failure) {
                logFailure(step, failure);
            }
        }

        private void logFailure(String step, Throwable failure) {
            getLogger().log(Level.WARNING, "Failed to " + step + " during shutdown", failure);
        }

        private void rethrowFatalFailure() {
            if (firstFatalFailure != null) {
                throw firstFatalFailure;
            }
        }
    }

    @FunctionalInterface
    private interface DisableStep {
        void run() throws IOException;
    }

    /**
     * Reloads the UltiTools plugins by calling the reload method in the PluginManager.
     *
     * @throws IOException if an I/O error occurs during the reloading process
     */
    public void reloadPlugins() throws IOException {
        reloadPluginsAndReport();
    }

    /**
     * Reloads the framework configuration and language, then the modules and connected external
     * plugins, and returns the summary {@code /ul reload} shows its sender (#509). Each host is reloaded in isolation; see
     * {@code PluginManager#reloadAllAndReport()}. A changed operator setting the panel mirrors (power
     * actions) is reported to an open UltiCloud connection once, as {@code settings.changed} (6.3.1).
     *
     * @return the summary lines, already localized
     * @throws IOException if an I/O error occurs during the reloading process
     * @since 6.3.0
     */
    @ApiStatus.Internal
    public List<String> reloadPluginsAndReport() throws IOException {
        // Refresh Bukkit config from disk so language changes are picked up; an unreadable file keeps the running values
        Text problem = FrameworkConfigFile.read(configFile()).problem();
        if (problem == null) {
            reloadConfig();
        }
        refreshErrorCapture();
        refreshServerLogRedaction();
        if (remoteActionLog != null) {
            remoteActionLog.init(getDataFolder());
        }
        // Refresh the message locale from the new configuration
        initializeTextFallback();
        if (itemNames != null) {
            itemNames.reload();
        }
        DependenceManagers managers = getDependenceManagers();
        if (problem == null && managers != null) { managers.reloadPanels(getConfig()); }
        reloadFrameworkCatalogue(managers != null && managers.getContext() != null
                ? managers.getContext().getBean(TextEngine.class) : null, getLogger());
        // Tell an open UltiCloud connection about a changed operator setting (plan 22-22); reads config only
        CloudFeatures features = cloudFeatures;
        if (features != null) {
            features.onReload();
        }
        List<String> settings = problem == null ? pluginManager.reloadPlayerSettings(getConfig()) : List.of();
        List<String> summary = pluginManager.reloadAllAndReport();
        var more = new ReloadLines();
        more.append(settings);
        if (problem != null) {
            getLogger().severe(more.say(RELOAD_CONFIG_UNREADABLE, Arg.string("file", configFile().getPath()),
                    Arg.text("reason", problem)));
        }
        // Adding nothing must leave the list as it is: only an unmodified summary keeps its console form.
        if (summary instanceof ReloadLines lines) {
            lines.append(more);
        } else {
            more.forEach(summary::add);
        }
        return summary;
    }

    /** Re-reads framework overrides only on full reload, not during startup fallback initialization. */
    static void reloadFrameworkCatalogue(@Nullable TextEngine engine, Logger logger) {
        if (engine == null) {
            return;
        }
        try {
            engine.reloadOverrides(MessageKey.FRAMEWORK_NAMESPACE);
        } catch (RuntimeException cause) {
            logger.log(Level.WARNING, FrameworkMessages.plain(RELOAD_FRAMEWORK_OVERRIDES_FAILED,
                    Arg.string("reason", cause.getMessage() != null ? cause.getMessage() : cause.toString())), cause);
        }
    }

    /**
     * Get the JavaPlugin class loader.
     * This ensures all class loading operations use the correct parent class loader.
     *
     * @return JavaPlugin class loader
     */
    public static ClassLoader getJavaPluginClassLoader() {
        UltiTools instance = getInstance();
        if (instance != null) {
            if (instance.ultiToolsClassLoader != null) {
                return instance.ultiToolsClassLoader;
            }
            return instance.getClass().getClassLoader();
        }
        // Fallback for testing environments where plugin is not initialized
        return Thread.currentThread().getContextClassLoader();
    }
}
