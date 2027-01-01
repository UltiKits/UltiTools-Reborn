package com.ultikits.ultitools.abstracts;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.jetbrains.annotations.ApiStatus;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.config.ConfigEntryPresenceException;
import com.ultikits.ultitools.config.ConfigOwner;
import com.ultikits.ultitools.config.ConfigProblems;
import com.ultikits.ultitools.config.ConfigWriteRefusedException;
import com.ultikits.ultitools.config.EntryPresence;
import com.ultikits.ultitools.config.convert.ConverterRegistry;
import com.ultikits.ultitools.config.document.ConfigDocument;
import com.ultikits.ultitools.config.document.ConfigLoadResult;
import com.ultikits.ultitools.config.document.OperatorFileWriter;
import com.ultikits.ultitools.config.document.OwnedPaths;
import com.ultikits.ultitools.config.document.PlainData;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.annotations.config.NotEmpty;
import com.ultikits.ultitools.annotations.config.Pattern;
import com.ultikits.ultitools.annotations.config.Range;
import com.ultikits.ultitools.annotations.config.Size;
import com.ultikits.ultitools.exceptions.ConfigurationException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.interfaces.ConfigChangeListener;
import com.ultikits.ultitools.manager.ConfigManager;
import com.ultikits.ultitools.utils.ReflectionUtil;

import lombok.AccessLevel;
import lombok.Getter;

/**
 * A module configuration bound through the converter registry and a comment-preserving document.
 * All framework operations run under the entity monitor; module field setters remain unsynchronized.
 * Constructors must be cheap and side-effect-free: validation constructs one throwaway instance to
 * prove the existing String/no-arg construction contract. Snapshot checks never construct entities.
 * The persisted raw document and the ordered effective field baseline are separate: partial panel
 * writes must not acknowledge unrelated unsaved code edits. Missing reload keys retain live fields,
 * but their baseline remains the initial declared default.
 */
@SuppressWarnings("PMD.AvoidAccessibilityAlteration") // Config binder writes/reads private @ConfigEntry fields
@Getter
public abstract class AbstractConfigEntity {

    private static final Logger LOGGER = Logger.getLogger(AbstractConfigEntity.class.getName());

    /** Load problems of one file a reload report names before the rest are counted. */
    private static final int LOAD_WARNINGS_REPORTED = 10;

    final String configFilePath;
    private final List<ConfigChangeListener> changeListeners = new CopyOnWriteArrayList<>();
    @Getter(AccessLevel.NONE)
    ConfigOwner configOwner;
    @Getter(AccessLevel.NONE)
    ConfigDocument document;
    @Getter(AccessLevel.NONE)
    ConfigDocument loadingDocument;
    @Getter(AccessLevel.NONE)
    Map<String, Object> lastLoadedPresence;
    @Getter(AccessLevel.NONE)
    final Map<Field, RawEntry> acknowledgedRaw = new LinkedHashMap<>();

    @Getter(AccessLevel.NONE)
    final Map<Field, Object> declaredDefaults = new LinkedHashMap<>();
    /**
     * The declared default's own size per field, measured on the Java value when the defaults are captured (0 for an
     * empty or null container, -1 for a value {@code @Size} does not count): a converter may give the
     * default another plain shape, such as a set written as one {@code joined:} entry (PR #632 local Codex run 1).
     */
    @Getter(AccessLevel.NONE)
    final Map<Field, Integer> declaredDefaultLengths = new LinkedHashMap<>();
    @Getter(AccessLevel.NONE)
    Map<Field, Object> savedSnapshot;
    @Getter(AccessLevel.NONE)
    String savedFileFingerprint;
    @Getter(AccessLevel.NONE)
    boolean lastLoadUnparseable;
    /** Why {@link #lastLoadUnparseable} protects the file: its initialization write failed, although it was read. */
    @Getter(AccessLevel.NONE)
    boolean initializationWriteFailed;
    /** The settings as they were when {@link #save()} last named changes it cannot write; {@code null} if none are pending (#2410). */
    @Getter(AccessLevel.NONE)
    Map<Field, Object> reportedUnsaved;
    @Getter(AccessLevel.NONE)
    private volatile boolean lastInitIncomplete;
    @Getter(AccessLevel.NONE)
    boolean defaultsCaptured;
    /** Set only while a reload validates the values it read, for the refusal's wording (#595). */
    @Getter(AccessLevel.NONE)
    boolean validatingReload;
    /** Scoped to edit validation under the entity monitor; never changes load/reload outcomes. */
    @Getter(AccessLevel.NONE)
    boolean validatingEdit;
    @Getter(AccessLevel.NONE)
    boolean deferInitialization;
    @Getter(AccessLevel.NONE)
    PendingInitialization pendingInitialization;
    /** Whether the last load's comment-only write was refused or failed (it has logged its one warning). */
    @Getter(AccessLevel.NONE)
    boolean commentWriteNotAppliedAtLoad;
    /**
     * Whether a write to this file failed part-way and the file could not be put back from its framework backup (#622):
     * it may hold part of that write, so the entity treats it as changed since it was read and writes nothing to it until
     * a load reads it again. Deliberately not part of {@link PanelCheckpoint}: rolling an entity's state back never
     * forgets that its file is in an unknown state.
     */
    @Getter(AccessLevel.NONE)
    boolean fileNotRestored;

    /** What the last load or reload warned about while it kept running, for the reload report; at most one load's worth. */
    @Getter(AccessLevel.NONE)
    final List<String> loadWarnings = new ArrayList<>();

    /**
     * The settings whose value in the file is invalid while the declared default stands in for it (#1855). The running
     * value was never the file's, so no operator write may put it there; the next load that reads a valid value, or a
     * panel edit that writes one, ends it.
     */
    @Getter(AccessLevel.NONE)
    final Set<Field> invalidInFile = new LinkedHashSet<>();

    /**
     * The entries of each setting that the last load left out because it could not read them, as whole keys (#2094). The
     * file still holds them and the running value does not, so writing that value would delete them. Kept from the load and
     * never found again by reading the value once more: an entry whose world has loaded since would then read, although the
     * running value still lacks it. A load, or a write that replaces the entry, ends it.
     */
    @Getter(AccessLevel.NONE)
    final Map<Field, List<List<String>>> unreadEntries = new LinkedHashMap<>();

    /** Where the file holds each record the load in progress built, by identity; empty at any other time (#1852). */
    @Getter(AccessLevel.NONE)
    final Map<Object, List<String>> recordLocations = new java.util.IdentityHashMap<>();

    /** The {@link #check} warnings of the panel edit being applied, logged only once that edit takes effect. */
    @Getter(AccessLevel.NONE)
    List<String> editWarnings = List.of();

    @Getter(AccessLevel.NONE)
    final Set<String> warnedCommentKeys = ConcurrentHashMap.newKeySet();

    /**
     * The composite values a panel edit is about to rewrite whole, as last read, per setting and unit; set by
     * {@code applyAndValidate} and consumed by {@code panelChanges} under the entity monitor (route change, R3-01).
     */
    @Getter(AccessLevel.NONE)
    final Map<Field, Map<List<String>, RawEntry>> compositeReads = new LinkedHashMap<>();

    /**
     * The whole composite values a panel edit writes, per setting and unit: the value as last read with only the edited
     * fields changed, so every untouched field keeps the bytes the operator wrote (#609, 17-65 round 4 R4-I2); set by
     * {@code applyAndValidate} and consumed by {@code panelChanges} under the entity monitor, like {@link #compositeReads}.
     */
    @Getter(AccessLevel.NONE)
    final Map<Field, Map<List<String>, Object>> compositeWrites = new LinkedHashMap<>();

    /**
     * The value ranges a config binding (#531) imposes on this entity's keys, by {@code @ConfigEntry}
     * path, then by rule text. A panel write ({@link #updateProperties}, {@link
     * #validateProposedProperties}) is refused when it sets a bound key outside its range, the same
     * way as a {@code @Range} violation. {@link #init} and {@link #reload()} do not consult this:
     * the binding step handles an invalid value there (it refuses the module at load and keeps the
     * running value on reload).
     */
    @Getter(AccessLevel.NONE)
    final Map<String, Map<String, Predicate<Long>>> bindingRanges = new ConcurrentHashMap<>();

    final ConfigEntityWrites configWrites() {
        return new ConfigEntityWrites(this, ConfigManager::readStartupConfig, ConfigManager::writeStartupConfig,
                ConfigManager::permitsConfigThreadForOwner, LOGGER, AbstractConfigEntity::writeRefusalLogger);
    }

