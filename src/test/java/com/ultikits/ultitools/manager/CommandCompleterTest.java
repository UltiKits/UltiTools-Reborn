package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.suggestion.Suggestions;
import com.ultikits.ultitools.commands.tabcomplete.MethodInvocationCompleter;
import com.ultikits.ultitools.commands.tabcomplete.TabCompletionContext;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.TestHelper;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

/** The Brigadier side of completion, on a dispatcher shaped like the vanilla one. */
@DisplayName("Command completer")
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class CommandCompleterTest {

    private final CommandDispatcher<Object> dispatcher = new CommandDispatcher<>();
    private final CompletableFuture<Suggestions> late = new CompletableFuture<>();
    private CommandCompleter completer;
    private Function<String, ParseResults<Object>> brigadier;

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        ServerMock server = MockBukkit.mock();
        CommandSender sender = mock(CommandSender.class);
        when(sender.hasPermission(any(String.class))).thenReturn(true);
        for (String name : List.of("op", "warp")) {
            server.getCommandMap().register("shop", new Command(name) {
                @Override public boolean execute(CommandSender by, String label, String[] args) { return true; }
                @Override public List<String> tabComplete(CommandSender by, String alias, String[] args) {
                    return List.of("spawn");
                }
            });
        }
        dispatcher.register(LiteralArgumentBuilder.literal("gamemode")
                .then(LiteralArgumentBuilder.literal("creative")).then(LiteralArgumentBuilder.literal("survival")));
        dispatcher.register(LiteralArgumentBuilder.literal("kill").then(RequiredArgumentBuilder.argument("who",
                StringArgumentType.greedyString()).suggests((context, builder) ->
                builder.createOffset(builder.getInput().indexOf('[') + 1).suggest("type=").buildFuture())));
        dispatcher.register(LiteralArgumentBuilder.literal("later").then(RequiredArgumentBuilder.argument("what",
                StringArgumentType.word()).suggests((context, builder) -> late)));
        dispatcher.register(LiteralArgumentBuilder.literal("execute")
                .then(LiteralArgumentBuilder.literal("run").redirect(dispatcher.getRoot())));
        completer = new CommandCompleter(new CommandExecutionManager(), sender);
        brigadier = line -> dispatcher.parse(line, new Object());
    }

    @AfterEach
    void tearDown() {
        MockBukkitHelper.safeUnmock();
    }

    @Test
    void aVanillaArgumentIsCompleted() throws Exception {
        var found = completer.complete("gamemode cre", brigadier).get();

        assertThat(found.start()).isEqualTo(9);
        assertThat(found.texts()).containsExactly("creative");
    }

    @Test
    void theCommandNameMayBeTypedInAnyCaseAsWhenItRuns() throws Exception {
        var found = completer.complete("GameMode cre", brigadier).get();

        assertThat(found.start()).isEqualTo(9);
        assertThat(found.texts()).containsExactly("creative");
        assertThat(completer.complete("KILL @e[TY", brigadier).get().start()).isEqualTo(8);
    }

    @Test
    void theReplacementMayStartInsideAWord() throws Exception {
        var found = completer.complete("kill @e[ty", brigadier).get();

        assertThat(found.start()).isEqualTo(8);
        assertThat(found.texts()).containsExactly("type=");
    }

    @Test
    void aNestedCommandLineIsCompletedAndRefusedAsItsOwnLine() throws Exception {
        var allowed = completer.complete("execute run warp s", brigadier).get();
        assertThat(allowed.start()).isEqualTo(17);
        assertThat(allowed.before()).isEqualTo("warp ");
        assertThat(allowed.texts()).containsExactly("spawn");

        assertThat(completer.complete("execute run op ", brigadier).get().texts()).isEmpty();
        assertThat(completer.complete("execute run execute run shop:op ", brigadier).get().texts()).isEmpty();
        var names = completer.complete("execute run o", brigadier).get();
        assertThat(names.start()).isEqualTo(12);
        assertThat(names.texts()).contains("op").allMatch(name -> !name.equals("op") || completer.refuses(names.before() + name));
    }

    @Test
    void suggestionsComputedElsewhereArriveLater() throws Exception {
        var found = completer.complete("later x", brigadier);
        assertThat(found).isNotDone();
        late.complete(new com.mojang.brigadier.suggestion.SuggestionsBuilder("later x", 6).suggest("xyz").build());
        assertThat(found.get().texts()).containsExactly("xyz");
    }

    @Test
    void aFailingSuggestMethodIsLoggedWithoutItsTextOnlyWhileThePanelAsks() {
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
            var method = new MethodInvocationCompleter.Compiled(this, "suggestFailing");
            var context = TabCompletionContext.builder().sender(mock(CommandSender.class)).commandName("pay")
                    .args(new String[]{"hunter2"}).currentArgIndex(0).partialArg("hunter2").executorInstance(this).build();
            CommandExecutionManager.duringPanelCompletion(() -> method.complete(context));
            assertThat(records).singleElement().satisfies(record -> {
                assertThat(record.getThrown()).isNull();
                assertThat(record.getMessage()).contains("suggestFailing", "java.lang.IllegalStateException")
                        .doesNotContain("hunter2");
            });
            method.complete(context);
            assertThat(records.get(1).getThrown()).hasRootCauseMessage("bad hunter2");
        } finally {
            logger.removeHandler(capture);
        }
    }

    @SuppressWarnings("unused") // invoked by name
    public List<String> suggestFailing(CommandSender sender, String partial) {
        throw new IllegalStateException("bad " + partial);
    }
}
