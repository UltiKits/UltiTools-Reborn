package com.ultikits.ultitools.text.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.ConfigText;
import com.ultikits.ultitools.text.FixedLocaleResolver;
import com.ultikits.ultitools.text.Messages;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Stream;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.NBTComponent;
import net.kyori.adventure.text.ScoreComponent;
import net.kyori.adventure.text.SelectorComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.yaml.snakeyaml.Yaml;

/** The rules for what an operator writes. They cannot change once released, so each has its rows here. */
class ConfigTextMarkupTest {
    private static final Arg[] ARGS = {Arg.string("player", "Steve"), Arg.number("gold", 500), Arg.number("price", 12345),
        Arg.number("n", 3), Arg.string("red", "R"), Arg.string("reset", "S"), Arg.string("bold", "B"), Arg.string("score", "7"),
        Arg.string("key", "K"), Arg.text("prefix", ConfigText.of("&b[Shop] "))};

    private final List<LogRecord> warnings = new ArrayList<>();
    private final TextEngine engine = new TextEngine(new FixedLocaleResolver(Locale.ENGLISH, Optional.empty()), logger());
    private final Messages messages = engine.messagesFor("rules");

    private Logger logger() {
        Logger logger = Logger.getAnonymousLogger();
        logger.setFilter(record -> {
            warnings.add(record);
            return false;
        });
        return logger;
    }

    @AfterEach void close() { engine.close(); }

