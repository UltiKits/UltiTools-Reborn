package com.ultikits.ultitools.abstracts;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Type;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.google.common.reflect.TypeToken;
import com.ultikits.ultitools.config.ConfigEntryPresenceException;
import com.ultikits.ultitools.config.ConfigOwner;
import com.ultikits.ultitools.config.ConfigWriteRefusedException;
import com.ultikits.ultitools.config.EntryPresence;
import com.ultikits.ultitools.config.document.ConfigDocument;
import com.ultikits.ultitools.config.document.ConfigLoadResult;
import com.ultikits.ultitools.config.document.ConfigParseException;
import com.ultikits.ultitools.config.document.AtomicConfigWriter;
import com.ultikits.ultitools.config.document.OperatorFileWriter;
import com.ultikits.ultitools.config.document.OwnedPaths;
import com.ultikits.ultitools.config.document.PlainData;
import com.ultikits.ultitools.config.convert.ConversionResult;
import com.ultikits.ultitools.config.convert.ConversionException;
import com.ultikits.ultitools.config.convert.builtin.ConversionTypes;
import com.ultikits.ultitools.config.convert.builtin.GenericConverters;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.exceptions.ErrorCode;


final class ConfigEntityWrites {
    /** The refusal reason while {@link AbstractConfigEntity#fileNotRestored} holds (#622): a phrase without any value. */
    private static final String NOT_RESTORED = "the file changed since it was read: a write to it failed part-way and"
            + " could not be undone, so it may hold part of that write; compare it with the backup the server log names,"
            + " then reload";

    private final AbstractConfigEntity entity;
    private final BiFunction<ConfigOwner, Path, ConfigLoadResult> startupReader;
    private final AbstractConfigEntity.StartupConfigWriter startupWriter;
    private final BiPredicate<ConfigOwner, String> configThreadAllowed;
    private final Logger logger;
    private final Supplier<Logger> refusalLogger;

    ConfigEntityWrites(AbstractConfigEntity entity, BiFunction<ConfigOwner, Path, ConfigLoadResult> startupReader,
            AbstractConfigEntity.StartupConfigWriter startupWriter, BiPredicate<ConfigOwner, String> configThreadAllowed,
            Logger logger, Supplier<Logger> refusalLogger) {
        this.entity = entity;
        this.startupReader = startupReader;
        this.startupWriter = startupWriter;
        this.configThreadAllowed = configThreadAllowed;
        this.logger = logger;
        this.refusalLogger = refusalLogger;
    }

    /**
     * One setting, or one entry of a map setting, the module changed since the last load or save: where it is in the
     * file, what the module holds there now, and what the framework last read or wrote there.
     */
    static final class ModuleChange {
        private final Field field;
        private final List<String> leaf;
        private List<String> path;
        private boolean present;
        private Object value;
        /**
         * The module's value at {@link #path} as plain data, which becomes the setting's baseline once written. It differs
         * from {@link #value} only after {@link #writeWhole}: the file then holds the read composite with one field changed
         * ({@code y: 64} kept as written), while the module holds its own conversion of it ({@code 64.0}); recording the
         * written text as the baseline would leave the setting "unsaved" and refuse its next module change (PR #611 local
         * Codex run 1).
         */
        private final Object effective;
        private final boolean readPresent;
        private final Object readValue;
        /**
         * For a panel edit inside a composite value: the whole value the entity last read there, which the file must still
         * hold at write time (17-65 route change, R3-01); {@code null} when the file's value is not a precondition.
         */
        private AbstractConfigEntity.RawEntry required;
        /**
         * For an operator's map-entry write made under a condition: whether the entry must already be in the file, or must
         * not be, on the read the gate verifies against (#623); {@code null} when presence is not a precondition.
         */
        private EntryPresence presence;

        private ModuleChange(Field field, List<String> leaf, List<String> path, Object mine, AbstractConfigEntity.RawEntry read) {
            this.field = field; this.leaf = leaf; this.path = path;
            this.present = leaf.isEmpty() || ConfigEntitySettings.mapContains(mine, leaf);
            this.value = leaf.isEmpty() ? PlainData.copy(mine) : PlainData.copy(ConfigEntitySettings.mapLeaf(mine, leaf));
            this.effective = PlainData.copy(this.value);
            this.readPresent = read != null && read.present && (leaf.isEmpty() || ConfigEntitySettings.mapContains(read.value, leaf));
            this.readValue = read == null ? null : leaf.isEmpty() ? PlainData.copy(read.value) : PlainData.copy(ConfigEntitySettings.mapLeaf(read.value, leaf));
        }

        private boolean holds(boolean isPresent, Object at, boolean wantPresent, Object want) {
            return isPresent == wantPresent && (!isPresent || PlainData.plainEquals(at, want));
        }

