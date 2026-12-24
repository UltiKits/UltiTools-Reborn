package com.ultikits.ultitools.command.engine;

import static com.ultikits.ultitools.exceptions.DiagnosticAssertions.assertSingleLineDiagnostic;
import static com.ultikits.ultitools.exceptions.ErrorCode.COMMAND_ARGUMENT_TYPE_UNMAPPED;
import static com.ultikits.ultitools.exceptions.ErrorCode.COMMAND_MAPPING_NODE_CONFLICT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.abstracts.command.CommandMessageTestSupport;
import com.ultikits.ultitools.abstracts.command.CommandTestExtension;
import com.ultikits.ultitools.abstracts.command.validation.ValidatorChain;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.exceptions.ErrorCode;
import io.papermc.paper.command.brigadier.argument.CustomArgumentType;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;

@ExtendWith(CommandTestExtension.class)
class WorldByNameArgumentTest {
    private final CommandSender sender = mock(CommandSender.class);
    private final List<String> replies = new ArrayList<>();
    private MockedStatic<Bukkit> bukkit;

    @BeforeEach void worlds() {
        var worlds = List.of(world("world", "overworld"), world("world_nether", "the_nether"),
                world("Sky Lands", "sky_lands"), world("the_nether", "decoy"));
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getWorlds).thenReturn(worlds);
        doAnswer(call -> replies.add(CommandMessageTestSupport.plain(call.getArgument(0))))
                .when(sender).sendMessage(any(Component.class));
    }

    @AfterEach void close() { bukkit.close(); }

    @ParameterizedTest
    @CsvSource(quoteCharacter = '\'', value = {
        "world, world", "WORLD_Nether, world_nether", "minecraft:the_nether, world_nether",
        "overworld, world", "the_nether, the_nether", "'\"sky lands\"', Sky Lands"
    })
    void acceptsTheNameIgnoringCaseThenTheKey(String token, String expected) throws Exception {
        var fixture = new Fixture();
        run(fixture, "test go " + token);
        run(fixture, "test copy " + token + " tail");
        assertThat(fixture.calls).containsExactly(expected, expected + ":tail");
        assertThat(replies).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "minecraft:missing", "MINECRAFT:the_nether", "\"\"", "世界"})
    void unknownWorldGetsOneMessageWithoutRunningTheMapping(String token) throws Exception {
        var fixture = new Fixture();
        run(fixture, "test go " + token);
        assertThat(fixture.calls).isEmpty();
        assertThat(replies).containsExactly("没找到这个世界：" + token.replace("\"", ""));
    }

    @Test void suggestsLoadedWorldNamesAndQuotesWhitespace() {
        assertThat(suggest("go", "")).containsExactlyInAnyOrder("world", "world_nether", "\"Sky Lands\"", "the_nether");
        assertThat(suggest("go", "WORLD_")).containsExactly("world_nether");
        assertThat(suggest("go", "sky")).containsExactly("\"Sky Lands\"");
        assertThat(suggest("raw", "")).containsExactlyInAnyOrder("world", "world_nether", "the_nether");
        assertThat(suggest("raw", "\"wor")).isEmpty();
    }

    @Test void anOpenQuoteStillOffersEveryMatchingWorld() throws Exception {
        assertThat(suggest("go", "\"WOR")).containsExactlyInAnyOrder("\"world\"", "\"world_nether\"");
        assertThat(suggest("go", "\"sky")).containsExactly("\"Sky Lands\"");
        assertThat(suggest("copy", "\"the")).containsExactly("\"the_nether\"");
        var fixture = new Fixture();
        run(fixture, "test go \"world\"");
        assertThat(fixture.calls).containsExactly("world");
    }

    @Test void clientAcceptsAnyCharacterInATerminalWorldNode() {
        assertThat(nativeType("go")).isEqualTo(StringArgumentType.StringType.GREEDY_PHRASE);
        assertThat(nativeType("copy")).isEqualTo(StringArgumentType.StringType.QUOTABLE_PHRASE);
    }

    @Test void refusesTheOptionOnAnythingButASingleWorld() {
        assertRefused(new OnString(), COMMAND_ARGUMENT_TYPE_UNMAPPED, "byName = true", "<world>", "java.lang.String");
        assertRefused(new OnArray(), COMMAND_ARGUMENT_TYPE_UNMAPPED, "byName = true", "<worlds...>", "greedy org.bukkit.World[]");
        assertRefused(new Mixed(), COMMAND_MAPPING_NODE_CONFLICT, "org.bukkit.World", "by name");
    }

    private void assertRefused(BaseCommandExecutor executor, ErrorCode code, String... details) {
        var failure = catchThrowableOfType(CommandCompilationException.class,
                () -> CommandTestSupport.dispatcher(executor, "test"));
        assertSingleLineDiagnostic(failure.getMessage(), code, details);
    }

    private List<String> suggest(String route, String partial) {
        return CommandTestSupport.suggest(new Fixture(), sender, null, "test", new String[]{route, partial});
    }

    private StringArgumentType.StringType nativeType(String route) {
        var node = (ArgumentCommandNode<?, ?>) CommandTestSupport.dispatcher(new Fixture(), "test")
                .getRoot().getChild("test").getChild(route).getChild("world");
        return ((StringArgumentType) ((CustomArgumentType<?, ?>) node.getType()).getNativeType()).getType();
    }

    private void run(BaseCommandExecutor executor, String input) throws Exception {
        CommandTestSupport.dispatcher(executor, "test").execute(input, CommandTestSupport.source(sender));
    }

    private static World world(String name, String key) {
        World world = mock(World.class);
        when(world.getName()).thenReturn(name);
        when(world.getKey()).thenReturn(NamespacedKey.minecraft(key));
        return world;
    }

    abstract static class Base extends BaseCommandExecutor {
        final List<String> calls = new ArrayList<>();
        Base() { super(ValidatorChain.builder().build()); }
        @Override protected void handleHelp(CommandSender sender) { calls.add("help"); }
    }
    @CmdExecutor(alias = "test") static class Fixture extends Base {
        @CmdMapping(format = "go <world>")
        public void go(@CmdParam(value = "world", byName = true) World world) { calls.add(world.getName()); }
        @CmdMapping(format = "copy <world> <name>")
        public void copy(@CmdParam(value = "world", byName = true) World world, @CmdParam("name") String name) {
            calls.add(world.getName() + ":" + name);
        }
        @CmdMapping(format = "raw <world>")
        public void raw(@CmdParam(value = "world", byName = true, raw = true) World world) { calls.add(world.getName()); }
    }
    @CmdExecutor(alias = "test") static class OnString extends Base {
        @CmdMapping(format = "<world>") public void run(@CmdParam(value = "world", byName = true) String world) { calls.add(world); }
    }
    @CmdExecutor(alias = "test") static class OnArray extends Base {
        @CmdMapping(format = "<worlds...>")
        public void run(@CmdParam(value = "worlds", byName = true) World[] worlds) { calls.add("" + worlds.length); }
    }
    @CmdExecutor(alias = "test") static class Mixed extends Base {
        @CmdMapping(format = "<world> a") public void first(@CmdParam("world") World world) { calls.add("a"); }
        @CmdMapping(format = "<world> b")
        public void second(@CmdParam(value = "world", byName = true) World world) { calls.add("b"); }
    }
}
