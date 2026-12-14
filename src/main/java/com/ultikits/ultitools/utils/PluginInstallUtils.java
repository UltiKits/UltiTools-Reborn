package com.ultikits.ultitools.utils;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.util.function.Function;

import org.bukkit.command.CommandSender;

import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import static com.ultikits.ultitools.text.Arg.number;
import static com.ultikits.ultitools.text.Arg.string;
import static com.ultikits.ultitools.utils.ModuleFileTransactions.text;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.entities.PluginEntity;
import com.ultikits.ultitools.manager.ModuleApiLevels;
import com.ultikits.ultitools.manager.ModuleJarIndex;
import com.ultikits.ultitools.manager.PluginManager;

/**
 * Utility class for plugin installation and management operations.
 * Provides methods to download, install, and uninstall UltiTools plugins
 * from the remote plugin repository.
 *
 * @author wisdomme
 * @since 6.0.0
 */
public class PluginInstallUtils {
    private static final Logger LOGGER = Logger.getLogger(PluginInstallUtils.class.getName());
    private static final String CATALOGUE_URL_PROPERTY = "ultitools.catalogue.url";

    /** How the uninstall asks a loaded module which JAR it came from; a test passes its own. */
    static final Function<UltiToolsPlugin, File> DEFAULT_MODULE_CODE_SOURCE =
            module -> moduleUninstall().codeSourceLocationOf(module.getClass());

    /**
     * The UltiCloud catalogue, as the update transaction asks it. Versions exist but none this
     * framework installs -- the level-filtered list is empty -- is thrown as
     * {@link ModuleFileTransactions.NoCompatibleVersionException} (plan 18-40).
     */
    static final ModuleFileTransactions.Catalogue CATALOGUE = new ModuleFileTransactions.Catalogue() {
        @Override
        public String latestVersion(String identifyString) {
            int level = ModuleApiLevels.frameworkLevel();
            CatalogueClient.lookupModule(identifyString).require(null);
            CatalogueClient.Version latest = CatalogueClient.newestForChange(identifyString, level);
            if (latest == null) {
                throw new ModuleFileTransactions.NoCompatibleVersionException(level);
            }
            return latest.version();
        }

        @Override
        public String downloadLink(String identifyString, String version) {
            return getPluginVersionDownloadLink(identifyString, version);
        }
    };

    // Use lazy initialization to avoid static initializer dependency on UltiTools
    private static volatile String baseUrl;
    
    // Custom base URL for testing purposes
    private static String customBaseUrl;

    /** The suffix of a download not yet checked; the module loader reads only {@code *.jar}. */
    static final String PART_SUFFIX = ".part";
    
    /**
     * Get the base URL for API calls.
     * Uses lazy initialization to avoid requiring UltiTools at class loading time.
     *
     * @return the base URL
     */
    static String getBaseUrl() {
        if (customBaseUrl != null) {
            return customBaseUrl;
        }
        if (baseUrl == null) {
            synchronized (PluginInstallUtils.class) {
                if (baseUrl == null) {
                    baseUrl = configuredCatalogueUrl();
                }
            }
        }
        return baseUrl;
    }
    
    /** Resolves an explicitly configured test URL early enough for its diagnostic to appear at startup. */
    @ApiStatus.Internal
    public static void initializeCatalogueUrl() {
        getBaseUrl();
    }

    private static String configuredCatalogueUrl() {
        String value = System.getProperty(CATALOGUE_URL_PROPERTY);
        if (value != null) {
            if (isLoopbackCatalogueUrl(value)) {
                LOGGER.warning("The module catalogue URL was overridden by ultitools.catalogue.url to " + value
                        + " (for testing only).");
                return value;
            }
            LOGGER.warning("Ignoring ultitools.catalogue.url: expected an HTTP(S) URL on a loopback host "
                    + "(127.0.0.1, [::1], or localhost) with no user info, query, or fragment.");
        }
        return UltiTools.getEnv().getString("api-url");
    }

