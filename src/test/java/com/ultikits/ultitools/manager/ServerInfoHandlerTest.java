package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.util.Properties;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.ultikits.ultitools.contract.RecordingChannel;
import com.ultikits.ultitools.utils.CloudTestAccess;
import com.ultikits.ultitools.websocket.CloudChannel;
import com.ultikits.ultitools.websocket.CloudRequest;
import io.papermc.paper.ServerBuildInfo;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.management.ManagementFactory;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SequencedMap;
import java.util.OptionalInt;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.bukkit.Bukkit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockbukkit.mockbukkit.MockBukkit;

@DisplayName("server.info")
class ServerInfoHandlerTest {

    private static final String ID = "01JB2Z8Y3K4M5N6P7Q8R9S0TVW";
    private static final String MARKER = "Marker-Password-7f3a";

    private final RecordingChannel socket = new RecordingChannel();
    private final ServerBuildInfo build = mock(ServerBuildInfo.class);

    @ParameterizedTest(name = "{0}")
    @CsvSource(nullValues = "null", value = {
        "26.3.build.258-stable, stable", "26.3.build.3-beta, beta", "26.4.build.1-alpha, alpha",
        "26.3-R0.1-SNAPSHOT, null", "26.3.build.258-nightly, null", "26.3.build.258, null", "null, null"})
    void theChannelIsReadFromTheVersionOrNotAtAll(String version, String channel) {
        server("Paper", "26.3", OptionalInt.of(258));
        JsonElement read = data(version, builds("26.3", 258)).getAsJsonObject("software").get("channel");
        assertThat(read.isJsonNull() ? null : read.getAsString()).isEqualTo(channel);
    }