    final ConfigEntitySettings configSettings() {
        return new ConfigEntitySettings(this, ConverterRegistry::forOwner, LOGGER);
    }

    final ConfigEntityLoading configLoading() {
        return new ConfigEntityLoading(this, ConfigManager::readStartupConfig, ConfigManager::writeStartupConfig, LOGGER);
    }

    final ConfigEntityComments configComments() {
        return new ConfigEntityComments(this, ConfigManager::writeStartupConfig, ConfigManager::permitsConfigThreadForOwner, LOGGER);
    }

    final ConfigEntityPanel configPanel() { return new ConfigEntityPanel(this); }
    final ConfigEntityValidation configValidation() { return new ConfigEntityValidation(this, LOGGER); }

    private static Logger writeRefusalLogger() {
        UltiTools instance = UltiTools.getInstance();
        return instance == null ? LOGGER : instance.getLogger();
    }

    @FunctionalInterface
    interface StartupConfigWriter {
        OperatorFileWriter.Result write(ConfigOwner owner, Path file, OwnedPaths owned, String expected,
                Consumer<ConfigDocument> edit, Supplier<Consumer<IOException>> prepareFailureHandler) throws IOException;
    }

    /** A detached raw entry acknowledgment; absent and explicit null are different states. */
    static final class RawEntry {
        final boolean present;
        final Object value;

        RawEntry(ConfigDocument source, List<String> path) {
            this(source.contains(path), source.get(path));
        }

        RawEntry(boolean present, Object value) {
            this.present = present; this.value = PlainData.copy(value);
        }
    }

    /** A batch initialization write: what to insert, and the bytes it was read from (#602). */
    static final class PendingInitialization {
        private final ConfigDocument read;
        private final Map<Field, Object> baseline;
        private final Map<Field, Object> inserted;
        private final String expected;
        private final ConfigRenames renames;
        PendingInitialization(ConfigDocument read, Map<Field, Object> baseline, Map<Field, Object> inserted,
                String expected, ConfigRenames renames) {
            this.renames = renames;
            this.read = read; this.baseline = baseline; this.inserted = inserted; this.expected = expected;
        }
    }

    /**
     * Constructor for AbstractConfigEntity.
     *
     * @param configFilePath the path to the configuration file, for example: config/config.yml
     */
    public AbstractConfigEntity(String configFilePath) {
        this.configFilePath = configFilePath;
    }

    /**
     * Writes the settings this module changed in memory since the last load or save - and nothing else - through the
     * config write gate.
     * <p>
     * A setting is written only when all three hold: the module changed it since the last load or save; the file
     * still holds at that path exactly the value the framework last read or wrote there; and that value is the one
     * the module started from (it converts to the setting's value as last loaded or saved). A setting declared as a
     * {@link Map} is compared and written entry by entry, following the declared map types into nested maps: only the
     * entries the module added, changed or removed are set or removed. Any other value - a list, a
     * {@code ConfigurationSerializable} such as a Bukkit {@code Location}, the value of a typed map entry that is not
     * itself a map - is one value, written whole or not at all, so the file never holds a value mixed from the
     * module's and the operator's. Everything else in the file stays as it is: a save never inserts a key the file lacks, never
     * rewrites a comment and never removes a map entry the module did not remove. When nothing needs writing, the file
     * is not touched (bytes and modification time stay).
     * <p>
     * <b>Why it cannot overwrite operator content.</b> A value the operator edited on disk since it was read, a key
     * the operator deleted, a value the framework could not use ({@code interval: 3O0}, a list element {@code abc})
     * and a map entry left in the 6.2 split form ({@code o: {O: x}}) are never the value the module started from at
     * that path, so they are never written - whether or not the module changed that setting. The config write gate
     * ({@link OperatorFileWriter}) then verifies, after rendering, that every line outside the written settings is
     * byte-identical to the file as it is at write time, or writes nothing. A change that is not written stays in
     * memory, and one WARNING names the file and those keys, never a value (maintainer decision 2026-10-04, "what
     * code may write, by file type", which supersedes the earlier "a save warns and overwrites").
     * <p>
     * Use it for a change the operator asked for through the module, or for shipped text the module re-renders after
     * a language switch. A failed write leaves the effective baseline as it was, so the change is still unsaved.
     * <p>
     * Nothing is written, and nothing is thrown, while the file is protected because it could not be read, parsed or
     * written when it was last loaded, or while it uses YAML anchors. As of 7.18.0 a WARNING then names the file and the
     * changed settings. It is logged again only when a setting has changed since, so a repeated save adds no line.
     * The change stays in memory. The next successful reload takes the file's value if the first load had failed. In the
     * other cases it keeps the change, unless the file now holds another value for that setting.
     * {@link #changeAndSave(Map)} and the {@code saveOperator} methods throw instead.
     * <p>
     * During framework loading, a save on the loading host's own configuration joins its prepared batch on the
     * loading thread. It reaches disk only after binding validation; publication failures are logged at that time.
     *
     * @throws IOException if publishing the verified file fails; the file then holds the bytes it held before, put back
     *                     from its framework backup when an in-place write failed part-way, or - when even that fails -
     *                     one SEVERE names the file and the kept backup and later saves write nothing until a reload
     */
    public void save() throws IOException {
        synchronized (this) {
            if (lastLoadUnparseable) { configWrites().reportProtectedChanges(); return; }
            configWrites().saveModuleChanges();
        }
    }

    /**
     * Writes exactly the named settings, as the module holds them now, because the operator explicitly asked for that
     * change - a command such as {@code /setspawn}, which names the six {@code spawn.location.*} entries.
     * <p>
     * The operator's request is their consent to replace what the file holds at those settings: the module's value is
     * written there even when the operator also edited that key by hand since it was read (the command wins at the key
     * it names), and a named setting the file lacks is inserted with its comment. Nothing else is written - not another
     * setting, not even one the module changed and did not name - and no other key, value, comment or byte of the file
     * moves (maintainer decision of 2026-10-04, "what code may write, by file type": write exactly the item the
     * operator explicitly asked to change).
     * <p>
     * Naming a setting declared as a {@link Map} writes the whole map as the module holds it: every entry the operator
     * added or edited by hand in that map since it was read is replaced or dropped. For a command that changes one
     * entry - one rule, one warp - use {@link #saveOperatorMapEntry(String, String...)}, which writes only that entry.
     * <p>
     * <b>Why it cannot overwrite other operator content.</b> The write goes through the framework's configuration write
     * gate owning only the named settings' keys: after rendering, every line outside them must be byte-identical to the
     * file as it is at write time, or nothing is written. When the gate refuses - the file cannot be read or parsed,
     * uses anchors, aliases or merge keys, has a layout the write could not keep byte for byte outside the named keys,
     * or changed while the write was being prepared - this throws {@link ConfigWriteRefusedException} naming the reason;
     * the file keeps its bytes and the in-memory values stay as the module set them, still unsaved.
     * <p>
     * As of 7.10.0 it also refuses while a named setting runs on its declared default because the file holds an invalid
     * value ({@link com.ultikits.ultitools.annotations.config.OnViolation#USE_DEFAULT}): the module never read that
     * value, so writing would lose it. The operator corrects the file and reloads first.
     * <p>
     * As of 7.12.2 it also refuses while a named setting holds an entry in the file that the last load could not read, such
     * as a misspelled name or a location in a world that was not loaded: the running value lacks that entry, so writing
     * would delete it. The operator corrects the file, or loads the world, and reloads first.
     *
     * @param entryPaths the {@link ConfigEntry#path()} of each setting to write (the field name for an entry declared
     *                   without a path), at least one
     * @throws IllegalArgumentException     if no path is given, or a path is not a declared entry of this configuration;
     *                                      nothing is written
     * @throws IllegalStateException        if called before {@code init}, or off the server thread while a server runs
     * @throws ConfigWriteRefusedException  if the configuration write gate refused the write; nothing is written
     * @throws IOException                  if publishing the verified file fails; the file then holds the bytes it held
     *                                      before, put back from its framework backup when an in-place write failed
     *                                      part-way, or - when even that fails - one SEVERE names the file and the
     *                                      kept backup, and this configuration treats the file as changed since it
     *                                      was read: every later write is refused until a reload reads it again
     * @since 6.3.0
     */
    public final void saveOperatorChange(String... entryPaths) throws IOException {
        configWrites().saveOperatorChange(entryPaths);
    }

