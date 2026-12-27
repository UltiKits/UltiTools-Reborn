package com.ultikits.ultitools.manager;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.DateTimeException;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jetbrains.annotations.Nullable;

/**
 * The folder {@code plugins/UltiTools/snapshots}. Each snapshot is one folder in it, which appears under its name only
 * once it is complete on disk. A folder whose name or list is not in this format is never changed or deleted, so an
 * operator keeps a snapshot by renaming its folder.
 */
final class SnapshotFolder {
    static final String DAILY = "daily";
    static final String UPGRADE = "upgrade";
    static final String FRAMEWORK = "framework";
    static final String COMPLETE = "complete";
    static final String INCOMPLETE = "incomplete";
    static final String FAILED = "failed";
    static final String LIST = "snapshot.json";
    static final String GUIDE = "RESTORE.txt";
    /** How many daily snapshots stay. */
    private static final int KEPT = 3;
    /** How many upgrade snapshots of each owner stay; each has the data of only one. */
    private static final int KEPT_UPGRADES = 2;
    private static final int FORMAT = 1;
    /** How many newer good copies let go of the one from before a loss. */
    private static final int RELEASED_BY = 3;
    /** The rank of a copy without rows: it never replaces one with rows. */
    private static final int EMPTY = 1;
    private static final String PARTIAL = ".partial";
    private static final Pattern NAME = Pattern.compile("\\d{4}-\\d{2}-\\d{2}_\\d{6}-(" + DAILY + '|' + UPGRADE + ')');
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmmss");
    private static final Comparator<Saved> OLDEST_FIRST = Comparator.comparing(Saved::created,
            Comparator.comparing(OffsetDateTime::toInstant));
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().serializeNulls().create();

    private final Path folder;

    /** The content of {@code snapshot.json}. Its names and meaning are fixed: later versions restore from it. */
    record Contents(int format, String kind, String created, String framework, String storage, List<Upgrade> upgrades,
                    List<Entry> entries) {
        @Nullable Entry entry(String owner) {
            return entries.stream().filter(entry -> owner.equals(entry.owner())).findFirst().orElse(null);
        }
    }

    /** One version change an upgrade snapshot was taken for. */
    record Upgrade(String owner, @Nullable String from, @Nullable String to) { }

    /** One data file; {@code source} is relative to the server root, {@code file} to the snapshot's folder. */
    record Entry(String owner, @Nullable String version, String status, String source, @Nullable String file, long bytes,
                 Map<String, Long> rows, @Nullable String problem) { }

    /** A snapshot on disk. */
    record Saved(Path path, OffsetDateTime created, Contents contents) { }

    SnapshotFolder(Path folder) {
        this.folder = folder;
    }

    /** Creates the unfinished folder of a new snapshot; {@link #publish} gives it its name. */
    Path begin(OffsetDateTime created, String kind) throws IOException {
        Files.createDirectories(folder);
        OffsetDateTime stamp = created;
        Path target = folder.resolve(STAMP.format(stamp) + '-' + kind);
        // The local time repeats in autumn, and two snapshots can start within one second.
        while (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            stamp = stamp.plusSeconds(1);
            target = folder.resolve(STAMP.format(stamp) + '-' + kind);
        }
        Path partial = target.resolveSibling(target.getFileName() + PARTIAL);
        deleteTree(partial);
        return Files.createDirectory(partial);
    }

    /** Writes the list and the guide, forces everything to disk and gives the folder its name. */
    Saved publish(Path partial, OffsetDateTime created, String kind, String framework, String storage,
                  List<Upgrade> upgrades, List<Entry> entries, List<Saved> earlier) throws IOException {
        var contents = new Contents(FORMAT, kind, DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(created), framework,
                storage, upgrades, entries);
        write(partial.resolve(GUIDE), guide(partial, entries, earlier));
        write(partial.resolve(LIST), GSON.toJson(contents) + '\n');
        try (Stream<Path> inside = Files.list(partial)) {
            inside.filter(Files::isDirectory).forEach(SnapshotFolder::forceDirectory);
        }
        forceDirectory(partial);
        String name = nameOf(partial);
        Path target = Files.move(partial, partial.resolveSibling(name.substring(0, name.length() - PARTIAL.length())),
                StandardCopyOption.ATOMIC_MOVE);
        forceDirectory(folder);
        return new Saved(target, created, contents);
    }