    static Stream<Arguments> rules() {
        return Stream.of(
            // Three ways to write one text.
            row("&aHi {player}", "[Hi Steve|green]"),
            row("<green>Hi {player}", "[Hi Steve|green]"),
            row("<green>Hi <player>", "[Hi Steve|green]"),
            row("&aHi <bold>{player}</bold>, hello", "[Hi |green][Steve|green,bold][, hello|green]"),
            row("", ""),
            // 1. A known tag is kept with its arguments; nothing in them is replaced, and a section code in them is dropped.
            row("<click:open_url:'https://x.com/?a=1&b=2'>here</click> end", "[here|click=open_url:https://x.com/?a=1&b=2][ end|-]"),
            row("<click:open_url:https://x.com/?a=1&b=2>here</click> end", "[here|click=open_url:https://x.com/?a=1&b=2][ end|-]"),
            row("<click:run_command:'/msg {player} hi'>msg</click>", "[msg|click=run_command:/msg {player} hi]"),
            row("<hover:show_text:'<red><player> is on'>see</hover>", "[see|hover=[Steve is on|red]]"),
            row("<hover:show_text:'&c{player}'>see</hover>", "[see|hover=[&c{player}|-]]"),
            row("<hover:show_text:'§cis on§z'>see</hover> end", "[see|hover=[is onz|-]][ end|-]"),
            row("<hover:show_text:'<?player> <?:0>'>&ahi {player}</hover>", "[hi Steve|green,hover=[<?player> <?:0>|-]]"),
            row("<hover:show_text:'<§c?player> <?_player> <?_:0></?>'>&ahi {player}</hover>",
                    "[hi Steve|green,hover=[<?player> <?_player> <?_:0></?>|-]]"),
            row("<price:\"#,##0\"> coins", "[12,345 coins|-]"),
            row("&6<price:'#,##0.00'> coins", "[12,345.00 coins|gold]"),
            row("&a<n:choice:'0#none|1#one|1<<n> items'>!", "[3 items!|green]"),
            row("<RED>big</Red> <Player>", "[big|red][ Steve|-]"),
            row("<#ff8800>a</#ff8800> <color:red>b</color> <b>c</b>", "[a|#ff8800][ |-][b|red][ |-][c|bold]"),
            row("<red>not closed", "[not closed|red]"),
            // 2. Any other "<" is a plain character.
            row("<{player}> hi", "[<Steve> hi|-]"),
            row("I <3 you {player} > 0", "[I <3 you Steve > 0|-]"),
            row("<vip>{player}</vip>", "[<vip>Steve</vip>|-]"),
            row("&a<bold not a tag {player}", "[<bold not a tag Steve|green]"),
            row("<bold &c{player}", "[<bold |-][Steve|red]"),
            row("<red <bold>b</bold>", "[<red |-][b|bold]"),
            row("<3 '<red>r</red>' >", "[<3 '|-][r|red][' >|-]"),
            row("<click:open_url:'https://x.com>a &cb", "[a |click=open_url:https://x.com][b|red,click=open_url:https://x.com]"),
            row("<> < > << >>", "[<> < > << >>|-]"),
            row("&a<color:nope>x</color> &cy", "[<color:nope>x</color> |green][y|red]"),
            row("<?player> <?:red>x</?> <?:0>y <?>", "[<?player> <?:red>x</?> <?:0>y <?>|-]"),
            // 3. Codes for colors and formats.
            row("&#ff8800a &#FF8800b", "[a b|#ff8800]"),
            row("&x&f&f&8&8&0&0a &X&F&F&8&8&0&0b", "[a b|#ff8800]"),
            row("§x§f§f§8§8§0§0a §bb", "[a |#ff8800][b|aqua]"),
            row("&A1 &C2 &L3", "[1 |green][2 |red][3|red,bold]"),
            row("&00&11&22&33&44&55&66&77&88&99&ff", "[0|black][1|dark_blue][2|dark_green][3|dark_aqua][4|dark_red]"
                    + "[5|dark_purple][6|gold][7|gray][8|dark_gray][9|blue][f|white]"),
            row("&k1&l2&m3&n4&o5", "[1|obfuscated][2|bold,obfuscated][3|bold,strikethrough,obfuscated]"
                    + "[4|bold,underlined,strikethrough,obfuscated][5|bold,italic,underlined,strikethrough,obfuscated]"),
            row("&#12 &z & &g x&", "[&#12 &z & &g x&|-]"),
            row("&x&1&2a", "[&x|-][a|dark_green]"),
            row("R&D team", "[R|-][ team|light_purple]"),
            row("&aR&<i></i>D team", "[R&D team|green]"),
            row("see https://x.com/?a=1&b=2", "[see https://x.com/?a=1|-][=2|aqua]"),
            row("&&ax", "[&|-][x|green]"),
            row("§a1 &c2 §l3", "[1 |green][2 |red][3|red,bold]"),
            row("§z §", "[z |-]"),
            // 4. A color ends the formats that codes opened, not those that tags opened.
            row("&lNews &6at eight", "[News |bold][at eight|gold]"),
            row("&l&na&cb", "[a|bold,underlined][b|red]"),
            row("<bold>a &ob &cc</bold>", "[a |bold][b |bold,italic][c|red,bold]"),
            row("<bold>a &lb &cc</bold> d", "[a b |bold][c|red,bold][ d|-]"),
            row("<b>a &lb &cc</b> d", "[a b |bold][c|red,bold][ d|-]"),
            row("&la <bold>b &cc</bold> d", "[a b |bold][c|red,bold][ d|bold]"),
            row("&la <click:run_command:/a>&cb<bold>c</bold></click> d",
                    "[a |bold][b|red,click=run_command:/a][c|red,bold,click=run_command:/a][ d|bold]"),
            row("<b><!b>&l<i>&cX", "[X|red,italic]"),
            row("<!b><b>&l<i>&cX", "[X|red,bold,italic]"),
            row("<b>a<bold:false>&lb<i>&cX</i>c", "[ab|bold][X|red,italic][c|bold]"),
            row("<bold><green>&la</green> &cb</bold>", "[a|green,bold][ |bold][b|red,bold]"),
            // 5. A code inside a pair of tags ends with the pair.
            row("<bold>&6at &ceight</bold> then", "[at |gold,bold][eight|red,bold][ then|-]"),
            row("&aa <bold>&cb</bold> c", "[a |green][b|red,bold][ c|green]"),
            row("<red>a &cb</red> c", "[a b|red][ c|-]"),
            row("<gold>{gold} &6{n}</gold> c", "[500 3|gold][ c|-]"),
            row("<bold>a &lb</bold> c", "[a b|bold][ c|-]"),
            row("<color:red><color:blue>&aa</color:red> b", "[a|green][ b|-]"),
            row("<color:red>&aa</color:blue> b</color> c", "[a</color:blue> b|green][ c|-]"),
            row("&aa</green> b</click:'&cx'>", "[a</green> b</click:'|green][x'>|red]"),
            row("&aa &rb", "[a |green][b|-]"),
            row("<green>a <bold>b&rc", "[a |green][b|green,bold][c|-]"),
            row("<bold>a&r</bold> b", "[a|bold][ b|-]"),
            row("<green><bold>a&R b</bold></green>c</green>", "[a|green,bold][ bc</green>|-]"),
            row("<gold>a <red>b<reset>c</reset></red>", "[a |gold][b|red][c|-]"),
            row("a</reset>", "[a</reset>|-]"),
            row("&aa<red/>b<newline/>c", "[ab⏎c|green]"),
            // 6. {name} in any case; a name without a value stays, and a built-in tag wins over <name>.
            row("{PLAYER} {Player} {player}", "[Steve Steve Steve|-]"),
            row("{plyaer} {} { player } {player", "[{plyaer} {} { player } {player|-]"),
            row("{{player}}", "[{Steve}|-]"),
            row("&6{gold} &c{red} {reset}&r {bold}", "[500 |gold][R S|red][ B|-]"),
            row("<gold>a <red>b<reset>c", "[a |gold][b|red][c|-]"),
            row("<score> <key>", "[7 K|-]"),
            row("{price:'#,##0'}", "[{price:'#,##0'}|-]"),
            row("{prefix}hi {player}", "[[Shop] |aqua][hi Steve|-]"),
            row("&a😀{player}😀&cend", "[😀Steve😀|green][end|red]"),
            // 7. \< and \\ are escapes, any other backslash is a plain character.
            row("\\<red>no tag \\\\ one", "[<red>no tag \\ one|-]"),
            row("\\&ax", "[\\|-][x|green]"),
            row("\\§ax", "[\\|-][x|green]"),
            row("\\\\&ax", "[\\|-][x|green]"),
            row("C:\\{player}\\ end\\n\\", "[C:\\Steve\\ end\\n\\|-]"),
            row("\\\\<red>x", "[\\|-][x|red]"),
            // 9. Lines, and the last line break.
            row("a<newline>&ab<br>c\nd", "[a⏎|-][b⏎c⏎d|green]"),
            row(block("|"), "[one⏎two|green]"),
            row(block("|+"), "[one⏎two⏎|green]"));
    }