    /**
     * Writes exactly one entry of a map setting, as the module holds it now, because the operator explicitly asked for
     * that change - a command such as {@code /autoreply add}, which names one rule of {@code autoreply.rules}.
     * <p>
     * The entry is set to the module's value, inserted when the file lacks it; when the module's map no longer holds the
     * entry, the entry is removed from the file. The operator's request is their consent to replace what the file holds
     * at that entry. Every other entry - one the operator added or edited by hand since the file was read, a 6.2 split
     * entry - and every other key, value, comment and byte of the file stay (maintainer decision of 2026-10-04: write
     * exactly the item the operator explicitly asked to change). Each map key is one whole key: a rule named
     * {@code play.example} is the single key {@code play.example}.
     * <p>
     * <b>Why it cannot overwrite other operator content.</b> As {@link #saveOperatorChange(String...)}: the write owns
     * only that entry's key at the configuration write gate, which refuses any change to another byte of the file and
     * then throws {@link ConfigWriteRefusedException} naming the reason, leaving the file and the in-memory value as
     * they are. A map that is empty in the file ({@code {}}), or that the change empties, is owned as a whole, since its
     * key line changes with its first or last entry. As of 7.8.0, a nested write can also expand an empty map
     * when it creates every missing map down to the named key. No sibling from memory is included.
     * <p>
     * As of 7.10.0 it is also refused while the map runs on its declared default because the file holds an invalid one,
     * as {@link #saveOperatorChange(String...)} is.
     * <p>
     * As of 7.12.2 it is also refused while the named entry holds something in the file that the last load could not read,
     * for example one location in its list: writing or removing the entry would delete it. An entry that could not be read
     * itself can be replaced or removed, and an unread entry elsewhere in the map does not refuse the write.
     *
     * @param entryPath the {@link ConfigEntry#path()} of a setting declared as a {@link Map}
     * @param mapKeys   the keys from that map down to the entry, one whole key each; usually just the entry's key
     * @throws IllegalArgumentException     if {@code entryPath} is not a declared entry of this configuration, the
     *                                      setting is not declared as a map, no key is given, or the keys reach inside
     *                                      an entry that is not itself a declared map (a serializable such as a
     *                                      {@code Location}, or a list, is one value: name the entry itself); nothing
     *                                      is written
     * @throws IllegalStateException        if called before {@code init}, or off the server thread while a server runs
     * @throws ConfigWriteRefusedException  if the configuration write gate refused the write; nothing is written
     * @throws IOException                  if publishing the verified file fails; the file then holds the bytes it held
     *                                      before, put back from its framework backup when an in-place write failed
     *                                      part-way, or - when even that fails - one SEVERE names the file and the
     *                                      kept backup, and this configuration treats the file as changed since it
     *                                      was read: every later write is refused until a reload reads it again
     * @since 6.3.0
     */
    public final void saveOperatorMapEntry(String entryPath, String... mapKeys) throws IOException {
        configWrites().writeOperatorMapEntry(null, entryPath, mapKeys);
    }

    /**
     * Writes exactly one entry of a map setting, as {@link #saveOperatorMapEntry(String, String...)} does, but only when
     * the entry's presence in the file is what the operator's command assumes: {@link EntryPresence#MUST_BE_ABSENT} for a
     * command that creates the entry ({@code /autoreply add <name>}), {@link EntryPresence#MUST_BE_PRESENT} for one that
     * changes an existing entry ({@code /autoreply setkeyword <name>}). When the condition does not hold, nothing is
     * written and {@link ConfigEntryPresenceException} tells the caller which condition failed. A module then needs no
     * second read of the file to decide whether the command may write.
     * <p>
     * <b>What "present" means.</b> The entry is present when its whole key path exists in the file. The path is where the
     * framework reads the setting (its nested keys, or the flat dotted key the operator wrote), followed by
     * {@code mapKeys}, each one whole key. An entry holding {@code null} is present. An entry is absent when its key, or a
     * key above it, is missing, {@code null}, an empty map or not a map. A file that is missing, empty or holds only
     * comments holds no entry (see {@link EntryPresence}).
     * <p>
     * <b>Why it cannot overwrite other operator content.</b> As {@link #saveOperatorMapEntry(String, String...)}: the write
     * owns only that entry's key at the configuration write gate, which refuses any change to another byte of the file.
     * The condition adds no second read. It is decided on the same read of the file that the gate verifies the edit
     * against and that the gate checks again immediately before it replaces the file. An entry the operator added or
     * deleted by hand before that read is seen. An edit saved after it makes the gate refuse the write, because the file
     * changed. So {@code add} never replaces an entry the operator wrote, and {@code setkeyword} never writes back an
     * entry the operator deleted.
     * <p>
     * A failed condition logs at FINE only, because the caller reports it to the operator. Every other refusal is as for
     * the two-argument overload: one WARNING names the file and the keys, never a value.
     *
     * @param required  whether the entry must already be in the file, or must not be
     * @param entryPath the {@link ConfigEntry#path()} of a setting declared as a {@link Map}
     * @param mapKeys   the keys from that map down to the entry, one whole key each; usually just the entry's key
     * @throws IllegalArgumentException     if {@code required} is {@code null}, or for any reason the two-argument
     *                                      overload names; nothing is written
     * @throws IllegalStateException        if called before {@code init}, or off the server thread while a server runs
     * @throws ConfigEntryPresenceException if the entry's presence in the file is not {@code required}; nothing is written
     * @throws ConfigWriteRefusedException  if the configuration write gate refused the write; nothing is written
     * @throws IOException                  if publishing the verified file fails; the file then holds the bytes it held
     *                                      before, put back from its framework backup when an in-place write failed
     *                                      part-way, or - when even that fails - one SEVERE names the file and the
     *                                      kept backup, and this configuration treats the file as changed since it
     *                                      was read: every later write is refused until a reload reads it again
     * @since 6.3.0
     */
    public final void saveOperatorMapEntry(EntryPresence required, String entryPath, String... mapKeys) throws IOException {
        requirePresenceCondition(required, entryPath);
        configWrites().writeOperatorMapEntry(required, entryPath, mapKeys);
    }

    /**
     * Changes one setting and writes it, because the operator explicitly asked for that change: the setting takes
     * {@code value} only after the file was written. After any exception the configuration holds the same objects as
     * before the call, so the caller has nothing to put back:
     * <pre>{@code
     * try {
     *     config.changeAndSave("spawn.location", player.getLocation());
     * } catch (ConfigWriteRefusedException refused) {
     *     player.sendMessage("Spawn was not changed: " + refused.getReason());
     * }
     * }</pre>
     * As {@link #changeAndSave(Map)}, which documents the rules, for one setting.
     *
     * @param entryPath the {@link ConfigEntry#path()} of the setting (the field name for an entry declared without a path)
     * @param value     the new value, of the type the field is declared with
     * @throws IllegalArgumentException    as for {@link #changeAndSave(Map)}
     * @throws ConfigurationException      as for {@link #changeAndSave(Map)}
     * @throws IllegalStateException       as for {@link #changeAndSave(Map)}
     * @throws ConfigWriteRefusedException as for {@link #changeAndSave(Map)}
     * @throws IOException                 as for {@link #changeAndSave(Map)}
     * @since 7.10.0
     */
    public void changeAndSave(String entryPath, Object value) throws IOException {
        // Not Map.of: a setting may be changed to null.
        configWrites().changeAndSave(Collections.singletonMap(entryPath, value));
    }

