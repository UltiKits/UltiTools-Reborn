package com.ultikits.ultitools.testkit.server;

import java.io.IOException;
import java.net.URI;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.regex.Pattern;

/** The server to test on: a Paper build, whose checksum Fill supplies, or any JAR pinned by its own SHA-256. */
record ServerChoice(String version, int build, URI uri, String sha256) {
    static final String PROPERTY = "ultitools.test.paperServer";
    static final ServerChoice DEFAULT = paper(PaperTarget.VERSION, PaperTarget.BUILD);
    private static final Pattern PAPER = Pattern.compile("([0-9]+(?:\\.[0-9]+)+)(?:-([1-9][0-9]{0,8}))?");
    private static final Pattern WEB_URL = Pattern.compile("(?i)https?://.*");

    static ServerChoice fromProperty(Path projectDirectory) {
        String value = System.getProperty(PROPERTY, "").strip();
        if (value.isEmpty()) {
            return DEFAULT;
        }
        var paper = PAPER.matcher(value);
        if (paper.matches()) {
            return paper(paper.group(1), paper.group(2) == null ? supportedBuild(value) : Integer.parseInt(paper.group(2)));
        }
        if (WEB_URL.matcher(value).matches()) {
            var pinned = PaperDownload.PINNED_URL.matcher(value);
            if (!pinned.matches() || !PaperDownload.isWebUrl(pinned.group(1))) {
                throw invalid("a server URL needs the form https://host/server.jar#sha256=<64 hex digits>, without credentials", null);
            }
            return new ServerChoice(null, 0, URI.create(pinned.group(1)), pinned.group(2).toLowerCase(Locale.ROOT));
        }
        try {
            Path jar = projectDirectory.resolve(value).toAbsolutePath().normalize();
            if (!ServerArtifacts.isJar(jar)) {
                throw invalid("'" + value + "' is not a Minecraft version, a version with a build such as 26.3-258, a URL or an"
                        + " existing JAR (looked for " + jar + ")", null);
            }
            return new ServerChoice(null, 0, jar.toUri(), PaperDownload.sha256(jar));
        } catch (InvalidPathException | IOException unreadable) {
            throw invalid("cannot read the JAR '" + value + "'", unreadable);
        }
    }

    private static ServerChoice paper(String version, int build) {
        return new ServerChoice(version, build, null, null);
    }

    private static int supportedBuild(String version) {
        Integer build = PaperTarget.BUILDS.get(version);
        if (build == null) {
            throw invalid("no supported Paper build is recorded for " + version + ". Supported: "
                    + String.join(", ", PaperTarget.BUILDS.keySet()) + ". Add a build to use another version, such as "
                    + version + "-1", null);
        }
        return build;
    }

    private static ServerDiagnostic.Failure invalid(String reason, Exception cause) {
        return ServerDiagnostic.CONFIGURATION.failure(PROPERTY + ": " + reason + ".", cause);
    }

    /** Where the launcher is kept below the cache directory. A JAR is named by its digest, so its entry cannot go stale. */
    Path entry() {
        return uri == null ? Path.of(version, Integer.toString(build)) : Path.of("jar", sha256);
    }

    @Override
    public String toString() {
        return uri == null ? "Paper " + version + " build " + build : "server JAR " + uri;
    }
}
