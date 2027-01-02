package com.ultikits.ultitools.testkit.buildtools;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.regex.Pattern;

/** Generates the coordinates of the Paper builds the framework supports. Server tests start the newest by default. */
class GeneratePaperTarget {
    private static final Pattern SUPPORTED = Pattern.compile("([0-9]+(?:\\.[0-9]+)+)=([1-9][0-9]*)");

    public static void main(String[] args) throws Exception {
        var builds = new ArrayList<String>();
        for (String line : Files.readAllLines(Path.of(args[0]))) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            var target = SUPPORTED.matcher(line);
            if (!target.matches()) {
                throw new IllegalArgumentException("Every line of " + args[0]
                        + " must be a Minecraft version and a Paper build, for example 26.3=258: " + line);
            }
            builds.add("        BUILDS.put(\"%s\", %s);".formatted(target.group(1), target.group(2)));
        }
        Path source = Path.of(args[1], "com/ultikits/ultitools/testkit/server/PaperTarget.java");
        Files.createDirectories(source.getParent());
        Files.writeString(source, """
                package com.ultikits.ultitools.testkit.server;

                import java.util.LinkedHashMap;
                import java.util.SequencedMap;

                /** Paper Fill coordinates generated from the framework's list of supported versions. */
                final class PaperTarget {
                    /** The build of every supported Minecraft version, oldest first. */
                    static final SequencedMap<String, Integer> BUILDS = new LinkedHashMap<>();

                    static {
                %s
                    }

                    static final String VERSION = BUILDS.lastEntry().getKey();
                    static final int BUILD = BUILDS.lastEntry().getValue();

                    private PaperTarget() {
                    }
                }
                """.formatted(String.join("\n", builds)));
    }
}
