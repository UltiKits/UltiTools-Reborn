package com.ultikits.ultitools.testkit.server;

import org.jetbrains.annotations.ApiStatus;
import org.junit.jupiter.api.extension.ExtendWith;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Runs a class against one headless Paper instance. Request {@link RealServer} as a JUnit method parameter.
 * Use Maven Failsafe ({@code *IT}, {@code mvn verify}) so the packaged project JAR is on the test classpath.
 * If the build uses a nonstandard artifact location, set {@code ultitools.test.moduleJar} to the exact built
 * file (this property applies to both project kinds). The kit uses the project's resolved UltiTools-API JAR,
 * not a separately downloaded copy. The test kit and resolved UltiTools-API must share the same
 * major.minor version; patch and snapshot versions may differ.
 *
 * <p>The default stages an UltiTools module in {@code plugins/UltiTools/plugins/}. For a standalone
 * {@code JavaPlugin}, use {@code @UltiToolsServerTest(projectKind = ProjectKind.EXTERNAL_PLUGIN)} to stage
 * it in Paper's {@code plugins/}. Declare a required dependency on UltiTools: {@code depend: [UltiTools]}
 * in {@code plugin.yml}. In {@code paper-plugin.yml}, use
 * {@code dependencies.server.UltiTools: {load: BEFORE, required: true, join-classpath: true}} (nested YAML).
 * The test kit requires {@code load: BEFORE}; {@code required} and {@code join-classpath} default to true.
 * As in Paper, {@code paper-plugin.yml} takes precedence when both are present. Use
 * {@link RealServer#assertExternalPluginConnected()} to check the external plugin's live state.
 *
 * <p>Tests are skipped unless you explicitly accept the <a href="https://aka.ms/MinecraftEULA">Mojang EULA</a>
 * with {@code ultitools.test.acceptMojangEula=true} or {@code ULTITOOLS_ACCEPT_MOJANG_EULA=true}.
 * Set {@code ultitools.test.skipServerTests=true} to opt out even if you previously accepted it.
 * Set {@code ultitools.test.requireServerTests=true} (default {@code false}) to fail rather than skip
 * for missing EULA consent. This does not accept the EULA or override an explicit opt-out.
 * Each non-skipped execution uses a fresh run directory inside {@code target/ultitools-server/<class>/}.
 * The directory contains {@code console.log} and {@code results.jsonl} in addition to the normal Failsafe report.
 * Run directories remain for diagnosis; {@code mvn clean} removes them. If the test JVM is killed
 * before its shutdown hooks can run (for example by the OS out-of-memory killer or a fork timeout),
 * its Paper child can survive. Identify the exact process by its Java command and its working
 * directory under {@code target/ultitools-server/}, then terminate that process before cleaning the run.
 *
 * <p>A cold Paper cache needs {@code fill.papermc.io}, the artifact host returned by Fill
 * (currently {@code fill-data.papermc.io}), and {@code piston-data.mojang.com}. A warm Paper cache needs neither
 * Fill nor the Mojang server download. Every fresh server directory still needs Paper's configured Maven Central
 * mirror (default {@code maven-central.storage-download.googleapis.com}) for UltiTools runtime libraries.
 *
 * <p>Override cache preparation limits with positive integer system properties (in seconds):
 * {@code ultitools.test.paperDownloadIdleTimeoutSeconds} (default 30, per HTTP response while waiting for
 * headers or more body bytes, not a total transfer deadline), {@code ultitools.test.paperCacheLockTimeoutSeconds}
 * (default 600, total wait for both locks), and {@code ultitools.test.paperBundleTimeoutSeconds}
 * (default 180, for Paperclip's initial bundle preparation).
 * Override the launcher and bundle cache root with {@code ultitools.test.paperCacheDirectory}; the
 * default is {@code ${user.home}/.cache/ultitools-testkit/paper}. Relative paths resolve against the test JVM's
 * working directory. Invalid path strings are rejected before creating a run directory or downloading Paper.
 *
 * <p>As of 7.19.0, two experimental properties choose the server without a change to the test code.
 * {@code ultitools.test.paperServer} takes a Minecraft version the framework supports ({@code 1.21.8}), a version
 * with a Paper build ({@code 26.3-258}), {@code https://host/server.jar#sha256=<64 hex digits>}, or the path of a
 * JAR, resolved against the project directory. The default is the newest supported Paper build.
 * {@code ultitools.test.paperJava} takes the installation directory of the Java that runs the server; the default is
 * the Java of the test JVM. Invalid values are rejected before creating a run directory or downloading a server.
 *
 * <p>Use {@code ultitools.test.paperJvmArgs} for whitespace-separated arguments such as
 * {@code -Xms512m -Xmx1g -Dexample.flag=true} on the Paper server JVM. No arguments are added by default.
 * Shell quoting and arguments containing whitespace are not supported. This does not configure the test JVM
 * or the Paperclip bundle-preparation JVM. Set {@code ultitools.test.probeTimeoutSeconds} to a positive
 * integer to change the reply wait per probe request (default 10 seconds). Invalid values are rejected before
 * creating a run directory or downloading Paper. Timing out does not cancel work in Paper.
 */
@Documented
@Inherited
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@ExtendWith(UltiToolsServerExtension.class)
@ApiStatus.Experimental
public @interface UltiToolsServerTest {
    /** Determines which loader receives the packaged project JAR. */
    enum ProjectKind {
        /** A module loaded by UltiTools. */
        MODULE,
        /** A standalone plugin loaded by Paper that connects to UltiTools. */
        EXTERNAL_PLUGIN
    }

    /** Which kind of project to stage; existing tests default to an UltiTools module. */
    ProjectKind projectKind() default ProjectKind.MODULE;

    /**
     * Additional JARs to stage before startup: {@code groupId:artifactId} on the test classpath,
     * a JAR path resolved against the project directory or, as of 7.10.0, an HTTP(S) URL followed by the
     * JAR's checksum: {@code https://host/plugin.jar#sha256=<64 hex digits>}. A downloaded JAR is kept in
     * {@code also-install} below the Paper cache directory and reused without a network request while its
     * SHA-256 matches. The JAR descriptor determines the destination; UltiTools and Paper still decide load order.
     */
    String[] alsoInstall() default {};

    /**
     * A directory whose contents are copied into the new server directory before Paper starts, for example
     * {@code plugins/} data and a {@code world/} saved with an earlier release. Resolved against the project
     * directory, like {@link #alsoInstall()} paths; empty means none. The run works on a copy, so the originals
     * do not change.
     *
     * <p>The directory must not contain JARs directly in {@code plugins/}, {@code plugins/update/} or
     * {@code plugins/UltiTools/plugins/}: only the project, UltiTools and {@code alsoInstall} are loaded. For the same
     * reason, and because it holds credentials, {@code .ultikits/} at its root is refused. Settings in
     * its {@code server.properties} are used, except that the kit always sets {@code server-ip} and {@code server-port}.
     *
     * @since 7.10.0
     */
    String seed() default "";

    /**
     * Maximum time to wait for the Paper readiness line, including resolution of the framework's runtime
     * libraries. Downloading the launcher, waiting for the cache lock and preparing the shared Paperclip
     * bundle happen first and do not count toward this limit. It applies to every {@link RealServer#start()} too.
     */
    int startupTimeoutSeconds() default 180;

    /** Maximum time to wait after sending Paper its {@code stop} command; also applies to {@link RealServer#stop()}. */
    int shutdownTimeoutSeconds() default 30;

    /**
     * Case-sensitive literal substrings allowed by {@link RealServer#assertNoErrors()}.
     * Matches only the entry's opening line (for example, the WARN or INFO message before an attached
     * stack trace). The match permits the entire entry; substrings found only in its continuation lines do not match.
     */
    String[] allowedErrors() default {};
}
