package com.ultikits.ultitools.abstracts;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Type;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.logging.Level;
import java.util.function.Predicate;
import java.util.function.BiFunction;
import java.util.logging.Logger;

import com.ultikits.ultitools.config.ConfigOwner;
import com.ultikits.ultitools.config.document.ConfigDocument;
import com.ultikits.ultitools.config.document.ConfigLoadResult;
import com.ultikits.ultitools.config.document.OperatorFileWriter;
import com.ultikits.ultitools.config.document.OwnedPaths;
import com.ultikits.ultitools.config.convert.ConversionResult;
import com.ultikits.ultitools.config.convert.ConversionFailure;
import com.ultikits.ultitools.config.convert.ConversionException;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.annotations.RemovedKey;
import com.ultikits.ultitools.exceptions.ConfigurationException;
import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.utils.ReflectionUtil;


@SuppressWarnings("PMD.AvoidAccessibilityAlteration")
final class ConfigEntityLoading {
    private static final Object ABSENT_RELOAD_VALUE = new Object();

    /** A problem one value was read with, reported once the merge has decided which value runs. */
    record Fallback(ErrorCode code, String problem, String outcome) { }

    /** Undeclared keys named one per line in a file's start-up diagnostic before the rest are counted (#829). */
    private static final int UNDECLARED_KEYS_LISTED = 10;

    private final AbstractConfigEntity entity;
    private final BiFunction<ConfigOwner, Path, ConfigLoadResult> startupReader;
    private final AbstractConfigEntity.StartupConfigWriter startupWriter;
    private final Logger logger;

    ConfigEntityLoading(AbstractConfigEntity entity, BiFunction<ConfigOwner, Path, ConfigLoadResult> startupReader,
            AbstractConfigEntity.StartupConfigWriter startupWriter, Logger logger) {
        this.entity = entity;
        this.startupReader = startupReader;
        this.startupWriter = startupWriter;
        this.logger = logger;
    }

    /**
     * The safe cause of a load that could not read or parse the file, or {@code null} when it did.
     * Names only the exception class or the parser's numeric location, never file content.
     */
    static String failedLoadCause(ConfigLoadResult loaded) {
        if (loaded.state() == ConfigLoadResult.State.UNREADABLE) { return loaded.cause().getClass().getSimpleName(); }
        if (loaded.state() == ConfigLoadResult.State.UNPARSEABLE) { return loaded.safeParserLocation(); }
        return null;
    }

    /**
     * #589: a reload that cannot read or parse the file refuses with the file and the safe cause.
     * The caller reports it (the module's reload logs one SEVERE line and {@code /ul reload <name>}
     * replies failure), so the entity logs nothing itself.
     */
    private ConfigurationException reloadRefusal(ConfigLoadResult loaded, String cause) {
        boolean unreadable = loaded.state() == ConfigLoadResult.State.UNREADABLE;
        return new ConfigurationException(unreadable ? ErrorCode.CONFIG_LOAD_FAILED : ErrorCode.CONFIG_PARSE_FAILED,
                "Cannot reload " + entity.configFilePath + ": " + cause + "; the file and the running values are unchanged",
                unreadable ? loaded.cause() : null);
    }

    /**
     * Runs {@link AbstractConfigEntity#validateFields()} and then the class's own check on the values a load just bound.
     * A reload's refusal says that fixing the file and reloading again is enough (#595); a refusal at load keeps its
     * wording.
     */
    private void validateLoaded(boolean initialize) {
        entity.validatingReload = !initialize;
        try {
            entity.validateFields();
            for (String warning : entity.configValidation().check()) {
                entity.configValidation().warnLoaded(ErrorCode.CONFIG_VALIDATION_FAILED, warning);
            }
        } finally {
            entity.validatingReload = false;
            entity.recordLocations.clear();
        }
    }