    private static boolean isLoopbackCatalogueUrl(String value) {
        try {
            URI url = URI.create(value);
            String host = url.getHost();
            return ("https".equals(url.getScheme()) || "http".equals(url.getScheme()))
                    && ("127.0.0.1".equals(host) || "[::1]".equals(host) || "localhost".equalsIgnoreCase(host))
                    && url.getPort() <= 65535 && url.getPort() != 0 && url.getUserInfo() == null
                    && url.getRawQuery() == null && url.getRawFragment() == null;
        } catch (IllegalArgumentException malformed) {
            return false;
        }
    }

    /**
     * Set a custom base URL for testing purposes.
     * This should only be used in unit tests.
     *
     * @param url the custom base URL, or null to reset to default
     */
    static void setBaseUrlForTesting(String url) {
        customBaseUrl = url;
    }
    
    /**
     * Reset the base URL to force re-initialization.
     * This should only be used in unit tests.
     */
    static void resetBaseUrl() {
        baseUrl = null;
        customBaseUrl = null;
    }

    static String normalizeIdentifyString(String idString) {
        if (idString == null) {
            return null;
        }
        String normalized = idString.trim().toLowerCase(Locale.ROOT);
        return normalized.isEmpty() ? null : normalized;
    }

    static String installedJarName(String idString, String version) {
        String normalized = normalizeIdentifyString(idString);
        if (normalized == null || version == null) {
            return null;
        }
        String trimmedVersion = version.trim();
        if (!normalized.matches("[a-z0-9][a-z0-9._-]*")
                || !trimmedVersion.matches("[0-9A-Za-z][0-9A-Za-z._-]*")
                || normalized.contains("..") || trimmedVersion.contains("..")) {
            return null;
        }
        return normalized + "-" + trimmedVersion + ".jar";
    }

    /**
     * Get plugin list online.
     *
     * @param page     the page number
     * @param pageSize the number of items per page
     * @return the plugin list
     */
    public static List<PluginEntity> getPluginList(int page, int pageSize) {
        return CatalogueClient.list(page, pageSize);
    }

    /**
     * Get plugin download link.
     *
     * @param idString the plugin ID
     * @param version  the version
     * @return the plugin download link
     */
    public static String getPluginVersionDownloadLink(String idString, String version) {
        if (version == null || version.trim().isEmpty()) {
            return null;
        }
        CatalogueClient.Version found = CatalogueClient.version(idString, version.trim());
        return found == null ? null : CatalogueClient.absoluteDownloadUrl(found.downloadUrl());
    }

    /**
     * Gets all versions this framework can install, across every page of the catalogue.
     *
     * @param idString the plugin ID
     * @return the complete plugin version list, newest first as the catalogue lists them
     */
    public static List<String> getPluginVersions(String idString) {
        List<CatalogueClient.Version> versions = CatalogueClient.versions(idString,
                ModuleApiLevels.frameworkLevel());
        if (versions == null) {
            return null;
        }
        List<String> names = new ArrayList<>();
        for (CatalogueClient.Version version : versions) {
            names.add(version.version());
        }
        return names;
    }

    /**
     * Internal command lookup that distinguishes an unknown module from a successful empty list.
     * This bridge is not part of the supported plugin API; {@link #getPluginVersions(String)} keeps
     * its existing empty-list/null contract.
     *
     * @param idString the plugin ID
     * @param names collects version names on success
     * @return {@code FOUND} with the module identifier on success, {@code NONE} when the versions
     *         endpoint answers 404, or {@code FAILED} when the lookup establishes nothing
     */
    @ApiStatus.Internal
    public static VersionLookup lookUpPluginVersions(String idString, List<String> names) {
        List<CatalogueClient.Version> versions = new ArrayList<>();
        VersionLookup lookup = CatalogueClient.lookUpVersions(idString, ModuleApiLevels.frameworkLevel(), versions);
        for (CatalogueClient.Version version : versions) {
            names.add(version.version());
        }
        return lookup;
    }

    /**
     * Get plugin latest version.
     *
     * <p>Returns {@code null} for a blank id, a module the catalogue does not know, no version this
     * framework can install, and every failure (an error status, an unreadable body, an unreachable
     * catalogue); this contract is unchanged as of 6.3.0. The start-up update check uses
     * {@link #lookUpPluginLatestVersion(String)} instead, which tells those apart.
     *
     * @param idString the plugin ID
     * @return the plugin's latest version, or {@code null}
     */
    public static String getPluginLatestVersion(String idString) {
        return lookUpPluginLatestVersion(idString).getVersion();
    }

