package com.ultikits.ultitools.manager;

import static com.ultikits.ultitools.manager.ManagerKeys.SNAPSHOT_BEFORE_UNKNOWN;
import static com.ultikits.ultitools.manager.ManagerKeys.SNAPSHOT_BEFORE_UPGRADE;
import static com.ultikits.ultitools.manager.ManagerKeys.SNAPSHOT_DAMAGED;
import static com.ultikits.ultitools.manager.ManagerKeys.SNAPSHOT_FAILED;
import static com.ultikits.ultitools.manager.ManagerKeys.SNAPSHOT_GOOD_COPY;
import static com.ultikits.ultitools.manager.ManagerKeys.SNAPSHOT_INCOMPLETE;
import static com.ultikits.ultitools.manager.ManagerKeys.SNAPSHOT_MYSQL;
import static com.ultikits.ultitools.manager.ManagerKeys.SNAPSHOT_NOT_COPIED;
import static com.ultikits.ultitools.manager.ManagerKeys.SNAPSHOT_NO_GOOD_COPY;
import static com.ultikits.ultitools.manager.ManagerKeys.SNAPSHOT_NO_SPACE;
import static com.ultikits.ultitools.manager.ManagerKeys.SNAPSHOT_RETRY;
import static com.ultikits.ultitools.manager.ManagerKeys.SNAPSHOT_SAVED;
import static com.ultikits.ultitools.manager.ManagerKeys.SNAPSHOT_START_ANYWAY;
import static com.ultikits.ultitools.manager.ManagerKeys.SNAPSHOT_TOO_LARGE;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.interfaces.impl.data.json.JsonSnapshot;
import com.ultikits.ultitools.interfaces.impl.data.json.JsonStore;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataStore;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataStore;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteSnapshot;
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
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;
import org.sqlite.SQLiteErrorCode;
import org.sqlite.SQLiteException;

/**
 * Saves a checked copy of the SQLite or JSON data of modules, external plugins and the framework once a day, and before
 * another version of one of them starts, in {@code plugins/UltiTools/snapshots}. No failure stops the server, and
 * nothing here changes the data; pending JSON writes only reach their files earlier.
 */
@ApiStatus.Internal
public final class DataSnapshots implements AutoCloseable {
    static final long MAX_BYTES = 1L << 30;
    private static final Duration DAY = Duration.ofHours(24);
    private static final long STOP_WAIT_MS = 5_000L;
    private static final String FRAMEWORK = "framework";
    private static final String MODULE = "module:";
    private static final String PLUGIN = "plugin:";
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
    /** Reasons already logged since the last snapshot; guarded by {@link #saving}. */
    private final Set<String> reported = new HashSet<>();
    private volatile boolean stopped;
    private @Nullable TaskHandle timer;

    /**
     * What the server provides; tests replace it.
     *
     * @param installed the versions this start is about to run, by owner
     * @param running   the versions that did start, by owner
     */
    record Setup(Path root, Path dataFolder, BooleanSupplier enabled, Supplier<DataStore> store,
                 Supplier<List<Source>> sources, Map<String, String> installed, Supplier<Map<String, String>> running,
                 Clock clock, FreeSpace space, Logger logger) { }

    /** One data file: {@code file} is its place in the snapshot. */
    record Source(String owner, @Nullable String version, Path path, String file) {
        String name() {
            return nameOf(owner);
        }
    }

    private static String nameOf(String owner) {
        return FRAMEWORK.equals(owner) ? "UltiTools" : owner.substring(owner.indexOf(':') + 1);
    }