    private static String guide(Path partial, List<Entry> entries, List<Saved> earlier) throws IOException {
        String files = entries.stream().map(entry -> {
            Saved good = lastGood(earlier, entry.owner());
            String file = good == null || rank(good.contents().entry(entry.owner())) <= rank(entry) ? entry.file()
                    : "../" + nameOf(good.path()) + '/' + good.contents().entry(entry.owner()).file();
            return "  " + (file == null ? "(none)" : file) + "  ->  " + entry.source();
        }).collect(Collectors.joining("\n"));
        String name = nameOf(partial);
        try (InputStream text = SnapshotFolder.class.getResourceAsStream("/snapshots/" + GUIDE)) {
            return new String(text.readAllBytes(), StandardCharsets.UTF_8).replace("{files}", files)
                    .replace("{name}", name.substring(0, name.length() - PARTIAL.length()));
        }
    }

    private static void write(Path file, String text) throws IOException {
        Files.writeString(file, text);
        try (var channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
            channel.force(true);
        }
    }

    /** Best effort: Windows cannot open a directory, and the snapshot is complete either way. */
    private static void forceDirectory(Path directory) {
        try (var channel = FileChannel.open(directory, StandardOpenOption.READ)) {
            channel.force(true);
        } catch (IOException ignored) {
            // Only a power loss within seconds could now undo the rename; the next check then saves again.
        }
    }

    /** All snapshots in this format, oldest first. */
    List<Saved> saved() throws IOException {
        if (!Files.isDirectory(folder)) {
            return List.of();
        }
        List<Saved> found = new ArrayList<>();
        try (Stream<Path> children = Files.list(folder)) {
            children.filter(child -> NAME.matcher(nameOf(child)).matches()).forEach(child -> {
                Saved snapshot = read(child);
                if (snapshot != null) {
                    found.add(snapshot);
                }
            });
        }
        found.sort(OLDEST_FIRST);
        return found;
    }

    private static @Nullable Saved read(Path child) {
        if (!Files.isDirectory(child, LinkOption.NOFOLLOW_LINKS)) {
            return null;
        }
        try {
            Contents contents = GSON.fromJson(Files.readString(child.resolve(LIST)), Contents.class);
            if (contents == null || contents.format() != FORMAT || contents.kind() == null
                    || !nameOf(child).endsWith('-' + contents.kind()) || contents.created() == null
                    || contents.entries() == null || contents.entries().stream().anyMatch(
                            entry -> entry == null || entry.owner() == null || entry.status() == null)) {
                return null;
            }
            return new Saved(child, OffsetDateTime.parse(contents.created()), contents);
        } catch (IOException | JsonParseException | DateTimeException unreadable) {
            return null;
        }
    }

    static long rowsOf(Entry entry) {
        return entry.rows() == null ? 0 : entry.rows().values().stream().mapToLong(Long::longValue).sum();
    }

    /** Whether a copy was made and has no rows, like that of a database which was just created. */
    static boolean isEmpty(Entry entry) {
        return entry.file() != null && rowsOf(entry) == 0;
    }

    /** The newest snapshot that holds the best copy with rows of {@code owner}'s data, or {@code null}. */
    static @Nullable Saved lastGood(List<Saved> oldestFirst, String owner) {
        Saved best = null;
        int bestRank = 0;
        for (Saved snapshot : oldestFirst) {
            int rank = rank(snapshot.contents().entry(owner));
            if (rank > EMPTY && rank >= bestRank) {
                best = snapshot;
                bestRank = rank;
            }
        }
        return best;
    }

