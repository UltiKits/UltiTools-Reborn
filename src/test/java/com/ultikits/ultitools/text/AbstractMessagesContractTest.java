package com.ultikits.ultitools.text;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ultikits.ultitools.utils.MockBukkitHelper;
import java.text.NumberFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.SimpleFormatter;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TranslatableComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/** Reusable catalogue, locale, delivery and concurrency assertions for any Messages implementation. */
public abstract class AbstractMessagesContractTest {
    private static final MessageKey GREETING = MessageKey.of("sample", "greeting");
    private final List<Fixture> fixtures = new ArrayList<>();
    private ServerMock server;
    private Fixture fixture;
    private Messages messages;

    /**
     * Creates a fresh module-bound Messages service with namespace {@code sample} and the supplied
     * resolver mode. A real implementation subclass adapts its catalogue loading and warning logger
     * through Fixture: put/sourceLanguage must make catalogue changes visible before returning.
     * Close releases any resources owned by that service, without unmocking the shared server.
     */
    protected abstract Fixture createFixture(Locale fallback, Optional<Locale> forced);

    /** Test controls, intentionally not part of the production Messages API. */
    public interface Fixture extends AutoCloseable {
        Messages messages();
        void put(MessageKey key, Locale locale, String template);
        void sourceLanguage(String namespace, Locale locale);
        List<LogRecord> warnings();
        @Override default void close() {
            // Stateless fixtures have no resources to release.
        }
    }

    @BeforeEach
    void setUpMessagesContract() {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock();
        fixture = configuredFixture(Optional.empty());
        messages = fixture.messages();
    }

    private Fixture configuredFixture(Optional<Locale> forced) {
        Fixture created = createFixture(Locale.CHINESE, forced);
        fixtures.add(created);
        created.sourceLanguage("sample", Locale.ENGLISH);
        created.put(GREETING, Locale.ENGLISH, "Hello");
        created.put(GREETING, Locale.CHINESE, "你好");
        return created;
    }

    @AfterEach
    void tearDownMessagesContract() {
        try {
            fixtures.forEach(Fixture::close);
        } finally {
            fixtures.clear();
            MockBukkitHelper.safeUnmock();
        }
    }

    @Test
    void render_missingKey_returnsKeyPlaceholderAndNeverThrows() {
        for (MessageKey key : List.of(MessageKey.of("sample", "absent"), MessageKey.of("no_catalogue", "absent"))) {
            assertThat(plain(messages.render(Text.of(key), Locale.FRENCH))).isEqualTo(key.translationKey());
        }
    }

    @Test
    void render_missingKey_logsOncePerKey() {
        MessageKey missing = MessageKey.of("sample", "missing");
        MessageKey another = MessageKey.of("sample", "another");
        int before = fixture.warnings().size();
        for (int i = 0; i < 5; i++) {
            messages.render(missing, Locale.FRENCH);
        }
        messages.render(missing, Locale.GERMAN);
        messages.render(another, Locale.FRENCH);
        List<LogRecord> records = fixture.warnings().subList(before, fixture.warnings().size());
        assertThat(records).hasSize(2).allSatisfy(record -> {
            assertThat(record.getLevel()).isEqualTo(Level.WARNING);
            assertThat(text(record)).contains("sample:");
        });
        assertThat(records.stream().filter(record -> text(record).contains(missing.translationKey())))
                .hasSize(1);
    }

    @Test
    void render_missingKeyInSeveralLocales_logsOnce() {
        MessageKey missing = MessageKey.of("sample", "missing_in_several");
        int before = fixture.warnings().size();
        for (Locale locale : severalLocales()) {
            assertThat(plain(messages.render(missing, locale))).isEqualTo(missing.translationKey());
        }
        assertThat(fixture.warnings().subList(before, fixture.warnings().size())).hasSize(1);
    }

