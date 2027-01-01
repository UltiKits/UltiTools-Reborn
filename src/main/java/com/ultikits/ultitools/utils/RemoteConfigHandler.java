package com.ultikits.ultitools.utils;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.abstracts.ConfigEntityPaths;
import com.ultikits.ultitools.abstracts.ReloadReport;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.config.document.ConfigDocument;
import com.ultikits.ultitools.config.document.ConfigLoadResult;
import com.ultikits.ultitools.config.document.OperatorFileWriter;
import com.ultikits.ultitools.config.document.OwnedPaths;
import com.ultikits.ultitools.exceptions.ConfigurationException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.entities.AccessDecision;
import com.ultikits.ultitools.entities.Capability;
import com.ultikits.ultitools.manager.BeanReloadHooks;
import com.ultikits.ultitools.manager.ConfigManager;
import com.ultikits.ultitools.manager.RemoteActionLog;
import com.ultikits.ultitools.websocket.CloudChannel;
import com.ultikits.ultitools.websocket.CloudRequest;
import com.ultikits.ultitools.websocket.CloudRequestHandler;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Logger;

/**
 * The three structured-configuration requests of protocol v2: browse the registered configuration
 * files, read one file's typed entries with the version of its bytes, and write exactly the keys the
 * panel names - only while the file still holds the bytes the panel read.
 *
 * <p>If a declared setting appears in both dotted and nested form, the editor refuses the entire
 * file until only one form remains. A refused {@code config.entries} returns no entries or version.
 * A direct {@code config.update} with the current version of a writable file reports the same conflict,
 * even for another setting. The message names the YAML keys and parent sections within the reply limit,
 * without values.</p>
 *
 * <p><b>Why this cannot overwrite operator content.</b> Nothing here edits a file by rendering a new
 * whole document. A write names the paths it owns ({@link OwnedPaths}) and goes through
 * {@link OperatorFileWriter}, which re-reads the file at write time, applies only those settings,
 * renders the document from its own node tree and then refuses the write unless every line outside
 * the owned settings - comments, order, quoting, other values - comes out byte-identical. The panel's
 * {@code baseVersion} is the SHA-256 of the raw bytes it read; the same value is handed to the gate as
 * the expected fingerprint, so an operator's edit made after the read answers {@code file_changed} and
 * nothing is written. A file the operator marked read-only is refused before anything is staged.</p>
 *
 * <p>The only write path here is an explicit panel edit of the named keys, guarded by that version;
 * nothing in this class writes at start-up, at shutdown, on a reload or on a timer. The values are
 * checked before the write - the entry's declared type and its {@code @Range} bounds here, and
 * the entity's own validators ({@code @Range}, {@code @NotEmpty}, {@code @Size}, {@code @Pattern} and
 * its declared-type converters) through {@link AbstractConfigEntity#validateProposedProperties} - so a
 * refused key never reaches the file and the accepted ones are written in one verified replace.</p>
 *
 * <p><b>Every edit is recorded.</b> As the 6.3.0 configuration edit did, each {@code config.update} that
 * reached a decision writes one action-log entry (capability {@code FILE_WRITE}, action {@code config.update},
 * the request's path as target, {@code panel} as actor): ALLOWED when at least one key was written, DENIED with
 * the text the panel received when nothing was. Values are never recorded. {@code config.tree} and
 * {@code config.entries} record nothing; a request the switch gate refused is recorded by the gate.</p>
 *
 * <p>All file work runs on the thread the caller injects, which must be the server thread: the
 * configuration layer refuses registry access anywhere else
 * ({@link ConfigManager#permitsConfigThread}). Payload validation runs on the dispatching thread so a
 * malformed request still becomes the router's correlated {@code invalid_message}.</p>
 *
 * <p>Known limitation (niche case, documented rather than defended): a writer outside the framework
 * that replaces the file between the gate's last read and its atomic rename is not detected; the gate's
 * own re-read immediately before publishing is what narrows that window.</p>
 *
 * @since 6.3.1
 */
final class RemoteConfigHandler {

    private static final Logger LOGGER = Logger.getLogger(RemoteConfigHandler.class.getName());

    /** One monitor per configuration file, so a read-hash-compare-write of a file never interleaves with another. */
    private static final Map<String, Object> FILE_LOCKS = new ConcurrentHashMap<>();

