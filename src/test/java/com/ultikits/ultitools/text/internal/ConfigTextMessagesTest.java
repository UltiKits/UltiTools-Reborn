package com.ultikits.ultitools.text.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.ultikits.ultitools.abstracts.command.CommandKeys;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.ConfigText;
import com.ultikits.ultitools.text.FixedLocaleResolver;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import java.text.MessageFormat;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/** What a viewer receives for a text that the operator wrote, through every way of sending a {@link Text}. */
class ConfigTextMessagesTest {
    private static final ConfigText WELCOME = ConfigText.of("&aHi {player}&7, back in <b>{left}</b>");
    private static final String ENGLISH = "[Hi Alex|green][, back in |gray][1 hour|gray,bold]";
    private static final String CHINESE = "[Hi Alex|green][, back in |gray][1 小时|gray,bold]";
    private final List<String> warnings = new ArrayList<>();
    private TextEngine engine;
    private Messages messages;

    @BeforeEach void setUp() { start(Optional.empty()); }

    private void start(Optional<Locale> forced) {
        Logger logger = Logger.getAnonymousLogger();
        logger.setFilter(record -> {
            warnings.add(MessageFormat.format(record.getMessage(), record.getParameters()));
            return false;
        });
        engine = new TextEngine(new FixedLocaleResolver(Locale.ENGLISH, forced), logger);
        engine.publish(new CatalogueLoader().load(MessageKey.FRAMEWORK_NAMESPACE, Locale.ENGLISH,
                FrameworkKeys.class.getProtectionDomain().getCodeSource().getLocation()).catalogue(), this);
        engine.publish(new Catalogue.Builder("home", Locale.ENGLISH)
                .put(Locale.ENGLISH, "says", "<yellow>Server: <text>").put(Locale.CHINESE, "says", "<yellow>服务器：<text>")
                .put(Locale.ENGLISH, "join", "Hello <player>, <left>").put(Locale.CHINESE, "join", "你好 <player>，<left>")
                .build(), this);
        messages = engine.messagesFor("home");
    }

    @AfterEach void tearDown() {
        engine.close();
        MockBukkitHelper.safeUnmock();
    }

    @Test void everyViewerReadsTheValuesInTheirOwnLanguage() {
        MockBukkitHelper.ensureCleanState();
        var server = MockBukkit.mock();
        PlayerMock english = server.addPlayer("Alex");
        PlayerMock chinese = server.addPlayer("Bo");
        english.setLocale(Locale.US);
        chinese.setLocale(Locale.CHINA);

        messages.send(Audience.audience(english, chinese), welcome());
        assertThat(ComponentRuns.of(english.nextComponentMessage())).isEqualTo(ENGLISH);
        assertThat(ComponentRuns.of(chinese.nextComponentMessage())).isEqualTo(CHINESE);
        messages.sendActionBar(chinese, welcome());
        assertThat(ComponentRuns.of(chinese.nextActionBar())).isEqualTo(CHINESE);
        assertThat(ComponentRuns.of(messages.render(welcome(), chinese))).isEqualTo(CHINESE);
        assertThat(messages.plain(welcome())).isEqualTo("Hi Alex, back in 1 hour");
        assertThat(warnings).isEmpty();
    }

    @Test void oneComponentForEveryoneUsesTheFallbackOrTheForcedLanguage() {
        assertThat(ComponentRuns.of(messages.shared(welcome()))).isEqualTo(ENGLISH);
        engine.close();
        start(Optional.of(Locale.CHINA));
        assertThat(ComponentRuns.of(messages.shared(welcome()))).isEqualTo(CHINESE);
    }

    @Test void aMessageOfTheLanguageFilesCanHoldIt() {
        Text said = Text.of(messages.key("says"), Arg.text("text", welcome()));
        assertThat(render(said, Locale.US)).isEqualTo("[Server: |yellow]" + ENGLISH);
        assertThat(render(said, Locale.CHINA)).isEqualTo("[服务器：|yellow]" + CHINESE);
        assertThat(messages.text("says", Arg.of("text", welcome()))).isEqualTo(said);

        Text both = ConfigText.of("&7> {text}").with(Arg.text("text", Text.of(messages.key("join"),
                Arg.string("player", "Bo"), Arg.duration("left", Duration.ofHours(1)))));
        assertThat(render(both, Locale.CHINA)).isEqualTo("[> 你好 Bo，1 小时|gray]");
    }

    /** The reply to a command argument that a parser refused with such a text. */
    @Test void aParserErrorShowsItInTheViewersLanguage() {
        Text reply = Text.of(CommandKeys.ARGUMENT_ERROR, Arg.text("error", welcome()));
        assertThat(render(reply, Locale.US)).isEqualTo(ENGLISH);
        assertThat(render(reply, Locale.CHINA)).isEqualTo(CHINESE);
    }