    /**
     * Changes several settings together and writes them in one write, because the operator explicitly asked for that
     * change. Either the file and this configuration both take all the values, or neither takes any.
     * <p>
     * The values are checked against the declared types and the {@code @Range}/{@code @NotEmpty}/{@code @Size}/
     * {@code @Pattern} constraints, by this configuration's own {@link #check} against the other running values, and then
     * written as {@link #saveOperatorChange(String...)} writes named settings: they replace what the file holds there, and
     * nothing else in the file changes. The fields are set only after the write. As with a panel edit, change listeners
     * are not called.
     * <p>
     * <b>When the change is refused.</b> It throws {@link ConfigWriteRefusedException}, and neither the file nor this
     * configuration changes, in these cases:
     * <ul>
     *   <li>the declared default stands in for an invalid value of a named setting in the file, or that setting holds an
     *       entry in the file that the last load could not read, such as a misspelled name or a location in a world that
     *       was not loaded: writing would lose what the operator wrote. The operator corrects the file and reloads
     *       first</li>
     *   <li>the class overrides {@link #check} and the file differs from what was last read: reload first, because the
     *       check would compare the change with values the file no longer holds</li>
     *   <li>the write gate refuses, as {@link #saveOperatorChange(String...)} documents</li>
     * </ul>
     * If {@link #check} itself refuses the values, that is a {@link ConfigurationException}. Its warnings are logged once
     * the file is written.
     * <p>
     * <b>Pass a new value, not the held one changed.</b> The objects passed become the configuration's values, so do not
     * change them afterwards. To change a list or map, change a copy of it, including any element you change, and pass the
     * copy. The object the configuration already holds is refused when it was changed in place, because its earlier
     * content is lost. For one entry of a map, use {@link #putOperatorEntry(String, String, Object)}, which also keeps
     * entries the operator added by hand.
     * <p>
     * <b>Overridden {@link #validateFields()}.</b> When it replaces the value of a setting named here, the replacement is
     * written and taken over. What it assigns to other settings is put back.
     * <p>
     * <b>Other threads.</b> A list or map another thread is reading is never modified; it is replaced. Fields are not
     * synchronized: another thread that reads a changed setting during the call can briefly see the new value while it is
     * being checked, also when the change is then refused. The file is never read or written during that time.
     *
     * @param values the new value of each setting by {@link ConfigEntry#path()} (the field name for an entry declared
     *               without a path), at least one
     * @throws IllegalArgumentException     if no setting is given, a path is not a declared entry of this configuration,
     *                                      a value does not fit the declared type, or a value is the held object changed
     *                                      in place; nothing changed
     * @throws ConfigurationException       if the values violate a validation constraint, {@link #check} refuses them, or
     *                                      they cannot be converted; nothing changed
     * @throws IllegalStateException        if called before {@code init}, or off the server thread while a server runs
     * @throws ConfigWriteRefusedException  in the cases listed above; nothing changed
     * @throws IOException                  if publishing the verified file fails; this configuration is unchanged, and the
     *                                      file is as {@link #saveOperatorChange(String...)} documents
     * @since 7.10.0
     */
    public void changeAndSave(Map<String, ?> values) throws IOException {
        configWrites().changeAndSave(values);
    }

    /**
     * Adds or replaces one entry of a map setting and writes exactly that entry, because the operator explicitly asked
     * for that change. The entry is in this configuration's map only after the file was written; after any exception the
     * configuration holds the same map, with the same entries, as before the call.
     * <p>
     * The entry is written as {@link #saveOperatorMapEntry(String, String...)} writes it: other entries, also those the
     * operator added by hand since the file was read, stay. The map itself is not modified but replaced by a copy with
     * the entry, so a thread iterating over it is not disturbed. Read the map from the configuration each time instead of
     * keeping a reference to it. The rules of {@link #changeAndSave(Map)} for values, checks and other threads apply. An
     * entry of a map inside the map is written with {@link #saveOperatorMapEntry(String, String...)}.
     * <p>
     * It is refused in the cases {@link #changeAndSave(Map)} lists: while the map's declared default stands in for an
     * invalid map in the file, and while the file differs from what was last read if the class overrides {@link #check}.
     * Something in the file that the last load could not read refuses the write only if it lies inside the named entry,
     * for example in a list. An entry that could not be read itself can be replaced or removed.
     *
     * @param entryPath the {@link ConfigEntry#path()} of a setting declared as a {@link Map}
     * @param mapKey    the entry's key, one whole key as the file spells it; for a map with another key type than
     *                  {@code String}, the text that is read as that key
     * @param value     the entry's new value, of the declared value type and not {@code null}
     * @throws IllegalArgumentException     if {@code entryPath} is not a declared map setting, {@code mapKey} does not
     *                                      read as the declared key type, {@code value} does not fit the declared value
     *                                      type, or it is the held object changed in place; nothing changed
     * @throws ConfigurationException       as for {@link #changeAndSave(Map)}
     * @throws IllegalStateException        as for {@link #changeAndSave(Map)}
     * @throws ConfigWriteRefusedException  as for {@link #changeAndSave(Map)}
     * @throws IOException                  as for {@link #changeAndSave(Map)}
     * @since 7.10.0
     */
    public void putOperatorEntry(String entryPath, String mapKey, Object value) throws IOException {
        configWrites().putOperatorEntry(null, entryPath, mapKey, value);
    }

    /**
     * As {@link #putOperatorEntry(String, String, Object)}, but only when the entry's presence in the file is what the
     * operator's command assumes: {@link EntryPresence#MUST_BE_ABSENT} for a command that creates it,
     * {@link EntryPresence#MUST_BE_PRESENT} for one that changes it. Presence is decided as
     * {@link #saveOperatorMapEntry(EntryPresence, String, String...)} documents.
     *
     * @param entryPath as for {@link #putOperatorEntry(String, String, Object)}
     * @param mapKey    as for {@link #putOperatorEntry(String, String, Object)}
     * @param value     as for {@link #putOperatorEntry(String, String, Object)}
     * @param required  whether the entry must already be in the file, or must not be
     * @throws IllegalArgumentException     if {@code required} is {@code null}, or as for
     *                                      {@link #putOperatorEntry(String, String, Object)}; nothing changed
     * @throws ConfigurationException       as for {@link #changeAndSave(Map)}
     * @throws IllegalStateException        as for {@link #changeAndSave(Map)}
     * @throws ConfigEntryPresenceException if the entry's presence in the file is not {@code required}; nothing changed
     * @throws ConfigWriteRefusedException  as for {@link #changeAndSave(Map)}
     * @throws IOException                  as for {@link #changeAndSave(Map)}
     * @since 7.10.0
     */
    public void putOperatorEntry(String entryPath, String mapKey, Object value, EntryPresence required) throws IOException {
        requirePresenceCondition(required, entryPath);
        configWrites().putOperatorEntry(required, entryPath, mapKey, value);
    }

    /**
     * Removes one entry of a map setting from the file and then from this configuration, because the operator explicitly
     * asked for that change. As {@link #putOperatorEntry(String, String, Object)} otherwise: nothing else in the file
     * changes, the map is replaced by a copy without the entry, it is refused in the same cases, and after any exception
     * nothing changed here. An entry that neither the file nor the configuration holds is not an error.
     *
     * @param entryPath the {@link ConfigEntry#path()} of a setting declared as a {@link Map}
     * @param mapKey    as for {@link #putOperatorEntry(String, String, Object)}
     * @throws IllegalArgumentException     if {@code entryPath} is not a declared map setting, or {@code mapKey} does not
     *                                      read as the declared key type; nothing changed
     * @throws ConfigurationException       as for {@link #changeAndSave(Map)}
     * @throws IllegalStateException        as for {@link #changeAndSave(Map)}
     * @throws ConfigWriteRefusedException  as for {@link #changeAndSave(Map)}
     * @throws IOException                  as for {@link #changeAndSave(Map)}
     * @since 7.10.0
     */
    public void removeOperatorEntry(String entryPath, String mapKey) throws IOException {
        configWrites().removeOperatorEntry(entryPath, mapKey);
    }

    private void requirePresenceCondition(EntryPresence required, String entryPath) {
        if (required == null) {
            throw new IllegalArgumentException(ConfigEntityValidation.configDiagnostic(ErrorCode.CONFIG_MAP_ENTRY_INVALID,
                    "Map edit of key '" + entryPath + "' in file '" + configFilePath + "' lacks an entry presence "
                            + "precondition (EntryPresence.MUST_BE_PRESENT or EntryPresence.MUST_BE_ABSENT)"));
        }
    }

    /**
     * Whether serialized fields differ from their last bound/persisted effective values - module changes not yet saved.
     * Map iteration order is significant here; the storage equality used for no-op saves is not.
     * Nothing writes them at server stop: they are reported, by key, and dropped (maintainer decision 2026-10-04).
     * Protected files and uninitialized entities report {@code false}.
     * @return whether the entity holds module changes that were never saved
     * @since 6.3.0
     */
    @ApiStatus.Internal
    public final boolean isModifiedSinceSnapshot() {
        synchronized (this) {
            if (document == null || configOwner == null || lastLoadUnparseable) { return false; }
            if (savedSnapshot == null) { return true; }
            try { return !ConfigEntitySettings.orderedEquals(savedSnapshot, configSettings().currentPlain(configSettings().configEntryFields())); }
            catch (RuntimeException failure) {
                LOGGER.warning(configValidation().ownerLabel() + ": Cannot compare the state of " + configFilePath + "; treating it as changed");
                return true;
            }
        }
    }

    /** Names unsaved declared entries without exposing their values, for superseded-copy reporting.
     * @return changed entry paths
     */
    @ApiStatus.Internal
    public final List<String> unsavedEntryPaths() {
        synchronized (this) {
            List<String> paths = new ArrayList<>();
            for (Field field : configSettings().configEntryFields()) {
                if (savedSnapshot == null || !ConfigEntitySettings.orderedEquals(savedSnapshot.get(field), configSettings().plainValue(field))) {
                    paths.add(configSettings().fieldPath(field));
                }
            }
            return paths;
        }
    }