    /** {@code config.entries.result} carries at most this many entries. */
    private static final int ENTRIES_MAX = RemoteConfigEntries.ENTRIES_MAX;
    /** {@code config.tree.result} bounds. */
    private static final int TREE_PLUGINS_MAX = 1000;
    private static final int TREE_FILES_MAX = 200;
    /** {@code config.update} bounds. */
    private static final int CHANGES_MAX = 500;
    private static final int KEY_MAX = 256;
    private static final int TEXT_MAX = 8192;
    private static final int LIST_MAX = 500;
    private static final int LIST_ITEM_MAX = 1024;
    private static final int MESSAGE_MAX = 500;

    private static final String PATH_NOT_ALLOWED = "Only configuration files registered by a loaded module can be read or edited.";
    private static final String NOT_FOUND = "The configuration file does not exist.";
    private static final String CONFIG_INVALID = "The configuration file is not valid YAML.";
    private static final String UNREADABLE = "The configuration file cannot be read.";
    private static final String FILE_CHANGED = "The file changed since it was read; read its entries again.";
    private static final String WRITE_DENIED = "The server cannot write this configuration file.";
    private static final String NOT_RELOADED = "Saved to the file, but the module did not reload it (";
    private static final String PARTLY_APPLIED = "Saved and reloaded, but part of the module did not apply the change (";
    private static final String INTERNAL = "The request could not be processed.";
    /** The action-log actor for this surface: protocol v2 carries no per-operator identity. */
    private static final String PANEL_ACTOR = "panel";

    private final Supplier<List<UltiToolsPlugin>> modules;
    private final ConfigManager configs;
    private final Executor configThread;
    private final File serverRoot;
    private final Consumer<RemoteActionLog.Entry> actionLog;

    /**
     * Creates the handler that publishes paths relative to the process working directory, the root the
     * remote file surface already uses.
     *
     * @param modules      the loaded modules whose registered configuration files may be shown
     * @param configs      the configuration registry, for listing registered files and reloading a module
     * @param configThread the executor that must run the server thread
     */
    RemoteConfigHandler(Supplier<List<UltiToolsPlugin>> modules, ConfigManager configs, Executor configThread) {
        this(modules, configs, configThread, ServerRoot.workingDirectory());
    }

    /**
     * Creates the handler with an explicit server root; tests only, since the panel's paths are the
     * paths a server operator would see under the working directory.
     *
     * @param modules      the loaded modules whose registered configuration files may be shown
     * @param configs      the configuration registry
     * @param configThread the executor that must run the server thread
     * @param serverRoot   the directory every published path is relative to
     */
    RemoteConfigHandler(Supplier<List<UltiToolsPlugin>> modules, ConfigManager configs, Executor configThread, File serverRoot) {
        this(modules, configs, configThread, serverRoot, null);
    }

    /**
     * Creates the handler with an explicit server root and the action log that receives one entry per
     * {@code config.update} request.
     *
     * @param modules      the loaded modules whose registered configuration files may be shown
     * @param configs      the configuration registry
     * @param configThread the executor that must run the server thread
     * @param serverRoot   the directory every published path is relative to
     * @param actionLog    receives one entry per {@code config.update} request that reached a decision, or
     *                     {@code null} when the caller has no action log to write to (tests)
     */
    RemoteConfigHandler(Supplier<List<UltiToolsPlugin>> modules, ConfigManager configs, Executor configThread,
            File serverRoot, Consumer<RemoteActionLog.Entry> actionLog) {
        this.modules = modules;
        this.configs = configs;
        this.configThread = configThread;
        this.serverRoot = serverRoot;
        this.actionLog = actionLog;
    }

    /**
     * Registers the three request types on the protocol router.
     *
     * @param router the router that dispatches inbound frames
     */
    void register(AgentMessageRouter router) {
        router.register("config.tree", this::handleTree);
        router.register("config.entries", this::handleEntries);
        router.register("config.update", this::handleUpdate);
    }

    /** Answers the configuration file tree: each loaded module with the files it registered. */
    private void handleTree(CloudRequest request, CloudChannel channel) {
        new PayloadReader(request.id(), request.payload()).keys(new String[0]);
        String replyTo = request.id();
        onConfigThread(channel, replyTo, "config.tree.result", () -> {
            try {
                channel.replyOk(replyTo, "config.tree.result", tree());
            } catch (RuntimeException failure) {
                failed(channel, replyTo, "config.tree.result", failure);
            }
        });
    }

