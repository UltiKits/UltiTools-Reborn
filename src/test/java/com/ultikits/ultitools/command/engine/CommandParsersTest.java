package com.ultikits.ultitools.command.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.logging.Logger;
import java.util.stream.IntStream;
import com.mojang.brigadier.CommandDispatcher;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.abstracts.command.CommandKeys;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.abstracts.command.CommandTestExtension;
import com.ultikits.ultitools.abstracts.command.parser.TypeParseException;
import com.ultikits.ultitools.abstracts.command.parser.TypeParser;
import com.ultikits.ultitools.abstracts.command.parser.TypeParserRegistry;
import com.ultikits.ultitools.abstracts.command.validation.ValidatorChain;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.api.ExternalPluginAdapter;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.manager.CommandManager;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.ConfigText;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;

@ExtendWith(CommandTestExtension.class)
class CommandParsersTest {
    private static final Text NOT_FOUND = Text.of(MessageKey.of("bank", "currency.not_found"), Arg.string("name", "x"));

    private final CommandSender sender = mock(CommandSender.class);
    private final CommandSourceStack source = CommandTestSupport.source(sender);
    private MockedStatic<Bukkit> bukkit;
    private MockedStatic<UltiTools> ulti;
    private CommandTestSupport.Lifecycle lifecycle;
    private CommandManager manager;
    private UltiToolsPlugin current;

    @BeforeEach void setUp() {
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
        ulti = mockStatic(UltiTools.class);
        var framework = mock(UltiTools.class);
        ulti.when(UltiTools::getInstance).thenReturn(framework);
        lifecycle = CommandTestSupport.lifecycle(framework);
        manager = new CommandManager(new CommandEngine(new StringNativeArgumentTypes(), Logger.getAnonymousLogger()));
    }

    @AfterEach void tearDown() {
        ulti.close();
        bukkit.close();
    }

    @ParameterizedTest @ValueSource(strings = {"hard", "HARD", "hArD"})
    void enumConstantsAreReadIgnoringCase(String input) throws Exception {
        var probe = new Probe();
        dispatcher(probe).execute("probe level " + input, source);
        assertThat(probe.value).isEqualTo(Level.HARD);
    }

    @Test void enumConstantsThatDifferOnlyInCaseStayDistinct() throws Exception {
        var probe = new Probe();
        var dispatcher = dispatcher(probe);
        dispatcher.execute("probe twin on", source);
        assertThat(probe.value).isEqualTo(Twin.on);
        dispatcher.execute("probe twin ON", source);
        assertThat(probe.value).isEqualTo(Twin.ON);
        assertThat(complete(dispatcher, "probe twin ")).containsExactlyInAnyOrder("ON", "on");
    }

    @Test void enumArraysReadEveryElementAndCompleteTheLast() throws Exception {
        var probe = new Probe();
        var dispatcher = dispatcher(probe);
        dispatcher.execute("probe levels easy Hard", source);
        assertThat((Level[]) probe.value).containsExactly(Level.EASY, Level.HARD);
        assertThat(complete(dispatcher, "probe levels easy h")).containsExactly("hard");
    }

    @Test void enumRefusalListsTheAcceptedValues() throws Exception {
        var probe = new Probe();
        var dispatcher = dispatcher(probe);
        dispatcher.execute("probe level impossible", source);
        dispatcher.execute("probe levels easy impossible", source);
        assertThat(probe.value).isNull();
        verify(CommandRuntime.messages(), times(2)).send(sender, argumentError(
                Text.of(CommandKeys.INVALID_CHOICE, Arg.string("value", "impossible"), Arg.string("accepted", "easy, hard"))));
    }

    @Test void aLongEnumRefusalIsShortened() {
        String listed = String.join(", ", IntStream.range(0, 20).mapToObj(i -> "v" + i).toList());
        assertThatThrownBy(() -> new EnumTypeParser<>(Large.class).parse("x"))
                .isInstanceOfSatisfying(TypeParseException.class, failure -> assertThat(failure.getText()).isEqualTo(
                        Text.of(CommandKeys.INVALID_CHOICE, Arg.string("value", "x"), Arg.string("accepted", listed + ", ..."))));
    }