    @Test
    void render_malformedFormat_logsOncePerCatalogueLanguage() {
        MessageKey key = MessageKey.of("sample", "bad_in_several");
        fixture.put(key, Locale.ENGLISH, "<n:bogus:'x'>");
        int before = fixture.warnings().size();
        for (Locale locale : severalLocales()) {
            messages.render(key, locale, Arg.number("n", 1));
        }
        assertThat(fixture.warnings().subList(before, fixture.warnings().size())).singleElement()
                .satisfies(record -> assertThat(text(record)).contains(key.translationKey(), " in en,", "argument n"));
        fixture.put(key, Locale.CHINESE, "<n:bogus:'x'>");
        messages.render(key, Locale.SIMPLIFIED_CHINESE, Arg.number("n", 1));
        messages.render(key, Locale.CHINESE, Arg.number("n", 1));
        messages.render(key, Locale.US, Arg.number("n", 1));
        assertThat(fixture.warnings().subList(before, fixture.warnings().size())).hasSize(2)
                .last().satisfies(record -> assertThat(text(record)).contains(key.translationKey(), " in zh,"));
    }

    private static List<Locale> severalLocales() {
        return List.of(Locale.FRENCH, Locale.GERMAN, Locale.ITALIAN, Locale.JAPANESE, Locale.KOREAN);
    }

    @Test
    void render_regionLocale_fallsBackToLanguage() {
        assertThat(plain(messages.render(GREETING, Locale.SIMPLIFIED_CHINESE))).isEqualTo("你好");
    }

    @Test
    void render_exactLocale_precedesLanguage() {
        fixture.put(GREETING, Locale.SIMPLIFIED_CHINESE, "中国");
        assertThat(plain(messages.render(GREETING, Locale.SIMPLIFIED_CHINESE))).isEqualTo("中国");
    }

    @Test
    void render_unknownLocale_usesOperatorFallback() {
        assertThat(plain(messages.render(GREETING, Locale.FRENCH))).isEqualTo("你好");
    }

    @Test
    void render_keyOnlyInSourceLanguage_usesSourceLanguage() {
        MessageKey source = MessageKey.of("sample", "source_only");
        fixture.put(source, Locale.ENGLISH, "Source text");
        for (Locale locale : List.of(Locale.FRENCH, Locale.CHINESE, Locale.SIMPLIFIED_CHINESE, Locale.US)) {
            assertThat(plain(messages.render(source, locale))).isEqualTo("Source text");
        }
        MessageKey foreign = MessageKey.of("other", "source_only");
        fixture.sourceLanguage("other", Locale.JAPANESE);
        fixture.put(foreign, Locale.JAPANESE, "別の言語");
        assertThat(plain(messages.render(foreign, Locale.FRENCH))).isEqualTo("別の言語");
    }

    @Test
    void render_stringArg_isNotParsedAsMiniMessage() {
        MessageKey key = MessageKey.of("sample", "argument");
        fixture.put(key, Locale.ENGLISH, "<p>");
        Component rendered = messages.render(key, Locale.US, Arg.string("p", "<red>x"));
        assertThat(plain(rendered)).isEqualTo("<red>x");
        assertThat(rendered.compact()).isEqualTo(Component.text("<red>x"));
    }

    @Test
    void render_componentArgument_doesNotLeakStyleOrEventsIntoFollowingText() {
        MessageKey key = MessageKey.of("sample", "component_isolation");
        Component player = Component.text("Steve", NamedTextColor.RED)
                .clickEvent(ClickEvent.runCommand("/help"))
                .hoverEvent(HoverEvent.showText(Component.text("Player details")));
        Component expected = Component.empty().append(player).append(Component.text(" has joined. "))
                .append(Component.text("ok", NamedTextColor.GREEN)).compact();
        for (String tag : List.of("<player>", "<player:'invalid-format'>")) {
            fixture.put(key, Locale.ENGLISH, tag + " has joined. <green>ok");
            Component rendered = messages.render(key, Locale.US, Arg.component("player", player));
            assertThat(rendered.compact()).as("The component tree isolates both normal and safe-default insertion")
                    .isEqualTo(expected);
        }
    }