    /**
     * Reports presence in the last successfully loaded document, including explicit nulls and
     * undeclared keys. The path is read the way a declared setting path is (#612): split at its dots
     * as nested keys, or held as a flat dotted key such as {@code features.chat}, or any mix of the
     * two; the key is present when the file holds it in any of these forms. A file that could not be
     * read or parsed reports no presence. Since 7.10.0, a file that was read but whose missing keys or
     * comments could not be written at startup reports the keys it held when it was read.
     * Since 7.17.0 a declared setting also counts as present when loaded under a previous path.
     * @param path dotted configuration path
     * @return whether the last load contained the key
     * @since 6.3.0
     */
    public final boolean isPresentInFile(String path) {
        synchronized (this) {
            // A failed startup write protects the file too, but its content was read (#1907).
            if (lastLoadedPresence == null || lastLoadUnparseable && !initializationWriteFailed) { return false; }
            if (!ConfigDocument.readings(lastLoadedPresence, path).isEmpty()) { return true; }
            for (Field field : configSettings().configEntryFields()) {
                if (configSettings().fieldPath(field).equals(path)) {
                    return !ConfigRenames.oldKeys(field, path, name -> ConfigDocument.readings(lastLoadedPresence, name),
                            keys -> ConfigEntitySettings.mapLeaf(lastLoadedPresence, keys)).isEmpty();
                }
            }
            return false;
        }
    }

    /**
     * Whether this configuration's file is protected from writes: the last attempt to read it failed
     * (#510) - in practice, the file on disk holds invalid YAML - or its initialization write failed, which
     * {@link #isProtectedByFailedInitializationWrite()} tells apart. Nothing writes configuration at server
     * stop as of 6.3.0; the stop report names such a configuration once as left alone, instead of
     * listing unsaved keys, and no write path ever replaces a file the framework could not read.
     * <p>
     * Framework-internal: this method is called only by {@code ConfigManager}'s stop and unload report and is
     * {@code public} solely because {@code ConfigManager} lives in another package. Module code
     * should not call it.
     *
     * @return {@code true} if the last load of this configuration's file failed to parse or its
     *         initialization write failed, and no successful load has happened since
     * @since 6.3.0
     */
    @ApiStatus.Internal
    public final boolean isLastLoadUnparseable() {
        synchronized (this) {
            return lastLoadUnparseable;
        }
    }

    /**
     * Whether the file is protected because the missing keys or comments could not be written when it was loaded,
     * rather than because it could not be read or parsed (#1812).
     * <p>
     * Framework-internal, for {@code ConfigManager}'s stop and unload report, like {@link #isLastLoadUnparseable()}.
     *
     * @return {@code true} if the initialization write failed, and no successful load has happened since
     * @since 7.9.0
     */
    @ApiStatus.Internal
    public final boolean isProtectedByFailedInitializationWrite() {
        synchronized (this) {
            return lastLoadUnparseable && initializationWriteFailed;
        }
    }

    /** Stops every later write until a successful load, recording which of the two causes applies. */
    final void protectFile(boolean writeFailed) {
        lastLoadUnparseable = true;
        initializationWriteFailed = writeFailed;
    }

    /**
     * Whether the last {@link #init} did not complete, and no reload has succeeded since -- for example
     * because writing back a missing key threw an {@code IOException}, which {@code ConfigManager}
     * logs and continues past. The config-bound {@code @Scheduled}/{@code @CmdCD}/{@code @EnabledBy} step
     * (#531) does not apply values from such an entity: it refuses the module at load and keeps the
     * running value on reload.
     * <p>
     * Thread contract: the marker is set by {@code init} and read by the binding step on the main
     * server thread. An {@code init} or
     * {@link #reload()} run off the main thread is not synchronized with the binding step; confining
     * them to the main thread is tracked in UltiKits/UltiTools-Reborn#538.
     * <p>
     * Framework-internal: {@code public} solely because the binding step lives in another package.
     * Module code should not call it.
     *
     * @return {@code true} if the last {@code init} did not complete and no later reload succeeded
     * @since 6.3.0
     */
    @ApiStatus.Internal
    public final boolean isLastInitIncomplete() {
        return lastInitIncomplete;
    }

    /**
     * Records that {@code key} is bound by a config-bound {@code @Scheduled} or {@code @CmdCD}
     * (#531), so that a panel write setting it to a value {@code isValid} rejects is refused, naming
     * the key, the value and {@code rule}. The binding step calls this when it resolves the binding
     * at load. Recording the same rule twice for a key keeps one.
     * <p>
     * Framework-internal: {@code public} solely because the binding step lives in another package.
     * Module code should not call it.
     *
     * @param key     the {@code @ConfigEntry} path, or the field name when the path is empty
     * @param rule    the range, as a sentence, for the refusal message
     * @param isValid whether a value, in seconds ({@code null} for a {@code null} boxed field), is
     *                inside the range
     * @since 6.3.0
     */
    @ApiStatus.Internal
    public final void addBindingRange(String key, String rule, Predicate<Long> isValid) {
        bindingRanges.computeIfAbsent(key, k -> new ConcurrentHashMap<>()).put(rule, isValid);
    }

    /**
     * Whether the file on disk differs from the file as it was at the last snapshot point (#510) -
     * in practice, whether someone edited, replaced or removed it while the server was running. The
     * snapshot is the bytes this entity last bound or wrote itself, never a fresh read, so an
     * operator's edit stays visible here until the next load. It is also {@code true} while a write
     * to the file failed part-way and could not be put back from its framework backup (#622): the
     * file may then hold part of that write, so it is treated as changed since it was read until a
     * load reads it again.
     * <p>
     * Framework-internal: no production code calls it as of 6.3.0. Its former caller,
     * {@code ConfigManager#saveAll()}, no longer writes or compares anything (#510, #599); the
     * method is kept for the framework's own regression tests of the snapshot. It is {@code public}
     * only because that former caller lives in another package. Module code should not call it.
     *
     * @return {@code true} if the file's fingerprint changed since the last snapshot, or a write to
     *         it could not be put back; {@code false} if neither, or if no snapshot has been taken yet
     * @since 6.3.0
     */
    @ApiStatus.Internal
    public final boolean isFileModifiedSinceSnapshot() {
        synchronized (this) {
            if (fileNotRestored) {
                return true;
            }
            String fingerprint = savedFileFingerprint;
            if (fingerprint == null || configOwner == null) {
                return false;
            }
            String current;
            try {
                current = ConfigEntityLoading.fingerprintOf(configOwner.configFile(configFilePath));
            } catch (RuntimeException e) {
                current = "unreadable";
            }
            return !fingerprint.equals(current);
        }
    }

    /**
     * Initializes the configuration entity.
     * Each parsed, field-validated initialization read reports undeclared key/subtree roots at WARNING,
     * without values. This describes annotation ownership only: a manual module reader may still use
     * an undeclared key. The diagnostic writes nothing; existing gated default/comment writes are unchanged.
     * Reloads, saves and reads do not repeat it, but a new initialization does.
     *
     * @param ultiToolsPlugin the plugin instance
     * @throws IOException if an I/O error occurs
     */
    public final void init(UltiToolsPlugin ultiToolsPlugin) throws IOException {
        initForOwner(UltiToolsPlugin.configOwner(ultiToolsPlugin), false);
    }

    /** Framework manager bridge; binds without flushing initialization writes.
     * @param plugin owning module
     * @throws IOException on load failure
     */
    @ApiStatus.Internal
    public final void initForBatch(UltiToolsPlugin plugin) throws IOException {
        initForOwner(UltiToolsPlugin.configOwner(plugin), true);
    }

    /**
     * @return the owning module, or {@code null} for an uninitialized or non-module entity
     */
    public UltiToolsPlugin getUltiToolsPlugin() {
        return configOwner != null && configOwner.key() instanceof UltiToolsPlugin module ? module : null;
    }

    final boolean protectFailedLoad(ConfigLoadResult loaded) {
        String cause = ConfigEntityLoading.failedLoadCause(loaded);
        if (cause == null) { return false; }
        protectFile(false);
        LOGGER.severe(configValidation().ownerLabel() + ": Cannot load " + configFilePath + ": " + cause + "; file will not be overwritten");
        return true;
    }

