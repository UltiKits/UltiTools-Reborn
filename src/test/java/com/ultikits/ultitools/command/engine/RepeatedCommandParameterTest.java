package com.ultikits.ultitools.command.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import com.mojang.brigadier.tree.CommandNode;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.abstracts.command.CommandMessageTestSupport;
import com.ultikits.ultitools.abstracts.command.CommandTestExtension;
import com.ultikits.ultitools.abstracts.command.validation.ValidatorChain;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@ExtendWith(CommandTestExtension.class)
class RepeatedCommandParameterTest {
    private final CommandSender sender = mock(CommandSender.class);
    private final CommandSourceStack source = CommandTestSupport.source(sender);

    /** The vanilla client formats its input by walking the parsed arguments in map order. */
    @ParameterizedTest
    @CsvSource({
        "swap a 1 b, 3", "near a b, 2", "three a b c, 3", "taken a b c, 3", "tail a b c, 2", "mixed a b, 2",
        "near a b more c, 3", "over a 1 extra, 3", "over a extra words, 2", "okay a 1 b, 3", "okay a 1 b extra, 4"
    })
    void everyArgumentKeepsItsOwnPlaceOnTheClient(String input, int arguments) {
        var client = CommandTestSupport.client(CommandTestSupport.dispatcher(new Fixture(), "test"), source);

        var parsed = client.parse("test " + input, source);

        assertThat(parsed.getReader().canRead()).isFalse();
        var starts = parsed.getContext().getLastChild().getArguments().values().stream()
                .map(argument -> argument.getRange().getStart()).toList();
        assertThat(starts).hasSize(arguments).isSorted();
    }

    @Test void noPathRepeatsAnArgumentName() {
        var root = CommandTestSupport.dispatcher(new Fixture(), "test").getRoot();
        assertThat(repeatedNames(root, Set.of())).isEmpty();
    }

    private static List<String> repeatedNames(CommandNode<CommandSourceStack> node, Set<String> above) {
        List<String> repeated = new ArrayList<>();
        Set<String> names = new HashSet<>(above);
        if (node instanceof ArgumentCommandNode<?, ?> && !names.add(node.getName())) repeated.add(node.getName());
        node.getChildren().forEach(child -> repeated.addAll(repeatedNames(child, names)));
        return repeated;
    }

    @Test void theMethodStillReceivesTheLastValue() throws Exception {
        assertThat(run("swap first 1 second")).containsExactly("swap second 1");
        assertThat(run("near first second")).containsExactly("near second");
        assertThat(run("three a b c")).containsExactly("three c");
        assertThat(run("taken a b c")).containsExactly("taken b c");
        assertThat(run("tail a b c")).containsExactly("tail b c");
        assertThat(run("tail a")).containsExactly("tail ");
        assertThat(run("okay a 1 b")).containsExactly("okay a 1 b");
    }

    @Test void formatsThatShareARepeatedNodeBothRun() throws Exception {
        assertThat(run("near a b")).containsExactly("near b");
        assertThat(run("near a b more c")).containsExactly("nearMore b c");
    }

    @Test void aCommandRegisteredAgainRunsThroughTheTreePlayersAlreadyHave() throws Exception {
        var logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        try (var bukkit = mockStatic(Bukkit.class); var ulti = mockStatic(UltiTools.class)) {
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
            var plugin = mock(UltiTools.class);
            when(plugin.isEnabled()).thenReturn(true);
            ulti.when(UltiTools::getInstance).thenReturn(plugin);
            var lifecycle = CommandTestSupport.lifecycle(plugin);
            var engine = new CommandEngine(new StringNativeArgumentTypes(), logger);
            var owner = new Object();
            var first = new Fixture();
            var second = new Fixture();
            engine.register(owner, "Repeats", first, "", "", false, List.of("test"));
            var sent = lifecycle.fire().getDispatcher();
            sent.execute("test swap a 1 b", source);

            engine.unregister(owner);
            assertThatThrownBy(() -> sent.execute("test swap a 1 b", source)).isInstanceOf(CommandSyntaxException.class);
            engine.register(owner, "Repeats", second, "", "", false, List.of("test"));
            sent.execute("test swap c 2 d", source);

            assertThat(first.calls).containsExactly("swap b 1");
            assertThat(second.calls).containsExactly("swap d 2");
        }
    }

    @Test void aLiteralWithTheReplacementNameStaysASeparateCommand() throws Exception {
        assertThat(run("mixed a b")).containsExactly("mixed b");
        assertThat(run("mixed a key_")).containsExactly("literal a");
    }