    @Test
    void render_numberArg_usesTargetLocaleFormat() {
        MessageKey key = MessageKey.of("sample", "number");
        fixture.put(key, Locale.ENGLISH, "<n>");
        assertThat(plain(messages.render(key, Locale.US, Arg.number("n", 1234.5)))).isEqualTo("1,234.5");
        assertThat(plain(messages.render(key, Locale.GERMANY, Arg.number("n", 1234.5)))).isEqualTo("1.234,5");
    }

    @Test
    void render_textArg_rendersInSameLocale() {
        MessageKey key = MessageKey.of("sample", "nested");
        fixture.put(key, Locale.ENGLISH, "[<t>]");
        assertThat(plain(messages.render(key, Locale.US, Arg.text("t", Text.of(GREETING))))).isEqualTo("[Hello]");
        assertThat(plain(messages.render(key, Locale.SIMPLIFIED_CHINESE, Arg.text("t", Text.of(GREETING)))))
                .isEqualTo("[你好]");
        assertThat(plain(messages.render(key, Locale.US, Arg.component("t", Component.text("literal")))))
                .isEqualTo("[literal]");
    }

    @Test
    void render_timeArg_usesTargetLocaleAndTranslationPattern() {
        MessageKey key = MessageKey.of("sample", "date");
        LocalDate date = LocalDate.of(2026, 3, 5);
        fixture.put(key, Locale.ENGLISH, "<date>");
        for (Locale locale : List.of(Locale.US, Locale.GERMANY)) {
            assertThat(plain(messages.render(key, locale, Arg.time("date", date))))
                    .isEqualTo(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(date));
        }
        fixture.put(key, Locale.ENGLISH, "<date:'d MMMM yyyy'>");
        assertThat(plain(messages.render(key, Locale.US, Arg.time("date", date)))).isEqualTo("5 March 2026");
        assertThat(plain(messages.render(key, Locale.GERMANY, Arg.time("date", date)))).isEqualTo("5 März 2026");
    }

    @Test
    void forEachRecipient_forwardingAudience_rendersPerMemberLocale() {
        PlayerMock english = server.addPlayer();
        PlayerMock chinese = server.addPlayer();
        english.setLocale(Locale.US);
        chinese.setLocale(Locale.SIMPLIFIED_CHINESE);
        Audience group = Audience.audience(english, Audience.audience(chinese));
        Map<Audience, String> delivered = new IdentityHashMap<>();
        List<Audience> calls = new ArrayList<>();
        messages.forEachRecipient(group, Text.of(GREETING), (recipient, component) -> {
            calls.add(recipient);
            delivered.put(recipient, plain(component));
        });
        assertThat(calls).containsExactlyInAnyOrder(english, chinese);
        assertThat(delivered.get(english)).isEqualTo("Hello");
        assertThat(delivered.get(chinese)).isEqualTo("你好");
        assertThat(delivered).doesNotContainKey(group);
    }

    @Test
    void render_console_usesFallback() {
        assertThat(plain(messages.render(Text.of(GREETING), server.getConsoleSender()))).isEqualTo("你好");
        assertThat(plain(messages.render(GREETING, server.getConsoleSender()))).isEqualTo("你好");
    }

    @Test
    void plain_usesTheFallbackLanguageInAutoAndForcedMode() {
        MessageKey number = MessageKey.of("sample", "plain_number");
        for (Messages service : List.of(messages, configuredFixture(Optional.of(Locale.US)).messages())) {
            assertThat(service.plain(Text.of(GREETING))).isEqualTo("你好");
            assertThat(service.plain(service.text("greeting"))).isEqualTo("你好");
            assertThat(service.plain(Text.of(number))).isEqualTo(number.translationKey());
            assertThatNullPointerException().isThrownBy(() -> service.plain(null));
        }
    }