        /**
         * Writes {@code unit} - the whole composite value as last read with only the panel's fields changed - instead of
         * the module's serialization of it, so the untouched fields keep their bytes (#609, R4-I2).
         */
        private void writeWhole(Object unit) {
            this.present = true;
            this.value = PlainData.copy(unit);
        }

        /** Addresses the change where the file being written holds the setting ({@code setting}, #612). */
        private void relocate(List<String> setting) {
            List<String> located = new ArrayList<>(setting);
            located.addAll(leaf);
            this.path = located;
        }
    }

    /** Sets the module's value, or removes the map entry the module removed, at each change's path. */
    private static void apply(ConfigDocument target, List<ModuleChange> changes) {
        for (ModuleChange change : changes) {
            if (change.present) { target.set(change.path, change.value); } else { target.remove(change.path); }
        }
    }

    /**
     * What a save owns at the config write gate: each change's whole key, except that a map which is empty in the file
     * as read ({@code {}}), or which the changes empty, is owned as a whole - its key line must change with its first
     * or last entry, and an empty map holds nothing of the operator's that could be lost.
     */
    @SuppressWarnings("PMD.NPathComplexity") // Map parents emptied by the changes are owned whole; every other change owns its key.
    private static OwnedPaths saveOwnership(List<ModuleChange> changes, ConfigDocument read) {
        Map<List<String>, Map<String, Object>> after = new LinkedHashMap<>();
        Set<List<String>> emptied = new LinkedHashSet<>();
        for (ModuleChange change : changes) {
            if (change.path.size() < 2) { continue; }
            List<String> parent = change.path.subList(0, change.path.size() - 1);
            Object now = read.get(parent);
            if (!(now instanceof Map)) { continue; }
            if (((Map<?, ?>) now).isEmpty()) { emptied.add(parent); }
            Map<String, Object> state = after.get(parent);
            if (state == null) {
                state = new LinkedHashMap<>();
                for (Map.Entry<?, ?> entry : ((Map<?, ?>) now).entrySet()) { state.put(String.valueOf(entry.getKey()), entry.getValue()); }
                after.put(parent, state);
            }
            String last = change.path.get(change.path.size() - 1);
            if (change.present) { state.put(last, change.value); } else { state.remove(last); }
        }
        for (Map.Entry<List<String>, Map<String, Object>> entry : after.entrySet()) {
            if (entry.getValue().isEmpty()) { emptied.add(entry.getKey()); }
        }
        OwnedPaths.Builder owned = OwnedPaths.builder();
        for (ModuleChange change : changes) {
            List<String> parent = change.path.size() < 2 ? null : change.path.subList(0, change.path.size() - 1);
            owned.value(parent != null && emptied.contains(parent) ? parent : change.path);
        }
        return owned.build();
    }