    @Test void enumConstantsAreSuggestedUnlessTheParameterNamesAProvider() throws Exception {
        var dispatcher = dispatcher(new Probe());
        assertThat(complete(dispatcher, "probe level ")).containsExactly("easy", "hard");
        assertThat(complete(dispatcher, "probe level H")).containsExactly("hard");
        assertThat(complete(dispatcher, "probe picked ")).containsExactly("easy");
    }

    @Test void theOwnersParserComesBeforeTheSharedRegistryAndTheEnumDefault() throws Exception {
        var shared = new LevelParser(Level.EASY, 100);
        TypeParserRegistry.getInstance().register(shared);
        try {
            var probe = new Probe();
            dispatcher(probe).execute("probe level anything", source);
            assertThat(probe.value).as("shared parser").isEqualTo(Level.EASY);

            var owned = new Probe();
            dispatcher(owned, new LevelParser(Level.HARD, 0)).execute("probe level anything", source);
            assertThat(owned.value).as("owned parser").isEqualTo(Level.HARD);
        } finally {
            TypeParserRegistry.getInstance().unregister(shared);
        }
    }

    @Test void aDurationParserComponentReplacesTheBuiltInSyntaxOnlyInItsOwnersCommands() throws Exception {
        var owned = new TimerProbe();
        var dispatcher = dispatcher(owned, new SecondsParser());
        dispatcher.execute("timer wait 30", source);
        assertThat(owned.value).isEqualTo(Duration.ofSeconds(30));
        dispatcher.execute("timer steps 30 5", source);
        assertThat((Duration[]) owned.value).containsExactly(Duration.ofSeconds(30), Duration.ofSeconds(5));

        var other = new TimerProbe();
        dispatcher = dispatcher(other);
        dispatcher.execute("timer wait 30", source);
        assertThat(other.value).isNull();
        dispatcher.execute("timer steps 30m 5s", source);
        assertThat((Duration[]) other.value).containsExactly(Duration.ofMinutes(30), Duration.ofSeconds(5));
    }

    @Test void anExactSharedParserComesBeforeTheOwnersParserForASupertype() throws Exception {
        var shared = new LevelParser(Level.HARD, 0);
        TypeParserRegistry.getInstance().register(shared);
        try {
            var probe = new Probe();
            dispatcher(probe, new SupertypeParser("owned")).execute("probe level anything", source);
            assertThat(probe.value).isEqualTo(Level.HARD);
        } finally {
            TypeParserRegistry.getInstance().unregister(shared);
        }
    }

    @Test void theOwnersParserForASupertypeComesBeforeASharedOne() throws Exception {
        var shared = new SupertypeParser("shared");
        TypeParserRegistry.getInstance().register(shared);
        try {
            var probe = new ShapeProbe();
            dispatcher(probe, new SupertypeParser("owned")).execute("shapes draw x", source);
            assertThat(probe.value).isEqualTo(new Square("owned"));
        } finally {
            TypeParserRegistry.getInstance().unregister(shared);
        }
    }

    @Test void theOwnersHighestPriorityParserWins() throws Exception {
        var probe = new Probe();
        dispatcher(probe, new LevelParser(Level.EASY, 0), new LevelParser(Level.HARD, 5)).execute("probe level x", source);
        assertThat(probe.value).isEqualTo(Level.HARD);
    }

    @Test void anExternalPluginUsesItsOwnParsersToo() throws Exception {
        var adapter = mock(ExternalPluginAdapter.class);
        when(adapter.getPluginName()).thenReturn("external");
        var probe = new Probe();
        var container = container(probe, new LevelParser(Level.HARD, 0));
        when(adapter.getContext()).thenReturn(container);
        manager.registerAllExternal(adapter);
        lifecycle.fire().getDispatcher().execute("probe level x", source);
        assertThat(probe.value).isEqualTo(Level.HARD);
    }