    private static Arguments row(String raw, String expected) { return Arguments.of(raw, expected); }

    private static String block(String style) {
        return new Yaml().<java.util.Map<String, String>>load("text: " + style + "\n  &aone\n  two\n\n").get("text");
    }

    @ParameterizedTest
    @MethodSource("rules")
    void showsWhatTheRulesSay(String raw, String expected) {
        assertThat(ComponentRuns.of(render(raw))).isEqualTo(expected);
        assertThat(warnings).isEmpty();
    }

    // 8. A tag that cannot be sent to a player is not a tag.
    @ParameterizedTest
    @ValueSource(strings = {"<selector:@a>", "<sel:'@e[type=pig]'>", "<nbt:entity:@s:Health>", "<data:storage:a:b:c>", "<score:@s:kills>",
        "<hover:show_item:stone>x</hover>", "<hover:show_entity:pig:6e2ba1c0-1a4f-4a08-a1a7-000000000000>x</hover>",
        "<hover:nothing:x>x</hover>", "<click:open_file:/x>x</click>", "<CLICK:OPEN_FILE:/x>x</click>", "<click:open_url:''>x</click>",
        "<click:open_url>x</click>", "<click:open_url:'ftp://x.com'>x</click>", "<click:open_url:'https://x.com/a b'>x</click>",
        "<click:run_command:'/a\n/b'>x</click>", "<click:copy_to_clipboard:'a\tb'>x</click>", "<click:change_page:0>x</click>",
        "<click:change_page:x>x</click>", "<click:nothing:x>x</click>", "<click:custom:'a:b':'{x:1}'>x</click>", "<click:run_command>x</click>",
        "<sprite:'A B'>", "<font:'A B'>x</font>"})
    void showsATagThatCannotBeSentAsWritten(String raw) {
        assertThat(ComponentRuns.of(renderWithNumber(raw))).isEqualTo("[" + raw.replace("\n", "⏎") + "|-]");
        assertThat(ComponentRuns.of(renderWithNumber("&a" + raw + "&cy"))).isEqualTo("[" + raw.replace("\n", "⏎") + "|green][y|red]");
        assertThat(warnings).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"<hover:show_text:'a <selector:@a> <score:a:b> <nbt:entity:@s:x>'>x</hover>",
        "<hover:show_text:'<hover:show_item:stone>a</hover><click:open_file:/x>b</click>'>x</hover>",
        "<lang:some.key:'<selector:@a>':'<hover:show_entity:pig:6e2ba1c0-1a4f-4a08-a1a7-000000000000>a</hover>'>",
        "<lang_or:some.key:'x':'<score:a:b>'>", "<n:choice:'0#<selector:@a><click:open_file:/x>a</click>'>",
        "<hover:show_text:\"<lang:some.key:'<nbt:block:1 2 3:x>'>\">x</hover>"})
    void showsATagInsideAnArgumentAsWrittenWhenItCannotBeSent(String raw) {
        List<Component> all = new ArrayList<>();
        ComponentRuns.visit(renderWithNumber(raw), all::add);

        assertThat(all).hasSizeGreaterThan(raw.startsWith("<n:") ? 0 : 1)
                .noneMatch(part -> part instanceof SelectorComponent || part instanceof ScoreComponent || part instanceof NBTComponent)
                .noneMatch(part -> part.hoverEvent() != null && part.hoverEvent().action() != HoverEvent.Action.SHOW_TEXT)
                .noneMatch(part -> part.clickEvent() != null && part.clickEvent().action() == ClickEvent.Action.OPEN_FILE);
        assertThat(warnings).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"<click:open_url:x.com/a>x</click>", "<click:open_url:https://x.com/a>x</click>"})
    void completesAnAddressWithoutAProtocol(String raw) {
        assertThat(ComponentRuns.of(render(raw))).isEqualTo("[x|click=open_url:https://x.com/a]");
    }

    @Test
    void manyColorsInARowDoNotNest() {
        StringBuilder raw = new StringBuilder("<newline>");
        for (int i = 0; i < 1000; i++) { raw.append(String.format("&#%06xx", i)); }

        assertThat(render(raw.toString()).children()).hasSizeGreaterThan(900).allMatch(child -> child.children().isEmpty());
        assertThat(warnings).isEmpty();
    }

    @Test
    void randomTextsShowWhatADirectReadingOfTheRulesGives() {
        BiConsumer<String, String> check = (raw, expected) ->
                assertThat(ComponentRuns.of(render(raw))).as("%s", raw).isEqualTo(expected);
        ConfigTextRules.forEachRandomText(7130, 40_000, ConfigTextRules.TOKENS, check);
        ConfigTextRules.forEachRandomText(7131, 40_000, ConfigTextRules.LAYERS, check);
        assertThat(warnings).isEmpty();
    }

    private Component render(String raw) { return messages.render(ConfigText.of(raw).with(ARGS), Locale.ENGLISH); }

    private Component renderWithNumber(String raw) {
        return messages.render(ConfigText.of(raw).with(Arg.number("n", 3)), Locale.ENGLISH);
    }
}