    /**
     * The save rule of {@link AbstractConfigEntity#save()}: collects the module's changes against the effective baseline; keeps those whose
     * last-read file value is the value the module started from; checks each on one read of the file, which must still
     * hold there what the framework last read (a file already holding the module's value needs nothing); writes the
     * rest through the config write gate against exactly that read; advances the baseline and the last-read entry only
     * for what the file now holds; and names every change that was not written in one warning.
     */
    @SuppressWarnings("PMD.NPathComplexity") // The save rule classifies every change (on disk, writable, not written) on one read.
    void saveModuleChanges() throws IOException {
        Path target = entity.configOwner.configFile(entity.configFilePath).toPath();
        ConfigLoadResult loaded = startupReader.apply(entity.configOwner, target);
        if (entity.protectFailedLoad(loaded)) {
            throw new IOException(ConfigEntityValidation.configDiagnostic(ErrorCode.CONFIG_EDIT_REQUIRES_RELOAD, "Cannot save file '" + entity.configFilePath + "': current file is " + loaded.state()));
        }
        ConfigDocument read = loaded.state() == ConfigLoadResult.State.LOADED ? loaded.document() : ConfigDocument.empty();
        List<Field> fields = entity.configSettings().configEntryFields();
        Map<Field, Object> current = entity.configSettings().currentPlain(fields, true);
        if (entity.savedSnapshot == null) { entity.savedSnapshot = new LinkedHashMap<>(entity.declaredDefaults); }
        List<ModuleChange> writable = new ArrayList<>();
        List<String> unwritten = new ArrayList<>();
        for (Field field : fields) {
            Object base = entity.savedSnapshot.get(field);
            Object mine = current.get(field);
            List<List<String>> leaves = new ArrayList<>();
            ConfigEntitySettings.changedLeaves(base, mine, entity.configSettings().declaredType(field), new ArrayList<>(), leaves);
            if (leaves.isEmpty()) {
                // Equal content (at most a different map order): nothing a file write could carry.
                entity.savedSnapshot.put(field, mine);
                continue;
            }
            // A typed map key the file now holds in several spellings cannot be mapped to one entry: no change of the
            // setting is written, whatever the module's value holds (#673, case 52).
            if (reportedSeveralSpellings(read, field, leaves)) { continue; }
            // The setting is written where the file holds it (a flat dotted key stays flat); one now written twice is not
            // the value the module started from and is not written (#612).
            boolean twice = entity.configSettings().heldTwice(read, field);
            for (List<String> leaf : leaves) {
                List<String> path = new ArrayList<>(entity.configSettings().keysIn(read, field)); path.addAll(leaf);
                ModuleChange change = new ModuleChange(field, leaf, path, mine, entity.acknowledgedRaw.get(field));
                if (!twice && startedFromFile(field, leaf, base)) { writable.add(change); }
                else { unwritten.add(entity.configValidation().describeKey(field, leaf)); }
            }
        }
        if (entity.fileNotRestored) {
            // The file may hold part of a failed write (#622): it is not what was read, so nothing is written over it.
            for (ModuleChange change : writable) { unwritten.add(entity.configValidation().describeKey(change.field, change.leaf)); }
            if (!unwritten.isEmpty()) { warnNotWritten(unwritten, NOT_RESTORED); }
            return;
        }
        List<ModuleChange> onDisk = new ArrayList<>();
        List<ModuleChange> toWrite = new ArrayList<>();
        for (ModuleChange change : writable) {
            boolean present = read.contains(change.path);
            Object now = read.get(change.path);
            boolean parentIsMapping = change.path.size() == 1
                    || read.get(change.path.subList(0, change.path.size() - 1)) instanceof Map;
            if (change.holds(present, now, change.present, change.value)) { onDisk.add(change); }
            else if (parentIsMapping && change.holds(present, now, change.readPresent, change.readValue)) { toWrite.add(change); }
            else { unwritten.add(entity.configValidation().describeKey(change.field, change.leaf)); }
        }
        if (!toWrite.isEmpty()) {
            // Against exactly the bytes checked above: a file that changed since is abandoned by the gate, named once.
            OperatorFileWriter.Result result;
            try {
                result = startupWriter.write(entity.configOwner, target, saveOwnership(toWrite, read),
                        ConfigEntityLoading.expectedBase(loaded), candidate -> apply(candidate, toWrite),
                        () -> savePublicationFailure(loaded.fingerprint()));
            } catch (IOException failure) {
                noteFailedWrite(failure);
                throw failure;
            }
            if (result.applied()) {
                onDisk.addAll(toWrite);
                acknowledgeWritten(result.readFingerprint(), result.fingerprint(), result.document(), onDisk);
            }
        } else if (!onDisk.isEmpty()) {
            acknowledgeWritten(loaded.fingerprint(), loaded.fingerprint(), read, onDisk);
        }
        if (!unwritten.isEmpty()) { warnNotWritten(unwritten, null); }
    }

    /**
     * Advances the effective baseline and last-read entry for the changes written or prepared by the gate. The entity
     * records the new bytes as last read only when the gate's read held exactly the bytes this entity last
     * bound; otherwise the operator's newer edit stays a change on disk (never a fresh read: 17-63 review WR-01).
     *
     * @param readFingerprint the bytes the write was checked against (storage-layer SHA-256 hex)
     * @param fingerprint     the bytes the file holds now (the gate's written bytes, or the bytes read when nothing was written)
     * @param onDisk          the document the file holds now
     * @param applied         the changes the file now holds
     */
    void acknowledgeWritten(String readFingerprint, String fingerprint, ConfigDocument onDisk, List<ModuleChange> applied) {
        boolean bound = acknowledges(readFingerprint);
        for (ModuleChange change : applied) {
            Field field = change.field;
            AbstractConfigEntity.RawEntry read = entity.acknowledgedRaw.get(field);
            // The baseline takes the module's value; the last-read entry and the document take the bytes now on disk.
            if (change.leaf.isEmpty()) {
                entity.savedSnapshot.put(field, PlainData.copy(change.effective));
                entity.acknowledgedRaw.put(field, new AbstractConfigEntity.RawEntry(true, change.value));
            } else {
                Object base = entity.savedSnapshot.get(field);
                entity.savedSnapshot.put(field, change.present ? ConfigEntitySettings.patchedMap(base, change.leaf, change.effective) : ConfigEntitySettings.withoutLeaf(base, change.leaf));
                Object raw = read == null ? null : read.value;
                entity.acknowledgedRaw.put(field, new AbstractConfigEntity.RawEntry(true, change.present ? ConfigEntitySettings.patchedMap(raw, change.leaf, change.value)
                        : ConfigEntitySettings.withoutLeaf(raw, change.leaf)));
            }
            if (!bound && entity.document != null) {
                // The entity's own document is addressed where it holds the setting: the file's form may have changed
                // since it was read, and the written path follows the file (#612, PR #613 local Codex run 1).
                List<String> mine = new ArrayList<>(entity.configSettings().keysIn(entity.document, field)); mine.addAll(change.leaf);
                if (change.present) { entity.document.set(mine, change.value); } else { entity.document.remove(mine); }
            }
        }
        if (bound) {
            entity.document = onDisk;
            entity.savedFileFingerprint = ConfigEntityLoading.entityFingerprint(fingerprint);
        }
    }

