package com.ultikits.ultitools.testkit.server;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.FileVisitOption;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

/** The files a run starts with. They are always copied, links included, so the server never writes to the originals. */
record ServerSeed(Path source) {
    static final ServerSeed NONE = new ServerSeed(null);
    private static final String PROPERTIES = "server.properties";
    /** Written by the kit itself at the root of the run directory. */
    private static final List<String> RUN_RECORDS = List.of("console.log", "results.jsonl");
    /** The framework's credentials and queued module changes; it would install queued JARs before loading modules. */
    private static final String FRAMEWORK_STATE = ".ultikits";
    /** JARs in these directories would be loaded next to, or instead of, the ones under test. */
    private static final List<String> PLUGIN_DIRECTORIES = List.of("plugins", "plugins/update", "plugins/UltiTools/plugins");

    static ServerSeed resolve(Path projectDirectory, Path runDirectory, String value) {
        if (value.isEmpty()) {
            return NONE;
        }
        Path source;
        try {
            source = projectDirectory.resolve(value).toAbsolutePath().normalize();
        } catch (InvalidPathException invalid) {
            throw ServerDiagnostic.SEED.failure("Invalid seed path '" + value + "'.", invalid);
        }
        if (!Files.isDirectory(source)) {
            throw ServerDiagnostic.SEED.failure("No directory at seed path " + source + ".");
        }
        if (runDirectory.toAbsolutePath().normalize().startsWith(source)) {
            throw ServerDiagnostic.SEED.failure("The seed directory " + source + " contains the test run directory.");
        }
        try {
            List<Path> refused = refusedFiles(source);
            if (!refused.isEmpty()) {
                throw ServerDiagnostic.SEED.failure("The seed directory " + source + " contains " + refused + ".");
            }
        } catch (IOException failure) {
            throw ServerDiagnostic.SEED.failure("Could not read the seed directory " + source + ".", failure);
        }
        return new ServerSeed(source);
    }

    private static List<Path> refusedFiles(Path source) throws IOException {
        var refused = new ArrayList<Path>();
        for (String name : RUN_RECORDS) {
            if (Files.exists(source.resolve(name))) {
                refused.add(Path.of(name));
            }
        }
        if (Files.exists(source.resolve(FRAMEWORK_STATE))) {
            refused.add(Path.of(FRAMEWORK_STATE));
        }
        for (String name : PLUGIN_DIRECTORIES) {
            Path directory = source.resolve(name);
            if (Files.isDirectory(directory)) {
                try (var files = Files.list(directory)) {
                    files.filter(ServerArtifacts::isJar).map(source::relativize).sorted().forEach(refused::add);
                }
            }
        }
        return refused;
    }

    /** Copies everything except server.properties, whose settings the kit completes; never replaces a file. */
    void copyTo(Path directory) throws IOException {
        if (source == null) {
            return;
        }
        Path properties = source.resolve(PROPERTIES);
        try (var files = Files.walk(source, FileVisitOption.FOLLOW_LINKS)) {
            for (Path file : (Iterable<Path>) files::iterator) {
                Path target = directory.resolve(source.relativize(file).toString());
                if (Files.isDirectory(file)) {
                    Files.createDirectories(target);
                } else if (!file.equals(properties)) {
                    // Not Files.copy(Path, Path), which also makes the copy of a read-only file read-only.
                    try (var output = Files.newOutputStream(target, StandardOpenOption.CREATE_NEW)) {
                        Files.copy(file, output);
                    }
                }
            }
        } catch (UncheckedIOException failure) {
            throw failure.getCause();
        }
    }

    /** Writes the seed's own server settings, if any. Later lines win, so the caller can still set its own. */
    void writeServerProperties(OutputStream output) throws IOException {
        if (source != null && Files.isRegularFile(source.resolve(PROPERTIES))) {
            Files.copy(source.resolve(PROPERTIES), output);
            output.write('\n');
        }
    }
}
