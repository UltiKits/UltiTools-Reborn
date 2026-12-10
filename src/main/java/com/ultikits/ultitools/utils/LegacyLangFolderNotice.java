package com.ultikits.ultitools.utils;

import java.io.File;
import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.UltiToolsKeys;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.internal.FrameworkMessages;

/** Reports legacy language directories at startup without opening or modifying their contents. */
@ApiStatus.Internal
public final class LegacyLangFolderNotice {
    private static final int DISPLAY_LIMIT = 20;
    private static final Pattern CONSOLE_ESCAPES = Pattern.compile("[\\p{Cc}\\p{Cf}\\x{A7}]");

    private LegacyLangFolderNotice() {
        // Utility class.
    }

    /**
     * Logs one localized INFO notice if legacy language directories are found. The data folder and
     * {@code pluginConfig} may be symbolic links; their discovered module and {@code lang} entries
     * are not followed if linked. Unreadable module entries are skipped. Filesystem failures are
     * logged at FINE without discarding directories already found. Paths use visible escapes
     * for backslashes, console control characters, Unicode format characters and section signs,
     * with line breaks shown as spaces.
     *
     * @param dataFolder the framework data folder
     * @param logger the framework logger
     */
    public static void report(File dataFolder, Logger logger) {
        List<String> folders = new ArrayList<>();
        try {
            Path data = dataFolder.toPath().toAbsolutePath().normalize();
            if (!isDirectory(data)) {
                return;
            }
            // Retain the plugin directory name (normally "plugins") without exposing absolute paths.
            Path displayRoot = data.resolve("..").resolve("..").normalize();
            collectLangDirectory(data, displayRoot, folders);
            collectModuleDirectories(data.resolve("pluginConfig"), displayRoot, folders, logger);
        } catch (DirectoryIteratorException failure) {
            logScanFailure(logger, failure.getCause());
        } catch (IOException | SecurityException failure) {
            logScanFailure(logger, failure);
        }
        if (!folders.isEmpty() && logger.isLoggable(Level.INFO)) {
            Collections.sort(folders);
            int shown = Math.min(folders.size(), DISPLAY_LIMIT);
            String summary = folders.subList(0, shown).stream().map(LegacyLangFolderNotice::visibleText)
                    .collect(Collectors.joining(", "));
            if (shown < folders.size()) {
                summary += ", " + FrameworkMessages.plain(UltiToolsKeys.STARTUP_LEGACY_LANG_FOLDERS_MORE,
                        Arg.number("count", folders.size() - shown));
            }
            String message = FrameworkMessages.plain(UltiToolsKeys.STARTUP_LEGACY_LANG_FOLDERS,
                    Arg.string("folders", summary));
            logger.info(message.replaceAll("\\R", " "));
        }
    }

    private static void collectModuleDirectories(Path config, Path displayRoot, List<String> folders, Logger logger)
            throws IOException {
        if (!isDirectory(config)) {
            return;
        }
        try (DirectoryStream<Path> modules = Files.newDirectoryStream(config)) {
            for (Path module : modules) {
                try {
                    if (isDirectory(module, LinkOption.NOFOLLOW_LINKS)) {
                        collectLangDirectory(module, displayRoot, folders);
                    }
                } catch (IOException | SecurityException failure) {
                    logScanFailure(logger, failure);
                }
            }
        }
    }

    private static void logScanFailure(Logger logger, Exception failure) {
        logger.log(Level.FINE, () -> escapeControls(failure.toString()));
    }

    private static String visibleText(String value) {
        return escapeControls(value.replace("\\", "\\\\"));
    }

    private static String escapeControls(String value) {
        return CONSOLE_ESCAPES.matcher(value.replaceAll("\\R", " ")).replaceAll(match -> {
            int codePoint = match.group().codePointAt(0);
            String escape = (Character.isBmpCodePoint(codePoint) ? "\\u%04X" : "\\u{%X}").formatted(codePoint);
            return Matcher.quoteReplacement(escape);
        });
    }

    private static void collectLangDirectory(Path owner, Path displayRoot, List<String> folders) throws IOException {
        Path lang = owner.resolve("lang");
        if (isDirectory(lang, LinkOption.NOFOLLOW_LINKS)) {
            folders.add(displayRoot.relativize(lang).toString().replace(File.separatorChar, '/'));
        }
    }

    private static boolean isDirectory(Path path, LinkOption... options) throws IOException {
        // Unlike Files.isDirectory, the attribute read distinguishes missing paths from access errors.
        try {
            return Files.readAttributes(path, BasicFileAttributes.class, options).isDirectory();
        } catch (NoSuchFileException absent) {
            return false;
        }
    }
}