    @Test void localizedParserErrorsReachTheReplyAsDeferredText() throws Exception {
        var dispatcher = dispatcher(new Probe(), new RefusingParser());
        dispatcher.execute("probe level x", source);
        dispatcher.execute("probe levels x", source);
        verify(CommandRuntime.messages(), times(2)).send(sender, argumentError(NOT_FOUND));
    }

    @Test void aParserThatReturnsNullRefusesTheArgumentAndTheHandlerDoesNotRun() throws Exception {
        var probe = new Probe();
        var dispatcher = dispatcher(probe, new LevelParser(null, 0));
        dispatcher.execute("probe level x", source);
        dispatcher.execute("probe levels x", source);
        assertThat(probe.value).isNull();
        verify(CommandRuntime.messages(), times(2)).send(sender, argumentError(
                Text.of(CommandKeys.ARGUMENT_INVALID, Arg.string("value", "x"))));
    }

    @Test void aFailingSuggestionProviderOffersNothing() throws Exception {
        assertThat(complete(dispatcher(new Probe(), new RefusingParser()), "probe level ")).isEmpty();
    }

    @Test void suggestedValuesWithASpaceAreQuotedAndParseBack() throws Exception {
        var probe = new ShapeProbe();
        var dispatcher = dispatcher(probe, new NamedShapeParser());
        assertThat(complete(dispatcher, "shapes draw ")).containsExactlyInAnyOrder("\"my shop\"", "market");
        assertThat(complete(dispatcher, "shapes draw MY")).containsExactly("\"my shop\"");
        assertThat(complete(dispatcher, "shapes draw \"my s")).containsExactly("\"my shop\"");
        assertThat(complete(dispatcher, "shapes draw \"ma")).containsExactly("\"market\"");
        dispatcher.execute("shapes draw \"my shop\"", source);
        assertThat(probe.value).isEqualTo(new Square("my shop"));
    }

    @Test void aReplacementBindingIsParsedByItsOwnParser() throws Exception {
        var first = module(container(new Probe(), new LevelParser(Level.EASY, 0)));
        manager.registerAll(first);
        var dispatcher = lifecycle.fire().getDispatcher();
        manager.unregisterAll(first);

        var probe = new Probe();
        manager.registerAll(module(container(probe, new LevelParser(Level.HARD, 0))));
        dispatcher.execute("probe level x", source);
        assertThat(probe.value).isEqualTo(Level.HARD);
    }

    @Test void localizedKeepsAPlainMessageForLogs() {
        assertThat(TypeParseException.localized(NOT_FOUND)).hasMessage("bank:currency.not_found");
        assertThat(TypeParseException.localized(Text.plain("no such currency"))).hasMessage("no such currency");
        assertThat(TypeParseException.localized(ConfigText.of("&cno {name}").with(Arg.string("name", "x")))).hasMessage("&cno {name}");
        assertThat(new TypeParseException("plain").getText()).isNull();
    }

    private static Text argumentError(Text detail) {
        return Text.of(CommandKeys.ARGUMENT_ERROR, Arg.text("error", detail));
    }

    /** Registers the beans as one module, replacing the module of an earlier call. */
    private CommandDispatcher<CommandSourceStack> dispatcher(Object... beans) {
        if (current != null) manager.unregisterAll(current);
        current = module(container(beans));
        manager.registerAll(current);
        return lifecycle.fire().getDispatcher();
    }

    private static UltiToolsPlugin module(SimpleContainer container) {
        var module = mock(UltiToolsPlugin.class);
        when(module.getContext()).thenReturn(container);
        when(module.getPluginName()).thenReturn("module");
        return module;
    }

    private static SimpleContainer container(Object... beans) {
        var container = new SimpleContainer();
        for (int i = 0; i < beans.length; i++) container.registerSingleton("bean" + i, beans[i]);
        return container;
    }

    private List<String> complete(CommandDispatcher<CommandSourceStack> dispatcher, String input) {
        return CommandTestSupport.clientSuggestions(dispatcher, input, source);
    }