    private boolean acknowledges(String fingerprint) {
        return entity.savedFileFingerprint != null && fingerprint != null
                && ConfigEntityLoading.entityFingerprint(fingerprint).equals(entity.savedFileFingerprint);
    }

    /** Captures the save metadata, not the host's field values, before advancing the prepared view. */
    private Consumer<IOException> savePublicationFailure(String readFingerprint) {
        var baseline = new LinkedHashMap<>(entity.savedSnapshot);
        var raw = new LinkedHashMap<>(entity.acknowledgedRaw);
        var fingerprint = entity.savedFileFingerprint;
        var priorDocument = saveDocumentBeforeAcknowledgement(readFingerprint);
        return failure -> {
            synchronized (entity) {
                entity.document = priorDocument;
                entity.savedSnapshot = baseline;
                entity.acknowledgedRaw.clear();
                entity.acknowledgedRaw.putAll(raw);
                entity.savedFileFingerprint = fingerprint;
                noteFailedWrite(failure);
            }
        };
    }

    /** If the save will patch the entity's older document in place, keep a separate copy for rollback. */
    private ConfigDocument saveDocumentBeforeAcknowledgement(String readFingerprint) {
        if (entity.document == null || acknowledges(readFingerprint)) { return entity.document; }
        try {
            return ConfigDocument.parse(entity.document.render());
        } catch (ConfigParseException failure) {
            throw new IllegalStateException("Could not retain the last-read document for " + entity.configFilePath, failure);
        }
    }

    /**
     * Whether the value the framework last read for {@code field} at {@code leaf} is the value the module started from
     * there: it is present, and the setting's last loaded or saved value with that entry taken from the file converts,
     * without a conversion failure, back to exactly that value. An unconvertible value or element, a key the operator
     * deleted and a 6.2 split map entry are therefore never "started from".
     */
    private boolean startedFromFile(Field field, List<String> leaf, Object base) {
        AbstractConfigEntity.RawEntry read = entity.acknowledgedRaw.get(field);
        if (read == null || !read.present) { return false; }
        Object probe;
        if (leaf.isEmpty()) {
            probe = read.value;
        } else {
            if (!(read.value instanceof Map) || !(base instanceof Map)) { return false; }
            probe = ConfigEntitySettings.mapContains(read.value, leaf) ? ConfigEntitySettings.patchedMap(base, leaf, ConfigEntitySettings.mapLeaf(read.value, leaf)) : ConfigEntitySettings.withoutLeaf(base, leaf);
        }
        ConfigEntry entry = field.getAnnotation(ConfigEntry.class);
        try {
            ConversionResult<Object> converted = entity.configSettings().registry().fromPlainResult(PlainData.copy(probe), entity.configSettings().declaredType(field),
                    entity.configFilePath, entity.configSettings().keys(field), entry);
            if (!converted.failures().isEmpty()) { return false; }
            Object plain = entity.configSettings().registry().toPlainResult(converted.value(), entity.configSettings().declaredType(field), entity.configFilePath, entity.configSettings().keys(field), entry,
                    probe).value();
            return PlainData.plainEquals(PlainData.copy(plain), base);
        } catch (ConversionException | RuntimeException unusable) {
            return false;
        }
    }

    void saveOperatorChange(String... entryPaths) throws IOException {
        requireOperatorWriteThread("saveOperatorChange");
        synchronized (entity) {
            if (entryPaths == null || entryPaths.length == 0) {
                throw new IllegalArgumentException(ConfigEntityValidation.configDiagnostic(ErrorCode.CONFIG_WRITE_ENTRIES_MISSING,
                        "Explicit write for file '" + entity.configFilePath + "' must name at least one configuration entry"));
            }
            List<Field> named = new ArrayList<>();
            for (String entryPath : entryPaths) {
                Field field = declaredEntry(entryPath);
                if (!named.contains(field)) { named.add(field); }
            }
            List<ModuleChange> changes = new ArrayList<>();
            for (Field field : named) {
                changes.add(new ModuleChange(field, Collections.<String>emptyList(), entity.configSettings().keys(field), entity.configSettings().plainValue(field, true),
                        entity.acknowledgedRaw.get(field)));
            }
            writeOperatorChanges(changes);
        }
    }