    /** Binds the entity to its host, deferring initialization writes when part of a batch. */
    @ApiStatus.Internal
    public final void initForOwner(ConfigOwner owner, boolean deferred) throws IOException {
        initForOwner(owner, deferred, configLoading().renameLogger());
    }

    /** Directory registration groups rename notices. A file discovered on reload has no startup migration. */
    @ApiStatus.Internal
    public final void initForOwner(ConfigOwner owner, boolean deferred, BiConsumer<Level, String> startupRenames) throws IOException {
        if (!com.ultikits.ultitools.manager.ConfigManager.permitsConfigThreadForOwner(owner, "init " + configFilePath)) { return; }
        synchronized (this) {
            deferInitialization = deferred;
            lastInitIncomplete = true;
            this.configOwner = owner;
            configSettings().registry().checkEntityFieldsForOwner(getClass(), owner, configFilePath);
            configSettings().captureDefaults();
            configValidation().checkConstraintDeclarations();
            try { configLoading().load(true, startupRenames); }
            finally { deferInitialization = false; }
            lastInitIncomplete = false;
        }
        notifyChangeListeners();
    }

    /**
     * Rewrites this configuration's framework comment lines in the owning module's language as it is now (#594).
     * <p>
     * A reload reads the module's configurations before it rebuilds the module's language, so the comment pass of
     * that read resolved the tokens with the catalogue of the language the module ran with until then.
     * {@code UltiToolsPlugin}'s reload calls this, through {@code ConfigManager}, right after the rebuild and before
     * the module's own reload hook, so a {@code language} switch applied by {@code /ul reload} reaches the comments
     * too (maintainer decision 2026-10-04, "the framework only refreshes comments on reload").
     * <p>
     * <b>Why it cannot overwrite operator content.</b> If the bound comments need refreshing, it reads the file
     * afresh and hands the config write gate
     * ({@link OperatorFileWriter}) a comment-only write that owns just the comment lines the framework identifies
     * as its own above token-commented keys (#604), checked against the bytes of that fresh read: no value, no key
     * and no other comment line can change, so an operator's invalid value, a key
     * deleted to reset it, a hand-written note and an edit saved after the reload read the file all stay as typed,
     * and a file that changed again before publishing, uses anchors or has a layout the renderer would normalize is
     * refused with the gate's one warning. Nothing is attempted when the last load refused the file as unreadable
     * or unparseable (it is never written), while a first-start write is still pending, or when no framework
     * comment differs from the current language, nor when this reload's own load already attempted a comment write
     * that was refused or failed: that attempt logged the file's one warning for this reload, and the next reload
     * tries again (17-64 review round 1 R1-03). A refusal or a failure logs one warning and changes no save
     * state, so no later save follows from it (#603, #597 review F2); nothing is written at stop. Only when the fresh read
     * still held exactly the bytes this entity bound does the entity record what the gate wrote as its last read;
     * otherwise the operator's newer file stays a change on disk.
     * <p>
     * Framework-internal: {@code public} solely because {@code ConfigManager} lives in another package. Module
     * code should not call it.
     *
     * @since 6.3.0
     */
    @ApiStatus.Internal
    public final void refreshFrameworkComments() {
        configComments().refreshFrameworkComments();
    }

    /** Flushes only a validated manager batch's initialization write, through the config write gate and only
     * while the file still holds the bytes {@code initForBatch} read (#602).
     * @throws IOException when replacement fails; the entity is then protected until reload
     */
    @ApiStatus.Internal
    public final void flushInitializationWrite() throws IOException {
        synchronized (this) {
            PendingInitialization pending = pendingInitialization;
            pendingInitialization = null;
            if (pending == null || lastLoadUnparseable) { return; }
            OperatorFileWriter.Result result;
            try { result = configLoading().writeInitialization(pending.inserted, pending.expected, pending.read, pending.renames); }
            catch (IOException failure) {
                configLoading().initializationNotPublished(pending.read, pending.baseline, pending.expected, failure);
                throw failure;
            }
            catch (RuntimeException failure) {
                configLoading().warnGateFailure("insert the missing keys into", failure);
                configLoading().acknowledgeLoad(pending.read, pending.baseline, pending.expected);
                return;
            }
            // Not written (file changed since initForBatch, or refused): the defaults run in memory, the file stays,
            // and the entity records the bytes it bound - never the operator's newer file - as last read (#602).
            configLoading().acknowledgeLoad(result.applied() ? result.document() : pending.read, pending.baseline,
                    result.applied() ? result.fingerprint() : pending.expected);
        }
    }

    /** Clears an uncommitted initialization belonging to a refused manager batch. */
    @ApiStatus.Internal
    public final void discardInitializationWrite() {
        synchronized (this) {
            if (pendingInitialization == null) { return; }
            pendingInitialization = null;
            document = null;
            savedSnapshot = null;
            acknowledgedRaw.clear();
            savedFileFingerprint = null;
            lastLoadedPresence = new LinkedHashMap<>();
        }
    }

    /**
     * Updates the properties of the configuration entity.
     * <p>
     * The field traversal and path-derivation must match {@code init()} / {@code save()} /
     * {@code reload()} exactly, or a write can silently no-op: all four methods walk
     * {@code @ConfigEntry} fields, and this method previously diverged from them in two ways --
     * using {@code getDeclaredFields()} instead of {@link ReflectionUtil#getFields(Class)}
     * (missing inherited fields), and not normalizing an empty {@code path} to the field name.
     * The second divergence was the more hidden one: omitting {@code path} on
     * {@code @ConfigEntry} is a supported style, {@code init}/{@code save} read and write it by
     * field name, and {@link #toJsonObject()} also sends it to the panel by field name -- but
     * this method was looking for an empty-string key in the JSON, which never exists, so the
     * field was silently skipped while persistence still ran and the caller still
     * received success.
     * <p>
     * Since 6.3.0 a panel edit writes exactly the settings it touches - or, inside a map setting, exactly the touched
     * entries - through the framework's configuration write gate: the operator named them, so their values replace
     * what the file holds there, and every other key, value, comment and byte of the file stays as it is (maintainer
     * decision of 2026-10-04, "what code may write, by file type"). It cannot overwrite other operator content: the
     * gate owns only the touched keys and writes nothing unless every other line comes out byte-identical. When the
     * gate refuses (anchors, a layout it cannot keep, a file that cannot be read or parsed, or one that changed while
     * the write was prepared), this throws {@link ConfigWriteRefusedException} naming the reason and the entity is left
     * exactly as before the call.
     * <p>
     * Since 6.3.0 (SILENT-14, closing CR-01) this method validates the full post-update field
     * state - the same {@link #validateFields()} {@link #init(UltiToolsPlugin)}/{@link
     * #reload()} already use - before either document mutation or file persistence
     * runs. A violating value refuses with {@link ConfigurationException} instead of being
     * written: the operator's file is left byte-identical, and every field this call touched is
     * restored to the value it held before the call. Edit refusals name the declared configuration keys and
     * ask the operator to correct the proposal, not to restart the running module (#598). Thus memory never
     * disagrees with disk (D-01,
     * D-04). The entity keeps running after a refusal, so its in-memory state must not be left
     * holding a rejected value; {@link #reload()} follows the same all-or-nothing rule. The same
     * holds when the file replacement itself fails: every field and every piece of save
     * tracking is restored to its state before the call, and the {@code IOException} is rethrown.
     *
     * @param jsonObject the JSON object containing the new properties
     * @throws IOException            if an I/O error occurs, or the write gate refused the write
     *                                 ({@link ConfigWriteRefusedException}); the entity is then left as it was
     * @throws ConfigurationException with {@link com.ultikits.ultitools.exceptions.ErrorCode#CONFIG_VALIDATION_FAILED}
     *                                 if the post-update field state violates a {@code @Range}/
     *                                 {@code @NotEmpty}/{@code @Size}/{@code @Pattern} constraint
     *                                 - the file is not written and touched fields are restored
     */
    public void updateProperties(JsonObject jsonObject) throws IOException {
        synchronized (this) {
            PanelCheckpoint before = new PanelCheckpoint();
            boolean saved = false;
            try {
                List<Field> touchedFields = new ArrayList<>();
                Map<Field, List<List<String>>> leaves = configPanel().applyAndValidate(jsonObject, touchedFields, new ArrayList<>());
                List<String> warnings = editWarnings;
                configWrites().writeOperatorChanges(configWrites().panelChanges(touchedFields, leaves));
                saved = true;
                warnEdited(warnings);
            } finally {
                // A refusal or a failed file replacement leaves the entity exactly as before.
                if (!saved) { before.restore(); }
            }
        }
    }

