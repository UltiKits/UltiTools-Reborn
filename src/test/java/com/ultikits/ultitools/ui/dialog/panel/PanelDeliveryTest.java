package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.compat.NeedsSprites;
import com.ultikits.ultitools.text.FixedLocaleResolver;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.internal.CatalogueLoader;
import com.ultikits.ultitools.text.internal.FrameworkKeys;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import com.ultikits.ultitools.text.internal.TextEngine;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Choice;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.UiPage;
import com.ultikits.ultitools.ui.layout.Node;
import com.ultikits.ultitools.ui.UiBackend;
import com.ultikits.ultitools.ui.UiSession;
import com.ultikits.ultitools.ui.dialog.ButtonRole;
import com.ultikits.ultitools.ui.dialog.ClockedDialogs;
import com.ultikits.ultitools.ui.dialog.DialogModel;
import com.ultikits.ultitools.ui.dialog.DialogMapper;
import com.ultikits.ultitools.ui.dialog.DialogPresenter;
import com.ultikits.ultitools.ui.dialog.DialogTicket;
import com.ultikits.ultitools.ui.dialog.DialogTextLimit;
import io.papermc.paper.event.player.PlayerClientLoadedWorldEvent;
import io.papermc.paper.plugin.configuration.PluginMeta;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;
import javax.tools.ToolProvider;
import net.kyori.adventure.text.Component;
import org.bukkit.Server;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.ServerLoadEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status;
import org.bukkit.packs.ResourcePack;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class PanelDeliveryTest {
    @TempDir Path dir;
    private final Server server = mock(Server.class);
    private final PluginManager plugins = mock(PluginManager.class);
    private final DialogPresenter plain = mock(DialogPresenter.class);
    private final PanelPresenter panel = mock(PanelPresenter.class);
    private final DialogTicket ticket = mock(DialogTicket.class);
    private final YamlConfiguration config = new YamlConfiguration();
    private final List<String> warnings = new ArrayList<>();
    private final DialogModel notice = model(new ButtonRole.Ack());
    private final DialogModel form = model(new ButtonRole.Submit());
    private PanelDelivery delivery;

    private static DialogModel model(ButtonRole role) {
        return new DialogModel(Component.text("Title"), List.of(), List.of(),
                List.of(new DialogModel.Button(Component.text("Done"), null, role)), null, DialogModel.Kind.NOTICE, false);
    }

    @BeforeEach
    void setup() throws Exception {
        when(server.getPluginManager()).thenReturn(plugins);
        start();
    }

    @Test
    void motionStopsAcrossWorldChangesRespawnDismissAndReload() {
        var p = player();
        var world = mock(org.bukkit.event.player.PlayerChangedWorldEvent.class);
        var respawn = mock(org.bukkit.event.player.PlayerRespawnEvent.class);
        when(world.getPlayer()).thenReturn(p);
        when(respawn.getPlayer()).thenReturn(p);
        var motion = delivery.motion();
        Runnable show = () -> motion.show(p, java.time.Duration.ofMillis(300), () -> {});
        show.run();
        delivery.changedWorld(world);
        show.run();
        delivery.respawn(respawn);
        show.run();
        delivery.dismiss(p);
        show.run();
        config.set("dialog-panel.animations", false);
        delivery.reload(config);
        assertThat(motion.enabled()).isFalse();
        verify(p, times(4)).setCooldown(net.kyori.adventure.key.Key.key("ultitools", "ui/layout/veil"), 0);
    }

    @NeedsSprites
    @Test
    void warmsOnceOffThreadBeforeFirstPage() throws Exception {
        var done = new CompletableFuture<Thread>();
        var runs = new AtomicLong();
        var compiled = new AtomicReference<PanelLayout.Page>();
        try (var panels = new PanelDelivery(dir, "7.15.0", warnings::add, plain, theme -> panel, () -> {
            runs.incrementAndGet();
            compiled.set(PanelWarmup.compile());
            done.complete(Thread.currentThread());
        })) {
            config.set("dialog-panel.mode", "merged");
            panels.reload(config);
            panels.reload(config);
            assertThat(done.get(5, TimeUnit.SECONDS)).isNotSameAs(Thread.currentThread());
            var json = net.kyori.adventure.text.serializer.gson.GsonComponentSerializer.gson().serialize(compiled.get().body());
            assertThat(json).contains("player", "ultitools:layout");
            assertPage(panels);
        }
        assertThat(runs.get()).isOne();
        assertThat(done.join().isAlive()).isFalse();
        assertThat(warnings).isEmpty();
    }

    @Test
    void noWarmupForUnusedOrDisabledPanels() throws Exception {
        Runnable task = mock(Runnable.class);
        try (var panels = new PanelDelivery(dir, "7.15.0", warnings::add, plain, theme -> panel, task)) {
            panels.reload(config);
            config.set("dialog-panel.mode", "off");
            panels.reload(config);
            panels.markUsed();
            panels.reload(config);
        }
        verifyNoInteractions(task);
    }

    @Test
    void firstUseWithAnOfferStartsWarmupAndCloseJoinsIt() throws Exception {
        var worker = new CompletableFuture<Thread>();
        try (var panels = new PanelDelivery(dir, "7.15.0", warnings::add, plain, theme -> panel, () -> {
            worker.complete(Thread.currentThread());
            try {
                new java.util.concurrent.CountDownLatch(1).await(5, TimeUnit.SECONDS);
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            }
        })) {
            panels.reload(config);
            panels.markUsed();
            worker.get(5, TimeUnit.SECONDS);
            config.set("dialog-panel.mode", "merged");
            panels.reload(config);
            assertPage(panels);
            assertThat(worker.join().isAlive()).isTrue();
        }
        assertThat(worker.join().isAlive()).isFalse();
    }

    @Test
    void failedWarmupWarnsOnceAndDoesNotDisablePages() throws Exception {
        var logged = new CompletableFuture<String>();
        try (var panels = new PanelDelivery(dir, "7.15.0", message -> {
            warnings.add(message);
            logged.complete(message);
        }, plain, theme -> panel, () -> { throw new IllegalStateException("private"); })) {
            config.set("dialog-panel.mode", "merged");
            panels.reload(config);
            assertThat(logged.get(5, TimeUnit.SECONDS)).contains("warm").doesNotContain("private");
            panels.reload(config);
            assertPage(panels);
        }
        assertThat(warnings).hasSize(1);
    }

    private void assertPage(PanelDelivery panels) {
        var viewer = player();
        when(viewer.locale()).thenReturn(Locale.US);
        var session = mock(UiSession.class);
        when(session.viewer()).thenReturn(viewer);
        var messages = mock(Messages.class);
        when(messages.render(any(Text.class), eq(viewer))).thenReturn(Component.text("Read"));
        var backend = ClockedDialogs.create(messages, panels, mock(Logger.class), "Test", System::nanoTime);
        var title = Text.plain("Page");
        var layout = Layout.builder(title).root(Node.text(title)).build();
        assertThat(backend.prepare(session, layout, UiPage.Labels.DEFAULT).page()).isNotNull();
    }

    private PanelDelivery installed(Logger logger, String version) {
        Plugin plugin = mock(Plugin.class);
        PluginMeta meta = mock(PluginMeta.class);
        when(meta.getVersion()).thenReturn(version);
        when(plugin.getPluginMeta()).thenReturn(meta);
        when(plugin.getDataFolder()).thenReturn(dir.toFile());
        when(plugin.getLogger()).thenReturn(logger);
        when(plugin.getServer()).thenReturn(server);
        when(plugin.getConfig()).thenReturn(config);
        return PanelDelivery.install(plugin);
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void firstUseExplainsNextJoinOnceInServerLanguageWithoutInterruptingPlayers(String language) throws Exception {
        Logger logger = mock(Logger.class);
        Locale locale = Locale.forLanguageTag(language);
        var resolver = new FixedLocaleResolver(locale, Optional.empty());
        try (var engine = new TextEngine(resolver, Logger.getAnonymousLogger())) {
            var catalogue = new CatalogueLoader().load(MessageKey.FRAMEWORK_NAMESPACE, Locale.ENGLISH,
                    FrameworkKeys.class.getProtectionDomain().getCodeSource().getLocation()).catalogue();
            engine.publish(catalogue, new Object());
            try (var scope = FrameworkMessages.overrideForTests(engine.messagesFor(MessageKey.FRAMEWORK_NAMESPACE), locale)) {
                try (var panels = installed(logger, "7.15.0")) {
                    assertThat(panels).isNotNull();
                    var player = player();
                    panels.join(new PlayerJoinEvent(player, Component.empty()));
                    verify(logger, never()).info(anyString());
                    panels.markUsed();
                    verify(logger).info(anyString());
                    panels.markUsed();
                    panels.loaded(new PlayerClientLoadedWorldEvent(player, false));
                    noOffer(player);
                    assertThat(dir.resolve("dialog-used")).isRegularFile();
                }
                try (var restarted = installed(logger, "7.15.0")) {
                    restarted.markUsed();
                }
                verify(logger).info(anyString());
                verify(logger).info(language.equals("en")
                        ? "From now on, players with a Minecraft 26.3 or 26.4 client are offered the optional dialog resource pack when they join. Players already online need to reconnect."
                        : "从现在起，用 Minecraft 26.3 或 26.4 客户端的玩家进服时可选择下载对话框资源包。已在线的玩家需要重新进服才能收到提示。");
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void mergedPanelExplainsAssetsOncePerLoadInServerLanguage(String language) throws Exception {
        var logger = mock(Logger.class);
        var locale = Locale.forLanguageTag(language);
        var resolver = new FixedLocaleResolver(locale, Optional.empty());
        try (var engine = new TextEngine(resolver, Logger.getAnonymousLogger())) {
            var catalogue = new CatalogueLoader().load(MessageKey.FRAMEWORK_NAMESPACE, Locale.ENGLISH,
                    FrameworkKeys.class.getProtectionDomain().getCodeSource().getLocation()).catalogue();
            engine.publish(catalogue, new Object());
            config.set("dialog-panel.mode", "MeRgEd");
            // During install the root container is still under construction.
            try (var panels = installed(logger, "7.16.0");
                 var scope = FrameworkMessages.overrideForTests(engine.messagesFor(MessageKey.FRAMEWORK_NAMESPACE), locale)) {
                verify(logger, never()).info(anyString());
                panels.serverLoaded(mock(ServerLoadEvent.class));
                verify(logger).info(argThat((String line) -> line.contains("ultitools-dialog-panel-3.zip")
                        && line.contains("assets/ultitools") && !line.matches(".*\\d+\\.\\d+.*")
                        && line.contains(language.equals("en") ? "unreadable" : "无法辨认")));
                panels.markUsed();
                panels.join(new PlayerJoinEvent(player(), Component.empty()));
                verify(logger).info(anyString());
                panels.reload(config);
                verify(logger, times(2)).info(contains("ultitools-dialog-panel-3.zip"));
                config.set("dialog-panel.controls", "merged");
                for (var mode : List.of("auto", "off", "merged ")) {
                    config.set("dialog-panel.mode", mode);
                    panels.reload(config);
                }
                verify(logger, times(2)).info(anyString());
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"merged", "off", "auto"})
    void firstUseIsSilentWhenNoOfferIsAvailable(String mode) {
        Logger logger = mock(Logger.class);
        config.set("dialog-panel.mode", mode);
        try (var panels = installed(logger, mode.equals("auto") ? "7.15.0-SNAPSHOT" : "7.15.0")) {
            panels.markUsed();
            assertThat(dir.resolve("dialog-used")).isRegularFile();
            verify(logger, never()).info(anyString());
        }
    }

    @Test
    void failedMarkerWriteDoesNotAnnounceOffers() throws Exception {
        Files.createDirectory(dir.resolve("dialog-used"));
        Logger logger = mock(Logger.class);
        try (var panels = installed(logger, "7.15.0")) {
            assertThat(panels).isNotNull();
            panels.markUsed();
            verify(logger).warning(contains("Cannot save dialog-used"));
            verify(logger, never()).info(anyString());
        }
    }

    private void start() throws Exception {
        delivery = new PanelDelivery(dir, "7.15.0", warnings::add, plain, theme -> panel);
        delivery.reload(config);
    }

    private Player player() {
        var p = mock(Player.class);
        when(p.getUniqueId()).thenReturn(UUID.randomUUID());
        when(p.getServer()).thenReturn(server);
        when(p.getProtocolVersion()).thenReturn(777);
        when(p.isOnline()).thenReturn(true);
        return p;
    }

    private void join(Player p) { delivery.join(new PlayerJoinEvent(p, Component.empty())); }
    private void load(Player p) { delivery.loaded(new PlayerClientLoadedWorldEvent(p, false)); }
    private void enter(Player p) { join(p); load(p); }
    private void quit(Player p) { delivery.quit(new PlayerQuitEvent(p, Component.empty())); }
    private void use() { delivery.show(player(), notice, ticket); }
    private void status(Player p, Status status) {
        delivery.status(new PlayerResourcePackStatusEvent(p, PanelPack.ID, status));
    }

    private static void noOffer(Player p) {
        verify(p, never()).addResourcePack(any(), any(), any(), any(), anyBoolean());
    }

    private enum PackChange {
        LOAD("plain", "panel"), DISCARD("panel", "plain"),
        OTHER_PACK("panel", "panel"), UNSUPPORTED("plain", "plain");

        final List<String> frames;
        PackChange(String first, String next) { frames = List.of(first, next); }
    }

    private Player startPages(PackChange change) {
        use();
        clearInvocations(plain);
        var viewer = player();
        if (change == PackChange.UNSUPPORTED) when(viewer.getProtocolVersion()).thenReturn(776);
        enter(viewer);
        if (change != PackChange.LOAD && change != PackChange.UNSUPPORTED) status(viewer, Status.SUCCESSFULLY_LOADED);
        return viewer;
    }

    private void changePack(Player viewer, PackChange change) {
        switch (change) {
            case LOAD -> status(viewer, Status.SUCCESSFULLY_LOADED);
            case DISCARD -> status(viewer, Status.DISCARDED);
            case OTHER_PACK -> delivery.status(new PlayerResourcePackStatusEvent(viewer, UUID.randomUUID(), Status.SUCCESSFULLY_LOADED));
            case UNSUPPORTED -> noOffer(viewer);
            default -> throw new AssertionError("Unhandled pack change: " + change);
        }
    }

    @ParameterizedTest
    @EnumSource(PackChange.class)
    void deliveryPreservesPageTicketsAndTransitionGuard(PackChange change) {
        var viewer = startPages(change);
        var frames = new ArrayList<String>();
        var tickets = new ArrayList<DialogTicket>();
        doAnswer(call -> { frames.add("plain"); tickets.add(call.getArgument(2)); return null; })
                .when(plain).show(eq(viewer), any(), any());
        doAnswer(call -> { frames.add("panel"); tickets.add(call.getArgument(2)); return null; })
                .when(panel).tryShow(eq(viewer), any(), any());
        var messages = mock(Messages.class);
        when(messages.render(any(Text.class), eq(viewer))).thenReturn(Component.text("Next"));
        var clock = new AtomicLong();
        var backend = ClockedDialogs.create(messages, delivery, mock(Logger.class), "Harbor", clock::get);
        var session = mock(UiSession.class);
        when(session.viewer()).thenReturn(viewer);
        when(session.isOpen()).thenReturn(true);
        var callbacks = mock(UiBackend.BackendCallbacks.class);
        var exit = new AtomicReference<Runnable>();
        var answers = new ArrayList<String>();
        backend.page(session, page("first"), exit, answers::add, callbacks, null);
        when(session.wasShown()).thenReturn(true);
        clock.set(1_000_000_000L);
        changePack(viewer, change);
        backend.page(session, page("next"), exit, answers::add, callbacks, null);
        assertThat(frames).isEqualTo(change.frames);
        verify(callbacks, times(2)).shown();
        verify(plain, never()).dismiss(viewer);
        var pick = new ButtonRole.Pick(0);
        tickets.getFirst().accept(pick, null, viewer);
        clock.addAndGet(299_000_000L);
        tickets.getLast().accept(pick, null, viewer);
        assertThat(answers).isEmpty();
        clock.addAndGet(1_000_000L);
        tickets.getLast().accept(pick, null, viewer);
        tickets.getLast().accept(pick, null, viewer);
        assertThat(answers).containsExactly("next");
    }

    private static Choice<String> page(String value) {
        return Choice.<String>builder(Text.plain(value)).option(value, Text.plain("Next")).build();
    }

    @Test
    void settingsWarningsRepeatOncePerLoad() throws Exception {
        config.set("dialog-panel.mode", "auto");
        config.set("dialog-panel.url", "ftp://one");
        config.set("dialog-panel.colors.primary", "red");
        start();
        config.set("dialog-panel.url", "example.org/two");
        config.set("dialog-panel.colors.primary", "blue");
        delivery.reload(config);
        assertThat(warnings).filteredOn(m -> m.contains("primary")).hasSize(2);
        assertThat(warnings).filteredOn(m -> m.contains("dialog-panel.url")).hasSize(2);
        assertThat(warnings).hasSize(4);
    }

    @Test
    void unquotedColorWarnsByNameEvenWhenBukkitDropsTheValue() throws Exception {
        var path = dir.resolve("config.yml");
        Files.writeString(path, "dialog-panel:\n  colors:\n    panel: #203040\n    text: '#ffffff'\n");
        config.load(path.toFile());
        config.setDefaults(YamlConfiguration.loadConfiguration(Path.of("src/main/resources/config.yml").toFile()));
        assertThat(config.isSet("dialog-panel.colors.panel")).isFalse();
        var themes = new ArrayList<PanelTheme>();
        delivery = new PanelDelivery(dir, "7.15.0", warnings::add, plain, theme -> {
            themes.add(theme);
            return panel;
        });
        delivery.reload(config);
        assertThat(themes.getFirst().colors().get("panel").value()).isEqualTo(0x10141c);
        assertThat(warnings).singleElement().asString().contains("colors.panel", "quote");
    }

    @Test
    void firstFailureIncludesOnlyExceptionTypeAndFrames() {
        config.set("dialog-panel.mode", "merged");
        delivery.reload(config);
        var p = player();
        var cause = new IllegalArgumentException("https://example.org/private");
        when(panel.tryShow(p, notice, ticket)).thenThrow(new IllegalStateException("player text", cause));
        delivery.show(p, notice, ticket);
        delivery.show(p, notice, ticket);
        verify(plain, times(2)).show(p, notice, ticket);
        assertThat(warnings).singleElement().asString().contains("IllegalStateException", "PanelDeliveryTest.java:")
                .doesNotContain("player text", "example.org");
    }

    @Test
    void onlySuccessfulNonFormUseEnablesLaterJoinsIncludingAfterRestart() throws Exception {
        var first = player();
        delivery.show(first, form, ticket);
        doThrow(IllegalStateException.class).when(plain).show(first, notice, ticket);
        assertThrows(IllegalStateException.class, () -> delivery.show(first, notice, ticket));
        assertThat(dir.resolve("dialog-used")).doesNotExist();
        join(first);
        use();
        load(first);
        noOffer(first);
        assertThat(dir.resolve("dialog-used")).isRegularFile();
        start();
        var next = player();
        join(next);
        delivery.show(next, form, ticket);
        noOffer(next);
        load(next);
        join(next);
        load(next);
        verify(next).addResourcePack(eq(PanelPack.ID),
                eq("https://github.com/UltiKits/UltiTools-Reborn/releases/download/v7.19.0/ultitools-dialog-panel-3.zip"),
                eq(HexFormat.of().parseHex(PanelPack.generate().sha1())), isNull(), eq(false));
        verify(next, never()).removeResourcePacks();
        verify(next, never()).removeResourcePack(any());
    }

    @Test
    void formOnlyJoinsStayPlainAndAFailedMarkerWriteStillEnablesOffersInMemory() throws Exception {
        var first = player();
        enter(first);
        delivery.show(first, form, ticket);
        quit(first);
        start();
        var second = player();
        enter(second);
        noOffer(first);
        noOffer(second);
        Files.createDirectory(dir.resolve("dialog-used"));
        delivery.show(second, notice, ticket);
        verify(plain).show(second, notice, ticket);
        assertThat(warnings).singleElement().asString().contains("dialog-used");
        var third = player();
        enter(third);
        verify(third).addResourcePack(eq(PanelPack.ID), any(), any(), isNull(), eq(false));
    }

    @Test
    void mergedFormUsesNativeControlsWithoutEnablingOffers() {
        config.set("dialog-panel.mode", "merged");
        delivery.reload(config);
        var viewer = player();
        delivery.show(viewer, form, ticket);
        verify(panel).tryShow(viewer, form, ticket);
        verifyNoInteractions(plain);
        when(panel.tryShow(viewer, form, ticket)).thenReturn("title does not fit");
        delivery.show(viewer, form, ticket);
        verify(plain).show(viewer, form, ticket);
        assertThat(warnings).isEmpty();
        assertThat(dir.resolve("dialog-used")).doesNotExist();
    }

    @Test
    void connectionAndPackIdentityControlRendering() {
        use();
        var a = player();
        var b = player();
        enter(a);
        enter(b);
        status(a, Status.DOWNLOADED);
        status(a, Status.ACCEPTED);
        delivery.status(new PlayerResourcePackStatusEvent(a, UUID.randomUUID(), Status.SUCCESSFULLY_LOADED));
        delivery.show(a, notice, ticket);
        verify(plain).show(a, notice, ticket);
        status(a, Status.SUCCESSFULLY_LOADED);
        status(a, Status.ACCEPTED);
        delivery.status(new PlayerResourcePackStatusEvent(a, UUID.randomUUID(), Status.DISCARDED));
        delivery.show(a, notice, ticket);
        verify(panel).tryShow(a, notice, ticket);
        delivery.show(a, form, ticket);
        verify(panel).tryShow(a, form, ticket);
        verify(plain, never()).show(a, form, ticket);
        delivery.show(b, notice, ticket);
        verify(plain).show(b, notice, ticket);
        quit(a);
        var again = player();
        UUID id = a.getUniqueId();
        when(again.getUniqueId()).thenReturn(id);
        enter(again);
        status(a, Status.SUCCESSFULLY_LOADED);
        quit(a);
        delivery.show(again, notice, ticket);
        verify(plain).show(again, notice, ticket);
        status(again, Status.SUCCESSFULLY_LOADED);
        status(again, Status.DISCARDED);
        delivery.show(again, notice, ticket);
        verifyNoMoreInteractions(panel);
    }

    @ParameterizedTest
    @EnumSource(value = Status.class, names = {"FAILED_DOWNLOAD","DECLINED","DISCARDED","FAILED_RELOAD","INVALID_URL"})
    void failureWinsOverLateSuccess(Status failure) {
        use();
        var p = player();
        enter(p);
        status(p, failure);
        status(p, Status.SUCCESSFULLY_LOADED);
        delivery.show(p, notice, ticket);
        load(p);
        verify(p).addResourcePack(any(), any(), any(), isNull(), eq(false));
        verify(plain).show(p, notice, ticket);
        verifyNoInteractions(panel);
    }

    @Test
    void downloadStopIsStickyEvenWhenAnOutstandingRequestSucceeds() {
        use();
        var pending = player();
        enter(pending);
        var failed = player();
        enter(failed);
        status(failed, Status.FAILED_DOWNLOAD);
        quit(failed);
        var reconnect = player();
        UUID id = failed.getUniqueId();
        when(reconnect.getUniqueId()).thenReturn(id);
        enter(reconnect);
        noOffer(reconnect);
        for (Status result : List.of(Status.DECLINED, Status.FAILED_DOWNLOAD, Status.SUCCESSFULLY_LOADED,
                Status.FAILED_DOWNLOAD, Status.FAILED_DOWNLOAD, Status.FAILED_DOWNLOAD)) {
            var p = player();
            enter(p);
            verify(p).addResourcePack(any(), any(), any(), isNull(), eq(false));
            status(p, result);
            status(p, result);
        }
        status(pending, Status.SUCCESSFULLY_LOADED);
        delivery.show(pending, notice, ticket);
        verify(panel).tryShow(pending, notice, ticket);
        config.set("dialog-panel.colors.text", "#ffccff");
        delivery.reload(config);
        var blocked = player();
        enter(blocked);
        noOffer(blocked);
        assertThat(warnings).filteredOn(s -> s.contains("three players")).hasSize(1);
        config.set("dialog-panel.mode", "auto");
        config.set("dialog-panel.url", "https://example.com/a.zip");
        delivery.reload(config);
        var fresh = player();
        enter(fresh);
        verify(fresh).addResourcePack(eq(PanelPack.ID), eq("https://example.com/a.zip"), any(), isNull(), eq(false));
        load(reconnect);
        noOffer(reconnect);
        quit(reconnect);
        enter(reconnect);
        verify(reconnect).addResourcePack(eq(PanelPack.ID), eq("https://example.com/a.zip"), any(), isNull(), eq(false));
    }

    @Test
    void changingOnlyTheMirrorResumesOffersAndInvalidatesEarlierResponses() {
        config.set("dialog-panel.mode", "auto");
        config.set("dialog-panel.url", "https://example.org/one");
        delivery.reload(config);
        use();
        var waiting = player();
        enter(waiting);
        for (int i = 0; i < 3; i++) {
            var bad = player();
            enter(bad);
            status(bad, Status.FAILED_DOWNLOAD);
        }
        var skipped = player();
        enter(skipped);
        noOffer(skipped);
        config.set("dialog-panel.url", "https://example.org/two");
        delivery.reload(config);
        status(waiting, Status.SUCCESSFULLY_LOADED);
        delivery.show(waiting, notice, ticket);
        verify(plain).show(waiting, notice, ticket);
        var fresh = player();
        enter(fresh);
        verify(fresh).addResourcePack(eq(PanelPack.ID), eq("https://example.org/two"), any(), isNull(), eq(false));
    }

    @Test
    void earlyStatusForOurIdBlocksAnOfferAndLateStatusCannotReviveIt() {
        use();
        var p = player();
        join(p);
        status(p, Status.ACCEPTED);
        load(p);
        noOffer(p);
        status(p, Status.SUCCESSFULLY_LOADED);
        delivery.show(p, notice, ticket);
        verify(plain).show(p, notice, ticket);
        verifyNoInteractions(panel);
    }

    @Test
    void worldLoadTimeoutOffersOnceAndLeavesTheOpenDialogAlone() {
        use();
        var slow = player();
        join(slow);
        delivery.show(slow, notice, ticket);
        delivery.loaded(new PlayerClientLoadedWorldEvent(slow, true));
        verify(slow).addResourcePack(eq(PanelPack.ID), any(), any(), isNull(), eq(false));
        load(slow);
        status(slow, Status.DECLINED);
        verify(slow).addResourcePack(any(), any(), any(), any(), anyBoolean());
        verify(plain, never()).dismiss(slow);
        delivery.show(slow, notice, ticket);
        verify(plain, times(2)).show(slow, notice, ticket);
        verifyNoInteractions(panel);
    }

    @Test
    void requiredServerPackIdConflictAndApiFailureNeverRetry() {
        use();
        var p = player();
        when(server.isResourcePackRequired()).thenReturn(true);
        enter(p);
        noOffer(p);
        var other = mock(ResourcePack.class);
        when(server.isResourcePackRequired()).thenReturn(false);
        when(server.getServerResourcePack()).thenReturn(other);
        when(other.getId()).thenReturn(PanelPack.ID);
        var conflict = player();
        enter(conflict);
        noOffer(conflict);
        when(other.getId()).thenReturn(UUID.randomUUID());
        var broken = player();
        doThrow(IllegalArgumentException.class).when(broken).addResourcePack(any(), any(), any(), any(), anyBoolean());
        enter(broken);
        load(broken);
        status(broken, Status.SUCCESSFULLY_LOADED);
        verify(broken).addResourcePack(any(), any(), any(), isNull(), eq(false));
        delivery.show(broken, notice, ticket);
        verify(plain).show(broken, notice, ticket);
        verifyNoInteractions(panel);
    }

    @Test
    void reloadInvalidatesOldOffersWithoutRemovingPacksOrOpeningScreens() {
        use();
        var p = player();
        enter(p);
        config.set("dialog-panel.mode", "off");
        delivery.reload(config);
        status(p, Status.SUCCESSFULLY_LOADED);
        delivery.show(p, notice, ticket);
        verify(plain).show(p, notice, ticket);
        config.set("dialog-panel.mode", "merged");
        delivery.reload(config);
        delivery.show(p, notice, ticket);
        verify(panel).tryShow(p, notice, ticket);
        delivery.dismiss(p);
        verify(plain).dismiss(p);
        config.set("dialog-panel.mode", "auto");
        delivery.reload(config);
        load(p);
        delivery.show(p, notice, ticket);
        verify(plain, times(2)).show(p, notice, ticket);
        verify(p).addResourcePack(any(), any(), any(), isNull(), eq(false));
        verify(p, never()).removeResourcePacks();
        verify(p, never()).removeResourcePack(any());
    }

    @Test
    void substituteWarningsArePerMaterialAcrossSizesOwnersAndReloads() {
        config.set("dialog-panel.mode","merged");
        var viewer = player();
        when(viewer.locale()).thenReturn(Locale.US);
        var session = mock(UiSession.class);
        when(session.viewer()).thenReturn(viewer);
        var messages = mock(Messages.class);
        when(messages.render(any(Text.class),eq(viewer))).thenReturn(Component.text("Read"));
        var chest = mock(com.ultikits.ultitools.ui.UiIcon.Item.class);
        when(chest.material()).thenReturn(org.bukkit.Material.CHEST);
        for (String owner : List.of("First","Second")) {
            delivery.reload(config);
            var backend = ClockedDialogs.create(messages,delivery,mock(Logger.class),owner,System::nanoTime);
            var large = Layout.builder(Text.plain("Items")).root(Node.icon(chest,16)).build();
            int before = warnings.size();
            assertThat(backend.prepare(session,large,UiPage.Labels.DEFAULT).page()).isNotNull();
            assertThat(warnings).hasSize(before);
            var layout = Layout.builder(Text.plain("Items")).root(Node.row(2,Node.icon(chest,16),Node.icon(chest,8))).build();
            assertThat(backend.prepare(session,layout,UiPage.Labels.DEFAULT).page()).isNotNull();
            PanelDelivery.renderFor(delivery,owner,() -> PanelLayout.sprite("clock"));
            PanelDelivery.renderFor(delivery,owner,() -> PanelLayout.sprite("grass_block"));
            PanelDelivery.renderFor(delivery,owner,() -> PanelLayout.sprite("white_banner"));
        }
        assertThat(warnings).containsExactly("Using substitute sprite chest_minecart for chest in First.",
                "Using substitute sprite white_wool for white_banner in First.");
    }

    @Test
    void fallbackNamesOwnerAndLimitOnceWithoutDialogText() throws Exception {
        config.set("dialog-panel.mode", "merged");
        try (var panels = new PanelDelivery(dir,"7.15.2",warnings::add,plain,PanelPresenter::new,() -> {})) {
            panels.reload(config);
            var viewer = player();
            var session = mock(UiSession.class);
            when(session.viewer()).thenReturn(viewer);
            when(session.isOpen()).thenReturn(true);
            var messages = mock(Messages.class);
            when(messages.render(any(Text.class),eq(viewer))).thenReturn(Component.text("private".repeat(45)));
            for (int i=0;i<68;i++) {
                var backend = ClockedDialogs.create(messages,panels,mock(Logger.class),"Shop"+i,System::nanoTime);
                for (int j=0;j<2;j++) backend.page(session,page("pick"),new AtomicReference<>(),ignored -> {},
                        mock(UiBackend.BackendCallbacks.class),null);
            }
            assertThat(warnings).hasSize(64).allSatisfy(m -> assertThat(m).contains("Shop","title").doesNotContain("private"));
            assertThat(warnings.getFirst()).contains("Shop0");
            assertThat(warnings.getLast()).contains("Shop63");
        }
    }

    @Test
    void emptyChoiceFallsBackToTheSameSingleExitWhenItsBodyOverflows() throws Exception {
        config.set("dialog-panel.mode", "merged");
        try (var panels = new PanelDelivery(dir, "7.16.0", warnings::add, plain, PanelPresenter::new, () -> {})) {
            panels.reload(config);
            var viewer = player();
            var messages = mock(Messages.class);
            when(messages.render(any(Text.class), eq(viewer))).thenAnswer(call -> ((Text.Literal) call.getArgument(0)).component());
            var choice = Choice.<Integer>builder(Text.plain("Pick")).cancel(Text.plain("Back"))
                    .body(java.util.Collections.nCopies(128, Text.plain("Line"))).emptyMessage(Text.plain("None")).build();
            var model = new DialogMapper(messages).map(choice, viewer, false);
            panels.show(viewer, model, ticket);
            verify(plain).show(eq(viewer), same(model), same(ticket));
            assertThat(model.kind()).isEqualTo(DialogModel.Kind.EXIT_ONLY);
            assertThat(model.body().getLast()).isEqualTo(Component.text("None"));
            assertThat(model.buttons()).containsExactly(new DialogModel.Button(Component.text("Back"), null, new ButtonRole.Cancel()));
            assertThat(model.escapeCloses()).isTrue();
            assertThat(warnings).anyMatch(warning -> warning.contains("body exceeds layout limits"));
        }
    }

    @Test
    void threeTextRefusalsDoNotDisablePanelsOrRetryPlain() {
        config.set("dialog-panel.mode", "merged");
        delivery.reload(config);
        var p = player();
        when(panel.tryShow(p, notice, ticket)).thenThrow(DialogTextLimit.class);
        for (int i = 0; i < 3; i++) {
            assertThrows(DialogTextLimit.class, () -> delivery.show(p, notice, ticket));
        }
        assertThat(delivery.ready(p)).isTrue();
        verify(plain, never()).show(p, notice, ticket);
    }

    @Test
    void unsupportedContentDoesNotTripTheRenderingLimitAndSuccessResetsIt() {
        config.set("dialog-panel.mode", "merged");
        delivery.reload(config);
        var p = player();
        enter(p);
        noOffer(p);
        when(panel.tryShow(p, notice, ticket)).thenReturn("width", "width", "width")
                .thenThrow(IllegalStateException.class, IllegalStateException.class)
                .thenReturn(null).thenThrow(IllegalStateException.class);
        for (int i = 0; i < 10; i++) delivery.show(p, notice, ticket);
        delivery.reload(config);
        delivery.show(p, notice, ticket);
        verify(panel, times(9)).tryShow(p, notice, ticket);
        verify(plain, times(10)).show(p, notice, ticket);
        assertThat(warnings).hasSize(3);
    }

    @Test
    void unknownProtocolAndBedrockSignalsExcludeBothOffersAndMergedRendering() {
        use();
        var old = player();
        var unknown = player();
        var floodgate = player();
        var geyser = player();
        when(old.getProtocolVersion()).thenReturn(776);
        when(unknown.getProtocolVersion()).thenReturn(-1);
        when(floodgate.getUniqueId()).thenReturn(new UUID(0, 10));
        when(geyser.getClientBrandName()).thenReturn("Geyser");
        var excluded = List.of(old, unknown, floodgate, geyser);
        excluded.forEach(this::enter);
        config.set("dialog-panel.mode", "merged");
        delivery.reload(config);
        excluded.forEach(p -> {
            noOffer(p);
            delivery.show(p, notice, ticket);
            verify(plain).show(p, notice, ticket);
        });
        verifyNoInteractions(panel);
        var via = mock(Plugin.class);
        when(plugins.getPlugin("ViaVersion")).thenReturn(via);
        when(via.isEnabled()).thenReturn(true);
        assertThat(PanelClient.supported(player())).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"776,false,false", "777,true,false", "778,true,true", "779,true,true", "780,false,true"})
    void sameProtocolsQualifyDirectlyAndThroughViaVersion(int protocol, boolean supported, boolean skips) throws Exception {
        var viewer = player();
        when(viewer.getProtocolVersion()).thenReturn(protocol);
        assertThat(PanelClient.supported(viewer)).as("direct").isEqualTo(supported);
        assertThat(PanelClient.skipsHiddenWidgets(viewer)).as("skips, direct").isEqualTo(skips);

        // ViaVersion reports the client's own protocol. The server sees only the translated one.
        when(viewer.getProtocolVersion()).thenReturn(supported ? 776 : 777);
        try (var loader = viaVersion(protocol)) {
            var via = (Plugin) Proxy.newProxyInstance(loader, new Class<?>[]{Plugin.class},
                    (proxy, method, args) -> method.getName().equals("isEnabled") ? true : null);
            when(plugins.getPlugin("ViaVersion")).thenReturn(via);
            assertThat(PanelClient.supported(viewer)).as("through ViaVersion").isEqualTo(supported);
            assertThat(PanelClient.skipsHiddenWidgets(viewer)).as("skips, through ViaVersion").isEqualTo(skips);
        }
    }

    /** The three ViaVersion API types that PanelClient looks up by name. */
    private URLClassLoader viaVersion(int protocol) throws Exception {
        Path api = Files.createDirectories(dir.resolve("via/com/viaversion/viaversion/api"));
        Files.createDirectories(api.resolve("protocol/version"));
        String name = "com.viaversion.viaversion.api";
        Files.writeString(api.resolve("ViaAPI.java"), "package " + name + "; public interface ViaAPI { "
                + name + ".protocol.version.ProtocolVersion getPlayerProtocolVersion(java.util.UUID id); }");
        Files.writeString(api.resolve("Via.java"), "package " + name + "; public final class Via { "
                + "public static ViaAPI getAPI() { return new Api(); } public static final class Api implements ViaAPI { "
                + "public " + name + ".protocol.version.ProtocolVersion getPlayerProtocolVersion(java.util.UUID id) { "
                + "return new " + name + ".protocol.version.ProtocolVersion(); } } }");
        Files.writeString(api.resolve("protocol/version/ProtocolVersion.java"), "package " + name
                + ".protocol.version; public class ProtocolVersion { public int getVersion() { return " + protocol + "; } }");
        int result = ToolProvider.getSystemJavaCompiler().run(null, null, null, "-proc:none",
                api.resolve("ViaAPI.java").toString(), api.resolve("Via.java").toString(),
                api.resolve("protocol/version/ProtocolVersion.java").toString());
        assertThat(result).isZero();
        return new URLClassLoader(new URL[]{dir.resolve("via").toUri().toURL()}, getClass().getClassLoader());
    }
}