    /** Both {@code saveOperatorMapEntry} overloads: {@code required} is {@code null} for the unconditional one. */
    void writeOperatorMapEntry(EntryPresence required, String entryPath, String... mapKeys) throws IOException {
        requireOperatorWriteThread("saveOperatorMapEntry");
        synchronized (entity) {
            Field field = declaredEntry(entryPath);
            if (!Map.class.isAssignableFrom(TypeToken.of(entity.configSettings().declaredType(field)).getRawType())) {
                throw new IllegalArgumentException(ConfigEntityValidation.configDiagnostic(ErrorCode.CONFIG_MAP_ENTRY_INVALID,
                        "Configuration key '" + entryPath + "' in file '" + entity.configFilePath + "' is not a map setting"));
            }
            if (mapKeys == null || mapKeys.length == 0) {
                throw new IllegalArgumentException(ConfigEntityValidation.configDiagnostic(ErrorCode.CONFIG_MAP_ENTRY_INVALID,
                        "Map edit of key '" + entryPath + "' in file '" + entity.configFilePath + "' names no map entry"));
            }
            List<String> leaf = new ArrayList<>();
            for (String key : mapKeys) {
                if (key == null) {
                    throw new IllegalArgumentException(ConfigEntityValidation.configDiagnostic(ErrorCode.CONFIG_MAP_ENTRY_INVALID,
                            "Map edit of key '" + entryPath + "' in file '" + entity.configFilePath + "' contains a null map key"));
                }
                leaf.add(key);
            }
            if (ConfigEntitySettings.splitDepth(entity.configSettings().declaredType(field), leaf) < leaf.size()) {
                // The entry is one value - a serializable or a list - and is written whole (17-65 review round 2 R2-01).
                throw new IllegalArgumentException(ConfigEntityValidation.configDiagnostic(ErrorCode.CONFIG_MAP_ENTRY_INVALID,
                        "The map keys " + entity.configValidation().displayKeys(entity.configValidation().secretSetting(field), leaf) + " of '" + entryPath + "' in file '"
                                + entity.configFilePath + "' reach inside an entry that is not a map; name the entry itself"));
            }
            Object mine = entity.configSettings().plainValue(field, true);
            leaf = spelledLeaf(field, leaf, mine);
            List<String> path = new ArrayList<>(entity.configSettings().keys(field)); path.addAll(leaf);
            ModuleChange change = new ModuleChange(field, leaf, path, mine, entity.acknowledgedRaw.get(field));
            change.presence = required;
            writeOperatorChanges(Collections.singletonList(change));
        }
    }

    /**
     * The keys of an operator's map-entry write, spelled as the module's map and the file spell them (#673, case 52). At
     * a map level declared with a non-text key type ({@code Integer}, {@code Long}, {@code Boolean}, ...), a key the
     * module's plain map there does not hold as given is read through that key type and replaced by the one key of the
     * module's map that reads back to the same key, else by the one such key of the value last read from the file, so
     * {@code "1"} reaches the entry the file spells {@code '01'}. Text that does not convert, or that no key reads back
     * to, is kept as given; levels keyed by {@code String} or {@code Object} are not changed.
     *
     * @throws ConfigWriteRefusedException if several keys at one level read back to the same key; nothing is written
     */
    private List<String> spelledLeaf(Field field, List<String> leaf, Object mine) throws ConfigWriteRefusedException {
        AbstractConfigEntity.RawEntry read = entity.acknowledgedRaw.get(field);
        Object moduleLevel = mine;
        Object fileLevel = read == null || !read.present ? null : read.value;
        Type type = entity.configSettings().declaredType(field);
        List<String> spelled = new ArrayList<>(leaf.size());
        for (String key : leaf) {
            String text = key;
            Type keyType = ConversionTypes.argument(type, Map.class, 0);
            boolean held = moduleLevel instanceof Map && ((Map<?, ?>) moduleLevel).containsKey(key);
            if (!held && GenericConverters.bindsKeyText(keyType)) {
                text = spelledKey(field, spelled, key, keyType, moduleLevel, fileLevel);
            }
            spelled.add(text);
            moduleLevel = moduleLevel instanceof Map ? ((Map<?, ?>) moduleLevel).get(text) : null;
            fileLevel = fileLevel instanceof Map ? ((Map<?, ?>) fileLevel).get(text) : null;
            type = ConfigEntitySettings.mapValueType(type);
        }
        return spelled;
    }

