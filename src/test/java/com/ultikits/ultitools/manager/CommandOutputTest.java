package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.contract.ContractFixtures;
import com.ultikits.ultitools.contract.ContractSchemas;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.nbt.api.BinaryTagHolder;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

/** The plain and the {@code formatted} version of a panel command's output, before the transport sees them. */
@Timeout(60)
class CommandOutputTest {

    private static final int NO_LIMIT = Integer.MAX_VALUE;

    @Test
    void theSixteenStandardColoursBecomeLowerCaseHex() {
        String[] expected = {"#000000", "#0000aa", "#00aa00", "#00aaaa", "#aa0000", "#aa00aa", "#ffaa00", "#aaaaaa",
            "#555555", "#5555ff", "#55ff55", "#55ffff", "#ff5555", "#ff55ff", "#ffff55", "#ffffff"};
        for (int i = 0; i < 16; i++) {
            // How Paper reads a reply that a plugin sends as a string with section signs.
            Component legacy = LegacyComponentSerializer.legacySection()
                    .deserialize("\u00a7" + Integer.toHexString(i) + "x");
            assertThat(formatted(legacy)).isEqualTo(json("[[{'text':'x','color':'" + expected[i] + "'}]]"));
        }
        assertThat(formatted(Component.text("x", TextColor.color(0xABCDEF))))
                .isEqualTo(json("[[{'text':'x','color':'#abcdef'}]]"));
    }

    @Test
    void aChildInheritsWhatItDoesNotSetAndCanSwitchADecorationOff() {
        Component message = Component.text("a", NamedTextColor.RED, TextDecoration.BOLD, TextDecoration.ITALIC)
                .append(Component.text("b").append(Component.text("c", NamedTextColor.BLUE)
                        .decoration(TextDecoration.BOLD, false)))
                .append(Component.text("d", null, TextDecoration.UNDERLINED, TextDecoration.STRIKETHROUGH,
                        TextDecoration.OBFUSCATED));

        assertThat(formatted(message)).isEqualTo(json("""
                [[{'text':'ab','color':'#ff5555','bold':true,'italic':true},
                  {'text':'c','color':'#5555ff','italic':true},
                  {'text':'d','color':'#ff5555','bold':true,'italic':true,'underlined':true,'strikethrough':true}]]"""));
    }

    @Test
    void lineBreaksInsideOneMessageCutBothVersionsAlike() {
        Component message = Component.text("one\r\ntw", NamedTextColor.RED)
                .append(Component.text("o\n\nthree\rfour\n\n", NamedTextColor.GREEN));

        assertThat(lines(message)).containsExactly("one", "two", "", "three", "four");
        assertThat(formatted(message)).isEqualTo(json("""
                [[{'text':'one','color':'#ff5555'}],
                 [{'text':'tw','color':'#ff5555'},{'text':'o','color':'#55ff55'}],
                 [],
                 [{'text':'three','color':'#55ff55'}],
                 [{'text':'four','color':'#55ff55'}]]"""));
        assertThat(lines(Component.text("\n"))).isEmpty();
        assertThat(lines(Component.empty())).isEmpty();
    }

    @Test
    void aTranslationKeepsTheStylesOfItsArguments() {
        Component message = Component.translatable("fixture.key", "%2$s gave %1$s to %2$s %%", NamedTextColor.GRAY)
                .arguments(Component.text("apple", NamedTextColor.RED),
                        Component.text("Steve", NamedTextColor.GREEN).append(Component.text("!", NamedTextColor.WHITE)))
                .append(Component.text(" end"));

        assertThat(lines(message)).containsExactly(plain(message));
        assertThat(lines(message).get(0)).startsWith("Steve! gave apple to Steve! ");
        JsonArray first = formatted(message).get(0).getAsJsonArray();
        assertThat(first.get(0)).isEqualTo(json("{'text':'Steve','color':'#55ff55'}"));
        assertThat(first.get(1)).isEqualTo(json("{'text':'!','color':'#ffffff'}"));
        assertThat(first.get(2)).isEqualTo(json("{'text':' gave ','color':'#aaaaaa'}"));
        assertThat(first.get(3)).isEqualTo(json("{'text':'apple','color':'#ff5555'}"));
    }