    private static int rank(@Nullable Entry entry) {
        if (entry == null || FAILED.equals(entry.status())) {
            return 0;
        }
        if (isEmpty(entry)) {
            return EMPTY;
        }
        return COMPLETE.equals(entry.status()) ? EMPTY + 2 : EMPTY + 1;
    }

    /**
     * The snapshots after which an owner's data got worse, damaged, empty or gone, and which have fewer than
     * {@link #RELEASED_BY} newer ones that are as good for this owner.
     */
    private static Set<Path> lastBeforeLoss(List<Saved> all, Predicate<Entry> gone) {
        Set<Path> found = new HashSet<>();
        Set<String> owners = new HashSet<>();
        all.forEach(snapshot -> snapshot.contents().entries().forEach(entry -> owners.add(entry.owner())));
        for (String owner : owners) {
            List<Saved> with = all.stream().filter(snapshot -> snapshot.contents().entry(owner) != null).toList();
            for (int i = 0; i < with.size(); i++) {
                Entry entry = with.get(i).contents().entry(owner);
                int rank = rank(entry);
                boolean lost = i == with.size() - 1 ? gone.test(entry) : rank(with.get(i + 1).contents().entry(owner)) < rank;
                if (rank > EMPTY && lost && with.stream().skip(i + 1L)
                        .filter(later -> rank(later.contents().entry(owner)) >= rank).count() < RELEASED_BY) {
                    found.add(with.get(i).path());
                }
            }
        }
        return found;
    }

    /**
     * Deletes the snapshots beyond the number kept, after {@code newest} was published. The last good copy
     * from before data was damaged, emptied or gone stays as well.
     *
     * @param gone whether the original of an entry no longer exists
     */
    void clean(Saved newest, Predicate<Entry> gone) throws IOException {
        List<Saved> all = saved();
        Set<Path> kept = new HashSet<>(Set.of(newest.path()));
        Map<String, Integer> seen = new HashMap<>();
        for (Saved snapshot : all.reversed()) {
            Contents contents = snapshot.contents();
            boolean daily = DAILY.equals(contents.kind());
            Stream<String> groups = daily ? Stream.of(DAILY) : contents.entries().stream().map(Entry::owner);
            // No short cut: every owner counts.
            if (groups.filter(group -> seen.merge(group, 1, Integer::sum) <= (daily ? KEPT : KEPT_UPGRADES)).count() > 0) {
                kept.add(snapshot.path());
            }
        }
        // A good copy of the data in one storage type does not replace that of another, which has no newer ones to come.
        String current = newest.contents().storage();
        all.stream().collect(Collectors.groupingBy(snapshot -> String.valueOf(snapshot.contents().storage())))
                .forEach((storage, same) -> kept.addAll(lastBeforeLoss(same, storage.equals(current) ? gone : entry -> true)));
        for (Saved snapshot : all) {
            if (!kept.contains(snapshot.path())) {
                Path doomed = snapshot.path().resolveSibling(nameOf(snapshot.path()) + PARTIAL);
                deleteTree(doomed);
                // The next start finishes a deletion that is cut short.
                deleteTree(Files.move(snapshot.path(), doomed, StandardCopyOption.ATOMIC_MOVE));
            }
        }
    }

    /** Deletes what a crash left unfinished. Only for a start, when nothing is being saved. */
    void deleteUnfinished() throws IOException {
        if (!Files.isDirectory(folder)) {
            return;
        }
        List<Path> unfinished;
        try (Stream<Path> children = Files.list(folder)) {
            unfinished = children.filter(child -> nameOf(child).endsWith(PARTIAL)
                    && NAME.matcher(nameOf(child).substring(0, nameOf(child).length() - PARTIAL.length())).matches()).toList();
        }
        for (Path child : unfinished) {
            deleteTree(child);
        }
    }

    static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        // Links are deleted, not followed.
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path directory, IOException failure) throws IOException {
                if (failure != null) {
                    throw failure;
                }
                Files.delete(directory);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static String nameOf(Path path) {
        return path.getFileName().toString();
    }
}
