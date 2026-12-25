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
import com.ultikits.ultitools.commands.tabcomplete.MethodInvocationCompleter;
import com.ultikits.ultitools.commands.tabcomplete.TabCompletionContext;
import com.ultikits.ultitools.contract.RecordingChannel;
import com.ultikits.ultitools.manager.CommandCompletionHandler;
import com.ultikits.ultitools.manager.CommandExecutionManager;
import com.ultikits.ultitools.websocket.CloudLimits;
import com.ultikits.ultitools.websocket.CloudRequest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.IntStream;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.server.TabCompleteEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredListener;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

/** {@code command.complete}: every answer is checked as the frame that was sent. */
@DisplayName("Command completion")
@Timeout(value = 60, unit = TimeUnit.SECONDS)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class CommandCompletionHandlerTest {

    private static final String MARKER = "zq7Marker-Hunter2";

    private ServerMock server;
    private CommandSender sender;
    private CommandExecutionManager manager;
    private CommandCompletionHandler handler;
    private ScheduledExecutorService timers;
    private RecordingChannel sent;
    private FramedChannel channel;
    private final AtomicBoolean open = new AtomicBoolean(true);
    private final BlockingQueue<Runnable> serverThread = new LinkedBlockingQueue<>();
    private final AtomicInteger asked = new AtomicInteger();
    private final List<String> log = new CopyOnWriteArrayList<>();
    private Plugin listening;

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock(spy(new ServerMock()));
        sender = mock(CommandSender.class);
        when(sender.hasPermission(any(String.class))).thenReturn(true);
        doReturn(sender).when(server).createCommandSender(any());
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override public void publish(LogRecord record) { log.add(record.getMessage() + " " + record.getThrown()); }
            @Override public void flush() {
                // Records are kept in memory; there is nothing to flush.
            }
            @Override public void close() {
                // Records are kept in memory; there is nothing to close.
            }
        });
        TestHelper.mockUltiToolsInstance(plugin -> lenient().when(plugin.getLogger()).thenReturn(logger));
        manager = new CommandExecutionManager();
        log.clear();
        timers = Executors.newSingleThreadScheduledExecutor();
        handler = new CommandCompletionHandler(() -> manager, () -> true, serverThread::add, timers);
        sent = new RecordingChannel();
        channel = new FramedChannel(sent::accept, open::get, CloudLimits::defaults, Ulid::next, () -> 1000L);
    }

    @AfterEach
    void tearDown() {
        handler.shutdown();
        timers.shutdownNow();
        MockBukkitHelper.safeUnmock();
    }

    @ParameterizedTest
    @ValueSource(strings = {"op ", "/op ", "OP ", "minecraft:op ", "/Minecraft:Op  ste", "  /  op   ", "op\u00a0", "op\u2003x",
            "zap ", "minecraft:zap x", "ulticloud login ", "/ultitools:ULTICLOUD  logout  x"})
    void aLineThePanelMayNotRunGetsNothingAndNoCompleterIsAsked(String input) throws Exception {
        register("minecraft", "op", List.of(), "Steve");
        register("minecraft", "zap", List.of("stop"), "now");
        register("ultitools", "ulticloud", List.of(), "login");

        JsonObject data = complete(input);

        assertThat(data.getAsJsonArray("suggestions")).isEmpty();
        assertThat(data.get("truncated").getAsBoolean()).isFalse();
        assertThat(asked).hasValue(0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/", "o", "/O", "  o", "z", "minecraft:", "minecraft:o", "s"})
    void theFirstWordNeverOffersABlockedCommandUnderAnySpelling(String input) throws Exception {
        register("minecraft", "op", List.of(), "x");
        register("minecraft", "zap", List.of("stop"), "x");
        register("shop", "oracle", List.of("sell"), "x");

        List<String> names = suggestions(complete(input));

        assertThat(names).doesNotContain("op", "minecraft:op", "zap", "minecraft:zap", "stop", "minecraft:stop");
        if (input.isEmpty() || input.endsWith("o") || input.endsWith("O")) {
            assertThat(input.startsWith("minecraft") ? List.of("oracle") : names).contains("oracle");
        }
    }

    @Test
    void anEmptiedBlocklistOffersTheSameCommandsAgain() throws Exception {
        register("minecraft", "op", List.of(), "Steve");
        manager.setBlockedCommands(Collections.emptySet());

        assertThat(suggestions(complete("op"))).contains("op");
        assertThat(suggestions(complete("minecraft:op "))).containsExactly("Steve");
    }

    @Test
    void theFixedLoginRuleAlsoRemovesTheSuggestionThatWouldLeadToIt() throws Exception {
        manager.setBlockedCommands(Collections.emptySet());
        register("ultitools", "ulticloud", List.of(), "login", "logout", "status");

        assertThat(suggestions(complete("ulticloud "))).containsExactly("status");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {"\"warp sp\"|5", "\"/warp sp\"|6", "\"warp \"|5",
            "\"  /  warp   a    sp\"|17", "\"warp a \"|7", "\"warp a   \"|9"})
    void startPointsIntoTheTextAsTyped(String input, int start) throws Exception {
        register("shop", "warp", List.of(), "spawn");

        JsonObject data = complete(input);

        assertThat(data.get("start").getAsInt()).isEqualTo(start);
        assertThat(suggestions(data)).containsExactly("spawn");
    }

    @Test
    void whatTheContractCannotCarryIsLeftOutAndTheRestIsSent() throws Exception {
        register("shop", "warp", List.of(), "spawn", "", "x".repeat(257), null, "y".repeat(256), "spawn");

        JsonObject data = complete("warp ");

        assertThat(suggestions(data)).containsExactly("spawn", "y".repeat(256));
        assertThat(data.get("truncated").getAsBoolean()).isTrue();
    }

    @ParameterizedTest
    @CsvSource({"99,99,false", "100,100,false", "101,100,true"})
    void atMostAHundredAreSent(int offered, int expected, boolean truncated) throws Exception {
        register("shop", "warp", List.of(), IntStream.range(0, offered).mapToObj(i -> "p" + i).toArray(String[]::new));

        JsonObject data = complete("warp p");

        assertThat(suggestions(data)).hasSize(expected).startsWith("p0", "p1");
        assertThat(data.get("truncated").getAsBoolean()).isEqualTo(truncated);
    }

    @Test
    void anInputWhoseEndLiesBeyondTheLargestStartIsStillAnsweredWithinTheContract() throws Exception {
        register("shop", "warp", List.of(), "spawn");

        // 1000 characters for the contract, but almost 2000 UTF-16 units, which is what start counts.
        JsonObject data = complete("warp " + "\uD83D\uDE00".repeat(994) + " ");

        assertThat(data.get("start").getAsInt()).isEqualTo(1000);
        assertThat(suggestions(data)).isEmpty();
        assertThat(data.get("truncated").getAsBoolean()).isTrue();
    }

    @Test
    void unfilteredAnswersAreReducedToTheTypedWordAsTheConsoleDoes() throws Exception {
        register("shop", "warp", List.of(), "Spawn", "arena", "minecraft:sand", "shop");

        assertThat(suggestions(complete("warp s"))).containsExactly("Spawn", "shop");
        assertThat(suggestions(complete("warp san"))).containsExactly("minecraft:sand");
        assertThat(suggestions(complete("warp zzz"))).isEmpty();
    }

    @Test
    void theAsynchronousEventIsAskedFirstOffTheServerThreadAsTheCommandSender() throws Exception {
        register("shop", "warp", List.of(), "own");
        List<Object> seen = new ArrayList<>();
        listen(new Listener() {
            @EventHandler
            public void on(AsyncTabCompleteEvent event) {
                seen.addAll(List.of(event.getSender(), event.getBuffer(), event.isCommand(), event.isAsynchronous()));
                event.setCompletions(List.of("fromEvent", "op"));
            }
        });

        assertThat(suggestions(complete("/warp  "))).containsExactly("fromEvent", "op");
        assertThat(seen).containsExactly(sender, "/warp ", true, true);
        assertThat(asked).hasValue(0);
        assertThat(suggestions(complete("o"))).as("a blocked first word from another plugin").isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {"\"\"|0", "/|1", "o|0", "/o|1", "\" /o\"|2"})
    void aCommandNameAnEventGivesWithTheSlashOfItsBufferIsTheNameWithoutIt(String input, int start) throws Exception {
        register("minecraft", "op", List.of(), "x");
        register("shop", "oracle", List.of(), "x");
        listen(new Listener() {
            @EventHandler
            public void on(AsyncTabCompleteEvent event) {
                event.setCompletions(List.of("/op", "/minecraft:op", "//op", "/oracle"));
            }
        });

        JsonObject data = complete(input);

        assertThat(suggestions(data)).containsExactly("oracle");
        assertThat(data.get("start").getAsInt()).isEqualTo(start);
    }

    @Test
    void theSynchronousEventMayGiveNamesWithThatSlashToo() throws Exception {
        register("minecraft", "op", List.of(), "x");
        register("shop", "oracle", List.of(), "x");
        register("edit", "/wand", List.of(), "x");
        listen(new Listener() {
            @EventHandler
            public void on(TabCompleteEvent event) {
                event.setCompletions(List.of("/op", "/oracle", "//wand", "/wand"));
            }
        });

        assertThat(suggestions(complete("o"))).containsExactly("oracle", "/wand");
        assertThat(suggestions(complete("oracle "))).as("an argument is not a command name")
                .containsExactly("/op", "/oracle", "//wand", "/wand");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/wand", "//wand"})
    void aNameThatReallyStartsWithASlashKeepsIt(String given) throws Exception {
        register("edit", "/wand", List.of(), "x");
        listen(new Listener() {
            @EventHandler
            public void on(AsyncTabCompleteEvent event) {
                event.setCompletions(List.of(given));
            }
        });

        JsonObject data = complete("//wa");

        assertThat(suggestions(data)).containsExactly("/wand");
        assertThat(data.get("start").getAsInt()).isEqualTo(1);
    }

    @Test
    void aListenerOfADisabledPluginIsNotAsked() throws Exception {
        register("shop", "warp", List.of(), "own");
        Plugin disabled = mock(Plugin.class);
        RegisteredListener listener = new RegisteredListener(new Listener() { },
                (ignored, event) -> ((AsyncTabCompleteEvent) event).setCompletions(List.of("fromDisabled")),
                EventPriority.NORMAL, disabled, false);
        AsyncTabCompleteEvent.getHandlerList().register(listener);
        try {
            assertThat(suggestions(complete("warp "))).containsExactly("own");
            when(disabled.isEnabled()).thenReturn(true);
            assertThat(suggestions(complete("warp "))).containsExactly("fromDisabled");
        } finally {
            AsyncTabCompleteEvent.getHandlerList().unregister(listener);
        }
    }

    @Test
    void aFailingSuggestMethodOfARealRequestIsLoggedWithoutWhatWasTyped() throws Exception {
        var method = new MethodInvocationCompleter.Compiled(this, "suggestFailing");
        server.getCommandMap().register("shop", new Command("pay") {
            @Override public boolean execute(CommandSender by, String label, String[] args) { return true; }
            @Override public List<String> tabComplete(CommandSender by, String alias, String[] args) {
                return method.complete(TabCompletionContext.builder().sender(by).commandName("pay").args(args)
                        .currentArgIndex(0).partialArg(args[0]).executorInstance(CommandCompletionHandlerTest.this).build());
            }
        });
        List<LogRecord> records = new CopyOnWriteArrayList<>();
        Handler capture = new Handler() {
            @Override public void publish(LogRecord record) { records.add(record); }
            @Override public void flush() {
                // Records are kept in memory; there is nothing to flush.
            }
            @Override public void close() {
                // Records are kept in memory; there is nothing to close.
            }
        };
        Logger logger = Logger.getLogger(MethodInvocationCompleter.class.getName());
        logger.addHandler(capture);
        try {
            assertThat(suggestions(complete("pay " + MARKER))).isEmpty();
        } finally {
            logger.removeHandler(capture);
        }
        assertThat(records).singleElement().satisfies(record -> {
            assertThat(record.getThrown()).isNull();
            assertThat(record.getMessage()).contains("java.lang.IllegalStateException").doesNotContain(MARKER);
        });
    }

    @SuppressWarnings("unused") // invoked by name
    public List<String> suggestFailing(CommandSender by, String partial) {
        throw new IllegalStateException("bad " + partial);
    }

    @Test
    void aCancelledEventMeansNoSuggestions() throws Exception {
        register("shop", "warp", List.of(), "own");
        listen(new Listener() {
            @EventHandler
            public void on(AsyncTabCompleteEvent event) {
                event.setCancelled(true);
            }
        });

        assertThat(suggestions(complete("warp "))).isEmpty();
        assertThat(asked).hasValue(0);
    }

    @Test
    void theSynchronousEventMayChangeTheSuggestions() throws Exception {
        register("shop", "warp", List.of(), "own");
        listen(new Listener() {
            @EventHandler
            public void on(TabCompleteEvent event) {
                List<String> changed = new ArrayList<>(event.getCompletions());
                changed.add("added");
                event.setCompletions(changed);
            }
        });

        assertThat(suggestions(complete("warp "))).containsExactly("own", "added");
    }

    @Test
    void failingListenersAndCompletersAreReportedWithoutWhatWasTyped() throws Exception {
        server.getCommandMap().register("shop", new Command("pay") {
            @Override public boolean execute(CommandSender by, String label, String[] args) { return true; }
            @Override public List<String> tabComplete(CommandSender by, String alias, String[] args) {
                throw new IllegalStateException("bad " + String.join(" ", args));
            }
        });

        JsonObject payload = ask("pay " + MARKER);

        assertThat(payload.get("code").getAsString()).isEqualTo("internal_error");
        assertThat(payload.toString()).doesNotContain(MARKER);
        assertThat(log).singleElement().asString().contains("/pay", "java.lang.IllegalStateException", "null")
                .doesNotContain(MARKER);
        ask("pay " + MARKER);
        assertThat(log).as("at most one line a minute").hasSize(1);
    }

    @Test
    void aFailingListenerCostsNeitherItsTextNorTheOtherSuggestions() throws Exception {
        register("shop", "warp", List.of(), "own" + MARKER);
        listen(new Listener() {
            @EventHandler
            public void on(AsyncTabCompleteEvent event) {
                throw new IllegalStateException(event.getBuffer());
            }
        });
        List<String> serverLog = new CopyOnWriteArrayList<>();
        Handler capture = new Handler() {
            @Override public void publish(LogRecord record) { serverLog.add(record.getMessage() + record.getThrown()); }
            @Override public void flush() {
                // Records are kept in memory; there is nothing to flush.
            }
            @Override public void close() {
                // Records are kept in memory; there is nothing to close.
            }
        };
        server.getLogger().addHandler(capture);
        try {
            assertThat(suggestions(complete("warp own" + MARKER))).containsExactly("own" + MARKER);
        } finally {
            server.getLogger().removeHandler(capture);
        }
        assertThat(serverLog).noneMatch(line -> line.contains(MARKER));
        assertThat(log).singleElement().asString().contains("java.lang.IllegalStateException").doesNotContain(MARKER);
    }

    @Test
    void aBlockedServerThreadGetsOneTaskHoweverMuchIsTyped() throws Exception {
        register("shop", "warp", List.of(), "own");
        loadWhatTheFirstAnswerLoads();
        long started = System.nanoTime();
        for (int i = 0; i < 60; i++) {
            handler.handle(request("warp " + i), channel);
        }
        while (sent.frames().size() < 60) {
            assertThat(System.nanoTime() - started).isLessThan(TimeUnit.MILLISECONDS.toNanos(3000));
            Thread.sleep(10);
        }
        assertThat(sent.frames()).allMatch(frame -> frame.getAsJsonObject("payload").get("code").getAsString()
                .equals("internal_error"));
        assertThat(serverThread).hasSize(1);

        serverThread.take().run();
        assertThat(asked).as("a request that ran out of time is not computed").hasValue(0);
        assertThat(suggestions(complete("warp "))).containsExactly("own");
        assertThat(sent.frames()).hasSize(61);
    }

    @Test
    void aListenerThatNeverReturnsStillLeavesEveryRequestAnswered() throws Exception {
        loadWhatTheFirstAnswerLoads();
        CountDownLatch release = new CountDownLatch(1);
        listen(new Listener() {
            @EventHandler
            public void on(AsyncTabCompleteEvent event) throws InterruptedException {
                release.await();
            }
        });
        long started = System.nanoTime();
        handler.handle(request("warp " + MARKER), channel);
        handler.handle(request("warp b"), channel);
        while (sent.frames().size() < 2) {
            assertThat(System.nanoTime() - started).isLessThan(TimeUnit.MILLISECONDS.toNanos(3000));
            Thread.sleep(10);
        }
        for (int i = 0; i < 500 && log.isEmpty(); i++) {
            Thread.sleep(10);
        }
        assertThat(log).as("one line that names the plugin").singleElement().asString()
                .contains("2500 ms", "listener of " + listening.getName()).doesNotContain(MARKER);
        release.countDown();
        register("shop", "warp", List.of(), "own");
        assertThat(suggestions(complete("warp "))).containsExactly("own");
        assertThat(asked).as("only the request that was still open reached the server thread").hasValue(1);
        assertThat(serverThread).isEmpty();
    }

    @Test
    void aClosedConnectionIsNeitherComputedNorAnswered() throws Exception {
        register("shop", "warp", List.of(), "own");
        handler.handle(request("warp "), channel);
        Runnable task = serverThread.take();
        open.set(false);
        task.run();

        assertThat(asked).hasValue(0);
        assertThat(sent.frames()).isEmpty();
    }

    // ------------------------------------------------------------------ helpers

    private void register(String prefix, String name, List<String> aliases, String... answers) {
        server.getCommandMap().register(prefix, new Command(name, "", "", aliases) {
            @Override public boolean execute(CommandSender by, String label, String[] args) { return true; }
            @Override public List<String> tabComplete(CommandSender by, String alias, String[] args) {
                asked.incrementAndGet();
                return new ArrayList<>(java.util.Arrays.asList(answers));
            }
        });
    }

    private void listen(Listener listener) {
        listening = MockBukkit.createMockPlugin();
        server.getPluginManager().registerEvents(listener, listening);
    }

    /** Checking the first frame loads the contract's schemas, which on a busy machine outlasts what a timing allows. */
    private void loadWhatTheFirstAnswerLoads() throws InterruptedException {
        complete("");
        sent.clear();
    }

    private static CloudRequest request(String input) {
        JsonObject payload = new JsonObject();
        payload.addProperty("input", input);
        return new CloudRequest(Ulid.next(), "command.complete", 1000L, null, payload);
    }

    /** Sends one request, runs the server thread until the answer is there, and returns its payload. */
    private JsonObject ask(String input) throws InterruptedException {
        int before = sent.frames().size();
        handler.handle(request(input), channel);
        while (sent.frames().size() == before) {
            Runnable task = serverThread.poll(5, TimeUnit.MILLISECONDS);
            if (task != null) {
                task.run();
            }
        }
        return sent.frames().get(before).getAsJsonObject("payload");
    }

    private JsonObject complete(String input) throws InterruptedException {
        JsonObject payload = ask(input);
        assertThat(payload.get("status").getAsString()).as(payload.toString()).isEqualTo("ok");
        return payload.getAsJsonObject("data");
    }

    private static List<String> suggestions(JsonObject data) {
        List<String> suggestions = new ArrayList<>();
        data.getAsJsonArray("suggestions").forEach(text -> suggestions.add(text.getAsString()));
        return suggestions;
    }
}
