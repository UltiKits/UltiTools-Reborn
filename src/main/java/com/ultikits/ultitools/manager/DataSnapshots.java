package com.ultikits.ultitools.manager;

import static com.ultikits.ultitools.manager.ManagerKeys.SNAPSHOT_BEFORE_UPGRADE;
import static com.ultikits.ultitools.manager.ManagerKeys.SNAPSHOT_DAMAGED;
import static com.ultikits.ultitools.manager.ManagerKeys.SNAPSHOT_EMPTIED;
import static com.ultikits.ultitools.manager.ManagerKeys.SNAPSHOT_FAILED;
import static com.ultikits.ultitools.manager.ManagerKeys.SNAPSHOT_GOOD_COPY;
import static com.ultikits.ultitools.manager.ManagerKeys.SNAPSHOT_INCOMPLETE;
import static com.ultikits.ultitools.manager.ManagerKeys.SNAPSHOT_MYSQL;
import static com.ultikits.ultitools.manager.ManagerKeys.SNAPSHOT_NOT_COPIED;
import static com.ultikits.ultitools.manager.ManagerKeys.SNAPSHOT_NOT_UPDATED;
import static com.ultikits.ultitools.manager.ManagerKeys.SNAPSHOT_NO_GOOD_COPY;
import static com.ultikits.ultitools.manager.ManagerKeys.SNAPSHOT_NO_SPACE;
import static com.ultikits.ultitools.manager.ManagerKeys.SNAPSHOT_RETRY;
import static com.ultikits.ultitools.manager.ManagerKeys.SNAPSHOT_SAVED;
import static com.ultikits.ultitools.manager.ManagerKeys.SNAPSHOT_START_ANYWAY;
import static com.ultikits.ultitools.manager.ManagerKeys.SNAPSHOT_TOO_LARGE;
import static com.ultikits.ultitools.manager.ManagerKeys.SNAPSHOT_UPGRADE_TOO_LARGE;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.compat.FileChecks;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.interfaces.impl.data.StoredData;
import com.ultikits.ultitools.interfaces.impl.data.json.JsonSnapshot;
import com.ultikits.ultitools.interfaces.impl.data.json.JsonStore;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataStore;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataStore;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteSnapshot;
import com.ultikits.ultitools.manager.RunVersions.Versions;
import com.ultikits.ultitools.manager.SnapshotFolder.Entry;
import com.ultikits.ultitools.manager.SnapshotFolder.Saved;
import com.ultikits.ultitools.manager.SnapshotFolder.Upgrade;
import com.ultikits.ultitools.scheduling.TaskHandle;
import com.ultikits.ultitools.scheduling.Ticks;
import com.ultikits.ultitools.scheduling.internal.FrameworkScheduling;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import com.ultikits.ultitools.utils.ServerRoot;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import org.bukkit.Bukkit;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;
import org.sqlite.SQLiteErrorCode;
import org.sqlite.SQLiteException;

/**
 * Saves a checked copy of the SQLite or JSON data of modules, connected external plugins and the framework once a day
 * in {@code plugins/UltiTools/snapshots}. Nothing here changes the data, and no failure stops the server.
 */
@ApiStatus.Internal
public final class DataSnapshots implements AutoCloseable {
    static final long MAX_BYTES = 1L << 30;
    private static final Duration DAY = Duration.ofHours(24);
    private static final long STOP_WAIT_MS = 5_000L;
    private static final String TOO_LARGE_MARK = "too-large-reported";
    /** How many unreadable JSON files the log and the list name. */
    private static final int NAMED_FILES = 20;

    private final Setup setup;
    private final Path snapshots;
    private final SnapshotFolder folder;
    private final RunVersions versions;
    private final SQLiteSnapshot sqlite;
    /** Held while a snapshot is saved. */
    private final ReentrantLock saving = new ReentrantLock();
    /** Reasons already logged since the last snapshot. */
    private final Set<String> reported = ConcurrentHashMap.newKeySet();
    private volatile boolean stopped;
    private @Nullable TaskHandle timer;