    /** Answers one file's typed entries and the SHA-256 of its current bytes. */
    private void handleEntries(CloudRequest request, CloudChannel channel) {
        PayloadReader reader = new PayloadReader(request.id(), request.payload());
        reader.keys(new String[] {"path"});
        String path = reader.string("path", 1, 512, ContractPrimitives.SERVER_PATH);
        String replyTo = request.id();
        onConfigThread(channel, replyTo, "config.entries.result", () -> {
            try {
                entries(channel, replyTo, path);
            } catch (RuntimeException failure) {
                failed(channel, replyTo, "config.entries.result", failure);
            }
        });
    }

    /** Writes exactly the keys a panel edit names, and only while the file still holds the bytes it read. */
    private void handleUpdate(CloudRequest request, CloudChannel channel) {
        PayloadReader reader = new PayloadReader(request.id(), request.payload());
        reader.keys(new String[] {"path", "baseVersion", "changes"});
        String path = reader.string("path", 1, 512, ContractPrimitives.SERVER_PATH);
        String baseVersion = reader.string("baseVersion", 64, 64, ContractPrimitives.SHA256_HEX);
        List<Change> changes = changes(reader.array("changes", 1, CHANGES_MAX), request.id());
        String replyTo = request.id();
        onConfigThread(channel, replyTo, "config.update.result", () -> {
            UpdateAudit audit = new UpdateAudit(path);
            try {
                update(channel, replyTo, path, baseVersion, changes, audit);
            } catch (RuntimeException failure) {
                audit.denied(INTERNAL);
                failed(channel, replyTo, "config.update.result", failure);
            }
        });
    }

    // ---------------------------------------------------------------- config.tree

    private JsonElement tree() {
        JsonArray plugins = new JsonArray();
        for (Map.Entry<String, UltiToolsPlugin> module : modulesByName().entrySet()) {
            UltiToolsPlugin plugin = module.getValue();
            Map<String, AbstractConfigEntity> registered = configs.getAllConfigEntities(plugin);
            if (registered == null || registered.isEmpty()) {
                continue;
            }
            JsonArray files = new JsonArray();
            for (String configPath : new TreeMap<>(registered).keySet()) {
                String published = publishedPath(plugin, configPath);
                if (published == null) {
                    continue;
                }
                JsonObject file = new JsonObject();
                file.addProperty("path", published);
                file.addProperty("name", published.substring(published.lastIndexOf('/') + 1));
                files.add(file);
                if (files.size() >= TREE_FILES_MAX) {
                    break;
                }
            }
            JsonObject entry = new JsonObject();
            entry.addProperty("name", module.getKey());
            entry.add("files", files);
            plugins.add(entry);
            if (plugins.size() >= TREE_PLUGINS_MAX) {
                break;
            }
        }
        JsonObject data = new JsonObject();
        data.add("plugins", plugins);
        return data;
    }

    private Map<String, UltiToolsPlugin> modulesByName() {
        Map<String, UltiToolsPlugin> byName = new TreeMap<>();
        List<UltiToolsPlugin> loaded = modules.get();
        if (loaded == null) {
            return byName;
        }
        for (UltiToolsPlugin plugin : loaded) {
            if (plugin == null || plugin.getPluginName() == null) {
                continue;
            }
            byName.put(plugin.getPluginName(), plugin);
        }
        return byName;
    }

    // ------------------------------------------------------------- config.entries

    private void entries(CloudChannel channel, String replyTo, String path) {
        Registered registered = lookup(path);
        if (registered == null) {
            channel.replyError(replyTo, "config.entries.result", "path_not_allowed", PATH_NOT_ALLOWED, null);
            return;
        }
        ConfigLoadResult loaded = ConfigDocument.load(registered.file.toPath());
        switch (loaded.state()) {
            case ABSENT:
                channel.replyError(replyTo, "config.entries.result", "not_found", NOT_FOUND, null);
                return;
            case UNREADABLE:
                channel.replyError(replyTo, "config.entries.result", "config_invalid", UNREADABLE, null);
                return;
            case UNPARSEABLE:
                channel.replyError(replyTo, "config.entries.result", "config_invalid", CONFIG_INVALID, null);
                return;
            case LOADED:
            default:
                break;
        }
        String conflict = duplicateMessage(registered.entity, loaded.document());
        if (conflict != null) {
            channel.replyError(replyTo, "config.entries.result", "config_invalid", conflict, null);
            return;
        }
        List<RemoteConfigEntries.Entry> entries = RemoteConfigEntries.describe(registered.entity, loaded.document());
        JsonArray wire = new JsonArray();
        for (RemoteConfigEntries.Entry entry : entries) {
            wire.add(entry.toWire());
            if (wire.size() >= ENTRIES_MAX) {
                break;
            }
        }
        JsonObject data = new JsonObject();
        data.addProperty("path", path);
        data.add("entries", wire);
        data.addProperty("version", loaded.fingerprint());
        channel.replyOk(replyTo, "config.entries.result", data);
    }