    @Test
    void plain_dropsStylesAndEventsButKeepsArgumentsAndLineBreaks() {
        MessageKey key = MessageKey.of("sample", "plain_styled");
        fixture.put(key, Locale.CHINESE,
                "<red><bold>已加载</bold> <name></red><newline><click:run_command:'/help'><hover:show_text:'隐藏'>帮助</hover></click>");
        assertThat(messages.plain(Text.of(key, Arg.string("name", "<b>Shop"))))
                .isEqualTo("已加载 <b>Shop\n帮助");
        assertThat(messages.plain(Text.literal(Component.text("fixed", NamedTextColor.RED)))).isEqualTo("fixed");
    }

    @Test
    void shared_autoMode_returnsTranslatable() {
        Component rendered = messages.shared(Text.of(GREETING));
        assertThat(rendered).isInstanceOfSatisfying(TranslatableComponent.class, translatable -> {
            assertThat(translatable.key()).isEqualTo(GREETING.translationKey());
            assertThat(translatable.fallback()).isEqualTo(plain(messages.render(Text.of(GREETING), Locale.CHINESE)));
        });
        MessageKey number = MessageKey.of("sample", "shared_number");
        fixture.put(number, Locale.CHINESE, "数量 <n>");
        Text withNumber = Text.of(number, Arg.number("n", 1234.5));
        assertThat(messages.shared(withNumber)).isInstanceOfSatisfying(TranslatableComponent.class,
                translatable -> assertThat(translatable.fallback())
                        .isEqualTo(plain(messages.render(withNumber, Locale.CHINESE))));
        assertThat(messages.shared(Text.plain("literal"))).isEqualTo(Component.text("literal"));
    }

    @Test
    void shared_forcedMode_returnsRenderedComponent() {
        Messages forced = configuredFixture(Optional.of(Locale.US)).messages();
        Component rendered = forced.shared(Text.of(GREETING));
        assertThat(rendered).isNotInstanceOf(TranslatableComponent.class);
        assertThat(plain(rendered)).isEqualTo("Hello");
        assertThat(plain(forced.render(Text.of(GREETING), server.getConsoleSender()))).isEqualTo("你好");
    }

    @Test
    void isDefined_doesNotApplyFallback() {
        assertThat(messages.isDefined(GREETING, Locale.SIMPLIFIED_CHINESE)).isTrue();
        assertThat(messages.isDefined(GREETING, Locale.US)).isTrue();
        assertThat(messages.isDefined(GREETING, Locale.FRENCH)).isFalse();
        assertThat(messages.isDefined(MessageKey.of("absent", "absent"), Locale.US)).isFalse();
        assertThat(messages.namespace()).isEqualTo("sample");
        assertThat(messages.key("greeting")).isEqualTo(GREETING);
    }