    /**
     * Looks up a module's latest version for this framework's API level and says whether the
     * lookup established anything (Phase 19, D19-032). {@link VersionLookup.Outcome#FOUND} carries
     * the version exactly as {@link #getPluginLatestVersion(String)} returns it.
     * {@link VersionLookup.Outcome#NONE} is a confirmed "nothing to offer": a blank id, the
     * catalogue not knowing the module ({@code plugin/get} answers 404), or knowing it with no
     * version this framework can install or no finalized version ({@code latest} answers 409 or
     * 404). Every other answer -- another non-2xx status, an error envelope, a missing
     * {@code data}, an unreadable body, an unreachable catalogue -- is
     * {@link VersionLookup.Outcome#FAILED}.
     * <p>
     * An exception thrown while asking propagates, exactly as it does from
     * {@link #getPluginLatestVersion(String)}.
     *
     * @param idString the module's identify string
     * @return the lookup's outcome, never {@code null}
     * @since 6.3.0
     */
    @ApiStatus.Internal
    public static VersionLookup lookUpPluginLatestVersion(String idString) {
        return lookUpPluginLatestVersion(idString, () -> false);
    }

    /**
     * {@link #lookUpPluginLatestVersion(String)}, with a stop signal read before each request,
     * including every version page (Phase 19, D19-032). When {@code stopped} is true, the lookup is
     * {@link VersionLookup.Outcome#FAILED} with the failure {@code "stopped"}. The start-up update
     * check passes its own stop flag, so a check stopped by the plugin's disable sends no further
     * request.
     *
     * @param idString the module's identify string
     * @param stopped  read before the module request and every version-page request
     * @return the lookup's outcome, never {@code null}
     * @since 6.3.0
     */
    @ApiStatus.Internal
    public static VersionLookup lookUpPluginLatestVersion(String idString, java.util.function.BooleanSupplier stopped) {
        if (stopped.getAsBoolean()) {
            return VersionLookup.failed("stopped");
        }
        VersionLookup module = CatalogueClient.moduleKnown(idString);
        if (module.getOutcome() != VersionLookup.Outcome.FOUND) {
            return module;
        }
        return CatalogueClient.latestVersion(idString, ModuleApiLevels.frameworkLevel(), stopped);
    }

    /**
     * Get plugin latest version download link.
     *
     * @param idString Plugin identify string
     * @return Download link for latest version
     */
    public static String getPluginLatestDownloadLink(String idString) {
        List<CatalogueClient.Version> versions = CatalogueClient.versions(idString,
                ModuleApiLevels.frameworkLevel());
        if (versions == null) {
            return null;
        }
        CatalogueClient.Version latest = CatalogueClient.newest(versions);
        return latest == null ? null : CatalogueClient.absoluteDownloadUrl(latest.downloadUrl());
    }

    /**
     * Get plugin information by identify string.
     *
     * @param idString Plugin identify string
     * @return Plugin entity or null if not found
     */
    public static PluginEntity getPlugin(String idString) {
        return CatalogueClient.module(idString);
    }

    /**
     * Requests an installation of the latest compatible version.
     * @param idString the catalogue module identifier
     * @return whether a new change was recorded for the next start
     */
    public static boolean installLatestPlugin(String idString) {
        return installReporting(idString, null).queued();
    }

    /**
     * Requests an installation of the specified version.
     * @param idString the catalogue module identifier
     * @param version the catalogue version
     * @return whether a new change was recorded for the next start
     */
    public static boolean installPlugin(String idString, String version) {
        return installReporting(idString, version == null ? "" : version).queued();
    }

    /** @return the install request, with no command sender (for internal programmatic callers) */
    @ApiStatus.Internal
    public static PendingResult installReporting(String idString, String versionOrNull) {
        return installReporting(idString, versionOrNull, null);
    }