    // -------------------------------------------------------------- config.update

    private void update(CloudChannel channel, String replyTo, String path, String baseVersion, List<Change> changes,
            UpdateAudit audit) {
        Registered registered = lookup(path);
        if (registered == null) {
            refuseUpdate(channel, replyTo, audit, "path_not_allowed", PATH_NOT_ALLOWED);
            return;
        }
        Path file = registered.file.toPath();
        if (ServerOnlyConfigFile.locate(serverRoot).isReachedBy(file)) {
            refuseUpdate(channel, replyTo, audit, "path_not_allowed",
                    AccessDecision.deniedNonConfigurable(ServerOnlyConfigFile.REFUSAL).getMessage());
            return;
        }
        synchronized (lockFor(file)) {
            ConfigLoadResult loaded = ConfigDocument.load(file);
            switch (loaded.state()) {
                case ABSENT:
                    refuseUpdate(channel, replyTo, audit, "not_found", NOT_FOUND);
                    return;
                case UNREADABLE:
                    refuseUpdate(channel, replyTo, audit, "config_invalid", UNREADABLE);
                    return;
                case UNPARSEABLE:
                    refuseUpdate(channel, replyTo, audit, "config_invalid", CONFIG_INVALID);
                    return;
                case LOADED:
                default:
                    break;
            }
            if (!baseVersion.equals(loaded.fingerprint())) {
                refuseUpdate(channel, replyTo, audit, "file_changed", FILE_CHANGED);
                return;
            }
            if (!Files.isWritable(file)) {
                refuseUpdate(channel, replyTo, audit, "write_denied", WRITE_DENIED);
                return;
            }
            write(channel, replyTo, registered, loaded, changes, audit);
        }
    }

    private void write(CloudChannel channel, String replyTo, Registered registered, ConfigLoadResult loaded,
            List<Change> changes, UpdateAudit audit) {
        String conflict = duplicateMessage(registered.entity, loaded.document());
        if (conflict != null) {
            refuseUpdate(channel, replyTo, audit, "config_invalid", conflict);
            return;
        }
        List<RemoteConfigEntries.Entry> entries = RemoteConfigEntries.describe(registered.entity, loaded.document());
        List<KeyResult> results = new ArrayList<>();
        List<Accepted> accepted = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        for (Change change : changes) {
            problems.add(RemoteConfigEntries.check(change.value, RemoteConfigEntries.find(entries, change.key)));
        }
        addEntityRefusals(registered.entity, changes, problems);
        for (int i = 0; i < changes.size(); i++) {
            Change change = changes.get(i);
            String problem = problems.get(i);
            if (problem == null) {
                var entry = RemoteConfigEntries.find(entries, change.key);
                accepted.add(new Accepted(entry, change.value,
                        ConfigEntityPaths.expansion(registered.entity, loaded.document(), change.key, entry.path())));
                results.add(new KeyResult(change.key, true, null));
            } else {
                results.add(new KeyResult(change.key, false, bounded(problem)));
            }
        }
        String version = loaded.fingerprint();
        String notReloaded = null;
        if (!accepted.isEmpty()) {
            OwnedPaths paths = owned(accepted);
            if (hasOverlappingPaths(paths)) {
                refuseUpdate(channel, replyTo, audit, "write_denied",
                        "Nothing was written: a setting and one of its children cannot be edited together.");
                return;
            }
            OperatorFileWriter.Result result;
            try {
                result = OperatorFileWriter.write(registered.file.toPath(), paths, loaded.fingerprint(),
                        document -> {
                            for (Accepted write : accepted) {
                                Object value = RemoteConfigEntries.plain(write.value, write.entry.kind());
                                if (write.expansion != null) { write.expansion.set(document, value); }
                                else { document.set(write.entry.path(), value); }
                            }
                            if (!ConfigEntityPaths.duplicateSettings(registered.entity, document).isEmpty()) {
                                throw new IllegalArgumentException("A setting would be written in two forms");
                            }
                        });
            } catch (IOException failure) {
                LOGGER.warning("UltiCloud: could not write configuration file " + registered.file.getName()
                        + ": " + failure.getClass().getSimpleName());
                refuseUpdate(channel, replyTo, audit, "write_denied", WRITE_DENIED);
                return;
            }
            if (result.outcome() == OperatorFileWriter.Outcome.FILE_CHANGED) {
                refuseUpdate(channel, replyTo, audit, "file_changed", FILE_CHANGED);
                return;
            }
            if (!result.applied()) {
                refuseUpdate(channel, replyTo, audit, "write_denied", writeDenied(result.reason()));
                return;
            }
            version = result.fingerprint();
            notReloaded = reload(registered);
        }
        JsonObject data = keysData(results, version);
        if (accepted.isEmpty()) {
            audit.denied(nothingWritten(results));
        } else {
            audit.allowed();
        }
        boolean allOk = accepted.size() == results.size();
        if (allOk) {
            channel.replyOk(replyTo, "config.update.result", data, notReloaded);
        } else {
            channel.replyPartial(replyTo, "config.update.result", data, null, notReloaded);
        }
    }