    @Test
    void aMessageThatCannotBeTakenApartKeepsItsText() {
        Component message = Component.translatable("fixture.key", "odd \uE0F0 %s", NamedTextColor.GRAY)
                .arguments(Component.text("apple", NamedTextColor.RED));

        assertThat(formatted(message)).isEqualTo(json("[[{'text':'odd \uE0F0 apple'}]]"));
    }

    @Test
    void aMessageWhosePiecesDoNotJoinToItsTextKeepsItsText() {
        // The text itself holds what stands for the first argument while the message is taken apart.
        Component message = Component.translatable("fixture.key", "odd \uE0F00\uE0F1 %s", NamedTextColor.GRAY)
                .arguments(Component.text("apple", NamedTextColor.RED));

        assertThat(formatted(message)).isEqualTo(json("[[{'text':'odd \uE0F00\uE0F1 apple'}]]"));
    }

    @Test
    void selectorsKeybindsAndScoresReadAsInThePlainVersion() {
        Component message = Component.text("x").append(Component.selector("@a"))
                .append(Component.keybind("key.jump")).append(Component.score("Steve", "kills"));

        assertThat(joined(formatted(message))).isEqualTo(lines(message)).containsExactly(plain(message));
    }

    @ParameterizedTest
    @ValueSource(strings = {"HTTPS://example.com", "ftp://example.com", "javascript:alert(1)", "example.com"})
    void anAddressOutsideTheContractLosesOnlyItsClick(String address) {
        assertThat(formatted(Component.text("link", NamedTextColor.AQUA).clickEvent(ClickEvent.copyToClipboard(address))).toString())
                .as("control: the same value is sent as text to copy").contains("copy_to_clipboard");
        assertThat(formatted(Component.text("link", NamedTextColor.AQUA).clickEvent(openUrl(address))))
                .isEqualTo(json("[[{'text':'link','color':'#55ffff'}]]"));
    }

    @Test
    void clickValuesAreSentUpToTheLimitAndDroppedAboveIt() {
        String longest = "https://e.com/" + "a".repeat(986);
        assertThat(formatted(Component.text("x").clickEvent(openUrl(longest))).toString()).contains(longest);
        assertThat(formatted(Component.text("x").clickEvent(openUrl(longest + "a"))))
                .isEqualTo(json("[[{'text':'x'}]]"));
        for (ClickEvent tooLong : List.of(ClickEvent.runCommand("a".repeat(1001)),
                ClickEvent.suggestCommand("a".repeat(1001)), ClickEvent.copyToClipboard("a".repeat(1001)),
                ClickEvent.copyToClipboard(""))) {
            assertThat(formatted(Component.text("x").clickEvent(tooLong))).isEqualTo(json("[[{'text':'x'}]]"));
        }
        assertThat(formatted(Component.text("x").clickEvent(ClickEvent.runCommand("a".repeat(1000)))).toString())
                .contains("a".repeat(1000));
    }

    @Test
    void actionsThePanelDoesNotKnowAreDroppedAndTheTextStays() {
        for (ClickEvent other : List.of(ClickEvent.changePage(2), ClickEvent.openFile("/etc/passwd"),
                ClickEvent.custom(Key.key("fixture:data"), BinaryTagHolder.binaryTagHolder("{}")))) {
            assertThat(formatted(Component.text("x").clickEvent(other))).isEqualTo(json("[[{'text':'x'}]]"));
        }
    }