    /** Queues a verified catalogue module without changing the running modules or their files. */
    @ApiStatus.Internal
    public static PendingResult installReporting(String idString, String versionOrNull, CommandSender sender) {
        int level = ModuleApiLevels.frameworkLevel();
        int floor = ModuleApiLevels.MIN_INSTALLABLE_API_LEVEL;
        String requested = idString == null ? "?" : idString.trim();
        PluginEntity module;
        CatalogueClient.Version metadata;
        try {
            module = CatalogueClient.lookupModule(idString).require(null);
            metadata = versionOrNull == null ? CatalogueClient.newestForChange(idString, level)
                    : CatalogueClient.lookupVersion(idString, versionOrNull).require(versionOrNull.trim());
        } catch (CatalogueClient.LookupFailure failure) {
            var refusal = ModuleFileTransactions.StageResult.catalogueFailure(null, requested, failure);
            return installResult(requested, refusal, null);
        }
        if (versionOrNull == null) {
            if (metadata == null) {
                return PendingResult.reply(UpmKeys.INSTALL_REFUSED_NO_COMPATIBLE_VERSION, string("module", requested),
                        number("level", level), number("floor", floor), number("max", level));
            }
        } else {
            Integer moduleLevel = metadata.apiLevel();
            if (moduleLevel != null && !ModuleApiLevels.isInstallable(moduleLevel, floor, level)) {
                return PendingResult.reply(UpmKeys.INSTALL_REFUSED_VERSION_INCOMPATIBLE, string("module", requested),
                        string("version", versionOrNull.trim()), number("level", level), number("floor", floor), number("max", level));
            }
        }
        return installVersion(metadata, module, requested, level, sender);
    }

    private static PendingResult installVersion(CatalogueClient.Version metadata, PluginEntity module, String requested,
                                                int level, CommandSender sender) {
        String version = metadata.version();
        String identify = module.getIdentifyString() == null ? requested : module.getIdentifyString();
        if (installedJarName(identify, version) == null) {
            return PendingResult.reply(UpmKeys.INSTALL_REFUSED_INVALID_FILE_NAME,
                    string("module", requested), string("version", version));
        }
        UltiTools framework = UltiTools.getInstance();
        if (framework == null) {
            return PendingResult.reply(UpmKeys.INSTALL_REFUSED_FRAMEWORK_STOPPED,
                    string("module", requested), string("version", version));
        }
        PluginManager manager = framework.getPluginManager();
        String name = module.getName();
        if (name == null || name.isBlank()) {
            name = requested;
        }
        var download = new InstallStaging(metadata, requested, level);
        var staged = transactions(framework).stageChange(identify, version, name, PendingChanges.Requester.from(sender),
                () -> loadedSnapshot(manager), DEFAULT_MODULE_CODE_SOURCE, download, download,
                recordedMainClass(manager == null ? null : manager.getModuleJarIndex()));
        return installResult(name, staged, download.refusal);
    }

    private static List<UltiToolsPlugin> loadedSnapshot(PluginManager manager) {
        // The manager takes an independent snapshot; staging must not iterate its backing list.
        return manager == null ? List.of() : manager.getPluginList();
    }

    private static PendingResult installResult(String name, ModuleFileTransactions.StageResult staged,
                                               PendingResult admissionRefusal) {
        var result = PendingResult.builder();
        appendPreviousFailure(result, name, staged);
        if (admissionRefusal == null || UpmKeys.REASON_CANCELLED_WHILE_DOWNLOADING.equals(staged.getReasonKey())) {
            appendStageReply(result, name, staged, true);
        } else {
            result.replies.addAll(admissionRefusal.replies());
        }
        return result.build();
    }

    /** The metadata and admission result of one install request, never shared across downloads. */
    private static final class InstallStaging implements ModuleFileTransactions.Catalogue, ModuleFileTransactions.Downloader {
        private final CatalogueClient.Version metadata;
        private final String requested;
        private final int level;
        private PendingResult refusal;

        private InstallStaging(CatalogueClient.Version metadata, String requested, int level) {
            this.metadata = metadata;
            this.requested = requested;
            this.level = level;
        }

        @Override
        public String latestVersion(String id) {
            return metadata.version();
        }

