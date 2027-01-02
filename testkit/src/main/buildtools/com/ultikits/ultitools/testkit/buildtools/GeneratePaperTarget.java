package com.ultikits.ultitools.testkit.buildtools;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

/** Generates the coordinates of the newest Paper build the framework supports, which server tests start by default. */
class GeneratePaperTarget {
    private static final Pattern SUPPORTED = Pattern.compile("([0-9]+(?:\\.[0-9]+)+)=([1-9][0-9]*)");

    public static void main(String[] args) throws Exception {
        String newest = Files.readAllLines(Path.of(args[0])).getLast();
        var target = SUPPORTED.matcher(newest);
        if (!target.matches()) {
            throw new IllegalArgumentException("The last line of " + args[0]
                    + " must be a Minecraft version and a Paper build, for example 26.3=258: " + newest);
        }
        Path source = Path.of(args[1], "com/ultikits/ultitools/testkit/server/PaperTarget.java");
        Files.createDirectories(source.getParent());
        Files.writeString(source, """
                package com.ultikits.ultitools.testkit.server;

                /** Paper Fill coordinates generated from the framework's list of supported versions. */
                final class PaperTarget {
                    static final String VERSION = "%s";
                    static final int BUILD = %d;

                    private PaperTarget() {
                    }
                }
                """.formatted(target.group(1), Integer.parseInt(target.group(2))));
    }
}
