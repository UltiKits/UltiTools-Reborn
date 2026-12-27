package com.ultikits.ultitools.command.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.abstracts.command.CommandKeys;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.abstracts.command.CommandTestExtension;
import com.ultikits.ultitools.abstracts.command.parser.TypeParser;
import com.ultikits.ultitools.abstracts.command.parser.TypeParserRegistry;
import com.ultikits.ultitools.abstracts.command.validation.ValidatorChain;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Text;
import io.papermc.paper.command.brigadier.argument.CustomArgumentType;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

@ExtendWith(CommandTestExtension.class)
class RawCommandArgumentsTest {
    private final ValueParser parser = new ValueParser();

    @BeforeEach void registerParser() { TypeParserRegistry.getInstance().register(parser); }

    @AfterEach void unregisterParser() { TypeParserRegistry.getInstance().unregister(parser); }

    @ParameterizedTest
    @ValueSource(strings = {"\"paired\"", "\"unclosed", "\"a\\\"b\\\\c\"", "世界\\value\""})
    void rawStringKeepsTheTokenAndLeavesTheNextArgumentQuoteAware(String token) throws Exception {
        var fixture = new Fixture();

        execute(fixture, "mixed " + token + " \"two words\"");

        assertThat(fixture.values).containsExactly(token, "two words");
    }

    @Test void rawCustomParserReceivesTheOriginalToken() throws Exception {
        var fixture = new Fixture();

        execute(fixture, "custom \"a\\\"b\\\\c\" tail");

        assertThat(fixture.values).containsExactly("\"a\\\"b\\\\c\"", "tail");
    }

    @Test void rawDoesNotChangeGreedyStringOrStringArrayParsing() throws Exception {
        var fixture = new Fixture();

        execute(fixture, "text \"two  words\" \\tail");
        assertThat(fixture.values).containsExactly("\"two  words\" \\tail");

        execute(fixture, "words \"two  words\" \\tail");
        assertThat(fixture.values).containsExactly("\"two", "words\"", "\\tail");
    }