    interface Shape { }
    record Square(String parsedBy) implements Shape { }
    enum Level implements Shape { EASY, HARD }
    @SuppressWarnings("java:S115") // The spelling clash is the case under test.
    enum Twin { ON, on }
    enum Large { V0, V1, V2, V3, V4, V5, V6, V7, V8, V9, V10, V11, V12, V13, V14, V15, V16, V17, V18, V19, V20 }

    /** Accepts any text and returns a fixed constant, so the result names the parser that ran. */
    record LevelParser(Level result, int priority) implements TypeParser<Level> {
        @Override public Class<Level> getPrimaryType() { return Level.class; }
        @Override public List<Class<?>> getSupportedTypes() { return List.of(Level.class); }
        @Override public Level parse(String value) { return result; }
        @Override public int getPriority() { return priority; }
    }

    /** Declares only the supertype, so it serves the subtypes through {@link TypeParser#supports}. */
    record SupertypeParser(String name) implements TypeParser<Shape> {
        @Override public Class<Shape> getPrimaryType() { return Shape.class; }
        @Override public List<Class<?>> getSupportedTypes() { return List.of(Shape.class); }
        @Override public Shape parse(String value) { return new Square(name); }
    }

    static class NamedShapeParser implements TypeParser<Shape> {
        @Override public Class<Shape> getPrimaryType() { return Shape.class; }
        @Override public List<Class<?>> getSupportedTypes() { return List.of(Shape.class); }
        @Override public Shape parse(String value) { return new Square(value); }
        @Override public Collection<String> suggestions(CommandSender sender) { return List.of("my shop", "market"); }
    }

    static class RefusingParser implements TypeParser<Level> {
        @Override public Class<Level> getPrimaryType() { return Level.class; }
        @Override public List<Class<?>> getSupportedTypes() { return List.of(Level.class); }
        @Override public Level parse(String value) { throw TypeParseException.localized(NOT_FOUND); }
        @Override public Collection<String> suggestions(CommandSender sender) { throw new IllegalStateException("not ready"); }
    }

    @CmdExecutor(alias = "probe") static class Probe extends BaseCommandExecutor {
        Object value;
        Probe() { super(ValidatorChain.builder().build()); }
        @CmdMapping(format = "level <level>") public void level(@CmdParam("level") Level level) { value = level; }
        @CmdMapping(format = "levels <levels...>") public void levels(@CmdParam("levels") Level[] levels) { value = levels; }
        @CmdMapping(format = "picked <level>") public void picked(@CmdParam(value = "level", suggest = "easyOnly") Level level) { value = level; }
        @CmdMapping(format = "twin <twin>") public void twin(@CmdParam("twin") Twin twin) { value = twin; }
        public List<String> easyOnly() { return List.of("easy"); }
        @Override protected void handleHelp(CommandSender sender) { /* Not used. */ }
    }

    @CmdExecutor(alias = "timer") static class TimerProbe extends BaseCommandExecutor {
        Object value;
        TimerProbe() { super(ValidatorChain.builder().build()); }
        @CmdMapping(format = "wait <time>") public void once(@CmdParam("time") Duration time) { value = time; }
        @CmdMapping(format = "steps <times...>") public void steps(@CmdParam("times") Duration[] times) { value = times; }
        @Override protected void handleHelp(CommandSender sender) { /* Not used. */ }
    }

    static class SecondsParser implements TypeParser<Duration> {
        @Override public Class<Duration> getPrimaryType() { return Duration.class; }
        @Override public List<Class<?>> getSupportedTypes() { return List.of(Duration.class); }
        @Override public Duration parse(String value) { return Duration.ofSeconds(Long.parseLong(value)); }
    }

    /** Separate from {@link Probe}, because its command needs a parser to register at all. */
    @CmdExecutor(alias = "shapes") static class ShapeProbe extends BaseCommandExecutor {
        Object value;
        ShapeProbe() { super(ValidatorChain.builder().build()); }
        @CmdMapping(format = "draw <shape>") public void draw(@CmdParam("shape") Square shape) { value = shape; }
        @Override protected void handleHelp(CommandSender sender) { /* Not used. */ }
    }
}
