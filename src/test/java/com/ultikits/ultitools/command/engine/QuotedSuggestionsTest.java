package com.ultikits.ultitools.command.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.abstracts.command.CommandTestExtension;
import com.ultikits.ultitools.abstracts.command.parser.TypeParser;
import com.ultikits.ultitools.abstracts.command.parser.TypeParserRegistry;
import com.ultikits.ultitools.abstracts.command.validation.ValidatorChain;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.commands.tabcomplete.TabCompletionContext;
import com.ultikits.ultitools.commands.tabcomplete.TabCompletionManager;
import com.ultikits.ultitools.manager.CommandManager;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Accepting a suggestion must leave one argument whose parsed value is the suggested value (#1834). */
@ExtendWith(CommandTestExtension.class)
class QuotedSuggestionsTest {
    private static final String KEY = "@quoted-test";

    private final Fixture fixture = new Fixture();
    private final ShopParser parser = new ShopParser();
    private final List<TabCompletionContext> requests = new ArrayList<>();

    @BeforeEach void register() {
        TypeParserRegistry.getInstance().register(parser);
        TabCompletionManager.getInstance().register(KEY, context -> {
            requests.add(context);
            return fixture.values;
        });
    }

    @AfterEach void unregister() {
        TypeParserRegistry.getInstance().unregister(parser);
        TabCompletionManager.getInstance().unregister(KEY);
    }

    @ParameterizedTest
    @ValueSource(strings = {"named", "method", "filtering", "hook", "custom"})
    void acceptedValueWithASpaceReachesTheHandlerAsOneArgument(String route) throws Exception {
        for (String typed : List.of("", "my", "MY", "\"", "\"my", "\"my ", "\"my sh", "\"My Shop")) {
            String input = "test " + route + " " + typed;
            var accepted = applied(input);

            assertThat(accepted).as(input).contains("test " + route + " \"my shop\"");
            execute("test " + route + " \"my shop\"");
            assertThat(fixture.received).as(input).isEqualTo("my shop");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"named", "method", "filtering", "hook", "custom"})
    void valueWithoutASpaceIsQuotedOnlyInsideAnOpenQuote(String route) {
        assertThat(applied("test " + route + " ma")).containsExactly("test " + route + " market");
        assertThat(applied("test " + route + " \"ma")).containsExactly("test " + route + " \"market\"");
    }

    @Test void anotherArgumentCanFollowTheQuotedValue() throws Exception {
        assertThat(applied("test pair my")).containsExactly("test pair \"my shop\"");
        assertThat(applied("test pair \"my shop\" ma")).containsExactly("test pair \"my shop\" market");
        execute("test pair \"my shop\" \"my shop\"");
        assertThat(fixture.received).isEqualTo("my shop|my shop");
    }

    @Test void providersSeeTheValueInsideAnOpenQuoteAsTheCurrentArgument() {
        applied("test named \"my sh");

        assertThat(requests).singleElement().satisfies(request -> {
            assertThat(request.getArgs()).containsExactly("named", "my sh");
            assertThat(request.getCurrentArgIndex()).isOne();
            assertThat(request.getCurrentInput()).isEqualTo("my sh");
            assertThat(request.getPartialArg()).isEqualTo("my sh");
        });
        applied("test hook \"my sh");
        assertThat(fixture.hookArgs).singleElement().isEqualTo(new String[]{"hook", "my sh"});
    }

    /** The second request repeats the pre-7.10 input, so only the partial argument keeps the text whole. */
    @Test void withoutAMatchTheSecondRequestSplitsTheTextAtWhitespace() {
        fixture.values = List.of("market");

        assertThat(applied("test named \"my sh")).isEmpty();
        assertThat(requests).hasSize(2);
        assertThat(requests.getFirst().getArgs()).containsExactly("named", "my sh");
        assertThat(requests.getLast()).satisfies(request -> {
            assertThat(request.getArgs()).containsExactly("named", "\"my", "sh");
            assertThat(request.getCurrentArgIndex()).isEqualTo(2);
            assertThat(request.getCurrentInput()).isEqualTo("sh");
            assertThat(request.getPartialArg()).isEqualTo("\"my sh");
        });

        assertThat(applied("test filtering \"my sh")).isEmpty();
        assertThat(fixture.inputs).containsExactly("my sh", "sh");

        assertThat(applied("test hook \"my sh")).isEmpty();
        assertThat(fixture.hookArgs).containsExactly(
                new String[]{"hook", "my sh"}, new String[]{"hook", "\"my", "sh"});
    }

    @ParameterizedTest
    @CsvSource(quoteCharacter = '\'', value = {
        "'pair \"my home\" ', 'my home', ''",
        "'pair \"my home\" ma', 'my home', 'ma'",
        "'pair \"home\" ma', 'home', 'ma'",
        "'pair \"a \\\"b\\\" c\" ma', 'a \"b\" c', 'ma'",
        "'pair \"\" ma', '', 'ma'",
        "'custompair \"my home\" ma', 'my home', 'ma'"
    })
    void anEarlierQuotedArgumentIsOneEntryWithoutItsQuotes(String input, String first, String current) {
        String route = input.substring(0, input.indexOf(' '));
        applied("test " + input);

        assertThat(requests).singleElement().satisfies(request -> {
            assertThat(request.getArgs()).containsExactly(route, first, current);
            assertThat(request.getCurrentArgIndex()).isEqualTo(2);
            assertThat(request.getCurrentInput()).isEqualTo(current);
        });
    }

    @Test void theHookSeesEveryEarlierQuotedArgumentAsOneEntry() {
        applied("test hooktriple \"my home\" \"a b c\" ma");
        assertThat(fixture.hookArgs).singleElement().isEqualTo(new String[]{"hooktriple", "my home", "a b c", "ma"});
    }

    @Test void trailingTextAfterAQuotedArgumentIsStillSplitAtWhitespace() {
        applied("test pairmany \"my home\" \"a b\" ma");
        assertThat(requests).singleElement().satisfies(request ->
                assertThat(request.getArgs()).containsExactly("pairmany", "my home", "\"a", "b\"", "ma"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"rawpair", "rawcustom"})
    void quotesInAnEarlierRawArgumentAreKept(String route) {
        applied("test " + route + " \"home\" ma");
        applied("test " + route + " \"my ma");
        assertThat(requests).extracting(TabCompletionContext::getArgs).containsExactly(
                new String[]{route, "\"home\"", "ma"}, new String[]{route, "\"my", "ma"});
    }

    @Test void theSecondRequestInsideAnOpenQuoteStillSplitsEarlierQuotedArguments() {
        fixture.values = List.of("market");
        applied("test pair \"my home\" \"my sh");
        assertThat(requests).extracting(TabCompletionContext::getArgs).containsExactly(
                new String[]{"pair", "my home", "my sh"}, new String[]{"pair", "\"my", "home\"", "\"my", "sh"});
    }

    @ParameterizedTest
    @ValueSource(strings = {"named", "method", "hook"})
    void valueTheAuthorAlreadyQuotedIsNotQuotedAgain(String route) {
        fixture.values = List.of("\"my shop\"", "\"market\"");
        for (String typed : List.of("my", "\"my", "\"my sh")) {
            assertThat(applied("test " + route + " " + typed)).as(typed)
                    .containsExactly("test " + route + " \"my shop\"");
        }
        assertThat(applied("test " + route + " ma")).containsExactly("test " + route + " \"market\"");
    }

    @Test void providersThatFilterTheirOwnQuotedValuesByTheTypedTextKeepWorking() {
        fixture.values = List.of("\"my shop\"");
        assertThat(applied("test filtering \"my")).containsExactly("test filtering \"my shop\"");
    }

    @ParameterizedTest
    @CsvSource(quoteCharacter = '\'', value = {
        "'the \"best\" shop', 'the', '\"the \\\"best\\\" shop\"'",
        "'the \"best\" shop', '\"the \\', '\"the \\\"best\\\" shop\"'",
        "'the \"best\" shop', '\"the \\\"b', '\"the \\\"best\\\" shop\"'",
        "'back\\slash shop', 'back\\', '\"back\\\\slash shop\"'",
        "'\"open', '', '\"\\\"open\"'",
        "'\"a\" b', '', '\"\\\"a\\\" b\"'",
        "'mid\"quote', 'mid', 'mid\"quote'",
        "'世界', '世', '世界'",
        "'世界 店', '世', '\"世界 店\"'"
    })
    void quotesAndBackslashesInAValueSurviveTheRoundTrip(String value, String typed, String accepted) throws Exception {
        fixture.values = List.of(value);
        for (String route : List.of("named", "filtering")) {
            assertThat(applied("test " + route + " " + typed)).containsExactly("test " + route + " " + accepted);
            execute("test " + route + " " + accepted);
            assertThat(fixture.received).isEqualTo(value);
        }
    }

    @Test void textAfterAClosedQuoteOffersNothing() {
        assertThat(applied("test named \"my shop\"x")).isEmpty();
        assertThat(applied("test named \"my\\x")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"raw", "text", "many"})
    void rawAndTrailingParametersStayUnquoted(String route) {
        assertThat(applied("test " + route + " my")).containsExactly("test " + route + " my shop");
        assertThat(applied("test " + route + " \"my")).isEmpty();
    }

    @Test void aHintInPlaceOfAProviderIsNotAValueAndStaysAsWritten() {
        var framework = mock(UltiTools.class);
        var commands = mock(CommandManager.class);
        var module = mock(UltiToolsPlugin.class);
        when(framework.getCommandManager()).thenReturn(commands);
        when(commands.getPluginByLabel("test")).thenReturn(module);
        when(module.moduleTexts()).thenReturn(Optional.empty());
        try (var ultiTools = mockStatic(UltiTools.class)) {
            ultiTools.when(UltiTools::getInstance).thenReturn(framework);
            assertThat(applied("test hint ")).containsExactly("test hint [shop name]");
        }
    }

    private List<String> applied(String input) {
        var dispatcher = CommandTestSupport.dispatcher(fixture, "test");
        var parsed = dispatcher.parse(input, CommandTestSupport.source(mock(ConsoleCommandSender.class)));
        return dispatcher.getCompletionSuggestions(parsed).join().getList().stream()
                .map(suggestion -> suggestion.apply(input)).toList();
    }

    private void execute(String input) throws Exception {
        fixture.received = null;
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
            var source = CommandTestSupport.source(mock(ConsoleCommandSender.class));
            assertThat(CommandTestSupport.dispatcher(fixture, "test").execute(input, source)).isEqualTo(1);
        }
    }

    private record Shop(String name) { }

    private static final class ShopParser implements TypeParser<Shop> {
        @Override public Class<Shop> getPrimaryType() { return Shop.class; }
        @Override public List<Class<?>> getSupportedTypes() { return List.of(Shop.class); }
        @Override public Shop parse(String value) { return new Shop(value); }
    }

    @CmdExecutor(alias = "test", permission = "")
    static class Fixture extends BaseCommandExecutor {
        List<String> values = List.of("my shop", "market");
        List<String[]> hookArgs = new ArrayList<>();
        List<String> inputs = new ArrayList<>();
        String received;

        Fixture() { super(ValidatorChain.builder().build()); }

        @CmdMapping(format = "named <name>")
        public void named(@CmdParam(value = "name", suggest = KEY) String name) { received = name; }

        @CmdMapping(format = "method <name>")
        public void method(@CmdParam(value = "name", suggest = "names") String name) { received = name; }

        @CmdMapping(format = "filtering <name>")
        public void filtering(@CmdParam(value = "name", suggest = "matching") String name) { received = name; }

        @CmdMapping(format = "hook <name>")
        public void hook(@CmdParam("name") String name) { received = name; }

        @CmdMapping(format = "custom <shop>")
        public void custom(@CmdParam(value = "shop", suggest = KEY) Shop shop) { received = shop.name(); }

        @CmdMapping(format = "pair <first> <second>")
        public void pair(@CmdParam(value = "first", suggest = KEY) String first,
                @CmdParam(value = "second", suggest = KEY) String second) {
            received = first + "|" + second;
        }

        @CmdMapping(format = "custompair <shop> <second>")
        public void custompair(@CmdParam("shop") Shop shop, @CmdParam(value = "second", suggest = KEY) String second) {
            received = shop.name() + "|" + second;
        }

        @CmdMapping(format = "rawpair <first> <second>")
        public void rawpair(@CmdParam(value = "first", raw = true) String first,
                @CmdParam(value = "second", suggest = KEY) String second) {
            received = first + "|" + second;
        }

        @CmdMapping(format = "rawcustom <shop> <second>")
        public void rawcustom(@CmdParam(value = "shop", raw = true) Shop shop,
                @CmdParam(value = "second", suggest = KEY) String second) {
            received = shop.name() + "|" + second;
        }

        @CmdMapping(format = "hooktriple <first> <second> <third>")
        public void hooktriple(@CmdParam("first") String first, @CmdParam("second") String second,
                @CmdParam("third") String third) {
            received = first + "|" + second + "|" + third;
        }

        @CmdMapping(format = "pairmany <first> <names...>")
        public void pairmany(@CmdParam("first") String first, @CmdParam(value = "names", suggest = KEY) String[] names) {
            received = first + "|" + Arrays.toString(names);
        }

        @CmdMapping(format = "raw <name>")
        public void raw(@CmdParam(value = "name", suggest = KEY, raw = true) String name) { received = name; }

        @CmdMapping(format = "text <name...>")
        public void text(@CmdParam(value = "name", suggest = KEY) String name) { received = name; }

        @CmdMapping(format = "many <names...>")
        public void many(@CmdParam(value = "names", suggest = KEY) String[] names) { received = Arrays.toString(names); }

        @CmdMapping(format = "hint <name>")
        public void hint(@CmdParam(value = "name", suggest = "[shop name]") String name) { received = name; }

        public List<String> names() { return values; }

        public List<String> matching(CommandSender sender, String input) {
            inputs.add(input);
            return values.stream().filter(value -> value.toLowerCase().startsWith(input.toLowerCase())).toList();
        }

        @Override protected List<String> suggest(CommandSender sender, String label, String[] args) {
            hookArgs.add(args);
            return values;
        }

        @Override protected void handleHelp(CommandSender sender) {
            // This fixture has no custom help output.
        }
    }
}
