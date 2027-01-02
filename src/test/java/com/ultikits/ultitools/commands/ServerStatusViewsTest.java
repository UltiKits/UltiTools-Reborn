package com.ultikits.ultitools.commands;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.abstracts.command.CommandMessageTestSupport;
import com.ultikits.ultitools.commands.ServerStatusPage.Cloud;
import com.ultikits.ultitools.commands.ServerStatusPage.ConfirmAll;
import com.ultikits.ultitools.commands.ServerStatusPage.Details;
import com.ultikits.ultitools.commands.ServerStatusPage.Entry;
import com.ultikits.ultitools.commands.ServerStatusPage.Kind;
import com.ultikits.ultitools.commands.ServerStatusPage.Listing;
import com.ultikits.ultitools.commands.ServerStatusPage.Load;
import com.ultikits.ultitools.commands.ServerStatusPage.Problem;
import com.ultikits.ultitools.commands.ServerStatusPage.Result;
import com.ultikits.ultitools.commands.ServerStatusPage.View;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.dialog.layout.LayoutFonts;
import com.ultikits.ultitools.ui.dialog.layout.LayoutHits;
import com.ultikits.ultitools.ui.dialog.layout.LayoutRenderer;
import com.ultikits.ultitools.ui.dialog.layout.LayoutSprites;
import com.ultikits.ultitools.ui.layout.BuildScope;
import com.ultikits.ultitools.ui.layout.Drawing;
import com.ultikits.ultitools.ui.layout.Theme;
import com.ultikits.ultitools.utils.CloudAuthManager.CloudStatus;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;

/** That the longest texts of every screen fit into one packet, and that both languages have every text. */
class ServerStatusViewsTest {
    /** The longest reason that is kept of a failed start. */
    private static final String REASON = "原因W说明".repeat(80) + "...";
    private static final List<Integer> TOP = List.of(0);
    private CommandMessageTestSupport text;

    @BeforeEach void setUp() {
        MockBukkit.mock();
        text = new CommandMessageTestSupport("en");
    }

    @AfterEach void tearDown() {
        text.close();
        MockBukkit.unmock();
    }

    /** Compiles as for a player with the pack. Every size above 160 KiB is a warning, and above 256 KiB a failure. */
    private <A> List<String> sizeWarnings(Layout<A> page, Locale locale) {
        var scope = BuildScope.of(Theme.DARK, 288, locale, LayoutFonts.INSTANCE, value -> text.messages().render(value, locale));
        var drawing = Drawing.layout(page.toBuilder().theme(Theme.DARK).build(), locale, LayoutFonts.INSTANCE, scope.resolve());
        var warnings = new ArrayList<String>();
        new LayoutRenderer(LayoutFonts.INSTANCE, LayoutSprites.INSTANCE).compile(page, drawing,
                LayoutHits.of(drawing, Math.ceilDiv(drawing.height(), 9), null), scope, Component.text("Leave"), warnings::add);
        return warnings;
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void theLargestPagesStayFarBelowTheSizeLimit(String language) {
        String name = "模块W".repeat(26); // names are cut at 80 characters
        Text reason = Text.of(CoreCommandKeys.UL_LIST_FAILED_REASON, Arg.string("reason", REASON));
        Text fix = Text.of(CoreCommandKeys.UL_LIST_FAILED_FIX_ERROR);
        var entries = new ArrayList<Entry>();
        for (int i = 0; i < 40; i++) {
            entries.add(new Entry(Kind.UNCONNECTED, i + name, "10.20.30-WMWMWMWMWMWM", Text.plain(REASON), List.of(reason, fix),
                    i % 2 == 0 ? null : new WeakReference<>(this)));
        }
        var cloud = mock(CloudStatus.class);
        when(cloud.isLinked()).thenReturn(true);
        when(cloud.getServerName()).thenReturn(name);
        when(cloud.connectionText()).thenReturn(Text.plain(REASON));
        var listing = new Listing(entries, cloud, 2);
        View[] views = {listing, new Details(entries.getFirst(), 1, TOP), new ConfirmAll(listing),
            new Result(Text.of(StatusKeys.RESULT_PARTIAL), List.of(Text.plain(REASON.repeat(100))), new Load(1), 1, TOP),
            new Cloud(cloud, Text.plain(REASON), 1, TOP),
            new Problem(StatusKeys.CHANGED_TITLE, Text.of(StatusKeys.CHANGED_ONE, Arg.string("name", name)), StatusKeys.REFRESH, new Load(1))};
        for (View view : views) {
            assertThat(sizeWarnings(ServerStatusViews.draw(view), Locale.of(language))).as(view.getClass().getSimpleName()).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void noStateMakesAButtonTooLong(String language) throws IOException {
        for (Kind kind : Kind.values()) {
            var entries = IntStream.range(0, 9).mapToObj(i -> new Entry(kind, "EvergreenKits", "1." + i, Text.plain("why"), List.of(), null))
                    .toList();
            var listing = new Listing(entries, mock(CloudStatus.class), 2);
            assertThat(ModuleMarketViewsTest.tooLong(ModuleMarketViewsTest.labels(text,
                    ModuleMarketViewsTest.plain(text, ServerStatusViews.draw(listing)).getFirst(), Locale.of(language)))).isEmpty();
        }
    }

    @Test void bothLanguagesHaveEveryTextOfThePages() throws IllegalAccessException {
        int keys = 0;
        for (var field : Stream.of(StatusKeys.class, MarketKeys.class).flatMap(type -> Stream.of(type.getDeclaredFields())).toList()) {
            if (field.getType() == MessageKey.class) {
                var key = (MessageKey) field.get(null);
                assertThat(text.messages().isDefined(key, Locale.ENGLISH)).as("en: %s", key).isTrue();
                assertThat(text.messages().isDefined(key, Locale.CHINESE)).as("zh: %s", key).isTrue();
                keys++;
            }
        }
        assertThat(keys).isGreaterThan(80);
    }
}