    @Test
    void hoverTextIsPlainAndCutBetweenCharacters() {
        assertThat(formatted(Component.text("x").hoverEvent(HoverEvent.showText(
                Component.text("a", NamedTextColor.RED).append(Component.text("\nb"))))))
                .isEqualTo(json("[[{'text':'x','hover':'a\\nb'}]]"));
        assertThat(formatted(Component.text("x").hoverEvent(HoverEvent.showText(Component.empty()))))
                .isEqualTo(json("[[{'text':'x'}]]"));
        String emoji = "\uD83D\uDE00";
        JsonObject segment = formatted(Component.text("x").hoverEvent(HoverEvent.showText(
                Component.text("a".repeat(999) + emoji)))).get(0).getAsJsonArray().get(0).getAsJsonObject();
        assertThat(segment.get("hover").getAsString()).isEqualTo("a".repeat(999));
    }

    @Test
    void anItemOrEntityUnderThePointerIsNamedByWhatIsCertain() {
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000007");
        assertThat(formatted(Component.text("x").hoverEvent(HoverEvent.showItem(Key.key("diamond_sword"), 1))))
                .isEqualTo(json("[[{'text':'x','hover':'minecraft:diamond_sword'}]]"));
        assertThat(formatted(Component.text("x").hoverEvent(HoverEvent.showItem(Key.key("stone"), 64))))
                .isEqualTo(json("[[{'text':'x','hover':'minecraft:stone x64'}]]"));
        assertThat(formatted(Component.text("x").hoverEvent(HoverEvent.showEntity(Key.key("pig"), id,
                Component.text("Piggy"))))).isEqualTo(json("[[{'text':'x','hover':'Piggy\\nminecraft:pig\\n" + id + "'}]]"));
        assertThat(formatted(Component.text("x").hoverEvent(HoverEvent.showEntity(Key.key("pig"), id))))
                .isEqualTo(json("[[{'text':'x','hover':'minecraft:pig\\n" + id + "'}]]"));
    }

    @Test
    void neighboursOfOneStyleAreOneSegmentAndMoreThanTwoHundredDropTheWholeVersion() {
        assertThat(formatted(row(4000, 1)).get(0).getAsJsonArray()).hasSize(1);
        assertThat(formatted(row(200, 2)).get(0).getAsJsonArray()).hasSize(200);

        CommandOutput output = output(SensitiveArguments.NONE, Component.text("fine"), row(201, 2));
        assertThat(output.formatted(output.lines(), NO_LIMIT)).isNull();
        assertThat(output.lines()).containsExactly("fine", "x".repeat(201));
    }

    @Test
    void theJsonSizeIsHeldToTheByte() {
        CommandOutput output = output(SensitiveArguments.NONE, Component.text("\u4e2d", NamedTextColor.RED),
                Component.text("b"));
        int size = output.formatted(output.lines(), NO_LIMIT).toString()
                .getBytes(java.nio.charset.StandardCharsets.UTF_8).length;

        assertThat(output.formatted(output.lines(), size)).isNotNull();
        assertThat(output.formatted(output.lines(), size - 1)).isNull();
    }

    @Test
    void aCutPlainLineCutsItsSegmentsAtTheSamePlace() {
        CommandOutput output = output(SensitiveArguments.NONE, Component.text("abc", NamedTextColor.RED)
                .append(Component.text("def", NamedTextColor.BLUE)), Component.text("second"));

        assertThat(output.formatted(List.of("abcd"), NO_LIMIT)).isEqualTo(
                json("[[{'text':'abc','color':'#ff5555'},{'text':'d','color':'#5555ff'}]]"));
        assertThat(output.formatted(List.of("ab"), NO_LIMIT)).isEqualTo(
                json("[[{'text':'ab','color':'#ff5555'}]]"));
    }