    /**
     * What the server provides; tests replace it.
     *
     * @param running whether the owner of data is running, and not only installed or half started
     */
    record Setup(Path root, Path dataFolder, String framework, BooleanSupplier enabled, Supplier<DataStore> store,
                 Predicate<StoredData> running, Clock clock, FreeSpace space, Logger logger) { }

    /** One data file: {@code file} is its place in the snapshot. */
    record Source(String owner, @Nullable String version, StoredData data, String file) {
        Path path() {
            return data.path();
        }

        String name() {
            return nameOf(owner);
        }
    }

    /** Why one file is not in the snapshot. */
    private record Problem(Source source, MessageKey message, String error) { }

    /** The free space where a folder is. */
    interface FreeSpace {
        long at(Path folder) throws IOException;
    }

    DataSnapshots(Setup setup, SQLiteSnapshot sqlite) {
        this.setup = setup;
        this.sqlite = sqlite;
        snapshots = setup.dataFolder().resolve("snapshots");
        folder = new SnapshotFolder(snapshots);
        // The data in another storage type can be from before a change that this one has already seen.
        versions = new RunVersions(snapshots.resolve("versions-" + storage() + ".json"));
    }

    /**
     * Removes what a crash left unfinished, saves data before a changed version opens it, and starts the daily check.
     * Call this before anything opens the data store.
     *
     * @param plugin the running framework, its data store chosen
     * @return the running snapshots; close them before the data stores
     */
    public static DataSnapshots start(UltiTools plugin) {
        Path data = plugin.getDataFolder().toPath().toAbsolutePath().normalize();
        String framework = plugin.getPluginMeta().getVersion();
        var snapshots = new DataSnapshots(new Setup(ServerRoot.workingDirectory().toPath().toAbsolutePath().normalize(),
                data, framework, () -> plugin.getConfig().getBoolean("snapshots.enabled", true), plugin::getDataStore,
                used -> isRunning(plugin, used),
                Clock.systemDefaultZone(), at -> Files.getFileStore(at).getUsableSpace(), plugin.getLogger()), new SQLiteSnapshot());
        if (plugin.isTestBoot()) {
            return snapshots; // Keep mandatory step backups without installing daily or version checks.
        }
        snapshots.deleteUnfinished();
        if (plugin.getDataStore() instanceof SQLiteDataStore store) {
            store.beforeOpening(snapshots::saveBeforeUpgrade);
        } else if (plugin.getDataStore() instanceof JsonStore store) {
            store.beforeOpening(snapshots::saveBeforeUpgrade);
        }
        // Five minutes keep a start free of extra disk work; later checks also retry what failed.
        snapshots.timer = FrameworkScheduling.scheduler().async().runRepeating(Ticks.of(20L * 60 * 5), Ticks.of(20L * 60 * 30),
                handle -> snapshots.check());
        return snapshots;
    }

    /**
     * The files that the framework has opened for modules, connected external plugins and itself. Any other file belongs
     * to its plugin alone: a second connection could block its writes or remove its {@code -wal} file.
     */
    private List<Source> sources() {
        return usedFiles().stream().map(this::source).sorted(Comparator.comparing(Source::owner)).toList();
    }

    private List<StoredData> usedFiles() {
        return switch (setup.store().get()) {
            case SQLiteDataStore store -> store.usedFiles();
            case JsonStore store -> store.usedFiles();
            case null, default -> List.of();
        };
    }

    private Source source(StoredData data) {
        String owner = ownerOf(data);
        return new Source(owner, versionsOf(data).own(), data, (data.internal() ? "modules/" : "plugins/") + data.plugin()
                + (setup.store().get() instanceof JsonStore ? ".json.zip" : ".db.snapshot"));
    }