    @Test
    void anUnrecordedTestedVersionIsNull() {
        server("Paper", "26.3", OptionalInt.empty());
        JsonObject data = data("x", new LinkedHashMap<>());
        assertThat(data.get("testedPaper").isJsonNull()).isTrue();
        assertThat(data.getAsJsonObject("software").get("build").isJsonNull()).isTrue();
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({"1.21.8, 1.21.8, 60", "26.2, 26.2, 135", "26.3, 26.3, 258", "26.4.1, 26.3, 258", "1.21.7, 26.3, 258"})
    void theTestedBuildIsTheOneForTheRunningVersionOrTheNewest(String running, String minecraft, int tested) {
        server("Paper", running, OptionalInt.of(1));
        assertThat(data("x", ServerInfoHandler.supportedPaper()).get("testedPaper").toString())
                .isEqualTo("{\"minecraftVersion\":\"" + minecraft + "\",\"build\":" + tested + "}");
    }

    private static String apiVersion() throws IOException {
        ClassLoader loader = Bukkit.class.getClassLoader();
        URL api = loader.getResource("apiVersioning.json");
        if (api == null) { // Paper 1.21.8 has only what Maven writes.
            var maven = new Properties();
            try (InputStream in = loader.getResourceAsStream("META-INF/maven/io.papermc.paper/paper-api/pom.properties")) {
                maven.load(in);
            }
            return maven.getProperty("version");
        }
        assertThat(api.toString()).contains("paper-api");
        try (InputStream in = api.openStream()) {
            return new Gson().fromJson(new InputStreamReader(in, StandardCharsets.UTF_8), JsonObject.class)
                    .get("version").getAsString();
        }
    }

    @Test
    void theSupportedVersionsAreOrderedAndIncludeTheApiOfThisTestRun() throws Exception {
        String version = apiVersion();
        var supported = ServerInfoHandler.supportedPaper();
        assertThat(List.copyOf(supported.keySet())).isSortedAccordingTo(Comparator.comparing(Runtime.Version::parse));
        assertThat(supported).containsKey(version.replaceAll("(\\.build|-R0).*", ""));
        if (version.contains(".build.")) {
            assertThat(version).startsWith(supported.lastEntry().getKey() + ".build." + supported.lastEntry().getValue());
        }
    }

    @Test
    void valuesOverTheirLimits() {
        server("S".repeat(63) + "\uD83D\uDE00", "1".repeat(33), OptionalInt.of(Integer.MAX_VALUE));
        String[] names = {"java.version", "java.vendor", "os.name", "os.version", "os.arch"};
        String[] before = new String[names.length];
        try {
            for (int i = 0; i < names.length; i++) {
                before[i] = System.setProperty(names[i], "v".repeat(500));
            }
            JsonObject data = data("x", builds("26.3", 9_999_999));
            JsonObject software = data.getAsJsonObject("software");
            assertThat(software.get("name").getAsString()).isEqualTo("S".repeat(63));
            assertThat(software.get("minecraftVersion").getAsString()).hasSize(32);
            assertThat(software.get("build").getAsInt()).isEqualTo(1_000_000);
            assertThat(data.getAsJsonObject("testedPaper").get("build").getAsInt()).isEqualTo(1_000_000);
            assertThat(data.getAsJsonObject("java").get("version").getAsString()).hasSize(64);
            assertThat(data.getAsJsonObject("java").get("vendor").getAsString()).hasSize(128);
            assertThat(data.getAsJsonObject("os").get("name").getAsString()).hasSize(64);
            assertThat(data.getAsJsonObject("os").get("version").getAsString()).hasSize(128);
            assertThat(data.getAsJsonObject("os").get("arch").getAsString()).hasSize(32);

            server(" ", "26.3", OptionalInt.of(-1));
            System.setProperty("java.vendor", "");
            data = data("x", new LinkedHashMap<>());
            assertThat(data.getAsJsonObject("software").get("name").getAsString()).isEqualTo("unknown");
            assertThat(data.getAsJsonObject("software").get("build").getAsInt()).isZero();
            assertThat(data.getAsJsonObject("java").get("vendor").getAsString()).isEqualTo("unknown");
        } finally {
            for (int i = 0; i < names.length; i++) {
                System.setProperty(names[i], before[i]);
            }
        }
    }

    @Test
    void theValuesAreReadOnce() {
        server("Paper", "26.3", OptionalInt.of(258));
        int[] reads = {0};
        ServerInfoHandler handler = new ServerInfoHandler(() -> true, () -> {
            reads[0]++;
            return build;
        }, () -> "x", new LinkedHashMap<>());
        ask(handler);
        ask(handler);
        assertThat(socket.frames()).hasSize(2);
        assertThat(socket.frames().get(1).get("payload")).isEqualTo(socket.frames().get(0).get("payload"));
        assertThat(reads[0]).isEqualTo(1);
    }

    /** A separate process really started with the password, which a property set later would not show. */
    @Test
    void aPasswordInTheStartParametersIsInNoFrame(@TempDir Path directory) throws Exception {
        Path output = directory.resolve("frames.txt");
        // The arguments are constants of this test, its class path and its temporary folder; no shell interprets them.
        // nosemgrep: java_inject_rule-CommandInjection, java.lang.security.audit.command-injection-process-builder.command-injection-process-builder
        ProcessBuilder start = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Ddb.password=" + MARKER, "-cp", System.getProperty("surefire.test.class.path",
                System.getProperty("java.class.path")), Child.class.getName(), directory.toString(), MARKER);
        Process child = start.redirectErrorStream(true).redirectInput(new File("/dev/null")).redirectOutput(
                output.toFile()).start();
        assertThat(child.waitFor(60, TimeUnit.SECONDS)).isTrue();
        String text = Files.readString(output);
        assertThat(child.exitValue()).as(text).isZero();
        assertThat(text).contains("control:true", "\"server.info.result\"", "\"plugins.snapshot\"", "\"status\"",
                "\"notLoaded\"");
        assertThat(text).doesNotContain(MARKER);
    }

    /** Prints the frames of the feature, and whether this process can see the password at all. */
    public static final class Child {
        public static void main(String[] args) throws Exception {
            System.out.println("control:" + ManagementFactory.getRuntimeMXBean().getInputArguments().toString()
                    .contains(args[1]));
            MockBukkit.mock();
            MockBukkit.createMockPlugin("Economy");
            RecordingChannel socket = new RecordingChannel();
            CloudChannel channel = CloudTestAccess.framed(socket);
            ask(new ServerInfoHandler(() -> true), channel);
            LinkedBlockingQueue<Runnable> mainThread = new LinkedBlockingQueue<>();
            PluginInventory inventory = new PluginInventory(mainThread::add);
            ServerMonitorManager monitor = new ServerMonitorManager(System::currentTimeMillis, () -> false);
            new AgentTelemetry(monitor, () -> true, System::currentTimeMillis, Runnable::run, read -> { },
                    live -> null)
                    .describing(inventory, live -> true).onWelcome(channel);
            mainThread.take().run();
            socket.frames().forEach(System.out::println);
            System.exit(0);
        }
    }

    private void server(String brand, String minecraft, OptionalInt number) {
        when(build.brandName()).thenReturn(brand);
        when(build.minecraftVersionId()).thenReturn(minecraft);
        when(build.buildNumber()).thenReturn(number);
    }

    private static SequencedMap<String, Integer> builds(String minecraft, int number) {
        return new LinkedHashMap<>(Map.of(minecraft, number));
    }

    private JsonObject data(String apiVersion, SequencedMap<String, Integer> supported) {
        ask(new ServerInfoHandler(() -> true, () -> build, () -> apiVersion, supported));
        return socket.frames().getLast().getAsJsonObject("payload").getAsJsonObject("data");
    }

    private void ask(ServerInfoHandler handler) {
        ask(handler, CloudTestAccess.framed(socket));
    }

    private static void ask(ServerInfoHandler handler, CloudChannel channel) {
        CloudRequest request = mock(CloudRequest.class);
        when(request.id()).thenReturn(ID);
        when(request.payload()).thenReturn(new JsonObject());
        handler.handle(request, channel);
    }
}