    /** One key of {@link #spelledLeaf}: {@code above} holds the keys already resolved, outermost first. */
    private String spelledKey(Field field, List<String> above, String key, Type keyType, Object moduleLevel, Object fileLevel)
            throws ConfigWriteRefusedException {
        List<String> location = new ArrayList<>(entity.configSettings().keys(field)); location.addAll(above); location.add(key);
        Object typed = readKey(key, keyType, location);
        if (typed == null) { return key; }
        List<String> matches = keysReadingBack(moduleLevel, typed, keyType, location);
        if (matches.isEmpty()) { matches = keysReadingBack(fileLevel, typed, keyType, location); }
        if (several(matches)) {
            List<String> leaf = new ArrayList<>(above); leaf.add(matches.get(0));
            throw refused(severalSpellingsReason(field, Collections.singletonList(leaf)));
        }
        return matches.isEmpty() ? key : matches.get(0);
    }

    /** The keys of {@code level}, when it is a map, that read back through {@code keyType} to {@code typed}, in map order. */
    private List<String> keysReadingBack(Object level, Object typed, Type keyType, List<String> location) {
        List<String> found = new ArrayList<>();
        if (!(level instanceof Map)) { return found; }
        for (Object candidate : ((Map<?, ?>) level).keySet()) {
            String text = String.valueOf(candidate);
            if (typed.equals(readKey(text, keyType, location))) { found.add(text); }
        }
        return found;
    }

    /**
     * {@code text} read as a map key of {@code keyType} on the loader's read path, or {@code null} when it does not
     * convert. A probe: nothing is logged or recorded.
     */
    private Object readKey(String text, Type keyType, List<String> location) {
        try {
            ConversionResult<Object> key = entity.configSettings().registry().fromPlainResult(text, keyType, entity.configFilePath, location);
            return key.failures().isEmpty() ? key.value() : null;
        } catch (ConversionException | RuntimeException unusable) {
            return null;
        }
    }

    private static boolean several(List<?> values) { return values.size() > 1; }

    /**
     * The refusal text for typed map keys the file writes in several spellings, such as {@code 1:} and {@code '01':}
     * (#673, case 52): the setting and each key (its first spelling) through {@link ConfigEntityValidation#describeKey}, never a value or the
     * other spellings.
     */
    private String severalSpellingsReason(Field field, List<List<String>> leaves) {
        List<String> named = new ArrayList<>(leaves.size());
        for (List<String> leaf : leaves) { named.add(entity.configValidation().describeKey(field, leaf)); }
        return "setting " + entity.configValidation().describeKey(field, Collections.<String>emptyList()) + " holds the map key "
                + String.join(", ", named) + " in several spellings; delete all but one of them, then reload";
    }

    /**
     * Every typed map key that {@code read} holds for {@code field} in several spellings, relative to the setting and
     * ending in its first spelling in file order (#673, case 52). Decided from the file's keys alone through the
     * converter's file-key ambiguity scan - the same key index the writer binds keys with - so a key the module removed
     * or never held still counts.
     */
    private List<List<String>> severalSpellings(ConfigDocument read, Field field) {
        List<String> location = entity.configSettings().keysIn(read, field);
        if (!read.contains(location)) { return Collections.emptyList(); }
        List<List<String>> leaves = new ArrayList<>();
        int setting = entity.configSettings().keys(field).size();
        for (List<String> path : entity.configSettings().registry().ambiguousFileKeys(entity.configSettings().declaredType(field), read.get(location), entity.configFilePath, entity.configSettings().keys(field))) {
            leaves.add(new ArrayList<>(path.subList(setting, path.size())));
        }
        return leaves;
    }

    /** An operator write of a setting whose typed map keys {@code read} holds in several spellings is refused. */
    private void refuseSeveralSpellings(ConfigDocument read, Field field) throws ConfigWriteRefusedException {
        List<List<String>> ambiguous = severalSpellings(read, field);
        if (!ambiguous.isEmpty()) { throw refused(severalSpellingsReason(field, ambiguous)); }
    }

    /**
     * The save rule for a setting whose typed map keys {@code read} holds in several spellings: none of its changed
     * {@code leaves} is written, and one warning names them with the reason, never a value.
     *
     * @return whether the setting was reported and must not be written
     */
    private boolean reportedSeveralSpellings(ConfigDocument read, Field field, List<List<String>> leaves) {
        List<List<String>> ambiguous = severalSpellings(read, field);
        if (ambiguous.isEmpty()) { return false; }
        List<String> named = new ArrayList<>(leaves.size());
        for (List<String> leaf : leaves) { named.add(entity.configValidation().describeKey(field, leaf)); }
        warnNotWritten(named, severalSpellingsReason(field, ambiguous));
        return true;
    }