    /**
     * The panel's explanation of a write the gate refused: the gate's own reason, which names the line an
     * operator has to fix and never a value. The fixed sentence it replaces read like a permission problem
     * and left the actionable part in the server log only.
     *
     * @param reason the gate's value-free reason, empty when it wrote or found nothing to write
     * @return the message for the {@code write_denied} error
     */
    private static String writeDenied(String reason) {
        return reason == null || reason.isEmpty() ? WRITE_DENIED : bounded("Nothing was written: " + reason + ".");
    }

    /**
     * Answers a refused {@code config.update} and records the same text as its one DENIED action-log entry, so the
     * log says what the operator was told.
     */
    private static void refuseUpdate(CloudChannel channel, String replyTo, UpdateAudit audit, String code,
            String message) {
        audit.denied(message);
        channel.replyError(replyTo, "config.update.result", code, message, null);
    }

    /**
     * The action-log reason of an update whose every key was refused: the key names with the per-key messages the
     * panel received. Both are value-free: a key is a setting's name, and every per-key message names a rule.
     *
     * @param results the per-key results, none of them ok
     * @return the bounded reason
     */
    private static String nothingWritten(List<KeyResult> results) {
        StringBuilder reason = new StringBuilder("No key was written:");
        String separator = " ";
        for (KeyResult result : results) {
            reason.append(separator).append(result.key).append(" (").append(result.message).append(')');
            separator = "; ";
        }
        return bounded(reason.append('.').toString());
    }

    /**
     * Fills in the entity's refusal of every change that has no problem yet. The changes are tried together first, since
     * settings that depend on each other may be valid only as one edit (#1855). When that fails, each is judged alone, and
     * those that pass alone are written only if they also pass together: the reload would refuse them after the write.
     * The panel is told the class of rule only, so the entity's full reasons go to the server log, once per edit.
     */
    private void addEntityRefusals(AbstractConfigEntity entity, List<Change> changes, List<String> problems) {
        List<Change> open = withoutProblem(changes, problems);
        boolean repeated = open.stream().map(change -> change.key).distinct().count() < open.size();
        if (open.isEmpty() || !repeated && entityRefusal(entity, open, new HashSet<>()) == null) {
            return;
        }
        Set<String> reasons = new LinkedHashSet<>();
        for (int i = 0; i < changes.size(); i++) {
            if (problems.get(i) == null) {
                problems.set(i, entityRefusal(entity, List.of(changes.get(i)), reasons));
            }
        }
        List<Change> rest = withoutProblem(changes, problems);
        String together = rest.size() < 2 ? null : entityRefusal(entity, rest, reasons);
        if (together != null) {
            problems.replaceAll(problem -> problem == null ? together : problem);
        }
        for (String reason : reasons) {
            LOGGER.warning("UltiCloud: configuration edit refused: " + reason);
        }
    }

    private static List<Change> withoutProblem(List<Change> changes, List<String> problems) {
        List<Change> open = new ArrayList<>();
        for (int i = 0; i < changes.size(); i++) {
            if (problems.get(i) == null) {
                open.add(changes.get(i));
            }
        }
        return open;
    }

