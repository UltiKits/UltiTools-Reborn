package com.ultikits.ultitools.commands;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.ultikits.ultitools.abstracts.command.CommandMessageTestSupport;
import com.ultikits.ultitools.commands.ModuleMarketPage.Details;
import com.ultikits.ultitools.commands.ModuleMarketPage.Listing;
import com.ultikits.ultitools.commands.ModuleMarketPage.Query;
import com.ultikits.ultitools.commands.ModuleMarketPage.Versions;
import com.ultikits.ultitools.commands.ModuleMarketPage.View;
import com.ultikits.ultitools.ui.Choice;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.dialog.LayoutFallback;
import com.ultikits.ultitools.ui.dialog.layout.LayoutFonts;
import com.ultikits.ultitools.ui.dialog.layout.LayoutHits;
import com.ultikits.ultitools.ui.dialog.layout.LayoutRenderer;
import com.ultikits.ultitools.ui.dialog.layout.LayoutSprites;
import com.ultikits.ultitools.ui.layout.BuildScope;
import com.ultikits.ultitools.ui.layout.Drawing;
import com.ultikits.ultitools.ui.layout.Theme;
import com.ultikits.ultitools.utils.ModuleContent;
import com.ultikits.ultitools.utils.ModuleListings;
import com.ultikits.ultitools.utils.ModuleListings.Sort;
import com.ultikits.ultitools.utils.PendingChanges.Kind;
import com.ultikits.ultitools.utils.PendingChanges.PendingChange;
import com.ultikits.ultitools.utils.PendingChanges.State;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;

/** What the screens of the module market hold, and that the longest allowed values fit into one packet. */
class ModuleMarketViewsTest {
    private static final Query QUERY = new Query("", Sort.POPULAR, 1);
    /** The longest version of the catalogue contract. */
    private static final String LONG_VERSION = "10.20.30-WMWMWMWMWMWMWMWMWMWMW";
    private CommandMessageTestSupport text;

    @BeforeEach void setUp() {
        MockBukkit.mock();
        text = new CommandMessageTestSupport("en");
    }

    @AfterEach void tearDown() {
        text.close();
        MockBukkit.unmock();
    }

    private static PendingChange change(Kind kind, State state, String to) {
        return new PendingChange("id", "r", kind, "a.b", "1.0.0", to, List.of(), null, null, state, null, null, ModuleContent.NONE);
    }

    private static Details details(LocalModule local, String version, String... versions) {
        var module = new ModuleListings.Module("a.b", "B", "", "1.1.0", 1, 1);
        return new Details(QUERY, new ModuleListings.Details(module, "", List.of(versions)),
                ModuleMarketViews.readable(""), local, version, List.of(0));
    }

    static BuildScope scope(CommandMessageTestSupport text, Locale locale) {
        return BuildScope.of(Theme.DARK, 288, locale, LayoutFonts.INSTANCE, value -> text.messages().render(value, locale));
    }

    private Choice<?> plain(View view) {
        return plain(text, (Layout<?>) ModuleMarketViews.draw(view)).getFirst();
    }

    /** What a player without the pack gets, page by page. */
    static List<Choice<?>> plain(CommandMessageTestSupport text, Layout<?> page) {
        return LayoutFallback.pages(page, scope(text, Locale.ENGLISH)).stream().<Choice<?>>map(part -> (Choice<?>) part).toList();
    }

    private String words(View view) {
        var lines = new ArrayList<String>();
        plain(view).body().forEach(line -> lines.add(CommandMessageTestSupport.plain(text.messages().render(line, Locale.ENGLISH))));
        return String.join("\n", lines);
    }

    private boolean offersInstall(View view) {
        return buttons(view).stream().anyMatch(label -> label.startsWith("Install ") || label.startsWith("Update to "));
    }