    private String storage() {
        return switch (setup.store().get()) {
            case JsonStore json -> "json";
            case MysqlDataStore mysql -> "mysql";
            case null, default -> "sqlite";
        };
    }

    private static String ownerOf(StoredData data) {
        if (data.internal()) {
            return isFramework(data) ? SnapshotFolder.FRAMEWORK : "module:" + data.plugin();
        }
        return "plugin:" + data.plugin();
    }

    private static boolean isFramework(StoredData data) {
        return data.internal() && "UltiTools".equals(data.plugin());
    }

    private Versions versionsOf(StoredData data) {
        return new Versions(isFramework(data) ? setup.framework() : data.version(), setup.framework());
    }

    private static boolean isRunning(UltiTools plugin, StoredData data) {
        if (data.internal()) {
            return isFramework(data) || plugin.getPluginManager().getPluginList().stream()
                    .anyMatch(module -> data.plugin().equals(module.getPluginName()));
        }
        return Bukkit.getPluginManager().isPluginEnabled(data.plugin());
    }

    /**
     * Saves the data that the framework is about to open for the first time in this start, if it was last used by other
     * versions. Nothing of the framework has the file open yet.
     */
    // PMD.AvoidCatchingGenericException: the module or plugin starts with or without this snapshot.
    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    void saveBeforeUpgrade(StoredData data) {
        Source source = source(data);
        Versions now = versionsOf(data);
        try {
            List<Upgrade> changes = versions.changes(source.owner(), now);
            if (versions.isSaved(source.owner(), now) || changes.isEmpty() || stopped || !setup.enabled().getAsBoolean()
                    || sizeOf(source) == 0) {
                return;
            }
        } catch (IOException | RuntimeException failure) {
            fail(failure, withoutCopy(source), source.owner());
            return;
        }
        saving.lock();
        try {
            List<Source> sources = List.of(source);
            // Without a record of what is saved, each start after a crash would save again and push out the first one.
            if (canSave(sources, SnapshotFolder.UPGRADE) && (versions.isWritable() || !hasUpgradeTo(source.owner(), now))
                    && save(OffsetDateTime.now(setup.clock()).truncatedTo(ChronoUnit.SECONDS), SnapshotFolder.UPGRADE, sources,
                            versions.changes(source.owner(), now))) {
                markSaved(source.owner(), now);
            }
        } catch (IOException | RuntimeException failure) {
            fail(failure, withoutCopy(source), source.owner());
        } finally {
            saving.unlock();
        }
    }

    private static Text withoutCopy(Source source) {
        return Text.of(SNAPSHOT_START_ANYWAY, Arg.string("name", source.name()));
    }

    private boolean hasUpgradeTo(String owner, Versions now) throws IOException {
        return folder.saved().stream().map(Saved::contents).filter(saved -> SnapshotFolder.UPGRADE.equals(saved.kind()))
                .anyMatch(saved -> {
                    Entry entry = saved.entry(owner);
                    return entry != null && entry.file() != null
                            && now.equals(new Versions(entry.version(), saved.framework()));
                });
    }

    private void markSaved(String owner, Versions now) {
        try {
            versions.markSaved(owner, now);
        } catch (IOException failure) {
            notUpdated(failure);
        }
    }

    /** The regular check. What is running now has been up for five minutes, which counts as running well. */
    // PMD.AvoidCatchingGenericException: the next check has to run whatever this one met.
    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    void check() {
        if (!stopped && setup.enabled().getAsBoolean()) {
            DataStore store = setup.store().get();
            try {
                if (store instanceof MysqlDataStore mysql) {
                    nameMysqlChanges(mysql.usedBy());
                    markRanWell(mysql.usedBy());
                } else {
                    markRanWell(usedFiles());
                }
            } catch (IOException | RuntimeException failure) {
                notUpdated(failure);
            }
        }
        saveDaily();
    }

    private void markRanWell(List<StoredData> used) throws IOException {
        versions.markRanWell(used.stream().filter(setup.running())
                .collect(Collectors.toMap(DataSnapshots::ownerOf, this::versionsOf)));
    }

