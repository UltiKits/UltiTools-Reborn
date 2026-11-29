package com.ultikits.ultitools.buildtools.agentdocs;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Runs in JDK source-file mode; not compiled into the framework. */
class GenerateDocsIndex {
    private static final String INDEX = "index.json";
    private static final Pattern FILE_PATH = Pattern.compile(
            "[A-Za-z0-9_-]+(?:\\.[A-Za-z0-9_-]+)*(?:/[A-Za-z0-9_-]+(?:\\.[A-Za-z0-9_-]+)*)*");
    private static final Pattern VERSION = Pattern.compile("[A-Za-z0-9_.+-]+");

    public static void main(String[] args) throws IOException {
        Path bundle = Path.of(args[0]);
        String version = args[1];
        if (!VERSION.matcher(version).matches()) {
            throw new IllegalArgumentException("Invalid framework version: " + version);
        }
        if (!Files.isRegularFile(bundle.resolve("migration/migrations.json"))) {
            throw new IOException("Missing bundled migration table; expected source compatibility/migrations.json");
        }
        String files;
        try (Stream<Path> paths = Files.walk(bundle)) {
            files = Stream.concat(paths.filter(Files::isRegularFile)
                            .map(bundle::relativize)
                            .map(path -> path.toString().replace(File.separatorChar, '/'))
                            .filter(path -> !path.equals(INDEX)), Stream.of(INDEX))
                    .sorted()
                    .map(GenerateDocsIndex::quotePath)
                    .collect(Collectors.joining(",\n    "));
        }
        Files.writeString(bundle.resolve(INDEX), """
                {
                  "frameworkVersion": "%s",
                  "formatVersion": 1,
                  "files": [
                    %s
                  ]
                }
                """.formatted(version, files));
    }

    private static String quotePath(String path) {
        if (!FILE_PATH.matcher(path).matches()) {
            throw new IllegalArgumentException("Invalid bundle path: " + path);
        }
        return '"' + path + '"';
    }
}