        @Override
        public String downloadLink(String id, String desiredVersion) {
            String version = metadata.version();
            if (!metadata.downloadable()) {
                if (licenceRequired(metadata)) {
                    LOGGER.log(Level.WARNING, FrameworkMessages.plain(UtilsKeys.INSTALL_REASON_LICENCE_REQUIRED,
                            string("module", requested), string("version", version)));
                    refusal = PendingResult.reply(UpmKeys.INSTALL_REFUSED_LICENCE_REQUIRED,
                            string("module", requested), string("version", version));
                } else {
                    LOGGER.log(Level.WARNING, notAvailableLine(requested, version));
                    refusal = PendingResult.reply(UpmKeys.INSTALL_REFUSED_UNAVAILABLE,
                            string("module", requested), string("version", version));
                }
                return null;
            }
            String url = CatalogueClient.absoluteDownloadUrl(metadata.downloadUrl());
            if (url == null) {
                LOGGER.log(Level.SEVERE, foreignDownloadLine(requested, version));
                refusal = PendingResult.reply(UpmKeys.INSTALL_REFUSED_INVALID_LINK,
                        string("module", requested), string("version", version));
            }
            return url;
        }

        @Override
        public void download(String url, String file, File folder) throws IOException {
            refusal = moduleDownload().downloadAndAdmit(url, metadata, file, folder, requested, metadata.version(), level);
            if (refusal != null) {
                throw new IOException("the downloaded module was not admitted");
            }
        }
    }

    /** @return the running framework's journal view */
    @ApiStatus.Internal
    public static PendingChanges pendingChanges() {
        UltiTools framework = UltiTools.getInstance();
        if (framework == null) {
            throw new IllegalStateException("UltiTools is not running");
        }
        return new PendingChanges(transactions(framework));
    }

    private static ModuleFileTransactions transactions(UltiTools framework) {
        ModuleFileTransactions existing = framework.getModuleFileTransactions();
        return existing != null ? existing : new ModuleFileTransactions(framework.getDataFolder());
    }

    static ModuleDownload moduleDownload() {
        return new ModuleDownload(LOGGER, FrameworkMessages::plain);
    }

    static ModuleUninstall moduleUninstall() {
        return new ModuleUninstall(LOGGER, UltiTools::getInstance, PluginInstallUtils::transactions,
                () -> FrameworkMessages.plain(UpmKeys.FRAMEWORK_NOT_RUNNING));
    }

    static String failureLine(String module, String version, VerifiedDownload.Kind kind) {
        return moduleDownload().failureLine(module, version, kind);
    }

    private static boolean licenceRequired(CatalogueClient.Version metadata) {
        return "license_required".equals(metadata.downloadKind());
    }

    /**
     * The line for a {@code download.url} the catalogue put outside its own host: refused before
     * anything is requested, because a catalogue answer must never move an executable download.
     */
    private static String foreignDownloadLine(String module, String version) {
        return module + " " + version + " was refused: the download is not on the catalogue host;"
                + " nothing was installed.";
    }

    /**
     * The line for a version the catalogue lists but does not offer for another reason than a licence (that one is
     * {@link UpmKeys#INSTALL_REFUSED_LICENCE_REQUIRED}); it is not an integrity failure.
     */
    private static String notAvailableLine(String module, String version) {
        return module + " " + version + " is not available for download (no public download);"
                + " nothing was installed.";
    }

    /** A command reply in the framework catalogue, with typed arguments. */
    @ApiStatus.Internal
    public record PendingReply(MessageKey key, List<Arg> args) {
        public PendingReply {
            args = List.copyOf(args);
        }
    }

    /** Result of an install, update, or uninstall request; no chat or logger dependencies. */
    @ApiStatus.Internal
    public record PendingResult(boolean queued, List<PendingReply> replies, String warningModule, ModuleContent content) {
        public PendingResult {
            replies = List.copyOf(replies);
        }

        static Builder builder() { return new Builder(); }
        static PendingResult reply(MessageKey key, Arg... args) { return builder().add(key, args).build(); }

        static final class Builder {
            private boolean queued;
            private final List<PendingReply> replies = new ArrayList<>();
            private String warningModule;
            private ModuleContent content = ModuleContent.NONE;

            Builder queued() {
                queued = true;
                return this;
            }

            Builder add(MessageKey key, Arg... args) {
                replies.add(new PendingReply(key, List.of(args)));
                return this;
            }

            Builder warning(String module, ModuleContent warning) {
                warningModule = module;
                content = warning;
                return this;
            }

            Builder undetermined(List<String> files) {
                if (!files.isEmpty()) {
                    add(UpmKeys.UNINSTALL_UNDETERMINED, number("count", files.size()),
                            string("files", String.join(", ", files)));
                }
                return this;
            }