    /** Once for each change, because it is recorded right after this. */
    private void nameMysqlChanges(List<StoredData> used) {
        String changes = named(used.stream().filter(setup.running())
                .flatMap(data -> versions.changes(ownerOf(data), versionsOf(data)).stream())
                .filter(change -> change.from() != null).distinct().toList());
        if (!changes.isEmpty()) {
            setup.logger().info(FrameworkMessages.plain(SNAPSHOT_MYSQL, Arg.string("changes", changes)));
        }
    }

    private static String named(List<Upgrade> changes) {
        return changes.stream().map(change -> nameOf(change.owner()) + ' ' + (change.from() == null ? "?" : change.from())
                + " -> " + change.to()).collect(Collectors.joining(", "));
    }

    // PMD.AvoidCatchingGenericException: a failed cleanup must not stop the framework.
    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    void deleteUnfinished() {
        try {
            folder.deleteUnfinished();
        } catch (IOException | RuntimeException failure) {
            notUpdated(failure);
        }
    }

    /** Saves the daily snapshot if the last one is a day old. Runs off the server thread. */
    // PMD.AvoidCatchingGenericException: the next check has to run whatever this one met.
    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    void saveDaily() {
        if (!saving.tryLock()) {
            return;
        }
        try {
            OffsetDateTime now = OffsetDateTime.now(setup.clock()).truncatedTo(ChronoUnit.SECONDS);
            if (!stopped && setup.enabled().getAsBoolean() && (setup.store().get() instanceof SQLiteDataStore
                    || setup.store().get() instanceof JsonStore)
                    && folder.saved().stream().noneMatch(snapshot -> SnapshotFolder.DAILY.equals(snapshot.contents().kind())
                            && !snapshot.created().isAfter(now) && snapshot.created().plus(DAY).isAfter(now))) {
                List<Source> sources = sources();
                if (canSave(sources, SnapshotFolder.DAILY)) {
                    save(now, SnapshotFolder.DAILY, sources, List.of());
                }
            }
        } catch (IOException | RuntimeException failure) {
            fail(failure, Text.of(SNAPSHOT_RETRY), "");
        } finally {
            saving.unlock();
        }
    }

    /** Whether there is data, not too much of it, and the disk has room for a copy; logs what is in the way. */
    private boolean canSave(List<Source> sources, String kind) throws IOException {
        long size = 0;
        for (Source source : sources) {
            size += sizeOf(source);
        }
        if (sources.isEmpty()) {
            return false;
        }
        boolean daily = SnapshotFolder.DAILY.equals(kind);
        Text then = daily ? Text.of(SNAPSHOT_RETRY) : withoutCopy(sources.getFirst());
        String about = daily ? "" : sources.getFirst().owner();
        if (daily ? tooLarge(size) : size > MAX_BYTES) {
            if (!daily) {
                warnOnce("size" + about, SNAPSHOT_UPGRADE_TOO_LARGE, Arg.string("name", sources.getFirst().name()),
                        Arg.string("size", readable(size)), Arg.text("then", then));
            }
            return false;
        }
        Files.createDirectories(snapshots);
        long free = setup.space().at(snapshots);
        if (free < 2 * size) {
            warnOnce("space" + about, SNAPSHOT_NO_SPACE, Arg.string("needed", readable(2 * size)),
                    Arg.string("free", readable(free)), Arg.text("then", then));
            return false;
        }
        return true;
    }