    @Test
    void render_concurrentCalls_areConsistent() throws Exception {
        MessageKey missing = MessageKey.of("sample", "concurrent_missing");
        CountDownLatch start = new CountDownLatch(1);
        List<Callable<Boolean>> work = new ArrayList<>();
        Audience recipient = new Audience() { };
        for (int thread = 0; thread < 8; thread++) {
            work.add(() -> {
                if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Concurrent render start timed out");
                }
                for (int i = 0; i < 100; i++) {
                    assertThat(plain(messages.render(GREETING, Locale.US))).isEqualTo("Hello");
                    assertThat(plain(messages.render(GREETING, Locale.SIMPLIFIED_CHINESE))).isEqualTo("你好");
                    assertThat(plain(messages.render(Text.of(GREETING), recipient))).isEqualTo("你好");
                    assertThat(messages.shared(Text.of(GREETING))).isInstanceOf(TranslatableComponent.class);
                    assertThat(messages.isDefined(GREETING, Locale.US)).isTrue();
                    assertThat(messages.key("greeting")).isEqualTo(GREETING);
                    messages.send(recipient, GREETING);
                    messages.sendActionBar(recipient, Text.of(GREETING));
                    assertThat(plain(messages.render(missing, Locale.US))).isEqualTo(missing.translationKey());
                }
                return true;
            });
        }
        try (java.util.concurrent.ExecutorService executor = Executors.newFixedThreadPool(8)) {
            List<java.util.concurrent.Future<Boolean>> results = new ArrayList<>();
            for (Callable<Boolean> task : work) {
                results.add(executor.submit(task));
            }
            start.countDown();
            for (java.util.concurrent.Future<Boolean> result : results) {
                assertThat(result.get(30, TimeUnit.SECONDS)).isTrue();
            }
        }
        assertThat(fixture.warnings().stream().filter(record -> text(record).contains(missing.translationKey())))
                .hasSize(1);
    }

    @Test
    void defaultDeliveryMethods_renderEachRecipient() {
        List<Component> chat = new ArrayList<>();
        List<Component> actionBar = new ArrayList<>();
        Audience recipient = new Audience() {
            @Override public void sendMessage(Component message) { chat.add(message); }
            @Override public void sendActionBar(Component message) { actionBar.add(message); }
        };
        messages.send(recipient, Text.of(GREETING));
        messages.send(recipient, GREETING);
        messages.sendActionBar(recipient, Text.of(GREETING));
        assertThat(chat.stream().map(AbstractMessagesContractTest::plain)).containsExactly("你好", "你好");
        assertThat(actionBar.stream().map(AbstractMessagesContractTest::plain)).containsExactly("你好");
        assertThat(messages.render(Text.plain("<red>literal"), Locale.US)).isEqualTo(Component.text("<red>literal"));
    }

    @Test
    void namespaceRelativeHelpers_renderAndDeliver() {
        assertThat(plain(messages.render(messages.text("greeting"), Locale.US))).isEqualTo("Hello");
        assertThat(plain(messages.render(messages.text("greeting"), server.getConsoleSender()))).isEqualTo("你好");
        assertThat(messages.shared(messages.text("greeting"))).isInstanceOf(TranslatableComponent.class);
        assertThat(messages.isDefined(messages.key("greeting"), Locale.US)).isTrue();
        assertThatThrownBy(() -> messages.text("Not A Path")).isInstanceOf(IllegalArgumentException.class);

        List<Component> chat = new ArrayList<>();
        List<Component> actionBar = new ArrayList<>();
        Audience recipient = new Audience() {
            @Override public void sendMessage(Component message) { chat.add(message); }
            @Override public void sendActionBar(Component message) { actionBar.add(message); }
        };
        messages.sendPath(recipient, "greeting");
        messages.sendActionBarPath(recipient, "greeting");
        messages.sendActionBar(recipient, GREETING);
        assertThat(chat.stream().map(AbstractMessagesContractTest::plain)).containsExactly("你好");
        assertThat(actionBar.stream().map(AbstractMessagesContractTest::plain)).containsExactly("你好", "你好");
    }

    @Test
    void namespaceRelativeHelpers_forwardArguments() {
        // The zero-argument calls above cannot tell a helper that forwards its args from one that
        // drops them, so exercise each helper with a template that needs an argument.
        MessageKey welcome = MessageKey.of("sample", "welcome");
        fixture.put(welcome, Locale.ENGLISH, "Hello, <name>!");
        fixture.put(welcome, Locale.CHINESE, "你好，<name>！");
        Arg name = Arg.string("name", "Alex");

        assertThat(plain(messages.render(messages.text("welcome", name), Locale.US)))
                .isEqualTo("Hello, Alex!");
        assertThat(plain(messages.render(messages.text("welcome", name), Locale.SIMPLIFIED_CHINESE)))
                .isEqualTo("你好，Alex！");

        List<Component> chat = new ArrayList<>();
        List<Component> actionBar = new ArrayList<>();
        Audience recipient = new Audience() {
            @Override public void sendMessage(Component message) { chat.add(message); }
            @Override public void sendActionBar(Component message) { actionBar.add(message); }
        };
        messages.sendPath(recipient, "welcome", name);
        messages.sendActionBarPath(recipient, "welcome", name);
        messages.sendActionBar(recipient, welcome, name);
        assertThat(chat.stream().map(AbstractMessagesContractTest::plain)).containsExactly("你好，Alex！");
        assertThat(actionBar.stream().map(AbstractMessagesContractTest::plain))
                .containsExactly("你好，Alex！", "你好，Alex！");
    }

    @Test
    void defaultMethods_nullArguments_areRejectedByName() {
        Audience viewer = server.getConsoleSender();
        Text text = Text.of(GREETING);
        assertThatNullPointerException().isThrownBy(() -> messages.render(null, Locale.US, new Arg[0])).withMessage("key");
        assertThatNullPointerException().isThrownBy(() -> messages.render(GREETING, (Locale) null)).withMessage("locale");
        assertThatNullPointerException().isThrownBy(() -> messages.render(GREETING, (Audience) null)).withMessage("viewer");
        assertThatNullPointerException().isThrownBy(() -> messages.render(GREETING, Locale.US, (Arg[]) null)).withMessage("args");
        assertThatNullPointerException().isThrownBy(() -> messages.render(GREETING, viewer, (Arg[]) null)).withMessage("args");
        assertThatNullPointerException().isThrownBy(() -> messages.render(null, viewer, new Arg[0])).withMessage("key");
        assertThatNullPointerException().isThrownBy(() -> messages.send(null, text)).withMessage("audience");
        assertThatNullPointerException().isThrownBy(() -> messages.send(viewer, (Text) null)).withMessage("text");
        assertThatNullPointerException().isThrownBy(() -> messages.send(null, GREETING)).withMessage("audience");
        assertThatNullPointerException().isThrownBy(() -> messages.send(viewer, null, new Arg[0])).withMessage("key");
        assertThatNullPointerException().isThrownBy(() -> messages.send(viewer, GREETING, (Arg[]) null)).withMessage("args");
        assertThatNullPointerException().isThrownBy(() -> messages.sendActionBar(null, text)).withMessage("audience");
        assertThatNullPointerException().isThrownBy(() -> messages.sendActionBar(viewer, null)).withMessage("text");
        assertThatNullPointerException().isThrownBy(() -> messages.text(null)).withMessage("path");
        assertThatNullPointerException().isThrownBy(() -> messages.text("greeting", (Arg[]) null)).withMessage("args");
        assertThatNullPointerException().isThrownBy(() -> messages.sendPath(null, "greeting")).withMessage("audience");
        assertThatNullPointerException().isThrownBy(() -> messages.sendPath(viewer, null)).withMessage("path");
        assertThatNullPointerException().isThrownBy(() -> messages.sendActionBarPath(viewer, null)).withMessage("path");
        assertThatNullPointerException().isThrownBy(() -> messages.sendActionBar(viewer, null, new Arg[0])).withMessage("key");
    }

    @Test
    void render_malformedFormat_showsDefaultAndWarnsOnce() {
        List<String> templates = List.of("<n:'#,##0.0.0'>", "<date:'HH:mm'>", "<date:'{'>", "<n:bogus:'x'>");
        int before = fixture.warnings().size();
        for (int index = 0; index < templates.size(); index++) {
            MessageKey key = MessageKey.of("sample", "bad_format_" + index);
            fixture.put(key, Locale.ENGLISH, templates.get(index));
            boolean numeric = index == 0 || index == 3;
            Arg arg = numeric ? Arg.number("n", 1234.5) : Arg.time("date", LocalDate.of(2026, 3, 5));
            String expected = numeric ? NumberFormat.getNumberInstance(Locale.US).format(1234.5)
                    : DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Locale.US)
                            .format(LocalDate.of(2026, 3, 5));
            for (int repeat = 0; repeat < 2; repeat++) {
                assertThat(plain(messages.render(key, Locale.US, arg))).isEqualTo(expected);
            }
            assertThat(fixture.warnings().stream().filter(record -> text(record).contains(key.translationKey())))
                    .singleElement().satisfies(record -> {
                        assertThat(record.getLevel()).isEqualTo(Level.WARNING);
                        assertThat(text(record)).contains(arg.name());
                    });
        }
        assertThat(fixture.warnings().subList(before, fixture.warnings().size())).hasSize(templates.size());
    }

    @Test
    void render_argNamedLikeBuiltInTag_usesArgument() {
        MessageKey key = MessageKey.of("sample", "tag_collision");
        fixture.put(key, Locale.ENGLISH, "<newline>|<score>");
        assertThat(plain(messages.render(key, Locale.US, Arg.string("newline", "N"), Arg.string("score", "S"))))
                .isEqualTo("N|S");
    }

    @Test
    void render_instantArg_usesServerDefaultZone() {
        MessageKey key = MessageKey.of("sample", "instant");
        Instant instant = Instant.parse("2026-11-23T12:00:00Z");
        ZonedDateTime zoned = ZonedDateTime.ofInstant(instant, ZoneId.systemDefault());
        fixture.put(key, Locale.ENGLISH, "<t>");
        assertThat(plain(messages.render(key, Locale.US, Arg.time("t", instant))))
                .isEqualTo(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM).withLocale(Locale.US).format(zoned));
        fixture.put(key, Locale.ENGLISH, "<t:'yyyy-MM-dd HH:mm'>");
        assertThat(plain(messages.render(key, Locale.US, Arg.time("t", instant))))
                .isEqualTo(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US).format(zoned));
    }

    @Test
    void render_localTimeArg_defaultFormat_isTimeOnly() {
        MessageKey key = MessageKey.of("sample", "time_only");
        LocalTime time = LocalTime.of(9, 5);
        fixture.put(key, Locale.ENGLISH, "<t>");
        assertThat(plain(messages.render(key, Locale.US, Arg.time("t", time))))
                .isEqualTo(DateTimeFormatter.ofLocalizedTime(FormatStyle.MEDIUM).withLocale(Locale.US).format(time));
    }

    @Test
    void render_regionalOperatorFallback_matchesLanguageCatalogue() {
        Fixture regional = createFixture(Locale.SIMPLIFIED_CHINESE, Optional.empty());
        fixtures.add(regional);
        regional.sourceLanguage("sample", Locale.ENGLISH);
        regional.put(GREETING, Locale.CHINESE, "你好");
        regional.put(GREETING, Locale.ENGLISH, "Hello");
        assertThat(plain(regional.messages().render(GREETING, Locale.FRENCH))).isEqualTo("你好");
        MessageKey sourceOnly = MessageKey.of("other", "regional_source");
        regional.sourceLanguage("other", Locale.US);
        regional.put(sourceOnly, Locale.ENGLISH, "Source language");
        assertThat(plain(regional.messages().render(sourceOnly, Locale.FRENCH))).isEqualTo("Source language");
    }

    @Test
    void render_numberArgWithPattern_usesPatternWithTargetSymbols() {
        MessageKey key = MessageKey.of("sample", "number_pattern");
        fixture.put(key, Locale.ENGLISH, "<n:'#,##0.00'>");
        assertThat(plain(messages.render(key, Locale.US, Arg.number("n", 1234.5)))).isEqualTo("1,234.50");
        assertThat(plain(messages.render(key, Locale.GERMANY, Arg.number("n", 1234.5)))).isEqualTo("1.234,50");
        fixture.put(key, Locale.ENGLISH, "<n:'de-DE':'#,##0.00'>");
        assertThat(plain(messages.render(key, Locale.US, Arg.number("n", 1234.5)))).isEqualTo("1.234,50");
        fixture.put(key, Locale.ENGLISH, "<n:'#,##0'>");
        assertThat(plain(messages.render(key, Locale.US, Arg.number("n", 1234)))).isEqualTo("1,234");
    }

    @Test
    void render_numberArgChoice_selectsTextAndFormatsNestedNumber() {
        MessageKey key = MessageKey.of("sample", "choice");
        fixture.put(key, Locale.ENGLISH, "<n:choice:'0#no items|1#one item|1<<n> items'>");
        for (int index = 0; index < 3; index++) {
            assertThat(plain(messages.render(key, Locale.US, Arg.number("n", List.of(0, 1, 1234).get(index)))))
                    .isEqualTo(List.of("no items", "one item", "1,234 items").get(index));
        }
    }

    private static String text(LogRecord record) {
        return new SimpleFormatter().formatMessage(record);
    }

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }
}