            PendingResult build() { return new PendingResult(queued, replies, warningModule, content); }
        }
    }

    /** Converts the shared stage result into update replies in the operator's language. */
    @ApiStatus.Internal
    public static PendingResult updateResult(String requested, ModuleFileTransactions.StageResult staged) {
        var result = PendingResult.builder();
        appendPreviousFailure(result, requested, staged);
        appendStageReply(result, requested, staged, false);
        return result.build();
    }

    private static void appendPreviousFailure(PendingResult.Builder result, String requested,
                                              ModuleFileTransactions.StageResult staged) {
        if (staged.getPreviousFailure() != null) {
            result.add(UpmKeys.PENDING_PREVIOUS_FAILED, string("module", requested),
                    string("failure", staged.getPreviousFailure()));
        }
    }

    private static void appendStageReply(PendingResult.Builder result, String requested,
                                         ModuleFileTransactions.StageResult staged, boolean install) {
        Arg module = string("module", staged.getModuleName() != null ? staged.getModuleName() : requested);
        Arg from = string("from", text(staged.getOldVersion()));
        Arg to = string("to", text(staged.getNewVersion()));
        Arg version = string("version", text(staged.getNewVersion()));
        Arg old = string("old_version", text(staged.getPreviousVersion()));
        switch (staged.getOutcome()) {
            case QUEUED_INSTALL -> result.queued().add(UpmKeys.INSTALL_QUEUED, module, version);
            case REPLACED_INSTALL -> {
                // A pending install has a target version. A removal has none.
                if (staged.getPreviousVersion() == null) {
                    result.queued().add(UpmKeys.INSTALL_REPLACED_UNINSTALL, module, version);
                } else {
                    result.queued().add(UpmKeys.INSTALL_REPLACED_INSTALL, module, old, version);
                }
            }
            case STAGED -> {
                if (install) {
                    result.queued().add(UpmKeys.INSTALL_AS_UPDATE, module, from, version);
                } else {
                    result.queued().add(UpmKeys.UPDATE_STAGED, module, from, to);
                }
            }
            case REPLACED_UPDATE -> result.queued().add(UpmKeys.UPDATE_REPLACED, module, old, from, to);
            case CANCELLED_UNINSTALL -> result.queued().add(UpmKeys.INSTALL_CANCELLED_UNINSTALL, module, from, version);
            case CANCELLED_UNINSTALL_SAME -> result.add(UpmKeys.INSTALL_CANCELLED_UNINSTALL_SAME, module, version);
            case CANCELLED_UPDATE -> result.add(UpmKeys.INSTALL_CANCELLED_UPDATE_SAME, module, old, version);
            case ALREADY_CURRENT -> {
                if (install) {
                    result.add(UpmKeys.INSTALL_ALREADY_CURRENT, module, version);
                } else {
                    result.add(UpmKeys.UPDATE_NOT_NEWER, module, from, to);
                    if (staged.getPreviousVersion() != null) {
                        result.add(UpmKeys.PENDING_UNCHANGED, module, string("version", staged.getPreviousVersion()));
                    }
                }
            }
            case ALREADY_STAGED -> {
                if (install && staged.getOldVersion() != null) {
                    result.add(UpmKeys.INSTALL_UPDATE_PENDING, module, from, version);
                } else {
                    result.add(UpmKeys.PENDING_UNCHANGED, module, version);
                }
            }
            case BUSY -> result.add(UpmKeys.PENDING_BUSY, module);
            case UNFINISHED -> result.add(UpmKeys.PENDING_UNFINISHED, module);
            case PENDING_UNINSTALL -> result.add(UpmKeys.UPDATE_PENDING_UNINSTALL, module);
            case FAILED -> appendStageFailure(result, module, staged, install);
            default -> throw new IllegalStateException("Unhandled staging outcome: " + staged.getOutcome());
        }
    }