    private void requireOperatorWriteThread(String operation) {
        if (entity.configOwner == null) { throw entity.configValidation().uninitialized(operation); }
        if (!configThreadAllowed.test(entity.configOwner, operation + " " + entity.configFilePath)) {
            throw new IllegalStateException(ConfigEntityValidation.configDiagnostic(ErrorCode.CONFIG_OPERATION_WRONG_THREAD,
                    "Configuration " + operation + " of file '" + entity.configFilePath + "' requires the server thread"));
        }
    }

    /** The field declared at {@code entryPath} ({@link ConfigEntry#path()}, or the field name for an empty path). */
    private Field declaredEntry(String entryPath) {
        for (Field field : entity.configSettings().configEntryFields()) {
            if (entity.configSettings().fieldPath(field).equals(entryPath)) { return field; }
        }
        throw new IllegalArgumentException(ConfigEntityValidation.configDiagnostic(ErrorCode.CONFIG_ENTRY_UNDECLARED,
                "'" + entryPath + "' is not a declared configuration entry of file '" + entity.configFilePath + "'"));
    }

    /**
     * Writes an operator's explicit changes through the configuration write gate - the module's value at each change's
     * path, whatever the file holds there now (the operator's consent), each owned as a whole key - against one read
     * of the file, and advances the baseline and the last-read entry of exactly those paths. A refusal throws
     * {@link ConfigWriteRefusedException}; nothing is acknowledged then.
     */
    void writeOperatorChanges(List<ModuleChange> changes) throws IOException {
        if (changes.isEmpty()) { return; }
        OperatorFileWriter.Staged staged = stageOperatorChanges(changes);
        OperatorFileWriter.Result result;
        try { result = staged.commit(); }
        catch (IOException failure) { noteFailedWrite(failure); throw failure; }
        if (!result.applied()) { throw refused(result.reason()); }
        acknowledgeWritten(result.readFingerprint(), result.fingerprint(), result.document(), changes);
    }

    /**
     * Prepares an operator's explicit changes for the configuration write gate and stages the verified file (see
     * {@link #writeOperatorChanges}); a write the gate settles as refused, or a file that cannot be read or parsed,
     * throws {@link ConfigWriteRefusedException} here, before anything is staged.
     */
    @SuppressWarnings("PMD.NPathComplexity") // Each precondition refuses with its own reason before anything is staged.
    OperatorFileWriter.Staged stageOperatorChanges(List<ModuleChange> changes) throws IOException {
        Path target = entity.configOwner.configFile(entity.configFilePath).toPath();
        if (entity.lastLoadUnparseable) {
            throw refused("the file could not be read or parsed when it was last loaded; reload a valid file first");
        }
        if (entity.fileNotRestored) { throw refused(NOT_RESTORED); }
        ConfigLoadResult loaded = ConfigDocument.load(target);
        if (entity.protectFailedLoad(loaded)) { throw refused("the file cannot be read or parsed"); }
        ConfigDocument read = loaded.state() == ConfigLoadResult.State.LOADED ? loaded.document() : ConfigDocument.empty();
        for (ModuleChange change : changes) {
            // Written on the line the file holds the setting on - a flat dotted key stays flat - and refused when the file
            // now holds it twice, since writing one form would leave the other (#612).
            String duplicate = entity.configSettings().duplicateSetting(read, change.field);
            if (duplicate != null) {
                throw refused("setting " + duplicate + " is written in at least two forms. Keep one form, then reload");
            }
            refuseSeveralSpellings(read, change.field);
            if (change.present && read.readings(entity.configSettings().fieldPath(change.field)).isEmpty() && entity.configSettings().insertKeysIn(read, change.field) == null) {
                // Inserted below the section the file holds, never into a second form of it (#614). Only a change that
                // writes a value inserts; removing from a setting the file no longer holds writes nothing (Codex run 1).
                throw refused("setting '" + entity.configSettings().fieldPath(change.field) + "' cannot be inserted: " + entity.configSettings().unplacedReason(read, change.field)
                        + "; delete one of the forms, then reload");
            }
            change.relocate(entity.configSettings().keysIn(read, change.field));
        }
        for (ModuleChange change : changes) {
            // A field edited inside a composite value is written as the whole value built from what was last read: only
            // while the file still holds exactly that value - observed on the read the gate verifies against - never
            // rebuilt over an edit made since (17-65 route change after review round 3, R3-01).
            if (change.required != null && !change.holds(read.contains(change.path), read.get(change.path),
                    change.required.present, change.required.value)) {
                throw refused(entity.configValidation().describeKey(change.field, change.leaf) + ": the file changed since it was read; reload first");
            }
        }
        for (ModuleChange change : changes) {
            // An operator's map-entry write under a presence condition (#623), decided on this read: the gate below
            // verifies the edit against exactly these bytes, and checks them again immediately before it replaces the file.
            if (change.presence != null
                    && read.contains(change.path) != (change.presence == EntryPresence.MUST_BE_PRESENT)) {
                throw presenceRefused(change);
            }
        }
        List<Field> inserted = new ArrayList<>();
        for (ModuleChange change : changes) {
            if (change.leaf.isEmpty() && !read.contains(change.path)) { inserted.add(change.field); }
        }
        OperatorFileWriter.Staged staged = OperatorFileWriter.stage(target, saveOwnership(changes, read), ConfigEntityLoading.expectedBase(loaded),
                candidate -> {
                    apply(candidate, changes);
                    for (Field field : inserted) { entity.configComments().addEntryComment(candidate, field); }
                });
        if (!staged.isPending() && !staged.settledResult().applied()) { throw refused(staged.settledResult().reason()); }
        return staged;
    }