    /**
     * The entity's own check of one edit: it applies the values to the declared fields in memory, runs
     * the same validators and converters a load runs, and restores every field before returning.
     *
     * <p>The text handed to the panel names the rule, never the value and never the load-time wording:
     * the configuration layer's own message echoes the offending value and speaks of a module that
     * refused to load, which is not what happened to a panel edit. Only the error code - the class of
     * rule that refused - is forwarded.</p>
     *
     * @param reasons receives the full reason on one line, for the server log; secret-shaped settings are redacted in it
     */
    private String entityRefusal(AbstractConfigEntity entity, List<Change> changes, Set<String> reasons) {
        JsonObject proposal = new JsonObject();
        for (Change change : changes) {
            proposal.add(change.key, change.value);
        }
        try {
            entity.validateProposedProperties(proposal);
            return null;
        } catch (ConfigurationException refusal) {
            reasons.add(String.valueOf(refusal.getMessage()).replaceAll("[\\p{Cntrl}\\u2028\\u2029\\u0085]+", " "));
            return refusalText(refusal);
        } catch (RuntimeException failure) {
            reasons.add("the check of " + proposal.keySet() + " failed with " + failure.getClass().getName());
            return "the value could not be used";
        }
    }

    private static String refusalText(ConfigurationException refusal) {
        ErrorCode code = refusal.getErrorCode();
        if (code == ErrorCode.CONFIG_EDIT_REQUIRES_RELOAD) {
            return "reload the module first: its file changed since the last load, or could not be loaded";
        }
        return code == null ? "the module refused this value"
                : "the module refused this value (" + code.getDefaultMessage().toLowerCase(Locale.ROOT) + ")";
    }