    private static void appendStageFailure(PendingResult.Builder result, Arg module,
                                           ModuleFileTransactions.StageResult staged, boolean install) {
        MessageKey reason = staged.getReasonKey();
        Arg[] args = staged.getReasonArgs();
        if (UpmKeys.REASON_NEEDS_OPERATOR.equals(reason)) {
            result.add(UpmKeys.PENDING_NEEDS_OPERATOR, module, args[0], args[1]);
        } else if (install && UpmKeys.REASON_RECORD_FAILED.equals(reason)) {
            result.add(UpmKeys.INSTALL_NOT_RECORDED, module, args[0]);
        } else if (UpmKeys.INSTALL_REFUSED_TARGET_EXISTS.equals(reason)) {
            result.add(reason, args);
        } else if (install && reason == null) {
            result.add(UpmKeys.INSTALL_FAILED);
        } else {
            result.add(install ? UpmKeys.INSTALL_NOT_STAGED : UpmKeys.UPDATE_NOT_STAGED,
                    module, Arg.text("reason", Text.of(reason, args)));
        }
    }

    /**
     * Find the JAR file for a plugin by its identify-string.
     * Scans all JARs in the given directory, reads plugin.yml from each.
     *
     * @param pluginsFolder the folder to scan
     * @param identifyString the identify-string to match
     * @return the matching JAR file, or null if not found
     */
    public static File findPluginJar(File pluginsFolder, String identifyString) {
        String normalizedIdentifyString = normalizeIdentifyString(identifyString);
        if (pluginsFolder == null || !pluginsFolder.isDirectory() || normalizedIdentifyString == null) {
            return null;
        }
        // The loader's own listing, in its file-name order (#476), so the JAR found first is the
        // same on every file system.
        File[] jars = ModuleFileTransactions.moduleJars(pluginsFolder);
        if (jars == null) {
            return null;
        }
        for (File jar : jars) {
            try (java.util.jar.JarFile jarFile = new java.util.jar.JarFile(jar)) {
                java.util.jar.JarEntry entry = jarFile.getJarEntry("plugin.yml");
                if (entry == null) {
                    continue;
                }
                try (InputStream is = jarFile.getInputStream(entry);
                     BufferedReader reader = new BufferedReader(new InputStreamReader(is))) {
                    YamlConfiguration config = YamlConfiguration.loadConfiguration(reader);
                    String id = config.getString("identify-string");
                    if (normalizedIdentifyString.equals(normalizeIdentifyString(id))) {
                        return jar;
                    }
                }
            } catch (IOException e) {
                LOGGER.log(Level.FINE, "Skipping unreadable plugin JAR: " + jar.getName(), e);
            }
        }
        return null;
    }

    /**
     * Stages an update of a loaded module to its latest version (#505).
     *
     * <p>Nothing in the modules folder changes: the new JAR is downloaded into the transaction
     * folder beside it and recorded. At the next start the files are swapped before any module
     * loads, and the update is kept only if the module is then seen loaded from the new JAR at the
     * new version; otherwise the old JAR is restored. See {@link ModuleFileTransactions}.
     *
     * @param identifyString the module's identify-string
     * @return what was staged, or why nothing was
     */
    @ApiStatus.Internal
    public static ModuleFileTransactions.StageResult stageUpdate(String identifyString) {
        return stageUpdate(identifyString, null);
    }

    /** Requests a restart-time update as the supplied command sender. */
    @ApiStatus.Internal
    public static ModuleFileTransactions.StageResult stageUpdate(String identifyString, CommandSender sender) {
        UltiTools ultiTools = UltiTools.getInstance();
        if (ultiTools == null) {
            return ModuleFileTransactions.StageResult.failed(null, UpmKeys.REASON_NOT_LOADED, identifyString);
        }
        PluginManager pluginManager = ultiTools.getPluginManager();
        StagingCatalogue staging = new StagingCatalogue();
        return transactions(ultiTools).stageChange(identifyString, null, null, PendingChanges.Requester.from(sender),
                () -> loadedSnapshot(pluginManager), DEFAULT_MODULE_CODE_SOURCE,
                staging, staging, recordedMainClass(pluginManager.getModuleJarIndex()));
    }

