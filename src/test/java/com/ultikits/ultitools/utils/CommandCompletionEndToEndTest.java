package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import com.destroystokyo.paper.event.server.AsyncTabCompleteEvent;
import com.google.gson.JsonObject;
import com.ultikits.ultitools.manager.ErrorReportCollector;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Stream;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

/** Command completion through the production wiring, on the in-process gateway. */
@DisplayName("Command completion on the live connection")
@Timeout(value = 120, unit = TimeUnit.SECONDS)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class CommandCompletionEndToEndTest {

    private static final String SETTING = "ultipanel.capabilities.commands";
    /** Typed as input only; no completer returns it and no command is named after it. */
    private static final String MARKER = "zq7Marker-Hunter2";

    @TempDir
    Path temp;

    private ServerMock server;
    private V2StubSession session;
    private final List<String> logged = new CopyOnWriteArrayList<>();
    private final Handler capture = new Handler() {
        @Override public void publish(LogRecord record) { logged.add(text(record)); }
        @Override public void flush() {
            // Records are kept in memory; there is nothing to flush.
        }
        @Override public void close() {
            // Records are kept in memory; there is nothing to close.
        }
    };

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock(spy(new ServerMock()));
        CommandSender sender = mock(CommandSender.class);
        when(sender.hasPermission(any(String.class))).thenReturn(true);
        doReturn(sender).when(server).createCommandSender(any());
        Logger.getLogger("").addHandler(capture);
        session = new V2StubSession(temp, server).realCommands();
    }

    @AfterEach
    void tearDown() throws Exception {
        Logger.getLogger("").removeHandler(capture);
        session.close();
        MockBukkitHelper.safeUnmock();
    }

    @Test
    void aThirdPartyCommandAnswersWithItsOwnSuggestions() throws Exception {
        session.config().set(SETTING, true);
        register("warp", args -> List.of("spawn", "shop", "arena"));
        start();

        JsonObject data = complete("/warp s", 1).getAsJsonObject("data");

        assertThat(data.toString())
                .isEqualTo("{\"start\":6,\"suggestions\":[\"spawn\",\"shop\"],\"truncated\":false}");
        assertThat(complete("op ", 2).getAsJsonObject("data").getAsJsonArray("suggestions")).isEmpty();
        assertThat(session.actions()).isEmpty();
        assertThat(session.stub().accessLog().count("WS-INVALID")).isZero();
    }

    @Test
    void withCommandsOffTheCapabilityIsDeclaredAndTheAnswerNamesTheSetting() throws Exception {
        start();

        assertThat(session.reply("hello", 1).toString()).contains("\"commands:complete\"").doesNotContain("\"commands\"");
        JsonObject payload = complete(MARKER, 1);
        assertThat(payload.get("code").getAsString()).isEqualTo("disabled_by_config");
        assertThat(payload.getAsJsonObject("details").get("setting").getAsString()).isEqualTo(SETTING);
        assertThat(traces()).noneMatch(line -> line.contains(MARKER));
    }

    @Test
    void theInputLeavesNoTraceEvenWhenTheCompleterQuotesItInItsException() throws Exception {
        session.config().set(SETTING, true);
        register("login", args -> { throw new IllegalStateException("bad value " + String.join(" ", args)); });
        ErrorReportCollector errors = new ErrorReportCollector();
        try {
            session.start(plugin -> {
                lenient().when(plugin.isEnabled()).thenReturn(true);
                lenient().when(plugin.getErrorReportCollector()).thenReturn(errors);
            });

            assertThat(complete("login " + MARKER, 1).get("code").getAsString()).isEqualTo("internal_error");
            complete(MARKER, 2);
            complete("op " + MARKER, 3);
            session.pass(1500);

            assertThat(errors.drainErrors(100).toString()).doesNotContain(MARKER);
            assertThat(traces()).anyMatch(line -> line.contains("/login"));
            assertThat(traces()).noneMatch(line -> line.contains(MARKER));

            // The same search finds the marker once it is really recorded.
            session.plugin().getLogger().warning("control " + MARKER);
            assertThat(traces()).anyMatch(line -> line.contains(MARKER));
        } finally {
            errors.shutdown();
        }
    }

    @Test
    void disablingTheFrameworkEndsTheCompletionThread() throws Exception {
        session.config().set(SETTING, true);
        AtomicReference<Thread> answering = new AtomicReference<>();
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void on(AsyncTabCompleteEvent event) {
                answering.set(Thread.currentThread());
            }
        }, MockBukkit.createMockPlugin());
        start();
        complete("warp ", 1);
        assertThat(answering.get().isAlive()).isTrue();

        session.close();

        answering.get().join(TimeUnit.SECONDS.toMillis(10));
        assertThat(answering.get().isAlive()).as("an idle thread would live for 30 seconds").isFalse();
    }

    private void start() throws Exception {
        session.start(plugin -> lenient().when(plugin.isEnabled()).thenReturn(true));
    }

    private JsonObject complete(String input, int count) throws InterruptedException {
        JsonObject payload = new JsonObject();
        payload.addProperty("input", input);
        String id = session.send("command.complete", null, payload).get("id").getAsString();
        JsonObject reply = session.reply("command.complete.result", count);
        assertThat(reply.get("replyTo").getAsString()).isEqualTo(id);
        return reply.getAsJsonObject("payload");
    }

    /** Every log record, action-log entry and frame sent besides the answers, and every file the framework wrote. */
    private List<String> traces() throws Exception {
        List<String> traces = new CopyOnWriteArrayList<>(logged);
        session.pluginLog().forEach(record -> traces.add(text(record)));
        session.actions().forEach(entry -> traces.add(entry.getAction() + " " + entry.getTarget() + " "
                + entry.getReason()));
        for (String type : List.of("log.lines", "error.report", "command.result", "error", "history.request.result")) {
            session.stub().gateway().received(type).forEach(frame -> traces.add(frame.toString()));
        }
        try (Stream<Path> files = Files.walk(session.serverRoot())) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                traces.add(new String(Files.readAllBytes(file), java.nio.charset.StandardCharsets.UTF_8));
            }
        }
        return traces;
    }

    private static String text(LogRecord record) {
        StringBuilder text = new StringBuilder(String.valueOf(record.getMessage()));
        if (record.getParameters() != null) {
            text.append(List.of(record.getParameters()));
        }
        for (Throwable cause = record.getThrown(); cause != null; cause = cause.getCause()) {
            text.append('\n').append(cause);
        }
        return text.toString();
    }

    private interface Completer {
        List<String> complete(String[] args);
    }

    private void register(String name, Completer completer) {
        server.getCommandMap().register("shop", new Command(name) {
            @Override public boolean execute(CommandSender sender, String label, String[] args) { return true; }
            @Override public List<String> tabComplete(CommandSender sender, String alias, String[] args) {
                return completer.complete(args);
            }
        });
    }
}
