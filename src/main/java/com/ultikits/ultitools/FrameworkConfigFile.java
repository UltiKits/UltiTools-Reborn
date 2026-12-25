package com.ultikits.ultitools;

import static com.ultikits.ultitools.UltiToolsKeys.*;

import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.utils.PluginYmlReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;
import org.yaml.snakeyaml.error.MarkedYAMLException;

/**
 * The framework's own {@code config.yml} as it is on disk now. Every read of that file besides Bukkit's
 * {@code getConfig()} goes through here, so that one place decides whether it can be read (#2008).
 *
 * @param settings the settings, or {@code null} when the file is missing or cannot be read
 * @param problem  why an existing file cannot be read, or {@code null}. A parser's message quotes the file, possibly a
 *                 password, so only the position is taken from it
 */
@ApiStatus.Internal
public record FrameworkConfigFile(@Nullable YamlConfiguration settings, @Nullable Text problem) {

    /** Reads {@code file} as the server does. */
    public static FrameworkConfigFile read(File file) {
        Path path = file.toPath();
        try (Reader reader = new InputStreamReader(Files.newInputStream(path), StandardCharsets.UTF_8)) {
            YamlConfiguration settings = PluginYmlReader.load(reader, '.');
            // Zero bytes is what a full disk or a power loss leaves; a file with only comments was written that way.
            return file.length() == 0 ? unreadable(Text.of(CONFIG_PROBLEM_EMPTY)) : new FrameworkConfigFile(settings, null);
        } catch (IOException failure) {
            // A link whose target is missing, such as one to a disk that is not mounted, is not a missing file.
            boolean missing = failure instanceof NoSuchFileException && !Files.isSymbolicLink(path);
            return unreadable(missing ? null : Text.of(CONFIG_PROBLEM_NOT_OPENED, Arg.string("error", failure.toString())));
        } catch (InvalidConfigurationException failure) {
            return unreadable(failure.getCause() instanceof MarkedYAMLException yaml && yaml.getProblemMark() != null
                    ? Text.of(CONFIG_PROBLEM_POSITION, Arg.number("line", yaml.getProblemMark().getLine() + 1),
                            Arg.number("column", yaml.getProblemMark().getColumn() + 1))
                    : Text.of(CONFIG_PROBLEM_NOT_SETTINGS));
        }
    }

    private static FrameworkConfigFile unreadable(@Nullable Text problem) {
        return new FrameworkConfigFile(null, problem);
    }
}
