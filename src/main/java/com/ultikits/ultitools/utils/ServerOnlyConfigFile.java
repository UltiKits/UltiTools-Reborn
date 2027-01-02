package com.ultikits.ultitools.utils;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.compat.FileChecks;
import org.jetbrains.annotations.ApiStatus;

/**
 * Recognises the framework's own {@code config.yml}, which is changed on the server only: every panel
 * request that would write or delete it is refused, while reading it is not affected.
 *
 * <p>The file is located in the data folder the framework really uses, not at a fixed path. An entry is
 * part of it when it is</p>
 * <ul>
 *   <li>the same file on disk, so a linked parent directory, a hard link and a case variant on a
 *       case-insensitive filesystem are recognised;</li>
 *   <li>beside it and named {@code config.yml} in any letter case, or starts with {@code config.yml.}: the
 *       backup and staged copies {@code AtomicConfigWriter} makes, and an operator's own copies;</li>
 *   <li>a symbolic link (or another non-directory entry) the framework passes on its way to the file. When
 *       {@code config.yml} is itself a link, the name rule applies at each link of the chain too.</li>
 * </ul>
 *
 * <p>Known limitation: on a filesystem that reports no stable file identity, a hard link under another
 * name cannot be told apart from an ordinary file.</p>
 *
 * @since 7.10.1
 */
@ApiStatus.Internal
public final class ServerOnlyConfigFile {

    /** Why a change is refused; {@code AccessDecision} adds the rest of the sentence. */
    public static final String REFUSAL = "the framework's own config.yml, and any file beside it whose name starts"
            + " with 'config.yml.', can only be changed on the server";

    private static final String FILE_NAME = "config.yml";
    /** The number of links after which common systems give up on a path as well. */
    private static final int MAX_LINKS = 40;

    private final Path location;

    private ServerOnlyConfigFile(Path location) {
        this.location = location;
    }

    /**
     * Locates the file in the running framework's data folder.
     *
     * @param serverRoot the server root, whose {@code plugins/UltiTools} is used only while no framework
     *                   instance has a data folder
     * @return the framework's configuration file, which need not exist
     */
    public static ServerOnlyConfigFile locate(File serverRoot) {
        UltiTools framework = UltiTools.getInstance();
        File dataFolder = framework == null ? null : framework.getDataFolder();
        Path folder = dataFolder == null ? serverRoot.toPath().resolve("plugins").resolve("UltiTools")
                : dataFolder.toPath();
        return new ServerOnlyConfigFile(folder.toAbsolutePath().resolve(FILE_NAME));
    }

    /**
     * @param entry an absolute path; when its last component is a link, the link itself is meant
     * @return whether changing or removing the entry would change this configuration
     */
    public boolean covers(Path entry) {
        for (Step step : steps()) {
            if (step.matchesName(entry) && sameFile(entry.getParent(), step.path.getParent())) {
                return true;
            }
        }
        return !Files.isSymbolicLink(entry) && sameFile(entry, location);
    }

    /**
     * @param path the path a writer that follows links is about to replace
     * @return whether the file it reaches is part of this configuration
     */
    public boolean isReachedBy(Path path) {
        try {
            return covers(path.toRealPath());
        } catch (IOException unresolved) {
            return covers(path.toAbsolutePath());
        }
    }

    /**
     * Walks to the file the way the filesystem does and keeps the entries that decide where it is: the file's
     * own name, each link to it, and each non-directory entry on the way.
     */
    @SuppressWarnings("PMD.NPathComplexity") // One walk tells every kind of path component apart, as the filesystem does.
    private List<Step> steps() {
        List<Step> steps = new ArrayList<>();
        Deque<Path> pending = new ArrayDeque<>();
        location.forEach(pending::addLast);
        Path current = location.getRoot();
        int links = 0;
        while (!pending.isEmpty()) {
            String name = pending.removeFirst().toString();
            if ("..".equals(name)) {
                current = current.getParent() == null ? current : current.getParent();
                continue;
            }
            if (name.isEmpty() || ".".equals(name)) {
                continue;
            }
            Path next = current.resolve(name);
            boolean last = pending.isEmpty();
            if (last || Files.exists(next, LinkOption.NOFOLLOW_LINKS)
                    && !Files.isDirectory(next, LinkOption.NOFOLLOW_LINKS)) {
                steps.add(new Step(next, last));
            }
            Path target = links < MAX_LINKS ? linkTarget(next) : null;
            if (target == null) {
                current = next;
                continue;
            }
            links++;
            if (target.getRoot() != null) {
                current = current.resolve(target.getRoot());
            }
            for (int i = target.getNameCount() - 1; i >= 0; i--) {
                pending.addFirst(target.getName(i));
            }
        }
        return steps;
    }

    private static Path linkTarget(Path path) {
        try {
            return Files.isSymbolicLink(path) ? Files.readSymbolicLink(path) : null;
        } catch (IOException unreadable) {
            return null;
        }
    }

    /** Whether both name one file; when that cannot be determined, two files that may exist count as one. */
    private static boolean sameFile(Path left, Path right) {
        if (left == null || right == null) {
            return false;
        }
        try {
            return Files.isSameFile(left, right);
        } catch (IOException undetermined) {
            return !FileChecks.notExists(left) && !FileChecks.notExists(right);
        }
    }

    /**
     * One entry the framework passes on its way to the file.
     *
     * @param path   the entry, not followed
     * @param isFile whether it names the file itself, so that copies named after it belong to it
     */
    private record Step(Path path, boolean isFile) {
        boolean matchesName(Path entry) {
            if (entry.getFileName() == null) {
                return false;
            }
            String expected = path.getFileName().toString();
            String actual = entry.getFileName().toString();
            String copies = expected + ".";
            return actual.equalsIgnoreCase(expected)
                    || isFile && actual.regionMatches(true, 0, copies, 0, copies.length());
        }
    }
}