    ConfigWriteRefusedException refused(String reason) {
        return new ConfigWriteRefusedException(entity.configOwner.configFile(entity.configFilePath).getAbsolutePath(), reason);
    }

    /** The refusal of a map-entry write whose presence condition did not hold: logged at FINE only, the caller reports it (#623). */
    private ConfigEntryPresenceException presenceRefused(ModuleChange change) {
        String reason = entity.configValidation().describeKey(change.field, change.leaf) + (change.presence == EntryPresence.MUST_BE_ABSENT
                ? " is already in the file, so it was not created" : " is not in the file, so it was not written");
        String file = entity.configOwner.configFile(entity.configFilePath).getAbsolutePath();
        logger.fine("Configuration file " + file + " was not written: " + reason);
        return new ConfigEntryPresenceException(file, reason, change.presence);
    }

    /**
     * A panel edit's changes: each touched setting as a whole, or - for a map setting edited leaf by leaf - each touched
     * leaf, at the value the edit applied. The operator named exactly these in the panel (maintainer decision of
     * 2026-10-04: write exactly the item the operator explicitly asked to change).
     */
    List<ModuleChange> panelChanges(List<Field> touched, Map<Field, List<List<String>>> leaves) {
        List<ModuleChange> changes = new ArrayList<>();
        for (Field field : touched) {
            Object mine = entity.configSettings().plainValue(field, true);
            AbstractConfigEntity.RawEntry read = entity.acknowledgedRaw.get(field);
            Map<List<String>, AbstractConfigEntity.RawEntry> required = entity.compositeReads.get(field);
            Map<List<String>, Object> wholes = entity.compositeWrites.get(field);
            List<List<String>> fieldLeaves = leaves.get(field);
            if (fieldLeaves == null) {
                ModuleChange change = new ModuleChange(field, Collections.<String>emptyList(), entity.configSettings().keys(field), mine, read);
                change.required = required == null ? null : required.get(Collections.<String>emptyList());
                if (change.required != null && wholes != null && wholes.containsKey(Collections.<String>emptyList())) {
                    change.writeWhole(wholes.get(Collections.<String>emptyList()));
                }
                changes.add(change);
                continue;
            }
            for (List<String> leaf : fieldLeaves) {
                List<String> path = new ArrayList<>(entity.configSettings().keys(field)); path.addAll(leaf);
                ModuleChange change = new ModuleChange(field, leaf, path, mine, read);
                change.required = required == null ? null : required.get(leaf);
                if (change.required != null && wholes != null && wholes.containsKey(leaf)) {
                    change.writeWhole(wholes.get(leaf));
                }
                changes.add(change);
            }
        }
        entity.compositeReads.clear();
        entity.compositeWrites.clear();
        return changes;
    }

    /** @param reason why nothing was written, or {@code null} for the save rule's "not the value made from" */
    private void warnNotWritten(List<String> keys, String reason) {
        // Values are deliberately omitted: any key may hold a credential.
        refusalLogger.get().log(Level.WARNING, ConfigEntityValidation.configDiagnostic(ErrorCode.CONFIG_MODULE_CHANGE_CONFLICT,
                "Configuration file '" + entity.configOwner.configFile(entity.configFilePath).getAbsolutePath()
                        + "': the " + entity.configOwner.kindLabel() + "'s changes to " + String.join(", ", keys) + " were not written, because "
                        + (reason == null ? "the file does not hold the value they were made from there (edited, deleted or"
                                + " unusable since it was read)" : reason)
                        + ". The file keeps its text; the " + entity.configOwner.kindLabel() + "'s values stay in memory."));
    }

    /**
     * Records that a write to this file could not be put back after it failed part-way (#622), so the file is treated as
     * changed since it was read until a load reads it again; any other failure left the file holding its previous bytes.
     */
    void noteFailedWrite(IOException failure) {
        if (failure instanceof AtomicConfigWriter.RestoreFailedException) { entity.fileNotRestored = true; }
    }
}