    /**
     * The catalogue and downloader of one staging call (plan 22-26 fix round).
     *
     * <p>The catalogue contract makes a {@code download.url} an opaque address: it must not be built
     * or parsed, and its shape may change inside a contract version. So the download is verified
     * against the version this staging has just read through the contract's version route (the
     * module's identifier and the version, {@link CatalogueClient#version(String, String)}), which is
     * also where its link came from, and never against a route derived from the URL. A link this
     * staging did not just obtain from the catalogue is not downloaded.
     *
     * <p>One instance serves one call of {@link ModuleFileTransactions#stageUpdate}, which asks for
     * the link and then downloads it on the same thread; it is not shared.
     */
    static final class StagingCatalogue implements ModuleFileTransactions.Catalogue,
            ModuleFileTransactions.Downloader {
        private volatile CatalogueClient.Version resolved;
        private volatile String resolvedLink;

        @Override
        public String latestVersion(String identifyString) {
            return CATALOGUE.latestVersion(identifyString);
        }

        @Override
        public String downloadLink(String identifyString, String version) {
            resolved = null;
            resolvedLink = null;
            if (version == null || version.trim().isEmpty()) {
                return null;
            }
            CatalogueClient.Version found = CatalogueClient.lookupVersion(identifyString, version).require(version.trim());
            String link = CatalogueClient.absoluteDownloadUrl(found.downloadUrl());
            if (link != null) {
                resolved = found;
                resolvedLink = link;
            }
            return link;
        }

        @Override
        public void download(String link, String fileName, File folder) throws IOException {
            CatalogueClient.Version metadata = resolved;
            if (metadata == null || link == null || !link.equals(resolvedLink)) {
                throw new IOException("the version's catalogue entry could not be read");
            }
            moduleDownload().downloadVerified(link, metadata, fileName, folder);
        }
    }

    /**
     * The main class the module loader recorded for a loaded module, read from its start-up index
     * (#516): what staging checks other copies of the module against (maintainer follow-up 19).
     * {@code null} for a module the index has no record of, so that staging falls back to the old
     * JAR's own {@code plugin.yml} {@code main:} rather than to a runtime class name no JAR declares.
     *
     * @param index the loader's index, or {@code null}
     * @return the resolver
     */
    static Function<UltiToolsPlugin, String> recordedMainClass(ModuleJarIndex index) {
        if (index == null) {
            return module -> null;
        }
        return module -> {
            String mainClass = index.mainClassOf(module);
            return index.jarsDeclaring(mainClass).isEmpty() ? null : mainClass;
        };
    }

    /**
     * Stages an update of a loaded module; see {@link #stageUpdate(String)}.
     *
     * <p>As of 6.3.0 this no longer replaces the JAR in place and no longer means "updated": it
     * returns {@code true} when the update was staged, to take effect at the next start and to be
     * kept only if the module then loads.
     *
     * @param identifyString the plugin identify string
     * @return {@code true} if the update was staged
     */
    public static boolean updatePlugin(String identifyString) {
        return stageUpdate(identifyString).getOutcome() == ModuleFileTransactions.StageResult.Outcome.STAGED;
    }

    /** A refusal with a localisable reply and an English log message. */
    @ApiStatus.Internal
    public static class UninstallRefusedException extends IllegalStateException {
        private static final long serialVersionUID = 1L;
        private final transient MessageKey key;
        private final transient Arg[] args;

        UninstallRefusedException(String message, MessageKey key, Arg... args) {
            super(message);
            this.key = key;
            this.args = args.clone();
        }
    }

    /** Records the JARs a module will lose at the next start; never unloads it during this run. */
    @ApiStatus.Internal
    public static PendingResult requestUninstall(String name, CommandSender requester) {
        return requestUninstall(name, requester, DEFAULT_MODULE_CODE_SOURCE);
    }

    static PendingResult requestUninstall(String name, CommandSender requester,
                                          Function<UltiToolsPlugin, File> codeSource) {
        if (name == null || name.isBlank()) {
            return PendingResult.reply(UpmKeys.UNINSTALL_NOT_FOUND);
        }
        return ModuleFileTransactions.underLock(() -> {
            try {
                return moduleUninstall().requestUninstallLocked(name.trim(), requester, codeSource);
            } catch (UninstallRefusedException refusal) {
                return PendingResult.reply(refusal.key, refusal.args);
            } catch (SecurityException denied) {
                return PendingResult.reply(UpmKeys.UNINSTALL_NOT_RECORDED, string("module", name),
                        string("error", text(denied.getMessage())));
            }
        });
    }

}