    /** Prepares one panel entity without acknowledging or replacing its file: the touched settings or leaves are
     * verified and staged through the configuration write gate (see {@link #updateProperties}); the commit re-checks
     * the file's bytes immediately before its move.
     * @param properties proposed panel values
     * @return manager-owned write
     * @throws IOException if reading or staging fails, or the gate refused the write ({@link ConfigWriteRefusedException})
     */
    @ApiStatus.Internal
    public final PanelWrite preparePanelWrite(JsonObject properties) throws IOException {
        synchronized (this) {
            PanelCheckpoint before = new PanelCheckpoint();
            try {
                List<Field> touched = new ArrayList<>();
                Map<Field, List<List<String>>> leaves = configPanel().applyAndValidate(properties, touched, new ArrayList<>());
                List<ConfigEntityWrites.ModuleChange> changes = configWrites().panelChanges(touched, leaves);
                Path target = configOwner.configFile(configFilePath).toPath();
                OperatorFileWriter.Staged staged = changes.isEmpty() ? null : configWrites().stageOperatorChanges(changes);
                Map<Field, Object> bound = new LinkedHashMap<>();
                for (Field field : touched) { bound.put(field, ReflectionUtil.getFieldValue(this, field)); }
                before.restore();
                return new PanelWrite(before, changes, target, staged, bound, editWarnings);
            } catch (IOException | RuntimeException failure) {
                before.restore(); throw failure;
            }
        }
    }

    /** Complete entity state before a panel candidate or a reload attempt, including raw and effective acknowledgments. */
    private final class PanelCheckpoint {
        private final List<Field> fields = configSettings().configEntryFields();
        private final List<Object> values = new ArrayList<>();
        private final ConfigDocument oldDocument = document;
        private final Map<Field, Object> baseline = savedSnapshot == null ? null : new LinkedHashMap<>(savedSnapshot);
        private final Map<String, Object> presence = lastLoadedPresence;
        private final Map<Field, RawEntry> raw = new LinkedHashMap<>(acknowledgedRaw);
        private final String fingerprint = savedFileFingerprint;
        private final boolean protectedFile = lastLoadUnparseable;
        private final boolean writeFailed = initializationWriteFailed;
        private final boolean incomplete = lastInitIncomplete;
        private final boolean deferred = deferInitialization;
        private final PendingInitialization initialization = pendingInitialization;
        private final Set<String> warningKeys = new LinkedHashSet<>(warnedCommentKeys);
        private final Set<Field> invalid = new LinkedHashSet<>(invalidInFile);
        private final Map<Field, List<List<String>>> unread = new LinkedHashMap<>(unreadEntries);
        private PanelCheckpoint() {
            for (Field field : fields) { values.add(ReflectionUtil.getFieldValue(AbstractConfigEntity.this, field)); }
        }
        private void restore() {
            restoreFields(fields, values);
            document = oldDocument; savedSnapshot = baseline; lastLoadedPresence = presence;
            acknowledgedRaw.clear(); acknowledgedRaw.putAll(raw); savedFileFingerprint = fingerprint;
            lastLoadUnparseable = protectedFile; initializationWriteFailed = writeFailed; lastInitIncomplete = incomplete;
            deferInitialization = deferred; pendingInitialization = initialization;
            warnedCommentKeys.clear(); warnedCommentKeys.addAll(warningKeys);
            invalidInFile.clear(); invalidInFile.addAll(invalid);
            unreadEntries.clear(); unreadEntries.putAll(unread);
        }
    }

    /** Narrow manager coordination for one staged entity; not a module transaction API. */
    @ApiStatus.Internal
    public final class PanelWrite {
        private final PanelCheckpoint before;
        private final List<ConfigEntityWrites.ModuleChange> changes;
        private final Path target;
        private final OperatorFileWriter.Staged staged;
        private OperatorFileWriter.Result committed;
        private final Map<Field, Object> bound;
        private final List<String> warnings;
        private PanelWrite(PanelCheckpoint before, List<ConfigEntityWrites.ModuleChange> changes, Path target,
                OperatorFileWriter.Staged staged, Map<Field, Object> bound, List<String> warnings) {
            this.before = before; this.changes = changes; this.target = target;
            this.staged = staged; this.bound = bound; this.warnings = warnings;
        }
        /**
         * Publishes this file through the configuration write gate only while it still holds exactly the bytes the
         * write was verified against; a file the operator saved after staging is kept and refused.
         * @throws IOException if the replacement fails, or {@link ConfigWriteRefusedException} when the file changed
         *                     since it was staged (nothing was moved)
         */
        public void commit() throws IOException {
            if (staged == null) { return; }
            OperatorFileWriter.Result result;
            try { result = staged.commit(); }
            catch (IOException failure) { configWrites().noteFailedWrite(failure); throw failure; }
            if (!result.applied()) { throw configWrites().refused(result.reason()); }
            committed = result;
        }
        /** Acknowledges only after every manager-owned replacement succeeds. */
        public void acknowledge() {
            synchronized (AbstractConfigEntity.this) {
                for (Map.Entry<Field, Object> entry : bound.entrySet()) {
                    ReflectionUtil.setFieldValue(AbstractConfigEntity.this, entry.getKey(), entry.getValue());
                }
                if (committed != null) {
                    configWrites().acknowledgeWritten(committed.readFingerprint(), committed.fingerprint(), committed.document(), changes);
                }
                warnEdited(warnings);
            }
        }
        /** Restores a target this write replaced to exactly the bytes it was verified against - through the gate's
         * last-moment check, so a file the operator saved after this write replaced it is kept and named once
         * ({@link OperatorFileWriter.Staged#restore()}, 17-65 review round 1 R65-I3) - and all entity state; always
         * discards its staged file.
         * @throws IOException if physical recovery fails
         */
        public void rollback() throws IOException {
            synchronized (AbstractConfigEntity.this) {
                try {
                    if (staged != null) { staged.restore(); }
                } catch (IOException failure) {
                    configWrites().noteFailedWrite(failure); throw failure;
                } finally {
                    before.restore(); discard();
                }
            }
        }
        /** Releases a staged file that has not been committed. */
        public void discard() {
            if (staged != null && !staged.discard()) {
                LOGGER.warning(configValidation().ownerLabel() + ": Could not remove staged configuration file for " + configFilePath);
            }
        }
    }

    private void restoreFields(List<Field> fields, List<Object> values) {
        for (int i = 0; i < fields.size(); i++) { ReflectionUtil.setFieldValue(this, fields.get(i), values.get(i)); }
    }

    /**
     * Validates that applying {@code jsonObject}'s touched fields would NOT violate any
     * {@code @Range}/{@code @NotEmpty}/{@code @Size}/{@code @Pattern} constraint, without
     * persisting anything to disk or leaving any field changed (#358 Part 2).
     * <p>
     * Used by {@code ConfigManager.loadFromJson(String)} to validate every entity touched by a
     * multi-file panel-pushed batch BEFORE persisting any of them - a refusal on entity N must
     * not leave entities 1..N-1 already written to disk. This method always restores every
     * field it touched, whether validation passes or fails; the caller is expected to call
     * {@link #updateProperties(JsonObject)} itself afterward (which re-validates - cheap on the
     * documented idiom - and persists) once every entity in its own batch has passed this check.
     *
     * @param jsonObject the JSON object containing the candidate new properties
     * @throws ConfigurationException with {@link com.ultikits.ultitools.exceptions.ErrorCode#CONFIG_VALIDATION_FAILED}
     *                                 if the candidate post-update field state would violate a
     *                                 validation constraint
     */
    public void validateProposedProperties(JsonObject jsonObject) {
        synchronized (this) {
            PanelCheckpoint before = new PanelCheckpoint();
            try { configPanel().applyAndValidate(jsonObject, new ArrayList<>(), new ArrayList<>()); }
            finally { before.restore(); }
        }
    }

    /**
     * Converts the configuration entity to a JSON object.
     *
     * @return the JSON object representation of the configuration entity
     */
    public JsonObject toJsonObject() {
        synchronized (this) {
            JsonObject json = new JsonObject();
            if (document == null) { return json; }
            Gson gson = new Gson();
            ConfigEntitySettings.addLeaves(json, "", document.toPlain(), gson);
            for (Field field : configSettings().configEntryFields()) {
                if (ConfigRenames.previous(field).isEmpty()) { continue; }
                String current = configSettings().fieldPath(field);
                if (!document.readings(current).isEmpty()) { continue; }
                var source = ConfigRenames.source(document, field, current);
                if (source == null) { continue; }
                Object raw = document.get(source);
                if (raw instanceof Map<?, ?> map) { ConfigEntitySettings.addLeaves(json, current, map, gson); }
                else { json.add(current, gson.toJsonTree(raw)); }
            }
            return json;
        }
    }