    /** Why the data of one owner is not in the snapshot, or not completely. */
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
        versions = new RunVersions(snapshots.resolve("versions.json"));
    }

    /**
     * Removes what a crash left unfinished, saves the data if a version changed, and starts the daily check. Call this
     * before the first module loads: until then nothing has opened a data file.
     *
     * @param plugin    the running framework, its data store chosen
     * @param admission the module JARs of this start
     * @return the running snapshots; close them before the data stores
     */
    public static DataSnapshots start(UltiTools plugin, ModuleJarAdmission admission) {
        Path data = plugin.getDataFolder().toPath().toAbsolutePath().normalize();
        String framework = plugin.getPluginMeta().getVersion();
        Map<String, String> modules = moduleVersions(admission);
        Map<String, String> installed = versions(framework, modules, Bukkit.getPluginManager().getPlugins());
        var snapshots = new DataSnapshots(new Setup(ServerRoot.workingDirectory().toPath().toAbsolutePath().normalize(),
                data, () -> plugin.getConfig().getBoolean("snapshots.enabled", true), plugin::getDataStore,
                () -> dataFiles(data, plugin.getDataStore() instanceof JsonStore, installed,
                        Bukkit.getPluginManager().getPlugins()), installed,
                () -> running(plugin, framework), Clock.systemDefaultZone(), at -> Files.getFileStore(at).getUsableSpace(),
                plugin.getLogger()), new SQLiteSnapshot());
        snapshots.deleteUnfinished();
        snapshots.saveBeforeUpgrade();
        // Five minutes keep a start free of extra disk work; later checks also retry what failed.
        snapshots.timer = FrameworkScheduling.scheduler().async().runRepeating(Ticks.of(20L * 60 * 5), Ticks.of(20L * 60 * 30),
                handle -> snapshots.check());
        return snapshots;
    }

    /** The version of each module that this start loads: of JARs with one main class, the first by file name. */
    static Map<String, String> moduleVersions(ModuleJarAdmission admission) {
        Map<String, String> versions = new HashMap<>();
        Set<String> mains = new HashSet<>();
        for (ModuleJarAdmission.Entry jar : admission.entries().values()) {
            String main = jar.getMetadata().getMain();
            String name = jar.getMetadata().getName();
            if (jar.isApiAllowed() && main != null && name != null && mains.add(main)) {
                versions.putIfAbsent(name, jar.getMetadata().getVersion());
            }
        }
        return versions;
    }

    private static Map<String, String> versions(String framework, Map<String, String> modules, Plugin... plugins) {
        Map<String, String> versions = new HashMap<>(Map.of(FRAMEWORK, framework));
        modules.forEach((name, version) -> {
            if (version != null) {
                versions.put(MODULE + name, version);
            }
        });
        Stream.of(plugins).filter(DataSnapshots::usesFramework).forEach(plugin ->
                versions.put(PLUGIN + plugin.getName(), plugin.getPluginMeta().getVersion()));
        return versions;
    }

    /** The versions that are really in use: a module or plugin that did not start is not among them. */
    private static Map<String, String> running(UltiTools plugin, String framework) {
        Map<String, String> modules = new HashMap<>();
        plugin.getPluginManager().getPluginList().forEach(module -> modules.put(module.getPluginName(), module.getVersion()));
        return versions(framework, modules,
                Stream.of(Bukkit.getPluginManager().getPlugins()).filter(Plugin::isEnabled).toArray(Plugin[]::new));
    }

    private static boolean usesFramework(Plugin plugin) {
        var meta = plugin.getPluginMeta();
        return meta.getPluginDependencies().contains("UltiTools") || meta.getPluginSoftDependencies().contains("UltiTools");
    }

    /**
     * The data of the framework, of modules and of each plugin which declares UltiTools: one SQLite file each, or one
     * folder of JSON tables. A plugin's own {@code data} folder counts only if the JSON store has written to it.
     */
    static List<Source> dataFiles(Path data, boolean json, Map<String, String> versions, Plugin... plugins) {
        List<Source> sources = new ArrayList<>();
        String suffix = json ? "" : ".db";
        String copied = json ? ".json.zip" : ".db.snapshot";
        Path modules = data.resolve(json ? "data" : "sqliteDB");
        try (Stream<Path> files = Files.exists(modules) ? Files.list(modules) : Stream.empty()) {
            files.filter(file -> json ? Files.isDirectory(file)
                    : file.toString().endsWith(suffix) && Files.isRegularFile(file)).sorted().forEach(file -> {
                        String stored = file.getFileName().toString();
                        String name = stored.substring(0, stored.length() - suffix.length());
                        String owner = "UltiTools".equals(name) ? FRAMEWORK : MODULE + name;
                        sources.add(new Source(owner, versions.get(owner), file, "modules/" + name + copied));
                    });
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        Stream.of(plugins).sorted(Comparator.comparing(Plugin::getName)).forEach(plugin -> {
            Path file = plugin.getDataFolder().toPath().toAbsolutePath().normalize().resolve("data" + suffix);
            if (usesFramework(plugin) && (json ? Files.isDirectory(file.resolve(".ultitools-journal"))
                    : Files.isRegularFile(file))) {
                String owner = PLUGIN + plugin.getName();
                sources.add(new Source(owner, versions.get(owner), file, "plugins/" + plugin.getName() + copied));
            }
        });
        return sources;
    }

    // PMD.AvoidCatchingGenericException: a failed cleanup must not stop the framework.
    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    void deleteUnfinished() {
        try {
            folder.deleteUnfinished();
        } catch (IOException | RuntimeException failure) {
            fail(failure, SNAPSHOT_RETRY);
        }
    }

    /** Saves the data if this start runs another version of something, once for the same changes. */
    // PMD.AvoidCatchingGenericException: the server starts with or without this snapshot.
    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    void saveBeforeUpgrade() {
        DataStore store = setup.store().get();
        boolean files = inFiles(store);
        if (!setup.enabled().getAsBoolean() || !files && !(store instanceof MysqlDataStore)) {
            return;
        }
        saving.lock();
        try {
            List<Source> sources = files ? setup.sources().get() : List.of();
            List<Upgrade> changes = versions.changes(setup.installed(),
                    sources.stream().map(Source::owner).collect(Collectors.toSet()));
            if (versions.savedFor(changes) || files && !canSave(sources, SnapshotFolder.UPGRADE)) {
                return;
            }
            boolean known = changes.stream().anyMatch(change -> change.from() != null);
            String names = changes.stream().filter(change -> change.from() != null).map(change ->
                    nameOf(change.owner()) + ' ' + change.from() + " -> " + change.to()).collect(Collectors.joining(", "));
            if (files) {
                setup.logger().info(known ? FrameworkMessages.plain(SNAPSHOT_BEFORE_UPGRADE, Arg.string("changes", names))
                        : FrameworkMessages.plain(SNAPSHOT_BEFORE_UNKNOWN));
            } else {
                setup.logger().info(FrameworkMessages.plain(SNAPSHOT_MYSQL, Arg.string("changes", names)));
            }
            if (!files || save(OffsetDateTime.now(setup.clock()).truncatedTo(ChronoUnit.SECONDS), SnapshotFolder.UPGRADE,
                    sources, changes)) {
                versions.markSaved(changes);
            }
        } catch (IOException | RuntimeException failure) {
            fail(failure, SNAPSHOT_START_ANYWAY);
        } finally {
            saving.unlock();
        }
    }

    /** The regular check. What is running now has been up for five minutes, which counts as running well. */
    // PMD.AvoidCatchingGenericException: the next check has to run whatever this one met.
    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    void check() {
        DataStore store = setup.store().get();
        if (setup.enabled().getAsBoolean() && (inFiles(store) || store instanceof MysqlDataStore)) {
            try {
                versions.markRanWell(setup.running().get());
            } catch (IOException | RuntimeException failure) {
                fail(failure, SNAPSHOT_RETRY);
            }
        }
        saveDaily();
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
            if (!stopped && setup.enabled().getAsBoolean() && inFiles(setup.store().get())
                    && folder.saved().stream().noneMatch(snapshot -> SnapshotFolder.DAILY.equals(snapshot.contents().kind())
                            && !snapshot.created().isAfter(now) && snapshot.created().plus(DAY).isAfter(now))) {
                List<Source> sources = setup.sources().get();
                if (canSave(sources, SnapshotFolder.DAILY)) {
                    save(now, SnapshotFolder.DAILY, sources, List.of());
                }
            }
        } catch (IOException | RuntimeException failure) {
            fail(failure, SNAPSHOT_RETRY);
        } finally {
            saving.unlock();
        }
    }

    private static boolean inFiles(DataStore store) {
        return store instanceof SQLiteDataStore || store instanceof JsonStore;
    }

    /** Whether there is data, not too much of it, and the disk has room for a copy; logs what is in the way. */
    private boolean canSave(List<Source> sources, String kind) throws IOException {
        long size = 0;
        for (Source source : sources) {
            size += sizeOf(source.path()) + sizeOf(source.path().resolveSibling(source.path().getFileName() + "-wal"));
        }
        if (sources.isEmpty() || tooLarge(size)) {
            return false;
        }
        Files.createDirectories(snapshots);
        long free = setup.space().at(snapshots);
        if (free < 2 * size) {
            warnOnce("space" + kind, SNAPSHOT_NO_SPACE, Arg.string("needed", readable(2 * size)),
                    Arg.string("free", readable(free)), Arg.text("then", Text.of(
                            SnapshotFolder.UPGRADE.equals(kind) ? SNAPSHOT_START_ANYWAY : SNAPSHOT_RETRY)));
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
                entries.add(copy(source, partial, problems));
            }
            if (stopped) {
                return false;
            }
            List<Saved> earlier = folder.saved();
            boolean useful = entries.stream().anyMatch(entry -> entry.file() != null);
            problems.forEach(problem -> {
                if (useful) {
                    reported.remove(problem.toString());
                }
                warnOnce(problem.toString(), problem.message(),
                        Arg.string("name", problem.source().name()), Arg.string("file", placeOf(problem.source().path())),
                        Arg.string("error", problem.error()), Arg.text("hint", hint(earlier, problem.source())));
            });
            if (useful) {
                Saved saved = folder.publish(partial, now, kind, setup.installed().get(FRAMEWORK),
                        setup.store().get() instanceof JsonStore ? "json" : "sqlite", changes, entries, earlier);
                report(saved, System.nanoTime() - started);
                reported.clear();
                folder.clean(saved);
            }
            return useful;
        } finally {
            SnapshotFolder.deleteTree(partial);
        }
    }

    /** Copies one file, or says why not. Only a failure of the snapshot's own disk ends the whole snapshot. */
    private Entry copy(Source source, Path partial, List<Problem> problems) throws IOException {
        Path target = partial.resolve(source.file());
        Files.createDirectories(target.getParent());
        String place = placeOf(source.path());
        try {
            if (setup.store().get() instanceof JsonStore json) {
                JsonSnapshot.Copy copy = json.snapshot(source.path(), target, () -> stopped);
                String unreadable = named(copy.unreadable());
                if (unreadable != null) {
                    problems.add(new Problem(source, SNAPSHOT_INCOMPLETE, unreadable));
                }
                return new Entry(source.owner(), source.version(), unreadable == null ? SnapshotFolder.COMPLETE
                        : SnapshotFolder.INCOMPLETE, place, source.file(), Files.size(target), copy.rows(), unreadable);
            }
            boolean inUse = setup.store().get() instanceof SQLiteDataStore store && store.isOpen(source.path().toFile());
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

    private static @Nullable String named(List<String> files) {
        int more = files.size() - NAMED_FILES;
        return files.isEmpty() ? null : files.stream().limit(NAMED_FILES).collect(Collectors.joining(", "))
                + (more > 0 ? " and " + more + " more" : "");
    }

    private Text hint(List<Saved> earlier, Source source) {
        Saved good = SnapshotFolder.lastGood(earlier, source.owner());
        if (good == null || !SnapshotFolder.COMPLETE.equals(good.contents().entry(source.owner()).status())) {
            return Text.of(SNAPSHOT_NO_GOOD_COPY);
        }
        return Text.of(SNAPSHOT_GOOD_COPY, Arg.string("folder", placeOf(good.path())), Arg.string("name", source.name()));
    }

    private void report(Saved saved, long nanos) {
        List<Entry> good = saved.contents().entries().stream().filter(entry -> entry.file() != null).toList();
        setup.logger().info(FrameworkMessages.plain(SNAPSHOT_SAVED, Arg.string("folder", placeOf(saved.path())),
                Arg.number("count", good.size()),
                Arg.number("rows", good.stream().flatMap(entry -> entry.rows().values().stream()).mapToLong(Long::longValue).sum()),
                Arg.string("size", readable(good.stream().mapToLong(Entry::bytes).sum())),
                Arg.number("seconds", nanos / 1e9)));
    }

    /** Whether the data is over the limit; says so once, and again only after it was below. */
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

    private void fail(Exception failure, MessageKey then) {
        if (!stopped) {
            warnOnce(then + failure.toString(), SNAPSHOT_FAILED, Arg.string("error", failure.toString()),
                    Arg.text("then", Text.of(then)));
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

    /** The size of a file, or of all files in a folder; 0 if there is none. */
    private static long sizeOf(Path path) throws IOException {
        var size = new AtomicLong();
        Files.walkFileTree(path, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                size.addAndGet(attributes.size());
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException gone) {
                // JSON files come and go while the server runs.
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path folder, IOException gone) {
                return FileVisitResult.CONTINUE;
            }
        });
        return size.get();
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