    /** Compiles as for a player with the pack. Every size above 160 KiB is a warning, and above 256 KiB a failure. */
    static <A> List<String> sizeWarnings(CommandMessageTestSupport text, Layout<A> page, Locale locale) {
        var scope = scope(text, locale);
        var drawing = Drawing.layout(page.toBuilder().theme(Theme.DARK).build(), locale, LayoutFonts.INSTANCE, scope.resolve());
        var warnings = new ArrayList<String>();
        new LayoutRenderer(LayoutFonts.INSTANCE, LayoutSprites.INSTANCE).compile(page, drawing,
                LayoutHits.of(drawing, Math.ceilDiv(drawing.height(), 9), null), scope, Component.text("Leave"), warnings::add);
        return warnings;
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void theLargestVersionPageStaysFarBelowTheSizeLimit(String language) {
        var versions = IntStream.range(0, 40).mapToObj(i -> LONG_VERSION + (char) ('a' + i % 26) + i % 10).toArray(String[]::new);
        for (int page : new int[]{1, 2, 4}) {
            var view = new Versions(details(new LocalModule(null, null, null), versions[0], versions), page);
            assertThat(sizeWarnings(text, (Layout<?>) ModuleMarketViews.draw(view), Locale.of(language))).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void theLargestListStaysFarBelowTheSizeLimit(String language) {
        var modules = new ArrayList<ModuleListings.Module>();
        Map<String, LocalModule> local = new HashMap<>();
        for (int i = 0; i < ModuleMarketPage.PAGE_SIZE; i++) {
            var module = new ModuleListings.Module("a.b" + i, "模块W".repeat(42), "简介说明Wm".repeat(33), LONG_VERSION, Long.MAX_VALUE, i);
            modules.add(module);
            local.put(module.identifier(), new LocalModule(null, null, change(Kind.INSTALL, State.PENDING, LONG_VERSION)));
        }
        var listing = new Listing(new Query("搜索W".repeat(25), Sort.UPDATED, 2),
                new ModuleListings.Page(modules, Integer.MAX_VALUE), local, 999, 999, false);
        assertThat(sizeWarnings(text, (Layout<?>) ModuleMarketViews.draw(listing), Locale.of(language))).isEmpty();
        assertThat(sizeWarnings(text, (Layout<?>) ModuleMarketViews.draw(listing.sorting(true)), Locale.of(language))).isEmpty();
    }

    @Test void aModuleWithoutADescriptionSaysSo() {
        assertThat(words(details(new LocalModule(null, null, null), "1.1.0", "1.1.0"))).contains("No introduction");
    }

    @Test void onlyAVersionOtherThanTheLatestIsNamedAsChosen() {
        var latest = details(new LocalModule(null, null, null), "1.1.0", "1.1.0", "1.0.0");

        assertThat(words(latest)).doesNotContain("Chosen version");
        assertThat(words(latest.version("1.0.0"))).contains("Chosen version: 1.0.0");
    }

    @Test void theVersionThatRunsAfterTheRestartCannotBeQueuedAgainButOthersCan() {
        var view = details(new LocalModule("1.0.0", "a.b", change(Kind.UPDATE, State.PENDING, "1.1.0")), "1.1.0", "1.1.0", "1.0.0");

        assertThat(offersInstall(view)).isFalse();
        assertThat(words(view)).contains("1.1.0 after restart");
        assertThat(offersInstall(view.version("1.0.0"))).isTrue();
    }

    @ParameterizedTest
    @EnumSource(value = State.class, names = {"FAILED", "NEEDS_OPERATOR"})
    void aChangeThatFailedCanBeQueuedAgain(State state) {
        assertThat(offersInstall(details(new LocalModule(null, null, change(Kind.INSTALL, state, "1.1.0")), "1.1.0", "1.1.0"))).isTrue();
    }

    @Test void theRunningVersionCanOnlyBeInstalledIfItsRemovalIsQueued() {
        assertThat(offersInstall(details(new LocalModule("1.1.0", "a.b", null), "1.1.0", "1.1.0"))).isFalse();
        assertThat(offersInstall(details(new LocalModule("1.1.0", "a.b", change(Kind.UNINSTALL, State.PENDING, null)), "1.1.0", "1.1.0"))).isTrue();
    }

    @Test void onlyANewerVersionOfARunningModuleIsAnUpdate() {
        var running = new LocalModule("1.0.0", "a.b", null);

        assertThat(buttons(details(running, "1.1.0", "1.1.0", "0.9.0"))).contains("Update to 1.1.0");
        assertThat(buttons(details(running, "0.9.0", "1.1.0", "0.9.0"))).contains("Install 0.9.0");
        assertThat(buttons(details(new LocalModule(null, null, null), "1.1.0", "1.1.0"))).contains("Install 1.1.0");
    }

    private List<String> buttons(View view) { return labels(text, plain(view), Locale.ENGLISH); }

    static List<String> labels(CommandMessageTestSupport text, Choice<?> page, Locale locale) {
        return page.options().stream().map(option -> CommandMessageTestSupport.plain(text.messages().render(option.label(), locale))).toList();
    }

    /** The game scrolls the text of a button of 150 pixels if it is wider than 146. */
    /** @return the labels that the client would scroll */
    static List<String> tooLong(List<String> labels) throws IOException {
        byte[] widths = Files.readAllBytes(Path.of("src/main/dialog-assets/widths.bin"));
        return labels.stream().filter(label -> label.chars().map(c -> c == ' ' ? 4 : Math.abs(widths[c])).sum() > 146).toList();
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void noStateOfAModuleMakesItsButtonTooLong(String language) throws IOException {
        var module = new ModuleListings.Module("a.b", "EvergreenKits", "", "1.4.19", 1, 1);
        var states = new ArrayList<LocalModule>(List.of(new LocalModule("1.0.0", "a.b", null),
                new LocalModule("1.0.0", "a.b", change(Kind.UNINSTALL, State.PENDING, null))));
        Stream.of(State.values()).forEach(state -> states.add(new LocalModule(null, null, change(Kind.INSTALL, state, "1.4.19"))));
        for (var state : states) {
            var listing = new Listing(new Query("kits", Sort.UPDATED, 2), new ModuleListings.Page(List.of(module), 12), Map.of("a.b", state), 12, 12, false);
            assertThat(tooLong(labels(text, plain(listing), Locale.of(language)))).isEmpty();
        }
    }

    @Test void noButtonOrLineEndsWithASeparator() {
        var module = new ModuleListings.Module("a.b", "B", "", null, 1, 0);
        var listing = new Listing(QUERY, new ModuleListings.Page(List.of(module), 1),
                Map.of("a.b", new LocalModule("1.0.0", "a.b", null)), 0, 0, false);

        assertThat(plain(listing).options()).allSatisfy(option -> assertThat(option.detail()).isNull());
        assertThat(words(listing)).doesNotContain("·");
    }

    private String markdown(String source) {
        return CommandMessageTestSupport.plain(text.messages().render(ModuleMarketViews.readable(source), Locale.ENGLISH));
    }

    @Test void markdownMarksAreRemovedAndTheWordsStay() {
        assertThat(markdown("# Title\r\n\r\n\r\n\r\nSome **bold** `code`\n | --- | :---: | \n- one\n  * two\n-three\n#tag\n--\n---"))
                .isEqualTo("Title\n\nSome bold code\n\u2022\u00a0one\n  \u2022\u00a0two\n-three\n#tag\n--");
    }

    /** The longest introduction of the catalogue contract, written to make a search go back as often as possible. */
    @ParameterizedTest
    @MethodSource("hostileTexts")
    void noIntroductionTakesLongToRead(String start, String unit, String end) {
        String text = start + unit.repeat((50_000 - start.length() - end.length()) / unit.length()) + end;

        assertThat(assertTimeoutPreemptively(Duration.ofSeconds(5), () -> ModuleMarketViews.readable(text))).isNotNull();
    }

    private static Stream<Arguments> hostileTexts() {
        return Stream.of(Arguments.of("x\n" + " ".repeat(25_000), "-", "a"), Arguments.of("x\n", "-", "a"),
                Arguments.of("x\n", " |:-", "a"), Arguments.of("", "#", "a"), Arguments.of("", "*", "a"),
                Arguments.of("", "a\n", ""), Arguments.of("a", "\n", "a"), Arguments.of("a", "\r", "a"));
    }
}