    /**
     * Gets the comments of the configuration entity.
     *
     * @return a JSON object containing the comments
     */
    public JsonObject getComments() {
        JsonObject jsonObject = new JsonObject();
        // Same two alignments as updateProperties: walk the full field tree, normalize an empty
        // path to the field name. Without normalizing, a field with no path would have its
        // comment filed under the "" key, while toJsonObject() sends values by field name - the
        // panel's two sides would never match up and that comment would never display.
        for (Field field : ReflectionUtil.getFields(this.getClass())) {
            if (field.isAnnotationPresent(ConfigEntry.class)) {
                ConfigEntry annotation = field.getAnnotation(ConfigEntry.class);
                String path = annotation.path();
                if (path.isEmpty()) {
                    path = field.getName();
                }
                jsonObject.addProperty(path, configComments().panelComment(field));
            }
        }
        return jsonObject;
    }
    
    // ==================== Configuration Validation ====================

    /**
     * Validates all fields annotated with validation annotations (@Range, @NotEmpty, @Size, @Pattern).
     * A violation refuses this config's module instead of rewriting the value - the operator's
     * file is never modified (D-01). Every violating field is collected and named in a single
     * refusal. At load the operator fixes the value(s) on disk and restarts; on a reload the running
     * values are kept and fixing the file and reloading again is enough (#595).
     *
     * @throws ConfigurationException with {@link com.ultikits.ultitools.exceptions.ErrorCode#CONFIG_VALIDATION_FAILED}
     *                                 if any field violates its validation constraint, or if this
     *                                 config class cannot be constructed through either of the
     *                                 two framework-supported idioms (D-03)
     */
    protected void validateFields() {
        configValidation().validate();
    }

    /**
     * Checks the settings against each other, for example that the default channel is one of the declared channels.
     * Override it in a module's or a connected external plugin's configuration class; the default accepts everything.
     * <p>
     * The framework calls it after every load, reload and panel edit, and in {@link #changeAndSave(Map)},
     * {@link #putOperatorEntry(String, String, Object)} and {@link #removeOperatorEntry(String, String)}, once each value
     * satisfies its own annotations and before the values take effect. {@link ConfigProblems#refuse(String)} has the outcome of a violated {@code @Range};
     * {@link ConfigProblems#warn(String)} accepts the values and tells the operator. An exception thrown here also ends
     * the load, reload or edit. A panel edit may call it several times with candidate values that are then discarded, and
     * its warnings are logged only when the edit is applied. {@link #save()} and {@link #saveOperatorChange(String...)}
     * do not call it. An edit is checked against the running values, so a class that overrides this method refuses panel
     * edits and those three calls while its file differs from what was last read, until it is reloaded.
     * <p>
     * Only read this configuration's settings here. Do not change, save or reload them: a field changed here counts as a
     * module change that a later {@link #save()} may write over the operator's value. Do not depend on other
     * configurations either, which may not be loaded yet.
     *
     * @param problems receives what is wrong
     * @since 7.10.0
     */
    protected void check(ConfigProblems problems) {
        // Accepts every configuration unless a subclass checks more.
    }

    void warnEdited(List<String> warnings) {
        for (String warning : warnings) { configValidation().warn(ErrorCode.CONFIG_VALIDATION_FAILED, warning); }
    }

    /** What the last load or reload replaced by a default, skipped or warned about, for the reload report; a long list is
     * cut, since the server log holds every line.
     * @return the problems, one line each
     */
    @ApiStatus.Internal
    public final List<String> loadWarnings() {
        synchronized (this) {
            if (loadWarnings.size() <= LOAD_WARNINGS_REPORTED) { return List.copyOf(loadWarnings); }
            List<String> reported = new ArrayList<>(loadWarnings.subList(0, LOAD_WARNINGS_REPORTED));
            reported.add("File '" + configFilePath + "': " + (loadWarnings.size() - LOAD_WARNINGS_REPORTED)
                    + " more problems, listed in the server log");
            return reported;
        }
    }

    // ==================== Configuration Change Listener Support ====================
    
    /**
     * Adds a configuration change listener.
     * The listener will be notified when the configuration is reloaded.
     * <p>
     * Call this once per listener, for example from a {@code @PostConstruct} method. The configuration keeps every
     * listener until it is removed, so a call from code that runs on each reload adds one more listener each time. A
     * bean method marked {@link com.ultikits.ultitools.annotations.OnConfigChange} needs no registration.
     *
     * @param listener the listener to add
     */
    public void addChangeListener(ConfigChangeListener listener) {
        if (listener != null) {
            changeListeners.add(listener);
        }
    }
    
    /**
     * Removes a configuration change listener.
     *
     * @param listener the listener to remove
     */
    public void removeChangeListener(ConfigChangeListener listener) {
        changeListeners.remove(listener);
    }
    
    /**
     * Removes all configuration change listeners.
     */
    public void clearChangeListeners() {
        changeListeners.clear();
    }
    
    /**
     * Gets the number of registered change listeners.
     *
     * @return the number of listeners
     */
    public int getChangeListenerCount() {
        return changeListeners.size();
    }
    
    /**
     * Notifies all registered listeners about the configuration change.
     * Individual listener exceptions do not affect other listeners.
     */
    protected void notifyChangeListeners() {
        for (ConfigChangeListener listener : changeListeners) {
            try {
                listener.onConfigReload(this);
            } catch (Exception | LinkageError e) {
                LOGGER.log(Level.WARNING, 
                    configValidation().ownerLabel() + ", file '" + configFilePath + "': Config change listener "
                            + listener.getClass().getName() + " failed for " + getClass().getName(), e);
            }
        }
    }
    
    /**
     * Reloads the configuration from file and notifies all listeners.
     * <p>
     * As of 7.10.0 it then runs the {@link com.ultikits.ultitools.annotations.OnConfigChange} methods of the owning
     * module's or plugin's beans; while the whole module or plugin is reloading, they run once all its configurations
     * are reloaded.
     * <p>
     * Since 6.3.0 a reload is all-or-nothing: if it fails for any reason (a validation
     * violation, a conversion or I/O failure), every field value and every piece of load
     * tracking is restored to what it was before the attempt, and the failure is rethrown
     * without notifying listeners. A rejected file value therefore never becomes an unsaved
     * in-memory edit that the next reload's three-way merge would keep over a corrected file.
     * <p>
     * Since 6.3.0 (#589) a file that cannot be read or parsed fails the reload the same way: it
     * throws {@link ConfigurationException} naming the file and the safe cause (the exception class,
     * or the parser's line and column - never file content), the running values and the file stay
     * exactly as they were, and the file stays protected from writes until a later successful load.
     * Nothing is logged by the entity for it: the caller reports the failure, as {@code /ul reload}
     * does. Initial loading through {@link #init} is different and unchanged: it logs one SEVERE
     * line, keeps the declared defaults, and never overwrites the file.
     *
     * @throws ConfigurationException if the file cannot be read or parsed, or a value it holds
     *                                fails validation or conversion; nothing changed
     * @throws IOException if an I/O error occurs
     */
    public void reload() throws IOException {
        if (!com.ultikits.ultitools.manager.ConfigManager.permitsConfigThreadForOwner(configOwner, "reload " + configFilePath)) { return; }
        if (configOwner == null) { throw configValidation().uninitialized("reload"); }
        synchronized (this) {
            configSettings().registry().checkEntityFieldsForOwner(getClass(), configOwner, configFilePath);
            PanelCheckpoint before = new PanelCheckpoint();
            boolean notRestored = fileNotRestored;
            boolean loaded = false;
            try {
                configLoading().load(false);
                loaded = true;
                lastInitIncomplete = false; // This load bound and validated every setting (#1959).
            } finally {
                // Restore on every failure, unchecked errors included, then let it propagate. A file
                // found unreadable or unparseable stays protected until a later successful load (#589),
                // and a file a failed write could not put back stays so until then too (#622).
                if (!loaded) {
                    boolean protectFile = lastLoadUnparseable;
                    before.restore();
                    // A reload writes no missing keys, so protection it set always means a failed read.
                    if (protectFile) { protectFile(false); }
                    fileNotRestored |= notRestored;
                }
            }
        }
        notifyChangeListeners();
        com.ultikits.ultitools.manager.BeanReloadHooks.configReloaded(configOwner, this);
    }
}