    private static boolean hasOverlappingPaths(OwnedPaths paths) {
        var edits = new HashSet<>(paths.values());
        for (List<String> path : edits) {
            // Only strict ancestors conflict. Repeated keys still apply in request order.
            for (int end = 1; end < path.size(); end++) {
                if (edits.contains(path.subList(0, end))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static OwnedPaths owned(List<Accepted> accepted) {
        OwnedPaths.Builder owned = OwnedPaths.builder();
        for (Accepted write : accepted) {
            owned.value(write.expansion == null ? write.entry.path() : write.expansion.parent());
        }
        return owned.build();
    }

    /**
     * Makes the module take the values just written, by reloading the one entity that owns the written
     * file. Only that entity is reloaded: reloading every file of the module would let a broken file this
     * write never touched block the reload of the edited one
     * ({@link ConfigManager#reloadConfigs} stops at the first failure), and the panel would be told the
     * edit failed when the file it edited was written and readable.
     *
     * @param registered the file that was written and its owning entity
     * @return the panel's explanation when the module did not take the new values or one of its
     *         {@code @OnConfigChange} methods failed, or null when neither happened
     */
    private String reload(Registered registered) {
        try {
            ReloadReport report = new ReloadReport();
            BeanReloadHooks.runDeferringConfigHooks(UltiToolsPlugin.configOwner(registered.module), report,
                    registered.entity::reload, () -> { /* Only the config hooks follow a panel edit. */ });
            // The hook failures are in the server log. Their text comes from the module and can hold a value.
            return report.isPartial() ? bounded(PARTLY_APPLIED + registered.file.getName()
                    + "); see the server log.") : null;
        } catch (IOException | RuntimeException | LinkageError failure) {
            // The file holds the accepted values; the module keeps its running ones. Never a value in the log.
            LOGGER.warning("UltiCloud: configuration saved but module " + registered.module.getPluginName()
                    + " did not reload it: " + registered.file.getName() + ": " + failure.getClass().getSimpleName());
            return bounded(NOT_RELOADED + registered.file.getName() + ": " + failure.getClass().getSimpleName()
                    + "); it keeps running its previous values until the file is fixed and reloaded.");
        }
    }

    private static JsonObject keysData(List<KeyResult> results, String version) {
        JsonArray keys = new JsonArray();
        for (KeyResult result : results) {
            JsonObject key = new JsonObject();
            key.addProperty("key", result.key);
            key.addProperty("ok", result.ok);
            if (result.message == null) {
                key.add("message", JsonNull.INSTANCE);
            } else {
                key.addProperty("message", result.message);
            }
            keys.add(key);
        }
        JsonObject data = new JsonObject();
        data.add("keys", keys);
        data.addProperty("version", version);
        return data;
    }

    // ------------------------------------------------------------------- shared

    private Registered lookup(String path) {
        Map<String, Registered> published = new LinkedHashMap<>();
        for (Map.Entry<String, UltiToolsPlugin> module : modulesByName().entrySet()) {
            UltiToolsPlugin plugin = module.getValue();
            Map<String, AbstractConfigEntity> registered = configs.getAllConfigEntities(plugin);
            if (registered == null) {
                continue;
            }
            for (Map.Entry<String, AbstractConfigEntity> entity : new TreeMap<>(registered).entrySet()) {
                String publishedPath = publishedPath(plugin, entity.getKey());
                if (publishedPath == null || published.containsKey(publishedPath)) {
                    continue;
                }
                published.put(publishedPath, new Registered(plugin, entity.getValue(),
                        new File(plugin.getResourceFolderPath(), entity.getKey())));
            }
        }
        return published.get(path);
    }

    /**
     * The panel's path of one registered configuration file: the file's location relative to the server
     * root, with {@code /} separators, as the contract's path primitive requires. A file outside the
     * root, or a name the primitive rejects, is not published at all - the panel never sees a path it
     * could not name back.
     */
    private String publishedPath(UltiToolsPlugin module, String configFilePath) {
        String folder = module.getResourceFolderPath();
        if (folder == null || configFilePath == null) {
            return null;
        }
        Path root = serverRoot.toPath().toAbsolutePath().normalize();
        Path file = new File(folder, configFilePath).toPath().toAbsolutePath().normalize();
        if (!file.startsWith(root)) {
            return null;
        }
        String published = root.relativize(file).toString().replace(File.separatorChar, '/');
        return published.isEmpty() || !ContractPrimitives.SERVER_PATH.matcher(published).matches() ? null : published;
    }

    private static Object lockFor(Path file) {
        String key;
        try {
            key = file.toRealPath().toString();
        } catch (IOException absent) {
            key = file.toAbsolutePath().normalize().toString();
        }
        Object monitor = FILE_LOCKS.get(key);
        if (monitor == null) {
            Object created = new Object();
            monitor = FILE_LOCKS.putIfAbsent(key, created);
            if (monitor == null) {
                monitor = created;
            }
        }
        return monitor;
    }

    private void onConfigThread(CloudChannel channel, String replyTo, String type, Runnable work) {
        try {
            configThread.execute(work);
        } catch (RejectedExecutionException rejected) {
            LOGGER.warning("UltiCloud: configuration request rejected: the server thread is not available.");
            channel.replyError(replyTo, type, "internal_error", INTERNAL, null);
        }
    }

    private void failed(CloudChannel channel, String replyTo, String type, RuntimeException failure) {
        LOGGER.warning("UltiCloud: configuration request failed (" + type + "), exception="
                + failure.getClass().getName());
        channel.replyError(replyTo, type, "internal_error", INTERNAL, null);
    }

    private static String duplicateMessage(AbstractConfigEntity entity, ConfigDocument document) {
        List<String> duplicates = ConfigEntityPaths.duplicateSettings(entity, document);
        if (duplicates.isEmpty()) {
            return null;
        }
        StringBuilder message = new StringBuilder(
                "This file contains duplicate settings. Before editing, keep only one form of ")
                .append(duplicates.get(0));
        for (int i = 1; i < duplicates.size(); i++) {
            String key = duplicates.get(i);
            // Reserve space for the separator and an ellipsis if more keys follow.
            if (message.length() + key.length() + 5 > MESSAGE_MAX) {
                return bounded(message.append("...").toString());
            }
            message.append(", ").append(key);
        }
        return bounded(message.append('.').toString());
    }

    private static String bounded(String message) {
        if (message == null) {
            return null;
        }
        return message.codePointCount(0, message.length()) > MESSAGE_MAX
                ? message.substring(0, message.offsetByCodePoints(0, MESSAGE_MAX)) : message;
    }

    /**
     * Validates every change item against the frozen {@code config.update} schema shapes and copies it.
     * A malformed item is an {@link InvalidFrameException}, so the router answers {@code invalid_message}.
     */
    private static List<Change> changes(JsonArray items, String id) {
        List<Change> changes = new ArrayList<>();
        for (JsonElement item : items) {
            if (item == null || !item.isJsonObject()) {
                throw invalid(id);
            }
            JsonObject change = item.getAsJsonObject();
            if (!change.keySet().equals(new HashSet<>(Arrays.asList("key", "value")))) {
                throw invalid(id);
            }
            JsonElement key = change.get("key");
            if (key == null || !key.isJsonPrimitive() || !key.getAsJsonPrimitive().isString()) {
                throw invalid(id);
            }
            String text = key.getAsString();
            if (!RemoteConfigEntries.usableKey(text) || text.codePointCount(0, text.length()) > KEY_MAX) {
                throw invalid(id);
            }
            changes.add(new Change(text, value(change.get("value"), id)));
        }
        return changes;
    }

    private static JsonElement value(JsonElement value, String id) {
        if (value == null) {
            throw invalid(id);
        }
        if (value.isJsonNull()) {
            return value.deepCopy();
        }
        if (!value.isJsonPrimitive()) {
            if (!value.isJsonArray()) {
                throw invalid(id);
            }
            JsonArray array = value.getAsJsonArray();
            if (array.size() > LIST_MAX) {
                throw invalid(id);
            }
            JsonArray copy = new JsonArray();
            for (JsonElement item : array) {
                if (item == null || !item.isJsonPrimitive() || !item.getAsJsonPrimitive().isString()
                        || item.getAsString().codePointCount(0, item.getAsString().length()) > LIST_ITEM_MAX) {
                    throw invalid(id);
                }
                copy.add(item.getAsString());
            }
            return copy;
        }
        if (value.getAsJsonPrimitive().isString()) {
            String text = value.getAsString();
            if (text.codePointCount(0, text.length()) > TEXT_MAX) {
                throw invalid(id);
            }
            return value.deepCopy();
        }
        if (value.getAsJsonPrimitive().isNumber()) {
            try {
                new BigDecimal(value.getAsString());
            } catch (NumberFormatException notANumber) {
                throw invalid(id);
            }
            return value.deepCopy();
        }
        if (value.getAsJsonPrimitive().isBoolean()) {
            return value.deepCopy();
        }
        throw invalid(id);
    }

    private static InvalidFrameException invalid(String id) {
        return new InvalidFrameException("invalid_message", id, "Payload does not match the message schema.");
    }

    /** One module-registered configuration file the panel may name. */
    /**
     * The one action-log entry of one {@code config.update} request (6.3.0 recorded every panel configuration
     * edit): ALLOWED when at least one key was written to the file, DENIED with the text the panel received when
     * nothing was written. The target is the request's path; no value is ever recorded. It runs on the server thread
     * inside the request's own task, so an update the shutdown gate refused, or one the server thread never ran,
     * records nothing, and none is recorded after the action log closes during the disable. At most one entry is
     * recorded even if replying fails after the decision.
     */
    private final class UpdateAudit {
        private final String path;
        private boolean recorded;

        private UpdateAudit(String path) {
            this.path = path;
        }

        private void allowed() {
            record(RemoteActionLog.Entry.allowed(Capability.FILE_WRITE, "config.update", path, PANEL_ACTOR));
        }

        private void denied(String reason) {
            record(RemoteActionLog.Entry.denied(Capability.FILE_WRITE, "config.update", path, PANEL_ACTOR, reason));
        }

        private void record(RemoteActionLog.Entry entry) {
            Consumer<RemoteActionLog.Entry> sink = actionLog;
            if (recorded || sink == null) {
                return;
            }
            recorded = true;
            try {
                sink.accept(entry);
            } catch (RuntimeException unwritable) {
                LOGGER.warning("UltiCloud: an action-log entry could not be recorded ("
                        + unwritable.getClass().getSimpleName() + ").");
            }
        }
    }

    private static final class Registered {
        private final UltiToolsPlugin module;
        private final AbstractConfigEntity entity;
        private final File file;

        private Registered(UltiToolsPlugin module, AbstractConfigEntity entity, File file) {
            this.module = module;
            this.entity = entity;
            this.file = file;
        }
    }

    /** One panel change, already shape-checked. */
    private static final class Change {
        private final String key;
        private final JsonElement value;

        private Change(String key, JsonElement value) {
            this.key = key;
            this.value = value;
        }
    }

    /** One change accepted for the write, with the entry that types it. */
    private record Accepted(RemoteConfigEntries.Entry entry, JsonElement value, ConfigEntityPaths.Expansion expansion) { }

    /** One row of {@code config.update.result}'s per-key array. */
    private static final class KeyResult {
        private final String key;
        private final boolean ok;
        private final String message;

        private KeyResult(String key, boolean ok, String message) {
            this.key = key;
            this.ok = ok;
            this.message = message;
        }
    }
}