    /** @return whether a snapshot was saved */
    private boolean save(OffsetDateTime now, String kind, List<Source> sources, List<Upgrade> changes) throws IOException {
        long started = System.nanoTime();
        Path partial = folder.begin(now, kind);
        try {
            List<Entry> entries = new ArrayList<>();
            List<Problem> problems = new ArrayList<>();
            for (Source source : sources) {
                entries.add(copy(source, partial, problems, SnapshotFolder.DAILY.equals(kind)));
            }
            if (stopped) {
                return false;
            }
            // The place of the data is another one in each storage type, and so is what a copy can be restored to.
            List<Saved> earlier = folder.saved().stream()
                    .filter(snapshot -> storage().equals(snapshot.contents().storage())).toList();
            boolean useful = entries.stream().anyMatch(entry -> entry.file() != null);
            problems.forEach(problem -> {
                String reason = problem.source().owner() + problem.message();
                if (useful) {
                    reported.remove(reason);
                }
                warnOnce(reason, problem.message(), Arg.string("name", problem.source().name()),
                        Arg.string("file", placeOf(problem.source().path())),
                        Arg.string("error", problem.error()), Arg.text("hint", hint(earlier, problem.source().owner())));
            });
            if (useful) {
                warnEmptied(entries, earlier, kind);
                Saved saved = folder.publish(partial, now, kind, setup.framework(), storage(), changes, entries, earlier);
                report(saved, System.nanoTime() - started);
                reported.clear();
                clean(saved);
            }
            return useful;
        } finally {
            SnapshotFolder.deleteTree(partial);
        }
    }

    private void clean(Saved newest) {
        try {
            folder.clean(newest, this::isGone);
        } catch (IOException | UncheckedIOException failure) {
            notUpdated(failure);
        }
    }

    /** Copies one file, or says why not. Only a failure of the snapshot's own disk ends the whole snapshot. */
    private Entry copy(Source source, Path partial, List<Problem> problems, boolean inUse) throws IOException {
        Path target = partial.resolve(source.file());
        Files.createDirectories(target.getParent());
        String place = placeOf(source.path());
        try {
            if (setup.store().get() instanceof JsonStore json) {
                JsonSnapshot.Copy copy = json.snapshot(source.data(), target, () -> stopped);
                String unreadable = listed(copy.unreadable());
                if (unreadable != null) {
                    problems.add(new Problem(source, SNAPSHOT_INCOMPLETE, unreadable));
                }
                return new Entry(source.owner(), source.version(), unreadable == null ? SnapshotFolder.COMPLETE
                        : SnapshotFolder.INCOMPLETE, place, source.file(), Files.size(target), copy.rows(), unreadable);
            }
            Map<String, Long> rows = sqlite.copy(source.path(), target, inUse);
            return new Entry(source.owner(), source.version(), SnapshotFolder.COMPLETE, place, source.file(),
                    Files.size(target), rows, null);
        } catch (SQLiteException failure) {
            SQLiteErrorCode code = failure.getResultCode();
            if (code == SQLiteErrorCode.SQLITE_FULL || code == SQLiteErrorCode.SQLITE_IOERR_WRITE
                    || code == SQLiteErrorCode.SQLITE_IOERR_FSYNC) {
                throw new IOException(failure.getMessage(), failure);
            }
            problems.add(new Problem(source, (code.code & 0xFF) == SQLiteErrorCode.SQLITE_CORRUPT.code
                    || code == SQLiteErrorCode.SQLITE_NOTADB ? SNAPSHOT_DAMAGED : SNAPSHOT_NOT_COPIED,
                    String.valueOf(failure.getMessage())));
        } catch (SQLException failure) {
            problems.add(new Problem(source, SNAPSHOT_NOT_COPIED, String.valueOf(failure.getMessage())));
        } catch (DataAccessException failure) {
            problems.add(new Problem(source, failure.getErrorCode() == ErrorCode.DATA_INTEGRITY_VIOLATION
                    ? SNAPSHOT_DAMAGED : SNAPSHOT_NOT_COPIED, String.valueOf(failure.getMessage())));
        }
        Files.deleteIfExists(target);
        return new Entry(source.owner(), source.version(), SnapshotFolder.FAILED, place, null, 0, Map.of(),
                problems.getLast().error());
    }