    @Test void registrationWarnsOncePerParameterThatDoesNotUseRawParsing() {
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
            var lifecycle = CommandTestSupport.lifecycle(plugin);
            var engine = new CommandEngine(new StringNativeArgumentTypes(), logger);
            var owner = new Object();

            assertThat(engine.register(owner, "RawWarnings", new Fixture(), "", "", false, List.of("test"))).isTrue();
            assertThat(engine.ownerByLabel("test")).isSameAs(owner);
            lifecycle.fire();
            lifecycle.fire();

            assertThat(records).allSatisfy(record -> assertThat(record.getLevel()).isEqualTo(Level.WARNING))
                    .extracting(LogRecord::getMessage).satisfiesExactlyInAnyOrder(
                            rawWarning("integer", "count", "int"),
                            rawWarning("boxed", "flag", "java.lang.Boolean"),
                            rawWarning("mode", "mode", "org.bukkit.GameMode"),
                            rawWarning("player", "target", "org.bukkit.entity.Player"),
                            rawWarning("text", "tail", "greedy"),
                            rawWarning("words", "tail", "greedy"),
                            message -> assertThat(message).contains("#integer [integer <count> <count>]", "'count' more than once"));
        }
    }

    private static Consumer<String> rawWarning(String method, String placeholder, String reason) {
        return message -> assertThat(message).contains("RawWarnings", Fixture.class.getName() + "#" + method,
                "@CmdParam(raw = true)", placeholder, reason, "Remove raw = true");
    }

    @ParameterizedTest
    @CsvSource({
        "mixed, raw, SINGLE_WORD", "custom, raw, SINGLE_WORD", "shared, raw, SINGLE_WORD",
        "tail, raw, GREEDY_PHRASE", "custom-tail, raw, GREEDY_PHRASE", "mixed, raw normal, QUOTABLE_PHRASE"
    })
    void publishesNativeTypeForTheCompiledNodePosition(String route, String arguments, StringArgumentType.StringType expected) {
        var dispatcher = CommandTestSupport.dispatcher(new Fixture(), "test");
        var node = dispatcher.findNode(List.of("test", route));
        for (String name : arguments.split(" ")) node = node.getChild(name);

        var type = (CustomArgumentType<?, ?>) ((ArgumentCommandNode<?, ?>) node).getType();
        assertThat(((StringArgumentType) type.getNativeType()).getType()).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"tail", "custom-tail"})
    void terminalRawStillRejectsTrailingTextOnTheServer(String route) throws Exception {
        var fixture = new Fixture();
        String token = "\"@!\\";
        execute(fixture, route + " " + token);
        assertThat(fixture.values).containsExactly(token);

        var sender = mock(ConsoleCommandSender.class);
        var dispatcher = CommandTestSupport.dispatcher(fixture, "test");
        dispatcher.execute("test " + route + " " + token + " extra", CommandTestSupport.source(sender));

        assertThat(fixture.values).containsExactly(token);
        verify(CommandRuntime.messages()).send(sender, Text.of(CommandKeys.USAGE,
                Arg.string("label", "test"), Arg.string("format", route + " <raw>")));
    }

    @ParameterizedTest
    @ValueSource(classes = {ConflictingStrings.class, ConflictingCustomValues.class})
    void sharedNodesRejectConflictingTokenModes(Class<? extends BaseCommandExecutor> fixtureType) throws Exception {
        var fixture = fixtureType.getDeclaredConstructor().newInstance();
        assertThatThrownBy(() -> CommandTestSupport.dispatcher(fixture, "test"))
                .isInstanceOf(CommandCompilationException.class)
                .hasMessageContaining("competing parameter");
    }

    private static void execute(Fixture fixture, String input) throws Exception {
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
            var dispatcher = CommandTestSupport.dispatcher(fixture, "test");
            var source = CommandTestSupport.source(mock(ConsoleCommandSender.class));
            assertThat(dispatcher.execute("test " + input, source)).isEqualTo(1);
        }
    }

    private record CustomValue(String text) {}

    private static final class ValueParser implements TypeParser<CustomValue> {
        @Override public Class<CustomValue> getPrimaryType() { return CustomValue.class; }
        @Override public List<Class<?>> getSupportedTypes() { return List.of(CustomValue.class); }
        @Override public CustomValue parse(String value) { return new CustomValue(value); }
    }

    @CmdExecutor(alias = "test", permission = "")
    static class Fixture extends TestExecutor {
        List<String> values = List.of();

        @CmdMapping(format = "mixed <raw> <normal>")
        public void mixed(@CmdParam(value = "raw", raw = true) String raw, @CmdParam("normal") String normal) {
            values = List.of(raw, normal);
        }

        @CmdMapping(format = "custom <raw> <tail>")
        public void custom(@CmdParam(value = "raw", raw = true) CustomValue raw, @CmdParam("tail") String tail) {
            values = List.of(raw.text(), tail);
        }

        @CmdMapping(format = "tail <raw>")
        public void tail(@CmdParam(value = "raw", raw = true) String raw) { values = List.of(raw); }

        @CmdMapping(format = "custom-tail <raw>")
        public void customTail(@CmdParam(value = "raw", raw = true) CustomValue raw) { values = List.of(raw.text()); }

        @CmdMapping(format = "shared <raw>")
        public void shared(@CmdParam(value = "raw", raw = true) String raw) { values = List.of(raw); }

        @CmdMapping(format = "shared <raw> detail")
        public void sharedDetail(@CmdParam(value = "raw", raw = true) String raw) { values = List.of(raw, "detail"); }

        @CmdMapping(format = "text <tail...>")
        public void text(@CmdParam(value = "tail", raw = true) String tail) { values = List.of(tail); }

        @CmdMapping(format = "words <tail...>")
        public void words(@CmdParam(value = "tail", raw = true) String[] tail) { values = List.of(tail); }

        @CmdMapping(format = "integer <count> <count>")
        public void integer(@CmdParam(value = "count", raw = true) int count) { values = List.of(Integer.toString(count)); }

        @CmdMapping(format = "boxed <flag>")
        public void boxed(@CmdParam(value = "flag", raw = true) Boolean flag) { values = List.of(flag.toString()); }

        @CmdMapping(format = "mode <mode>")
        public void mode(@CmdParam(value = "mode", raw = true) GameMode mode) { values = List.of(mode.name()); }

        @CmdMapping(format = "player <target>")
        public void player(@CmdParam(value = "target", raw = true) Player target) { values = List.of(target.getName()); }
    }

    @CmdExecutor(alias = "test", permission = "")
    static class ConflictingStrings extends TestExecutor {
        @CmdMapping(format = "<value> first")
        public void first(@CmdParam(value = "value", raw = true) String value) {
            // The conflicting mappings must fail before either handler runs.
        }

        @CmdMapping(format = "<value> second")
        public void second(@CmdParam("value") String value) {
            // The conflicting mappings must fail before either handler runs.
        }
    }

    @CmdExecutor(alias = "test", permission = "")
    static class ConflictingCustomValues extends TestExecutor {
        @CmdMapping(format = "<value> first")
        public void first(@CmdParam(value = "value", raw = true) CustomValue value) {
            // The conflicting mappings must fail before either handler runs.
        }

        @CmdMapping(format = "<value> second")
        public void second(@CmdParam("value") CustomValue value) {
            // The conflicting mappings must fail before either handler runs.
        }
    }

    abstract static class TestExecutor extends BaseCommandExecutor {
        TestExecutor() { super(ValidatorChain.builder().build()); }

        @Override protected void handleHelp(CommandSender sender) {
            // This fixture has no custom help output.
        }
    }
}
