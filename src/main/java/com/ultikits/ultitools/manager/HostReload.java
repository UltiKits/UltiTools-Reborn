package com.ultikits.ultitools.manager;

import static com.ultikits.ultitools.manager.ManagerKeys.*;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.ReloadReport;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.api.ExternalPluginAdapter;
import com.ultikits.ultitools.config.ConfigOwner;
import com.ultikits.ultitools.context.ConditionalRegistrationEvaluator;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import java.io.File;
import java.io.IOException;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.Nullable;

/** One reload sequence for module and external configuration owners. */
final class HostReload {
    private static final Logger MODULE_LOGGER = Logger.getLogger(UltiToolsPlugin.class.getName());
    private static final Logger EXTERNAL_LOGGER = Logger.getLogger(PluginManager.class.getName());

    private HostReload() {
        // Static reload implementation.
    }

    static ReloadReport perform(ConfigOwner owner, Runnable reloadMessages, @Nullable Consumer<ReloadReport> moduleHook) {
        boolean module = owner.key() instanceof UltiToolsPlugin;
        ReloadReport report = new ReloadReport();
        if (!ConfigManager.permitsConfigThreadForOwner(owner, module ? "reloadSelf" : "reload")) {
            report.partial("the reload was refused: it was called off the server thread");
            return report;
        }
        Logger logger = module ? MODULE_LOGGER : EXTERNAL_LOGGER;
        Arg name = Arg.string(module ? "module" : "plugin", owner.name());
        try {
            BeanReloadHooks.runDeferringConfigHooks(owner, report,
                    () -> runReloadSteps(owner, reloadMessages, report), () -> {
                        BeanReloadHooks.runReloadHooks(owner, report);
                        if (moduleHook != null) {
                            moduleHook.accept(report);
                        }
                    });
        } catch (Exception | Error failure) {
            logFailure(logger, module, name, failure);
            throw failure;
        }
        logOutcome(logger, module, name, report);
        return report;
    }

    private static void logFailure(Logger logger, boolean module, Arg name, Throwable failure) {
        if (logger.isLoggable(Level.SEVERE)) {
            String detail = failure.getMessage();
            logger.log(Level.SEVERE, FrameworkMessages.plain(module ? RELOAD_MODULE_FAILED : RELOAD_EXTERNAL_FAILED,
                    name, Arg.string("error", detail == null ? failure.getClass().getName() : detail)), failure);
        }
    }

    private static void logOutcome(Logger logger, boolean module, Arg name, ReloadReport report) {
        if (report.isPartial()) {
            if (logger.isLoggable(Level.WARNING)) {
                logger.log(Level.WARNING, FrameworkMessages.plain(module ? RELOAD_PARTIAL : RELOAD_EXTERNAL_PARTIAL,
                        name, Arg.string("reasons", String.join("; ", report.getPartialReasons()))));
            }
        } else if (logger.isLoggable(Level.INFO)) {
            logger.log(Level.INFO, FrameworkMessages.plain(module ? RELOAD_MODULE_DONE : RELOAD_EXTERNAL_DONE, name));
        }
    }

    private static void runReloadSteps(ConfigOwner owner, Runnable reloadMessages, ReloadReport report) {
        ConfigManager configs = UltiToolsPlugin.getConfigManager();
        UltiToolsPlugin module = owner.key() instanceof UltiToolsPlugin plugin ? plugin : null;
        if (module != null) {
            configs.reloadConfigs(module);
            configs.loadWarningsForOwner(owner).forEach(report::partial);
            PluginManager manager = UltiToolsPlugin.getPluginManager();
            if (manager != null) {
                manager.applyReloadedConfigBindings(module, report);
            }
        } else {
            configs.reloadConfigsForOwner(owner);
            configs.loadWarningsForOwner(owner).forEach(report::partial);
            PluginManager manager = UltiToolsPlugin.getPluginManager();
            if (manager != null) {
                manager.applyReloadedConfigBindings(owner, report);
            }
        }
        reloadMessages.run();
        if (module != null) {
            configs.refreshFrameworkComments(module);
        } else {
            configs.refreshFrameworkCommentsForOwner(owner);
        }
        String pendingLanguage = pendingLanguageSetting();
        if (pendingLanguage != null) {
            report.partial(pendingLanguage);
        }
        if (module != null) {
            ConditionalRegistrationEvaluator.reportDrift(module);
        } else if (owner.key() instanceof ExternalPluginAdapter adapter) {
            ConditionalRegistrationEvaluator.reportDriftForOwner(owner, adapter::getContext);
        }
    }

    /** A named reload still runs in the framework's current language until a full reload. */
    private static @Nullable String pendingLanguageSetting() {
        UltiTools framework = UltiTools.getInstance();
        File dataFolder = framework.getDataFolder();
        if (dataFolder == null) {
            return null;
        }
        File configFile = new File(dataFolder, "config.yml");
        if (!configFile.isFile()) {
            return null;
        }
        YamlConfiguration onDisk = new YamlConfiguration();
        try {
            onDisk.load(configFile);
        } catch (IOException | InvalidConfigurationException ignored) {
            return null;
        }
        String diskLanguage = onDisk.getString("language");
        if (diskLanguage == null) {
            return null;
        }
        String runningLanguage = framework.getConfig().getString("language");
        return diskLanguage.equals(runningLanguage) ? null : FrameworkMessages.plain(RELOAD_LANGUAGE_PENDING,
                Arg.string("from", String.valueOf(runningLanguage)), Arg.string("to", diskLanguage));
    }
}