    private static @Nullable String listed(List<String> files) {
        int more = files.size() - NAMED_FILES;
        return files.isEmpty() ? null : files.stream().limit(NAMED_FILES).collect(Collectors.joining(", "))
                + (more > 0 ? " and " + more + " more" : "");
    }

    /** Names each owner whose rows were in the last snapshot that had it, and which now has none or no file. */
    private void warnEmptied(List<Entry> entries, List<Saved> earlier, String kind) {
        Map<String, Entry> now = entries.stream().collect(Collectors.toMap(Entry::owner, entry -> entry));
        Map<String, Entry> before = new TreeMap<>();
        earlier.forEach(snapshot -> snapshot.contents().entries().forEach(entry -> before.put(entry.owner(), entry)));
        // Only a daily snapshot has the data of everyone.
        Saved daily = !SnapshotFolder.DAILY.equals(kind) ? null : earlier.stream()
                .filter(snapshot -> kind.equals(snapshot.contents().kind())).reduce((older, newer) -> newer).orElse(null);
        before.forEach((owner, last) -> {
            Entry entry = now.get(owner);
            boolean first = entry == null ? daily != null && isGone(last) && daily.contents().entry(owner) != null
                    : SnapshotFolder.isEmpty(entry) && !SnapshotFolder.isEmpty(last);
            Saved good = SnapshotFolder.lastGood(earlier, owner);
            if (first && good != null) {
                setup.logger().warning(FrameworkMessages.plain(SNAPSHOT_EMPTIED, Arg.string("name", nameOf(owner)),
                        Arg.number("rows", SnapshotFolder.rowsOf(good.contents().entry(owner))),
                        Arg.string("file", last.source()), Arg.text("hint", hint(earlier, owner))));
            }
        });
    }

    private boolean isGone(Entry entry) {
        return FileChecks.notExists(setup.root().resolve(entry.source()));
    }

    private static String nameOf(String owner) {
        return SnapshotFolder.FRAMEWORK.equals(owner) ? "UltiTools" : owner.substring(owner.indexOf(':') + 1);
    }

    private Text hint(List<Saved> earlier, String owner) {
        Saved good = SnapshotFolder.lastGood(earlier, owner);
        return good == null || !SnapshotFolder.COMPLETE.equals(good.contents().entry(owner).status())
                ? Text.of(SNAPSHOT_NO_GOOD_COPY) : Text.of(SNAPSHOT_GOOD_COPY, Arg.string("folder", placeOf(good.path())), Arg.string("name", nameOf(owner)));
    }

    private void report(Saved saved, long nanos) {
        List<Entry> good = saved.contents().entries().stream().filter(entry -> entry.file() != null).toList();
        if (SnapshotFolder.UPGRADE.equals(saved.contents().kind())) {
            Entry only = good.getFirst();
            setup.logger().info(FrameworkMessages.plain(SNAPSHOT_BEFORE_UPGRADE, Arg.string("name", nameOf(only.owner())),
                    Arg.string("changes", named(saved.contents().upgrades())), Arg.string("folder", placeOf(saved.path())),
                    Arg.number("rows", SnapshotFolder.rowsOf(only)), Arg.string("size", readable(only.bytes())),
                    Arg.number("seconds", nanos / 1e9)));
            return;
        }
        setup.logger().info(FrameworkMessages.plain(SNAPSHOT_SAVED, Arg.string("folder", placeOf(saved.path())),
                Arg.number("count", good.size()),
                Arg.number("rows", good.stream().flatMap(entry -> entry.rows().values().stream()).mapToLong(Long::longValue).sum()),
                Arg.string("size", readable(good.stream().mapToLong(Entry::bytes).sum())),
                Arg.number("seconds", nanos / 1e9)));
    }