    @Test
    void theTwoHalvesOfOneCharacterStayTogether() {
        Component message = Component.text("a\uD83D", NamedTextColor.RED)
                .append(Component.text("\uDE00b", NamedTextColor.BLUE));

        assertThat(formatted(message)).isEqualTo(
                json("[[{'text':'a\uD83D\uDE00','color':'#ff5555'},{'text':'b','color':'#5555ff'}]]"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '^', value = {
        "login hunter2             | password hunter2 set            | password *** set",
        "login hunter2             | xhunter2x hunter hunter2hunter2 | x***x hunter ***",
        "login hunter2             | HUNTER2 is another text         | HUNTER2 is another text",
        "login \"my pass\"         | set to my pass, \"my pass\"     | set to *** ***, *** ***",
        "login abc bcd             | xabcdx                          | x***x",
        "login a                   | a banana for Steve: a!          | *** *** for Steve: ***!",
        "login 7                   | PIN7 is 7, not 17 or 8          | *** is ***, not *** or 8",
        "login aa                  | aaa-aaaa baab                   | ***-*** ***",
        "login .                   | end. a.b c                      | *** *** c",
        "login ab                  | cab ab_c Steve                  | *** ***_c Steve",
        "login hunter2 now         | ...nter2 now<--[HERE]           | ...***<--[HERE]",
        "login hunter2 now         | position 13: ...gin hunter<--[HERE] | position 13: ...gin ***<--[HERE]",
        "login hunter2             | Usage: /login <password>        | Usage: /login <password>",
    })
    void argumentsAreReplacedWhereverTheyAreRepeated(String commandLine, String printed, String shown) {
        SensitiveArguments sensitive = new SensitiveArguments(commandLine, "login".length());

        CommandOutput output = output(sensitive, letterByLetter(printed));

        assertThat(output.lines()).containsExactly(shown);
        assertThat(joined(output.formatted(output.lines(), NO_LIMIT))).containsExactly(shown);
    }

    @Test
    @Timeout(5)
    void aLongLineOfNothingButAShortArgumentIsReplacedQuickly() {
        SensitiveArguments sensitive = new SensitiveArguments("login a aa ha", "login".length());

        assertThat(sensitive.redact("a".repeat(500_000))).isEqualTo("***");
        assertThat(sensitive.redact("ha a".repeat(100_000))).isEqualTo("*** ".repeat(100_000) + "***");
    }

    /** Any message reads the same in both versions, the plain one as before 7.12.0, and the frame fits the contract. */
    @ParameterizedTest
    @ValueSource(longs = {1, 2, 3, 4, 5, 6, 7, 8})
    void anyMessageReadsTheSameInBothVersions(long seed) {
        Random random = new Random(seed);
        int formattedCount = 0;
        for (int round = 0; round < 250; round++) {
            Component message = randomMessage(random, 4);
            CommandOutput plainOutput = output(SensitiveArguments.NONE, message);
            assertThat(plainOutput.lines()).isEqualTo(linesBefore7120(message));
            CommandOutput hiding = output(new SensitiveArguments("login Zq81 pw", 5), message);
            formattedCount += bothVersionsReadTheSame(plainOutput, round % 25 == 0);
            formattedCount += bothVersionsReadTheSame(hiding, round % 25 == 0);
            assertThat(hiding.formatted(hiding.lines(), NO_LIMIT) + "" + hiding.lines()).doesNotContain("Zq81", "pw");
        }
        assertThat(formattedCount).isGreaterThan(400);
    }

    /** @return 1 when the output has a formatted version, 0 when it has too many segments for one */
    private static int bothVersionsReadTheSame(CommandOutput output, boolean againstTheSchema) {
        JsonArray formatted = output.formatted(output.lines(), NO_LIMIT);
        if (formatted == null) {
            return 0;
        }
        assertThat(joined(formatted)).isEqualTo(output.lines());
        if (againstTheSchema) {
            assertFitsTheContract(output.lines(), formatted);
        }
        return 1;
    }

    private static Component randomMessage(Random random, int depth) {
        Component message = randomEvents(random, randomStyle(random, randomContent(random, depth)));
        for (int i = random.nextInt(4); depth > 0 && i > 0; i--) {
            message = message.append(randomMessage(random, depth - 1));
        }
        return message;
    }

    private static Component randomContent(Random random, int depth) {
        String[] texts = {"", "a", "Zq", "81", "Zq81 ", "pw", "p", "w", "\n", "\r", "\r\n", "x\ny", "\uD83D\uDE00",
            "\uD83D", "\uDE00", "\u4e2d\u6587", " "};
        return switch (random.nextInt(8)) {
            case 0 -> Component.translatable("fixture.key", "%s has %2$s\n%1$s.").arguments(
                    random.nextInt(depth + 1) == 0 ? Component.text("Zq81") : randomChild(random, depth),
                    randomChild(random, depth));
            case 1 -> Component.keybind("key.jump");
            case 2 -> Component.selector("@Zq81");
            default -> Component.text(texts[random.nextInt(texts.length)]);
        };
    }

    private static Component randomStyle(Random random, Component message) {
        Component styled = message;
        if (random.nextBoolean()) {
            styled = styled.color(random.nextBoolean() ? NamedTextColor.RED : TextColor.color(random.nextInt(0xFFFFFF)));
        }
        if (random.nextInt(3) == 0) {
            styled = styled.decoration(TextDecoration.BOLD, random.nextBoolean());
        }
        return styled;
    }

    private static Component randomEvents(Random random, Component message) {
        Component active = message;
        if (random.nextInt(4) == 0) {
            active = active.hoverEvent(HoverEvent.showText(Component.text("tip Zq81")));
        }
        if (random.nextInt(4) == 0) {
            active = active.clickEvent(ClickEvent.runCommand("/login pw"));
        }
        return active;
    }

    private static Component randomChild(Random random, int depth) {
        return depth == 0 ? Component.text("leaf") : randomMessage(random, depth - 1);
    }

    /** What {@code CapturedFeedback} did with a message before the formatted version existed. */
    private static List<String> linesBefore7120(Component message) {
        String text = plain(message);
        return text.isEmpty() ? List.of() : List.of(text.split("\\r\\n|\\r|\\n"));
    }

    /** One message of single characters in {@code styles} alternating colours. */
    private static Component row(int characters, int styles) {
        TextComponent.Builder row = Component.text();
        IntStream.range(0, characters).forEach(i -> row.append(Component.text("x", TextColor.color(i % styles))));
        return row.build();
    }

    private static Component letterByLetter(String text) {
        TextComponent.Builder message = Component.text();
        for (int i = 0; i < text.length(); i++) {
            message.append(Component.text(text.charAt(i), TextColor.color(i % 3)));
        }
        return message.build();
    }

    private static ClickEvent openUrl(String address) {
        return ClickEvent.openUrl(address);
    }

    private static CommandOutput output(SensitiveArguments sensitive, Component... messages) {
        List<CommandOutput.Line> printed = new ArrayList<>();
        for (Component message : messages) {
            printed.addAll(CommandOutput.split(message));
        }
        return new CommandOutput(printed, sensitive);
    }

    private static List<String> lines(Component message) {
        return output(SensitiveArguments.NONE, message).lines();
    }

    private static JsonArray formatted(Component message) {
        CommandOutput output = output(SensitiveArguments.NONE, message);
        JsonArray formatted = output.formatted(output.lines(), NO_LIMIT);
        assertFitsTheContract(output.lines(), formatted);
        return formatted;
    }

    private static void assertFitsTheContract(List<String> lines, JsonArray formatted) {
        JsonObject frame = JsonParser.parseString(ContractFixtures.text(
                "fixtures/agent/command.result/valid/formatted.json")).getAsJsonObject();
        JsonObject data = frame.getAsJsonObject("payload").getAsJsonObject("data");
        JsonArray output = new JsonArray();
        lines.forEach(output::add);
        data.add("output", output);
        data.add("formatted", formatted);
        ContractSchemas.assertFrameValid(frame);
    }

    private static List<String> joined(JsonArray formatted) {
        List<String> lines = new ArrayList<>();
        for (JsonElement segments : formatted) {
            StringBuilder line = new StringBuilder();
            segments.getAsJsonArray().forEach(part -> line.append(part.getAsJsonObject().get("text").getAsString()));
            lines.add(line.toString());
        }
        return lines;
    }

    private static String plain(Component message) {
        return PlainTextComponentSerializer.plainText().serialize(message);
    }

    /** Lenient JSON, so the expectations can use single quotes. */
    private static JsonElement json(String text) {
        return JsonParser.parseString(text);
    }
}