    /**
     * Fingerprints a configuration file by the SHA-256 digest of its bytes (#510). A content hash
     * rather than size plus modification time: a typical operator edit changes one value to another
     * of the same length ({@code 60} to {@code 90}, {@code true} to {@code TRUE}), which size alone
     * cannot see, and modification time is coarse or preserved on common paths (two-second
     * resolution on FAT and many network shares, {@code cp -p}, {@code rsync -t}, editors that
     * restore it). Configuration files are small and this runs only at load, reload and write time.
     *
     * @param file the configuration file, possibly {@code null} or missing
     * @return {@code "absent"} for a missing file, {@code "unreadable"} if it cannot be read, or the
     *         Base64 SHA-256 digest of its contents
     */
    static String fingerprintOf(File file) {
        if (file == null || !file.isFile()) {
            return "absent";
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file.toPath()));
            return Base64.getEncoder().encodeToString(digest);
        } catch (IOException e) {
            return "unreadable";
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required on every Java platform", e);
        }
    }

    void load(boolean initialize) throws IOException {
        load(initialize, initialize ? renameLogger() : null);
    }

    BiConsumer<Level, String> renameLogger() {
        return (level, message) -> logger.log(level, singleLineDiagnostic(
                entity.configOwner.diagnosticLabel() + ", file '" + entity.configFilePath + "': " + message));
    }

    void load(boolean initialize, BiConsumer<Level, String> startupRenames) throws IOException {
        try { loadDocument(initialize, startupRenames); }
        finally { entity.loadingDocument = null; }
    }

    @SuppressWarnings("PMD.NPathComplexity") // Keep protected load, binding, three-way merge and initialization persistence under one monitor.
    private void loadDocument(boolean initialize, BiConsumer<Level, String> startupRenames) throws IOException {
        entity.recordLocations.clear();
        entity.warnedCommentKeys.clear();
        entity.loadWarnings.clear();
        entity.invalidInFile.clear();
        entity.unreadEntries.clear();
        entity.commentWriteNotAppliedAtLoad = false;
        var path = entity.configOwner.configFile(entity.configFilePath).toPath();
        ConfigLoadResult loaded = initialize ? startupReader.apply(entity.configOwner, path) : ConfigDocument.load(path);
        String failedCause = initialize ? null : failedLoadCause(loaded);
        if (failedCause != null) {
            // Protected until a later successful load; reload() restores everything else.
            entity.protectFile(false);
            throw reloadRefusal(loaded, failedCause);
        }
        if (entity.protectFailedLoad(loaded)) {
            if (entity.document == null) { entity.document = ConfigDocument.empty(); }
            validateLoaded(initialize);
            return;
        }
        entity.lastLoadUnparseable = false;
        entity.initializationWriteFailed = false;
        ConfigDocument next = loaded.state() == ConfigLoadResult.State.LOADED
                ? loaded.document() : ConfigDocument.empty();
        refuseDuplicateSettings(next);
        entity.loadingDocument = next;
        ConfigRenames renames = new ConfigRenames();
        // Presence describes the load input, never defaults/comment writes or a later save read.
        Map<String, Object> loadedPresence = next.toPlain();
        Map<Field, Object> baseline = new LinkedHashMap<>(entity.declaredDefaults);
        Map<Field, Object> mine = initialize ? Collections.emptyMap() : entity.configSettings().currentPlain(entity.configSettings().configEntryFields());
        List<String> conflicts = new ArrayList<>();
        List<Field> missing = new ArrayList<>();
        for (Field field : entity.configSettings().configEntryFields()) {
            field.setAccessible(true);
            if (!next.contains(entity.configSettings().readKeys(next, field))) {
                missing.add(field);
                // #596 item 2: a key the operator deleted, for a setting the module did not change, resets to its
                // declared default; a setting the module changed keeps the module's value (#511 three-way rule).
                if (!initialize && entity.savedSnapshot != null && entity.savedSnapshot.containsKey(field)
                        && ConfigEntitySettings.orderedEquals(entity.savedSnapshot.get(field), mine.get(field))) {
                    bindDeclaredDefault(field, entity.isPresentInFile(entity.configSettings().fieldPath(field)));
                }
                continue;
            }
            Object raw = next.get(entity.configSettings().readKeys(next, field));
            List<Fallback> fallbacks = bindLoadedValue(field, raw);
            entity.configValidation().useDeclaredDefaultIfEmpty(field, raw, fallbacks);
            entity.configValidation().useDeclaredDefaultIfInvalid(field, fallbacks);
            if (initialize) { renames.consider(entity, next, field, fallbacks.isEmpty(), startupRenames); }
            boolean changesKept = false;
            // Spelled like the file just read: the raw acknowledgement is refreshed only at the end of this load.
            Object theirs = entity.configSettings().plainValue(field, false, raw);
            baseline.put(field, theirs);
            if (!initialize && entity.savedSnapshot != null && entity.savedSnapshot.containsKey(field)) {
                Object merged = mergeReload(entity.savedSnapshot.get(field), mine.get(field), theirs, entity.configSettings().declaredType(field),
                        field, new ArrayList<>(), conflicts);
                changesKept = !ConfigEntitySettings.orderedEquals(merged, theirs);
                // An unchanged record setting keeps the values read above, which know their place in the file.
                if (changesKept || !entity.configValidation().holdsRecords(field)) { bindMerged(field, merged); }
            }
            for (Fallback fallback : fallbacks) {
                entity.configValidation().warnLoaded(fallback.code(), fallback.problem() + "; " + (changesKept
                        ? "the running value keeps the changes made in memory since the last load or save (the file is not changed)"
                        : fallback.outcome()));
            }
        }
        warnUnquotedTexts(next, initialize);
        validateLoaded(initialize);
        if (initialize && loaded.state() == ConfigLoadResult.State.LOADED) { warnUndeclaredKeys(loadedPresence); }
        warnUnknownRecordKeys(next, startupRenames);
        entity.document = next;
        // Recorded before any startup write, which can fail and end this method (#1907).
        entity.lastLoadedPresence = loadedPresence;
        // This load read the file as it is now; a write below that cannot be put back sets this again (#622).
        entity.fileNotRestored = false;
        Map<Field, Object> inserted = new LinkedHashMap<>();
        if (initialize) {
            for (Field field : missing) {
                // The file does not hold the setting: its keys are inserted in their canonical text.
                Object value = entity.configSettings().plainValue(field, true, null);
                inserted.put(field, value); baseline.put(field, value);
            }
        }
        boolean edits = initialize && renames.prepare(entity, next, inserted);
        String bound = expectedBase(loaded);
        if (edits && !entity.deferInitialization) {
            // On a refusal the declared defaults run in memory and the raw acknowledgement keeps the keys absent.
            OperatorFileWriter.Result result = null;
            try { result = writeInitialization(inserted, bound, next, renames); }
            catch (IOException failure) { initializationNotPublished(next, baseline, bound, failure); throw failure; }
            catch (RuntimeException failure) { warnGateFailure("insert the missing keys into", failure); }
            if (result != null && result.applied()) { entity.document = result.document(); bound = result.fingerprint(); }
        } else if (entity.deferInitialization) {
            if (edits || entity.configComments().tokenCommentsDiffer(next)) {
                // The flush writes through the gate against the bytes read here, never over a later edit (#602).
                entity.pendingInitialization = new AbstractConfigEntity.PendingInitialization(next, baseline, inserted, expectedBase(loaded), renames);
                return;
            }
        } else if (entity.configComments().tokenCommentsDiffer(next)) {
            // On a refusal or a failure the file keeps its comments and no save state changes (#603).
            OperatorFileWriter.Result result = entity.configComments().rewriteTokenComments(loaded, initialize);
            if (result != null && result.applied()) { entity.document = result.document(); bound = result.fingerprint(); }
            else { entity.commentWriteNotAppliedAtLoad = true; }
        }
        acknowledgeLoad(entity.document, baseline, bound);
        if (!conflicts.isEmpty()) {
            entity.configValidation().warn(ErrorCode.CONFIG_MODULE_CHANGE_CONFLICT,
                    "Configuration file '" + entity.configFilePath + "': " + String.join("; ", conflicts));
        }
    }

    /**
     * Reports annotation ownership against the original read, before any default/comment write (#499).
     * A complete declared value owns its subtree, including converter-defined and dynamic container keys.
     * Proper setting prefixes are structural even when the terminal setting is missing or unusable.
     * This diagnostic never mutates the input or calls a writer, converter or module reader.
     * A key the class lists in {@link RemovedKey} is named itself, not through an undeclared parent section, and before
     * the other keys, so the limit does not hide where it went.
     */
    private void warnUndeclaredKeys(Map<String, Object> read) {
        Set<List<String>> owned = new java.util.HashSet<>();
        Set<List<String>> structural = new java.util.HashSet<>();
        for (Field field : entity.configSettings().configEntryFields()) {
            for (String old : ConfigRenames.previous(field)) {
                for (var path : ConfigDocument.readings(read, old)) {
                    if (entity.configSettings().fieldPath(field).startsWith(old + ".")) { continue; }
                    owned.add(path);
                    for (int i = 1; i < path.size(); i++) { structural.add(path.subList(0, i)); }
                }
            }
            String[] parts = entity.configSettings().fieldPath(field).split("\\.", -1);
            for (int size = 1; size <= parts.length; size++) {
                String prefix = String.join(".", Arrays.copyOf(parts, size));
                for (List<String> reading : ConfigDocument.readings(read, prefix)) {
                    List<String> path = Collections.unmodifiableList(new ArrayList<>(reading));
                    if (size == parts.length) { owned.add(path); }
                    else { structural.add(path); }
                    for (int depth = 1; depth < path.size(); depth++) {
                        structural.add(Collections.unmodifiableList(new ArrayList<>(path.subList(0, depth))));
                    }
                }
            }
        }
        Map<String, String> removed = removedKeys();
        for (String key : removed.keySet()) {
            for (List<String> path : ConfigDocument.readings(read, key)) {
                for (int depth = 1; depth < path.size(); depth++) { structural.add(List.copyOf(path.subList(0, depth))); }
            }
        }
        List<List<String>> unknown = new ArrayList<>();
        collectUndeclaredRoots(read, Collections.emptyList(), owned, structural, removed.keySet(), unknown);
        unknown.sort(Comparator.comparing(path -> removalNotice(removed, path).isEmpty()));
        // #829: at most UNDECLARED_KEYS_LISTED lines name a key; one more line counts the rest.
        for (List<String> path : unknown.subList(0, Math.min(unknown.size(), UNDECLARED_KEYS_LISTED))) {
            // Dots are split conservatively for secret-key display only, never for ownership identity.
            logger.warning(ConfigEntityValidation.diagnosticLine(entity.configOwner.diagnosticLabel()) + ", file '"
                    + ConfigEntityValidation.diagnosticLine(entity.configFilePath) + "', key " + ConfigEntityValidation.diagnosticLine(entity.configPanel().describeUndeclared(String.join(".", path)))
                    + ": no @ConfigEntry declaration for this key/subtree" + removalNotice(removed, path) + "; left unchanged");
        }
        if (unknown.size() > UNDECLARED_KEYS_LISTED) {
            logger.warning(ConfigEntityValidation.diagnosticLine(entity.configOwner.diagnosticLabel()) + ", file '"
                    + ConfigEntityValidation.diagnosticLine(entity.configFilePath) + "': " + (unknown.size() - UNDECLARED_KEYS_LISTED)
                    + " more keys have no @ConfigEntry declaration (not listed); left unchanged");
        }
    }

    /** Log only: the configured values still load, so these notices do not make a reload partial. */
    private void warnUnquotedTexts(ConfigDocument next, boolean initialize) {
        if (next.unquoted().isEmpty()) { return; }
        var previous = initialize || entity.document == null ? Map.of() : entity.document.unquoted();
        var changed = next.unquoted().keySet().stream().filter(path -> !next.unquoted().get(path).equals(previous.get(path))).toList();
        if (changed.isEmpty()) { return; }
        reportChangedTexts(next, changed);
    }

    private void reportChangedTexts(ConfigDocument next, List<List<String>> changed) {
        var settings = entity.configSettings();
        String file = singleLineDiagnostic(entity.configValidation().ownerLabel() + ", file '" + entity.configFilePath + "'");
        Map<List<String>, Field> fields = new LinkedHashMap<>();
        for (Field field : settings.configEntryFields()) { fields.put(settings.readKeys(next, field), field); }
        int count = 0;
        for (List<String> path : changed) {
            int size = path.size();
            while (size > 0 && !fields.containsKey(path.subList(0, size))) { size--; }
            if (size == 0) { continue; }
            Field field = fields.get(path.subList(0, size));
            List<String> leaf = path.subList(size, path.size());
            if (!settings.registry().readsText(settings.declaredType(field), leaf)) { continue; }
            count++;
            if (count > UNDECLARED_KEYS_LISTED) { continue; }
            warnUnquotedText(file, field, leaf, next.unquoted().get(path));
        }
        if (count > UNDECLARED_KEYS_LISTED) {
            logger.warning(file + ": " + (count - UNDECLARED_KEYS_LISTED) + " more texts are not in quotes and are read differently (not listed)");
        }
    }

    private void warnUnquotedText(String file, Field field, List<String> leaf, Map.Entry<String, String> reading) {
        var validation = entity.configValidation();
        String raw = reading.getKey();
        String read = reading.getValue();
        String advice = validation.secretPath(field, leaf)
                ? "the value is not in quotes, and YAML reads it as another text; put it in quotes to keep it as written"
                : raw + " is not in quotes, so YAML reads it as " + (read.isEmpty() ? "no value" : read)
                        + "; write '" + raw.replace("'", "''") + "' to keep the text";
        logger.warning(singleLineDiagnostic(file + ", key " + validation.describeKey(field, leaf) + ": " + advice));
    }

    /** The removed keys the entity's class and its superclasses declare, each with where it went; a subclass wins. */
    private Map<String, String> removedKeys() {
        Map<String, String> removed = new LinkedHashMap<>();
        for (Class<?> level = entity.getClass(); level != null; level = level.getSuperclass()) {
            for (RemovedKey key : level.getDeclaredAnnotationsByType(RemovedKey.class)) { removed.putIfAbsent(key.path(), key.now()); }
        }
        return removed;
    }

    /** What the author says about an undeclared key, from the removed key at its path or at its nearest parent; else empty. */
    private static String removalNotice(Map<String, String> removed, List<String> path) {
        String key = String.join(".", path);
        while (!removed.containsKey(key)) {
            int dot = key.lastIndexOf('.');
            if (dot < 0) { return ""; }
            key = key.substring(0, dot);
        }
        String now = ConfigEntityValidation.diagnosticLine(removed.get(key)).strip();
        return now.isEmpty() ? "; removed, no replacement" : "; removed, now: " + now;
    }

    /**
     * Warns about each key of a record in the file that no component has (#1852): a misspelled optional key would
     * otherwise go unnoticed, so a reload reports it too.
     */
    private void warnUnknownRecordKeys(ConfigDocument read, BiConsumer<Level, String> startupRenames) {
        Set<String> unused = new LinkedHashSet<>();
        List<String> warnings = new ArrayList<>();
        for (Field field : entity.configSettings().configEntryFields()) {
            List<String> declared = entity.configSettings().keys(field);
            for (List<String> path : entity.configSettings().registry().unknownRecordKeys(entity.configSettings().declaredType(field),
                    read.get(entity.configSettings().readKeys(read, field)), entity.configFilePath, declared, unused)) {
                warnings.add("key " + entity.configValidation().describeKey(field, path.subList(declared.size(), path.size()))
                        + ": unknown key; it is not used, and the file is not changed");
            }
        }
        if (startupRenames != null) {
            unused.forEach(message -> startupRenames.accept(Level.WARNING, singleLineDiagnostic(message)));
        }
        for (String warning : warnings.subList(0, Math.min(warnings.size(), UNDECLARED_KEYS_LISTED))) {
            entity.configValidation().warnLoaded(ErrorCode.CONFIG_STORED_VALUE_CONVERSION_FAILED, "File '" + entity.configFilePath + "', " + warning);
        }
        if (warnings.size() > UNDECLARED_KEYS_LISTED) {
            entity.configValidation().warnLoaded(ErrorCode.CONFIG_STORED_VALUE_CONVERSION_FAILED, "File '" + entity.configFilePath + "': "
                    + (warnings.size() - UNDECLARED_KEYS_LISTED) + " more unknown keys (not listed)");
        }
    }

    /** Traverses only structural maps, reporting an unowned subtree once without inspecting its descendants. */
    private static void collectUndeclaredRoots(Map<?, ?> values, List<String> prefix, Set<List<String>> owned,
            Set<List<String>> structural, Set<String> removed, List<List<String>> unknown) {
        for (Map.Entry<?, ?> entry : values.entrySet()) {
            List<String> path = new ArrayList<>(prefix);
            path.add(String.valueOf(entry.getKey()));
            if (owned.contains(path)) { continue; }
            if (!structural.contains(path)) {
                unknown.add(Collections.unmodifiableList(path));
            } else if (entry.getValue() instanceof Map) {
                collectUndeclaredRoots((Map<?, ?>) entry.getValue(), path, owned, structural, removed, unknown);
            } else if (entry.getValue() != null && removed.contains(String.join(".", path))) {
                unknown.add(path);
            }
        }
    }

    /**
     * Binds {@code field}'s initially declared default because a reload found its key missing from the file and the
     * module had not changed the setting since the last load or save (#596 item 2): deleting a key resets that setting,
     * as an unusable value already does (#523). Memory only - the file is not changed, and a later save does not re-add
     * the key. When the key was in the file at the previous load - the operator deleted it - one warning names the file
     * and the key, never a value; a key the file already lacked (one a refused insert could not add, already named
     * when that write was refused) is not named again at every reload.
     *
     * @param field   the setting whose key is missing
     * @param deleted whether the previous load found the key in the file
     */
    private void bindDeclaredDefault(Field field, boolean deleted) {
        ReflectionUtil.setFieldValue(entity, field, entity.configValidation().declaredDefault(field));
        if (deleted) {
            logger.warning(entity.configValidation().ownerLabel() + ": File " + entity.configFilePath + ", key '" + entity.configSettings().fieldPath(field) + "': missing from the file; using the"
                    + " declared default (the file is not changed)");
        }
    }

    /**
     * An unchecked failure inside the configuration write gate during start-up never refuses the module: one warning
     * names the file and the failure's class (never a message, which may quote file content), the declared defaults run
     * in memory, and the file is not changed (17-65 review round 2 R2-02).
     */
    void warnGateFailure(String action, RuntimeException failure) {
        logger.warning(entity.configValidation().ownerLabel() + ": Cannot " + action + " " + entity.configFilePath + ": " + failure.getClass().getSimpleName()
                + "; the declared defaults are used in memory and the file is unchanged");
    }

    static String expectedBase(ConfigLoadResult loaded) {
        return loaded.state() == ConfigLoadResult.State.LOADED ? loaded.fingerprint() : OperatorFileWriter.ABSENT;
    }

    /**
     * Writes an initialization - the declared keys {@code init} found missing, each with its comment, and the
     * framework's token comments - through the config write gate ({@link OperatorFileWriter}), at once or from
     * the batch flush. This cannot overwrite operator content: the write owns only the inserted keys and the
     * token comment lines the framework identified as its own (#604) (or the whole file when it was absent,
     * created exclusively so a file that appeared
     * meanwhile is never replaced) - and, for a key whose section the operator left with no value ({@code messages:}
     * after deleting every key of the section), that section's one line, which carried no value and keeps its key text
     * and comment (#620, maintainer decision 2026-10-06: the key is put back so the section is complete) - the gate
     * verifies that every other byte of the file is unchanged after
     * rendering (layout included), and it writes nothing when the file no longer holds the bytes read at
     * {@code expected}. When it does not write, the gate has logged one warning naming the file and the keys,
     * the fields keep their declared defaults in memory, and the file keeps its bytes.
     *
     * @param inserted the missing fields and their declared default values, as plain data
     * @param expected the fingerprint of the bytes the init read, or {@link OperatorFileWriter#ABSENT}
     * @param read     the document the init read from those bytes
     * @param renames  copies and removals determined from the input
     * @return the gate's result; when it applied the edit, its document and fingerprint are what the file holds
     * @throws IOException if publishing the verified text fails
     */
    OperatorFileWriter.Result writeInitialization(Map<Field, Object> inserted, String expected, ConfigDocument read, ConfigRenames renames)
            throws IOException {
        boolean absent = OperatorFileWriter.ABSENT.equals(expected);
        // Each key goes below the section the file already holds it in, never into a second form of it (#614).
        Map<Field, List<String>> at = new LinkedHashMap<>();
        Map<String, List<String>> unplaced = new LinkedHashMap<>();
        for (Field field : inserted.keySet()) {
            List<String> path = absent ? entity.configSettings().keys(field) : entity.configSettings().insertKeysIn(read, field);
            String reason = path == null ? entity.configSettings().unplacedReason(read, field)
                    + ". The declared defaults are used in memory; delete one of the forms, or add the settings by hand."
                    : blockedSection(read, path);
            if (reason == null) { at.put(field, path); continue; }
            unplaced.computeIfAbsent(reason, ignored -> new ArrayList<>()).add("'" + entity.configSettings().fieldPath(field) + "'");
        }
        warnUnplacedDefaults(unplaced);
        OwnedPaths owned = OwnedPaths.wholeFile();
        if (!absent) {
            OwnedPaths.Builder builder = OwnedPaths.builder();
            for (List<String> path : at.values()) { builder.value(path); }
            renames.own(builder, read);
            entity.configComments().ownFrameworkComments(builder, read);
            owned = builder.build();
        }
        return startupWriter.write(entity.configOwner, entity.configOwner.configFile(entity.configFilePath).toPath(),
                owned, expected, candidate -> {
                    for (Map.Entry<Field, List<String>> entry : at.entrySet()) {
                        candidate.set(entry.getValue(), inserted.get(entry.getKey()));
                        entity.configComments().addEntryComment(candidate, entry.getKey());
                    }
                    renames.apply(candidate, read, at);
                    entity.configComments().updateTokenComments(candidate);
                }, () -> failure -> initializationNotPublished(read, entity.savedSnapshot, expected, failure));
    }

    private static String blockedSection(ConfigDocument read, List<String> path) {
        for (int size = 1; size < path.size(); size++) {
            List<String> section = path.subList(0, size);
            Object value = read.get(section);
            if (value != null && !(value instanceof Map)) {
                return "the key '" + String.join(".", section) + "' holds a value where a section is needed."
                        + " The declared defaults are used in memory; delete that key and restart, or write the section by hand.";
            }
        }
        return null;
    }

    private void warnUnplacedDefaults(Map<String, List<String>> unplaced) {
        for (Map.Entry<String, List<String>> entry : unplaced.entrySet()) {
            // Names and the reason only, never a value; the declared defaults run in memory (#614).
            logger.warning("Configuration file " + entity.configOwner.configFile(entity.configFilePath).getAbsolutePath() + ": "
                    + (entry.getValue().size() == 1 ? "setting " : "settings ") + String.join(", ", entry.getValue())
                    + (entry.getValue().size() == 1 ? " was" : " were") + " not inserted: " + entry.getKey());
        }
    }

    /**
     * Records what a load read or its initialization write left in the file: what a reload and a save compare with (#1959).
     *
     * @param document    the document the file holds
     * @param baseline    the values bound from it, and the declared defaults of the settings it lacks
     * @param fingerprint the bytes this entity bound or the gate wrote, never a fresh read: a later edit stays a change on
     *                    disk
     */
    void acknowledgeLoad(ConfigDocument document, Map<Field, Object> baseline, String fingerprint) {
        entity.document = document;
        entity.savedSnapshot = baseline;
        entity.configSettings().acknowledgeRaw(document, entity.configSettings().configEntryFields());
        entity.savedFileFingerprint = entityFingerprint(fingerprint);
    }

    /**
     * An initialization write that failed: the values that were read stay the baseline, and the file is protected from
     * every write until a load succeeds. This writes nothing, and the raw acknowledgement keeps the missing keys absent, so
     * no later save inserts them.
     */
    void initializationNotPublished(ConfigDocument read, Map<Field, Object> baseline, String expected, IOException failure) {
        synchronized (entity) {
            acknowledgeLoad(read, baseline, expected);
            if (failure != null) {
                entity.protectFile(true);
                entity.configWrites().noteFailedWrite(failure);
            }
        }
    }

    /**
     * The fingerprint form {@link #fingerprintOf} uses, for a storage-layer SHA-256 in lower-case hex (or
     * {@link OperatorFileWriter#ABSENT}): what the entity records as the bytes it last bound or wrote (#602).
     */
    static String entityFingerprint(String sha256Hex) {
        if (OperatorFileWriter.ABSENT.equals(sha256Hex)) { return "absent"; }
        byte[] digest = new byte[sha256Hex.length() / 2];
        for (int i = 0; i < digest.length; i++) {
            digest[i] = (byte) Integer.parseInt(sha256Hex.substring(2 * i, 2 * i + 2), 16);
        }
        return Base64.getEncoder().encodeToString(digest);
    }

    /**
     * The #511 three-way reload merge of one setting. Only a value declared as a {@link Map} is merged key by key,
     * following the declared value types into nested maps; any other value - a list, a {@code ConfigurationSerializable}
     * such as a Bukkit {@code Location} or {@code Vector}, a typed map's value that is not a map - is one value: the
     * module's, the file's, or on a conflict the file's whole, never a value mixed from both (17-65 review round 2 R2-01,
     * the same rule as the save's {@link ConfigEntitySettings#changedLeaves}). A conflict over a composite value or a list names the key only.
     * <p>
     * The recursion carries the setting and the real keys down to the value. A conflict's key is displayed through
     * {@link ConfigEntityValidation#describeKey}, so a key below a secret-shaped field name, declared path segment or map key is never named,
     * and whether the discarded value is redacted is decided from the real keys (#673, case 54). The merged map keeps the
     * real keys.
     */
    @SuppressWarnings("PMD.NPathComplexity") // The recursive three-way merge explicitly distinguishes absence, order and secret-valued conflicts.
    private Object mergeReload(Object base, Object mine, Object theirs, Type declared, Field field, List<String> leaf,
            List<String> conflicts) {
        if (ConfigEntitySettings.orderedEquals(mine, base)) { return theirs; }
        if (ConfigEntitySettings.orderedEquals(theirs, base) || ConfigEntitySettings.orderedEquals(mine, theirs)) { return mine; }
        if (theirs instanceof Map && !((Map<?, ?>) theirs).containsKey("==") && ConfigEntitySettings.splitsByEntry(declared, base, mine)) {
            return mergeReloadMap(base, mine, theirs, declared, field, leaf, conflicts);
        }
        if (mine instanceof Map || mine instanceof List) {
            // A composite value or a list is replaced whole; its contents are not listed (they may hold anything;
            // 17-65 review round 3 R3-I3).
            conflicts.add("reload conflict at " + entity.configValidation().describeKey(field, leaf) + ": discarded the in-memory value; file wins");
            return theirs;
        }
        String value = entity.configValidation().secretPath(field, leaf) || entity.configValidation().containsSecret(field, mine) ? "<redacted>"
                : mine == ABSENT_RELOAD_VALUE ? "<absent>" : String.valueOf(mine);
        conflicts.add("reload conflict at " + entity.configValidation().describeKey(field, leaf) + ": discarded in-memory value " + value + "; file wins");
        return theirs;
    }

    @SuppressWarnings("PMD.NPathComplexity") // Diagnostic traversal distinguishes list positions, whole keys and inherited secret boundaries.
    private Fallback conversionFallback(Field field, ConversionException failure, Object raw, Object fieldRaw, List<String> omitted) {
        List<String> path = failure.path();
        boolean holdsRecords = entity.configValidation().holdsRecords(field);
        String outcome = "skipped or using the declared default";
        StringBuilder located = new StringBuilder(entity.configSettings().diagnosticPath(field));
        Object cursor = fieldRaw;
        Predicate<String> secretKey = entity.configValidation().secretKeys(field);
        boolean parentSecret = entity.configValidation().secretSetting(field);
        if (holdsRecords) { outcome = "using the declared default (the file is not changed)"; }
        for (int i = entity.configSettings().keys(field).size(); i < path.size(); i++) {
            String part = path.get(i);
            if (cursor instanceof List) {
                located.append('[').append(part).append(']');
                cursor = ((List<?>) cursor).get(Integer.parseInt(part));
            } else {
                located.append('.').append(parentSecret ? "<redacted>" : part);
                cursor = cursor instanceof Map ? ((Map<?, ?>) cursor).get(part) : null;
            }
            parentSecret |= secretKey.test(part);
            if (holdsRecords && i == omitted.size() - 1) {
                outcome = "the whole entry '" + singleLineDiagnostic(located.toString()) + "' is left out (the file is not changed)";
            }
        }
        // A record is left out whole, but the value to correct is the one at the failed component (#1852).
        Object specimen = holdsRecords && path.size() > omitted.size() ? cursor : raw;
        // #825: a quoted map key can hold an escaped line separator, so the key follows the value's single-line policy.
        String key = singleLineDiagnostic(located.toString());
        String found = specimen instanceof Map ? "a map" : specimen instanceof List ? "a list"
                : specimen instanceof String ? "text" : specimen == null ? "null" : specimen.getClass().getSimpleName();
        // Container values may hold nested credentials; redact the entire failed specimen.
        boolean redacted = entity.configValidation().secretFailure(field, failure) || entity.configValidation().containsSecret(field, specimen);
        String value = redacted ? "<redacted>" : singleLineDiagnostic(String.valueOf(specimen));
        // #590: the converter is the only code that knows what is wrong; its reason may echo the
        // value, so it is redacted with it, and it is kept on one log line.
        String reason = conversionReason(failure);
        String because = reason == null ? "" : " (reason: " + (redacted ? "<redacted>" : reason) + ")";
        return new Fallback(ErrorCode.CONFIG_STORED_VALUE_CONVERSION_FAILED,
                "File '" + entity.configFilePath + "', key '" + key + "', declared as " + ConfigEntityValidation.typeName(failure.declaredType())
                        + ": " + (specimen == null && (holdsRecords || ConfigEntityPaths.isText(entity, field)) ? "no value" : "found " + found + " " + value) + because, outcome);
    }

    static String conversionReason(ConversionException failure) {
        String reason = failure.reason();
        if ((reason == null || reason.trim().isEmpty()) && failure.getCause() != null) {
            reason = failure.getCause().getClass().getSimpleName();
        }
        if (reason == null || reason.trim().isEmpty()) { return null; }
        return singleLineDiagnostic(reason).trim();
    }

    /** Normalizes diagnostic text only; configuration values and file bytes are untouched. */
    static String singleLineDiagnostic(String text) {
        return text.replaceAll("[\\p{Cntrl}\\u2028\\u2029\\u0085]+", " ");
    }

    /** Checks ambiguous setting ownership before binding any value; the caller retains its entity monitor. */
    private void refuseDuplicateSettings(ConfigDocument next) {
        // One key semantics (#612): a declared setting held in two forms - a flat dotted key and nested keys, or two
        // splits of its dots - is refused before any value is bound, naming the file and the setting, never a value.
        List<String> heldTwice = ConfigEntityPaths.duplicateSettings(entity, next);
        if (!heldTwice.isEmpty()) {
            // Not a value violation: the operator chooses which form stays (gate-1 R613-04).
            throw new ConfigurationException(ErrorCode.CONFIG_VALIDATION_FAILED,
                    entity.configOwner.diagnosticLabel() + " refused to load: configuration file '" + entity.configFilePath
                            + "' writes settings in at least two forms: " + String.join("; ", heldTwice)
                            + ". The file was not modified. Keep one form of each setting and restart.");
        }
    }

    /** Converts one loaded field, returning omissions and falling back to its declared default without writing. */
    private List<Fallback> bindLoadedValue(Field field, Object raw) {
        List<Fallback> fallbacks = new ArrayList<>();
        try {
            ConversionResult<Object> converted = entity.configSettings().read(field, raw);
            ReflectionUtil.setFieldValue(entity, field, converted.value());
            entity.recordLocations.putAll(converted.records());
            for (ConversionFailure failure : converted.failures()) {
                fallbacks.add(conversionFallback(field, failure.cause(), failure.raw(), raw, failure.omitted()));
                entity.unreadEntries.computeIfAbsent(field, ignored -> new ArrayList<>()).add(failure.omitted());
            }
        } catch (ConversionException failure) {
            fallbacks.add(conversionFallback(field, failure, raw, raw, entity.configSettings().keys(field)));
            // Restore the initially declared default, not a live unsaved value or the last load.
            ReflectionUtil.setFieldValue(entity, field, entity.configValidation().declaredDefault(field));
            if (entity.configValidation().usesDefaultOnViolation(field) || entity.configValidation().holdsRecords(field)) {
                entity.invalidInFile.add(field);
            }
        }
        return fallbacks;
    }

    private void bindMerged(Field field, Object merged) {
        try {
            ConversionResult<Object> value = entity.configSettings().registry().fromPlainResult(merged, entity.configSettings().declaredType(field), entity.configFilePath,
                    entity.configSettings().keys(field), field.getAnnotation(ConfigEntry.class));
            ReflectionUtil.setFieldValue(entity, field, value.value());
            entity.recordLocations.putAll(value.records());
        } catch (ConversionException failure) {
            throw entity.configValidation().conversionDiagnostic(ErrorCode.CONFIG_MERGED_VALUE_CONVERSION_FAILED,
                    "Could not bind the merged value of", field, failure);
        }
    }

    /** Merges real map keys in file-first order; recursive conflicts still use the setting's redacted display rule. */
    private Object mergeReloadMap(Object base, Object mine, Object theirs, Type declared, Field field, List<String> leaf,
            List<String> conflicts) {
        Type valueType = ConfigEntitySettings.mapValueType(declared);
        Map<?, ?> b = (Map<?, ?>) base; Map<?, ?> m = (Map<?, ?>) mine; Map<?, ?> t = (Map<?, ?>) theirs;
        Set<Object> keys = new LinkedHashSet<>(); keys.addAll(t.keySet()); keys.addAll(m.keySet()); keys.addAll(b.keySet());
        Map<String, Object> merged = new LinkedHashMap<>();
        for (Object key : keys) {
            List<String> child = new ArrayList<>(leaf); child.add(String.valueOf(key));
            Object value = mergeReload(b.containsKey(key) ? b.get(key) : ABSENT_RELOAD_VALUE,
                    m.containsKey(key) ? m.get(key) : ABSENT_RELOAD_VALUE,
                    t.containsKey(key) ? t.get(key) : ABSENT_RELOAD_VALUE, valueType, field, child, conflicts);
            if (value != ABSENT_RELOAD_VALUE) { merged.put(String.valueOf(key), value); }
        }
        return merged;
    }
}