    @Test void aBlankTextShowsTheMessageInTheViewersLanguageOrNothing() {
        Text blank = ConfigText.of("").orMessage(messages.key("join"), Arg.string("player", "Bo"),
                Arg.duration("left", Duration.ofHours(1)));
        assertThat(render(blank, Locale.US)).isEqualTo("[Hello Bo, 1 hour|-]");
        assertThat(render(blank, Locale.CHINA)).isEqualTo("[你好 Bo，1 小时|-]");
        assertThat(messages.render(ConfigText.of(""), Locale.US)).isEqualTo(Component.empty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"<click:run_command:/op x>", "&cAdmin", "{days}", "<?:red>", "<player>", "<reset>", "</b>",
        "\\", "'", "\">", "{player}", "two\nlines"})
    void aPlayersOwnTextIsShownAsItIsWhereverItIsPut(String typed) {
        for (String template : List.of("&e[{player}] {days}", "<b>{PLAYER}</b> {days}", "&e<player> {days}",
                "<hover:show_text:'<player>'>{player}</hover> {days}", "x{player}<red>y {days}")) {
            Component shown = messages.render(ConfigText.of(template).with(Arg.string("player", typed), Arg.number("days", 3)),
                    Locale.US);
            assertThat(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(shown))
                    .contains(typed).endsWith("3");
            ComponentRuns.visit(shown, part -> {
                assertThat(part.clickEvent()).as(template).isNull();
                assertThat(part.color()).as(template).isIn(null, NamedTextColor.YELLOW, NamedTextColor.RED);
            });
        }
        assertThat(warnings).isEmpty();
    }

    @Test void sectionSignsLeaveAPlayersOwnTextWithTheirColorLetter() {
        assertThat(render(ConfigText.of("&e{p}!").with(Arg.string("p", "§cA§x§1§2§3§4§5§6b§§")), Locale.US))
                .isEqualTo("[Ab!|yellow]");
    }

    @Test void aPlayersOwnTextIsTheSameWhetherTheOperatorLeftTheTextBlankOrNot() {
        Arg[] values = {Arg.string("player", "§cAdmin§r §x§1§2§3§4§5§6B&c<red>"), Arg.string("left", "1")};
        String shown = "[Hello Admin B&c<red>, 1|-]";

        assertThat(render(ConfigText.of("Hello {player}, {left}").orMessage(messages.key("join"), values), Locale.US)).isEqualTo(shown);
        assertThat(render(ConfigText.of(" ").orMessage(messages.key("join"), values), Locale.US)).isEqualTo(shown);
        assertThat(render(Text.of(messages.key("join"), values), Locale.US)).as("a message of the language files itself")
                .isEqualTo("[Hello §cAdmin§r §x§1§2§3§4§5§6B&c<red>, 1|-]");
    }

    @Test void aComponentOfTheAuthorKeepsItsStyleAndEvents() {
        Component link = Component.text("site", NamedTextColor.BLUE).clickEvent(ClickEvent.runCommand("/site"));
        assertThat(render(ConfigText.of("&e{link} {gone}").with(Arg.component("link", link)), Locale.US))
                .isEqualTo("[site|blue,click=run_command:/site][ {gone}|yellow]");
    }

    @Test void aTextThatCannotBeShownIsShownAsWrittenWithOneWarning() {
        ConfigText first = ConfigText.of("first\n" + deep(1));
        ConfigText second = ConfigText.of("second" + deep(2));
        for (Locale locale : List.of(Locale.US, Locale.CHINA, Locale.US)) {
            assertThat(messages.render(first, locale)).isEqualTo(Component.text(first.raw()));
            assertThat(messages.render(second.with(Arg.number("n", 1)), locale)).isEqualTo(Component.text(second.raw()));
        }
        assertThat(warnings).hasSize(2).allSatisfy(warning -> assertThat(warning).doesNotContain("\n").hasSizeLessThan(200));
        assertThat(warnings.getFirst()).startsWith("Invalid format for configuration text 'first <#000001>x<#");
        assertThat(messages.render(ConfigText.of("fine"), Locale.US)).isEqualTo(Component.text("fine"));
    }

    @Test void theNumberOfWarningsIsLimited() {
        IntStream.range(0, 510).forEach(number -> messages.render(ConfigText.of(number + deep(3)), Locale.US));
        assertThat(warnings).hasSize(500);
    }

    /** More tags of different colors inside each other than one text can have. */
    private static String deep(int first) {
        return IntStream.range(first, first + 205).mapToObj(color -> "<#%06x>x".formatted(color)).collect(Collectors.joining());
    }

    private static Text welcome() {
        return WELCOME.with(Arg.string("player", "Alex"), Arg.duration("left", Duration.ofHours(1)));
    }

    private String render(Text text, Locale locale) { return ComponentRuns.of(messages.render(text, locale)); }
}
