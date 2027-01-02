package com.ultikits.ultitools.manager;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.ultikits.ultitools.entities.Capability;
import com.ultikits.ultitools.utils.PayloadReader;
import com.ultikits.ultitools.websocket.CloudChannel;
import com.ultikits.ultitools.websocket.CloudRequest;
import com.ultikits.ultitools.websocket.CloudRequestHandler;
import io.papermc.paper.ServerBuildInfo;
import java.io.IOException;
import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.OptionalInt;
import java.util.SequencedMap;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.bukkit.Bukkit;
import org.jetbrains.annotations.ApiStatus;

/**
 * Answers {@code server.info}: the Java runtime, the operating system, the server software and the Paper build this
 * version supports for the running Minecraft version; internal, not for module use.
 *
 * <p>The start parameters of the server may hold passwords, so neither they nor any source that repeats them is
 * read. Nothing here changes while the server runs, so the first answer is kept.</p>
 *
 * @since 7.12.0
 */
@ApiStatus.Internal
public final class ServerInfoHandler implements CloudRequestHandler {

    /** The request type this handler answers. */
    public static final String TYPE = "server.info";

    private static final String RESULT = "server.info.result";
    private static final String VERSION = "version";
    private static final String MINECRAFT_VERSION = "minecraftVersion";
    private static final int MAX_BUILD = 1_000_000;
    private static final int MAX_COLLECTORS = 8;
    private static final int MAX_CORES = 4096;
    private static final int MAX_MINECRAFT_VERSION = 32;
    /** A Paper API version, for example {@code 26.3.build.258-stable}. */
    private static final Pattern PAPER_VERSION = Pattern.compile("(.{1,32})\\.build\\.(\\d{1,7})-(stable|beta|alpha)");
    /** A line of {@code tested-paper.properties}, for example {@code 26.3=258}. */
    private static final Pattern SUPPORTED = Pattern.compile("([0-9.]{1,32})=(\\d{1,7})");

    private final BooleanSupplier monitoring;
    private final Supplier<ServerBuildInfo> server;
    private final Supplier<String> apiVersion;
    private final SequencedMap<String, Integer> supported;
    private volatile JsonObject kept;

    /** @param monitoring whether the {@code monitoring} switch is on now */
    public ServerInfoHandler(BooleanSupplier monitoring) {
        this(monitoring, ServerBuildInfo::buildInfo, Bukkit::getBukkitVersion, supportedPaper());
    }

    ServerInfoHandler(BooleanSupplier monitoring, Supplier<ServerBuildInfo> server, Supplier<String> apiVersion,
                      SequencedMap<String, Integer> supported) {
        this.monitoring = monitoring;
        this.server = server;
        this.apiVersion = apiVersion;
        this.supported = supported;
    }

    @Override
    public void handle(CloudRequest request, CloudChannel channel) {
        new PayloadReader(request.id(), request.payload()).keys(new String[0]);
        if (!monitoring.getAsBoolean()) {
            JsonObject details = new JsonObject();
            details.addProperty("setting", Capability.MONITORING.getConfigPath());
            channel.replyError(request.id(), RESULT, "disabled_by_config", Capability.MONITORING.refusalMessage(),
                    details);
            return;
        }
        JsonObject data = kept;
        if (data == null) {
            data = read();
            kept = data;
        }
        channel.replyOk(request.id(), RESULT, data.deepCopy());
    }

    private JsonObject read() {
        JsonArray collectors = new JsonArray();
        ManagementFactory.getGarbageCollectorMXBeans().stream().limit(MAX_COLLECTORS)
                .forEach(collector -> collectors.add(text(collector.getName(), 64)));
        JsonObject java = new JsonObject();
        java.addProperty(VERSION, text(System.getProperty("java.version"), 64));
        java.addProperty("vendor", text(System.getProperty("java.vendor"), 128));
        java.add("gc", collectors);

        JsonObject os = new JsonObject();
        os.addProperty("name", text(System.getProperty("os.name"), 64));
        os.addProperty(VERSION, text(System.getProperty("os.version"), 128));
        os.addProperty("arch", text(System.getProperty("os.arch"), 32));

        ServerBuildInfo info = server.get();
        OptionalInt build = info.buildNumber();
        String version = apiVersion.get();
        Matcher api = PAPER_VERSION.matcher(version == null ? "" : version);
        JsonObject software = new JsonObject();
        software.addProperty("name", text(info.brandName(), 64));
        software.addProperty(MINECRAFT_VERSION, text(info.minecraftVersionId(), MAX_MINECRAFT_VERSION));
        software.addProperty("build", build.isPresent() ? clampBuild(build.getAsInt()) : null);
        software.addProperty("channel", api.matches() ? api.group(3) : null);

        JsonObject data = new JsonObject();
        data.add("java", java);
        data.add("os", os);
        data.addProperty("cpuCores", Math.clamp(Runtime.getRuntime().availableProcessors(), 1, MAX_CORES));
        data.add("software", software);
        JsonObject paper = null;
        if (!supported.isEmpty()) {
            String running = info.minecraftVersionId();
            String minecraft = supported.containsKey(running) ? running : supported.lastEntry().getKey();
            paper = new JsonObject();
            paper.addProperty(MINECRAFT_VERSION, minecraft);
            paper.addProperty("build", clampBuild(supported.get(minecraft)));
        }
        data.add("testedPaper", paper);
        return data;
    }

    /** @return the supported Paper builds by Minecraft version, oldest first; empty when they cannot be read */
    static SequencedMap<String, Integer> supportedPaper() {
        SequencedMap<String, Integer> builds = new LinkedHashMap<>();
        try (InputStream in = ServerInfoHandler.class.getResourceAsStream("/tested-paper.properties")) {
            if (in != null) {
                new String(in.readAllBytes(), StandardCharsets.US_ASCII).lines().map(SUPPORTED::matcher)
                        .filter(Matcher::matches)
                        .forEach(line -> builds.put(line.group(1), Integer.parseInt(line.group(2))));
            }
        } catch (IOException unreadable) {
            builds.clear();
        }
        return builds;
    }

    private static int clampBuild(int build) {
        return Math.clamp(build, 0, MAX_BUILD);
    }

    /** These fields may not be empty or {@code null}, so a missing one says that it is unknown. */
    private static String text(String value, int max) {
        return value == null || value.isBlank() ? "unknown" : AgentEventEncoders.cut(value.trim(), max);
    }
}