    /** Whether the data is over the limit; says so once, and again only after all data together was below. */
    private boolean tooLarge(long size) throws IOException {
        Path mark = snapshots.resolve(TOO_LARGE_MARK);
        if (size <= MAX_BYTES) {
            Files.deleteIfExists(mark);
            return false;
        }
        if (!Files.exists(mark)) {
            setup.logger().warning(FrameworkMessages.plain(SNAPSHOT_TOO_LARGE, Arg.string("size", readable(size))));
            Files.createDirectories(snapshots);
            Files.createFile(mark);
        }
        return true;
    }

    /** What is in the folder is good, but it is not as it should be. */
    private void notUpdated(Exception failure) {
        warnOnce("folder" + failure.getClass().getName(), SNAPSHOT_NOT_UPDATED, Arg.string("error", failure.toString()));
        setup.logger().log(Level.FINE, "Data snapshot folder failure", failure);
    }

    private void fail(Exception failure, Text then, String about) {
        if (!stopped) {
            // The text can contain the time, which is part of the folder name.
            warnOnce(about + failure.getClass().getName(), SNAPSHOT_FAILED, Arg.string("error", failure.toString()),
                    Arg.text("then", then));
            setup.logger().log(Level.FINE, "Data snapshot failure", failure);
        }
    }

    private void warnOnce(String reason, MessageKey key, Arg... args) {
        if (reported.add(reason)) {
            setup.logger().warning(FrameworkMessages.plain(key, args));
        }
    }

    /** The path as the operator knows it: from the server root, with {@code /}. */
    private String placeOf(Path path) {
        Path root = setup.root();
        // Another Windows drive has no relative path.
        Path place = root.getRoot() != null && root.getRoot().equals(path.getRoot()) ? root.relativize(path) : path;
        return place.toString().replace(File.separatorChar, '/');
    }

    StepBackup beforeSteps(StoredData data, List<String> steps, int done, boolean staged) {
        saving.lock();
        try {
            Source source = source(data);
            Path root = setup.dataFolder().resolve("step-backups");
            return StepBackup.save(root, source, storage(), steps, done, target -> {
                if (stopped || setup.space().at(root) < Math.multiplyExact(2L, sizeOf(source))) {
                    throw new IOException("Snapshot service stopped or insufficient space for " + source.name());
                }
                if (setup.store().get() instanceof JsonStore json) {
                    var bad = json.snapshot(data, target, () -> stopped).unreadable();
                    if (!bad.isEmpty()) {
                        throw new IOException("Found unreadable JSON files " + bad);
                    }
                } else {
                    sqlite.copy(source.path(), target, false);
                }
            }, staged);
        } catch (IOException | SQLException | java.io.UncheckedIOException e) {
            throw new IllegalStateException("Cannot save data step backup for " + data.plugin() + ": " + e.getMessage(), e);
        } finally {
            saving.unlock();
        }
    }

    /** The size of what a copy of this data reads; 0 if there is none. */
    private long sizeOf(Source source) throws IOException {
        Path path = source.path();
        if (setup.store().get() instanceof JsonStore) {
            return JsonSnapshot.sizeOf(path);
        }
        Path wal = path.resolveSibling(path.getFileName() + "-wal");
        return (Files.exists(path) ? Files.size(path) : 0) + (Files.exists(wal) ? Files.size(wal) : 0);
    }

    static String readable(long bytes) {
        if (bytes >= MAX_BYTES) {
            return String.format(Locale.ROOT, "%.1f GB", bytes / (double) MAX_BYTES);
        }
        return String.format(Locale.ROOT, "%.1f MB", bytes / (double) (1 << 20));
    }

    /** Interrupts a snapshot that is being saved and waits for it to clean up, at most five seconds. */
    @Override
    public void close() {
        stopped = true;
        if (timer != null) {
            timer.cancel();
        }
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(STOP_WAIT_MS);
        try {
            do {
                sqlite.cancel();
                if (saving.tryLock(50, TimeUnit.MILLISECONDS)) {
                    saving.unlock();
                    return;
                }
            } while (System.nanoTime() - deadline < 0);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