    @Test void surplusTextStillGetsTheUsageReply() throws Exception {
        List<String> replies = new ArrayList<>();
        doAnswer(call -> replies.add(CommandMessageTestSupport.plain(call.getArgument(0))))
                .when(sender).sendMessage(any(Component.class));

        assertThat(run("over a 1 extra")).isEmpty();

        assertThat(replies).singleElement().asString().endsWith("/test over <args> <count>");
    }

    @Test void eachRepeatedNameWarnsOnceAndTheCommandsStillRegister() {
        var logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        List<LogRecord> records = new ArrayList<>();
        logger.addHandler(new Handler() {
            @Override public void publish(LogRecord record) { records.add(record); }
            @Override public void flush() {
                // Records go directly into the list, so there is nothing to flush.
            }
            @Override public void close() {
                // The in-memory handler owns no resources to release.
            }
        });

        try (var bukkit = mockStatic(Bukkit.class); var ulti = mockStatic(UltiTools.class)) {
            var plugin = mock(UltiTools.class);
            ulti.when(UltiTools::getInstance).thenReturn(plugin);
            CommandTestSupport.lifecycle(plugin);
            var engine = new CommandEngine(new StringNativeArgumentTypes(), logger);
            var owner = new Object();

            assertThat(engine.register(owner, "Repeats", new Fixture(), "", "", false, List.of("test"))).isTrue();

            assertThat(engine.ownerByLabel("test")).isSameAs(owner);
        }
        assertThat(records).allSatisfy(record -> assertThat(record.getLevel()).isEqualTo(Level.WARNING))
                .extracting(LogRecord::getMessage).containsExactlyInAnyOrder(
                        warning("swap", "swap <key> <count> <key>", "<key2>", "key2"),
                        warning("near", "near <key> <key>", "<key2>", "key2"),
                        warning("nearMore", "near <key> <key> more <other>", "<key2>", "key2"),
                        warning("three", "three <key> <key> <key>", "<key2>", "key2"),
                        warning("taken", "taken <key> <key> <key2>", "<key3>", "key3"),
                        warning("tail", "tail <key> <key...>", "<key2...>", "key2"),
                        warning("mixed", "mixed <key> <key>", "<key2>", "key2"));
    }

    private static String warning(String method, String format, String placeholder, String name) {
        return "Command owner 'Repeats': " + Fixture.class.getName() + "#" + method + " [" + format
                + "] uses the parameter name 'key' more than once. The command still runs, but the method receives"
                + " only the last value. The earlier ones are lost, so the command can act on the wrong target. Rename the repeated placeholder, for example " + placeholder
                + ", and add a @CmdParam(\"" + name + "\") parameter for it.";
    }

    private List<String> run(String input) throws Exception {
        var fixture = new Fixture();
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
            CommandTestSupport.dispatcher(fixture, "test").execute("test " + input, source);
        }
        return fixture.calls;
    }

    @CmdExecutor(alias = "test")
    static class Fixture extends BaseCommandExecutor {
        final List<String> calls = new ArrayList<>();
        Fixture() { super(ValidatorChain.builder().build()); }
        @Override protected void handleHelp(CommandSender sender) { calls.add("help"); }

        @CmdMapping(format = "swap <key> <count> <key>")
        public void swap(@CmdParam("key") String key, @CmdParam("count") int count) { calls.add("swap " + key + " " + count); }

        @CmdMapping(format = "near <key> <key>")
        public void near(@CmdParam("key") String key) { calls.add("near " + key); }

        @CmdMapping(format = "near <key> <key> more <other>")
        public void nearMore(@CmdParam("key") String key, @CmdParam("other") String other) { calls.add("nearMore " + key + " " + other); }

        @CmdMapping(format = "three <key> <key> <key>")
        public void three(@CmdParam("key") String key) { calls.add("three " + key); }

        @CmdMapping(format = "taken <key> <key> <key2>")
        public void taken(@CmdParam("key") String key, @CmdParam("key2") String key2) { calls.add("taken " + key + " " + key2); }

        @CmdMapping(format = "tail <key> <key...>")
        public void tail(@CmdParam("key") String key) { calls.add("tail " + key); }

        @CmdMapping(format = "mixed <key> <key>")
        public void mixed(@CmdParam("key") String key) { calls.add("mixed " + key); }

        @CmdMapping(format = "mixed <key> key_")
        public void literal(@CmdParam("key") String key) { calls.add("literal " + key); }

        @CmdMapping(format = "over <args> <count>")
        public void over(@CmdParam("args") String args, @CmdParam("count") int count) { calls.add("over " + args + " " + count); }

        @CmdMapping(format = "okay <key> <count> <other>")
        public void okay(@CmdParam("key") String key, @CmdParam("count") int count, @CmdParam("other") String other) {
            calls.add("okay " + key + " " + count + " " + other);
        }
    }
}
