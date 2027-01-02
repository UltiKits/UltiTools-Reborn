package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.ui.dialog.DialogPresenter;
import io.papermc.paper.configuration.ServerConfiguration;
import io.papermc.paper.event.player.PlayerClientLoadedWorldEvent;
import io.papermc.paper.threadedregions.scheduler.EntityScheduler;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import org.bukkit.Server;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.player.*;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.assertThat;
import static org.bukkit.event.player.PlayerResourcePackStatusEvent.Status.*;
import static org.mockito.Mockito.*;

class SelfHostTest {
    @TempDir Path dir;
    final Server server = mock(Server.class);
    final ServerConfiguration cfg = mock(ServerConfiguration.class);
    final YamlConfiguration config = new YamlConfiguration();
    final List<String> warnings = new ArrayList<>();
    final List<Runnable> deadlines = new ArrayList<>();
    final UUID main = PanelPack.ID, controls = ControlDelivery.ID;
    PanelDelivery delivery;
    static final String SITE = "http://srv.example.org:24444";
    static final String PANEL = "/b5e680c809b622750a01c8aa710ed96a7cd4919f.zip";
    static final String EXTRA = "/58961b42b4045a71802c376dab28be912fdff46c.zip";

    @BeforeEach void setup() {
        when(server.getServerConfig()).thenReturn(cfg);
        when(server.getPluginManager()).thenReturn(mock(PluginManager.class));
    }
    @AfterEach void close() { if (delivery != null) delivery.close(); }

    void start(boolean snapshot) throws Exception {
        delivery = new PanelDelivery(dir, snapshot ? "7.15.1-SNAPSHOT" : "7.15.1", warnings::add,
                mock(DialogPresenter.class), ignored -> mock(PanelPresenter.class), () -> {});
        delivery.controls.plugin = mock(Plugin.class);
        when(delivery.controls.plugin.getLogger()).thenReturn(mock(java.util.logging.Logger.class));
        when(delivery.controls.plugin.getServer()).thenReturn(server);
        var http = spy(delivery.routes.http);
        doReturn((Runnable) () -> {}).when(http).listen();
        delivery.routes.http = http;
        delivery.reload(config);
        delivery.markUsed();
    }
    Player player(String host, UUID id) {
        var p = mock(Player.class);
        when(p.getServer()).thenReturn(server);
        when(p.getUniqueId()).thenReturn(id);
        when(p.getName()).thenReturn(id.toString().substring(0,12));
        when(p.getVirtualHost()).thenReturn(InetSocketAddress.createUnresolved(host,24444));
        when(p.getProtocolVersion()).thenReturn(777);
        when(p.isOnline()).thenReturn(true);
        var scheduler = mock(EntityScheduler.class);
        when(p.getScheduler()).thenReturn(scheduler);
        when(scheduler.runDelayed(any(),any(),any(),anyLong())).thenAnswer(i -> {
            Runnable retired = i.getArgument(2);
            deadlines.add(() -> {
                if (!p.isDead()) i.<Consumer<Object>>getArgument(1).accept(null);
                else if (retired != null) retired.run();
            });
            return mock(io.papermc.paper.threadedregions.scheduler.ScheduledTask.class);
        });
        return p;
    }
    Player enter() { return enter(player("srv.example.org",UUID.randomUUID())); }
    Player enter(Player p) {
        delivery.join(new PlayerJoinEvent(p, Component.empty()));
        delivery.loaded(new PlayerClientLoadedWorldEvent(p,false));
        return p;
    }
    void status(Player p, UUID id, PlayerResourcePackStatusEvent.Status s) {
        delivery.status(new PlayerResourcePackStatusEvent(p,id,s));
    }
    void success(Player p, UUID id) {
        status(p,id,ACCEPTED);
        status(p,id,DOWNLOADED);
        status(p,id,SUCCESSFULLY_LOADED);
    }
    void sent(Player p, UUID id, String url) {
        verify(p).addResourcePack(eq(id),eq(url),eq(HexFormat.of().parseHex(
            (id.equals(main) ? PANEL : EXTRA).substring(1,41))),isNull(String.class),eq(false));
    }
    @Test void missingGetsStillCountWhenPlayersAreOnTheDeathScreen() throws Exception {
        start(false);
        for (int i = 0; i < 3; i++) {
            var p = enter();
            status(p, main, ACCEPTED);
            when(p.isDead()).thenReturn(true);
            deadlines.removeLast().run();
        }
        sent(enter(), main, PanelSettings.RELEASE + PanelPack.FILE_NAME);
    }

    @Test void resolvedSrvTargetAndMappedPortAreReusedForControls() throws Exception {
        start(false);
        var p = enter();
        sent(p,main,SITE+PANEL);
        success(p,main);
        sent(p,controls,SITE+EXTRA);
        verify(p).getVirtualHost();
        status(p,controls,FAILED_DOWNLOAD);
        sent(p,controls,ControlDelivery.URL);
        status(p,controls,FAILED_DOWNLOAD);
        status(p,controls,SUCCESSFULLY_LOADED);
        assertThat(delivery.curves(p)).isFalse();
        success(p,controls);
        assertThat(delivery.curves(p)).isTrue();
        status(p,controls,FAILED_DOWNLOAD);
        assertThat(delivery.curves(p)).isTrue();
        status(p,controls,DISCARDED);
        assertThat(delivery.curves(p)).isFalse();
        status(p,controls,SUCCESSFULLY_LOADED);
        assertThat(delivery.curves(p)).isFalse();
    }
    /** A Java 26.4 client appends the address that the player typed, and Paper 26.4.1 passes it on. */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "localhost, http://localhost:24444",
            "192.0.2.7, http://192.0.2.7:24444",
            "2001:db8::1, http://[2001:db8::1]:24444",
            "bad_host, ''",
            "localhost?_o=127.0.0.1%3A25599, http://localhost:24444",
            "192.0.2.7?_o=play.example.com, http://192.0.2.7:24444",
            "Node.example.net.?_o=play.example.com%3A25565, http://node.example.net:24444",
            "localhost?, http://localhost:24444",
            "localhost?a=b?c=d&e=_/%3F., http://localhost:24444",
            "2001:db8::1?_o=%5B2001%3Adb8%3A%3A1%5D, http://[2001:db8::1]:24444",
            "[2001:db8::1]?_o=x, http://[2001:db8::1]:24444",
            "?_o=play.example.com, ''",
            ".?_o=play.example.com, ''",
            "bad_host?_o=play.example.com, ''"})
    void theTypedAddressIsNotPartOfTheHostName(String host, String site) {
        assertThat(PackRoutes.address(InetSocketAddress.createUnresolved(host,24444))).isEqualTo(site);
    }

    @Test void onlyTheHostNameCountsTowardsTheLengthLimit() {
        String host = ("a".repeat(60)+".").repeat(4)+"example";
        assertThat(PackRoutes.address(InetSocketAddress.createUnresolved(host+"?_o="+"x".repeat(200),24444)))
                .isEqualTo("http://"+host+":24444");
        assertThat(PackRoutes.address(InetSocketAddress.createUnresolved("a.".repeat(127)+"?_o=x",24444))).isNotEmpty();
        assertThat(PackRoutes.address(InetSocketAddress.createUnresolved("a.".repeat(127)+"a?_o=x",24444))).isEmpty();
    }

    @Test void joiningByIpAddressOnJava264LoadsBothPacksFromThisServer() throws Exception {
        start(true);
        var p = player("srv.example.org?_o=127.0.0.1%3A24444",UUID.randomUUID());
        when(p.getProtocolVersion()).thenReturn(779);
        enter(p);
        sent(p,main,SITE+PANEL);
        success(p,main);
        sent(p,controls,SITE+EXTRA);
        assertThat(warnings).isEmpty();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"off","false","on","true","OFF","TRUE"})
    void quotedSwitchControlsListenerAndOffer(String value) throws Exception {
        config.loadFromString("dialog-panel:\n  self-host: \""+value+"\"\n");
        start(false);
        boolean enabled = value.equalsIgnoreCase("true") || value.equalsIgnoreCase("on");
        verify(delivery.routes.http,times(enabled ? 1 : 0)).listen();
        sent(enter(),main,enabled ? SITE+PANEL : PanelSettings.RELEASE+PanelPack.FILE_NAME);
        assertThat(warnings).isEmpty();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"0","[off]","{enabled: false}","typo"})
    void invalidSwitchWarnsOnceAndUsesTheBooleanDefault(String yaml) throws Exception {
        config.loadFromString("dialog-panel:\n  self-host: "+yaml);
        start(false);
        delivery.reload(config);
        sent(enter(),main,SITE+PANEL);
        assertThat(warnings).singleElement().asString().contains("dialog-panel.self-host","true");
    }

    @Test void scalarPanelSectionInstallsNoListener() throws Exception {
        config.loadFromString("dialog-panel: off");
        start(false);
        verify(delivery.routes.http,never()).listen();
        assertThat(warnings).singleElement().asString().contains("Invalid dialog-panel section");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"local","github","retry"})
    void failedReloadRevokesLoadedPacks(String route) throws Exception {
        config.set("dialog-panel.self-host",!route.equals("github"));
        start(false);
        var p = enter();
        for (var id : List.of(main,controls)) {
            if (route.equals("retry")) {
                delivery.routes.http.requested.accept(id.equals(main) ? PANEL : EXTRA,p.getName());
                status(p,id,FAILED_DOWNLOAD);
            }
            success(p,id);
        }
        assertThat(delivery.ready(p)).isTrue();
        assertThat(delivery.curves(p)).isTrue();
        status(p,controls,FAILED_RELOAD);
        assertThat(delivery.curves(p)).isFalse();
        status(p,main,FAILED_RELOAD);
        assertThat(delivery.ready(p)).isFalse();
    }

    @Test void closeUnregistersTheListener() throws Exception {
        config.set("dialog-panel.self-host",false);
        start(false);
        var unregister = mock(Runnable.class);
        doReturn(unregister).when(delivery.routes.http).listen();
        config.set("dialog-panel.self-host",true);
        delivery.reload(config);
        verify(delivery.routes.http).listen();
        delivery.close();
        delivery = null;
        verify(unregister).run();
    }

    @Test void routingTable() throws Exception {
        start(false);
        for (String host : List.of("::1","[::1]","127.0.0.1","example.org")) {
            sent(enter(player(host,UUID.randomUUID())),main,
                    "http://"+(host.contains(":") ? "[::1]" : host)+":24444"+PANEL);
        }
        for (String host : List.of("","a@b","a/b","a:55","a#b","a..b","bad host","[::1%lo]","?b","a\nb","_srv")) {
            sent(enter(player(host,UUID.randomUUID())),main,PanelSettings.RELEASE+PanelPack.FILE_NAME);
        }
        var proxy = player("proxy",UUID.randomUUID());
        when(proxy.getHAProxyAddress()).thenReturn(new InetSocketAddress(1));
        sent(enter(proxy),main,PanelSettings.RELEASE+PanelPack.FILE_NAME);
        when(cfg.isProxyEnabled()).thenReturn(true);
        delivery.reload(config);
        sent(enter(),main,PanelSettings.RELEASE+PanelPack.FILE_NAME);
    }
    @Test void disabledAndMirrorsKeepLegacyOrderAndNeverRetry() throws Exception {
        config.set("dialog-panel.self-host",false);
        start(false);
        var p = enter();
        sent(p,main,PanelSettings.RELEASE+PanelPack.FILE_NAME);
        success(p,main);
        sent(p,controls,ControlDelivery.URL);
        status(p,controls,FAILED_DOWNLOAD);
        verify(p,times(2)).addResourcePack(any(),anyString(),any(),isNull(String.class),eq(false));
        config.set("dialog-panel.self-host",true);
        config.set("dialog-panel.url","https://example.org/p.zip");
        config.set("dialog-panel.controls-url","https://example.org/c.zip");
        delivery.reload(config);
        var m = enter();
        sent(m,main,"https://example.org/p.zip");
        success(m,main);
        sent(m,controls,"https://example.org/c.zip");
        status(m,controls,FAILED_DOWNLOAD);
        verify(m,times(2)).addResourcePack(any(),anyString(),any(),isNull(String.class),eq(false));
        verify(delivery.routes.http,never()).listen();
    }
    @Test void explicitFailureRetriesOnceAndRequiresFreshAcknowledgments() throws Exception {
        start(false);
        var p = enter();
        status(p,main,INVALID_URL);
        status(p,main,FAILED_DOWNLOAD);
        status(p,main,SUCCESSFULLY_LOADED);
        assertThat(delivery.ready(p)).isFalse();
        sent(p,main,PanelSettings.RELEASE+PanelPack.FILE_NAME);
        success(p,main);
        assertThat(delivery.ready(p)).isTrue();
        sent(p,controls,ControlDelivery.URL);
        status(p,main,FAILED_DOWNLOAD);
        assertThat(delivery.ready(p)).isTrue();
        delivery.quit(new PlayerQuitEvent(p, Component.empty()));
        var next = enter(player("srv.example.org",p.getUniqueId()));
        status(p,main,SUCCESSFULLY_LOADED);
        assertThat(delivery.ready(next)).isFalse();
        status(next,main,DECLINED);
        success(next,main);
        assertThat(delivery.ready(next)).isFalse();
        verify(next).addResourcePack(any(),anyString(),any(),isNull(String.class),eq(false));
    }
    @Test void snapshotHasNoFallbackAndNoGlobalPause() throws Exception {
        start(true);
        for (int i=0;i<3;i++) {
            var p = enter();
            sent(p,main,SITE+PANEL);
            status(p,main,FAILED_DOWNLOAD);
            verify(p).addResourcePack(any(),anyString(),any(),isNull(String.class),eq(false));
        }
        verify(enter(),never()).addResourcePack(any(),anyString(),any(),isNull(String.class),eq(false));
        var p = enter(player("other",UUID.randomUUID()));
        success(p,main);
        sent(p,controls,"http://other:24444"+EXTRA);
    }
    @Test void noResponseCountsOncePerPlayerAndNotOnCacheHitOrObservedGet() throws Exception {
        start(false);
        var id = UUID.randomUUID();
        for (int i=0;i<3;i++) {
            var p = enter(player("srv.example.org",id));
            status(p,main,ACCEPTED);
            deadlines.removeLast().run();
            sent(p,main,SITE+PANEL);
            delivery.quit(new PlayerQuitEvent(p, Component.empty()));
        }
        var cached = enter();
        success(cached,main);
        deadlines.removeLast().run();
        for (int i=0;i<2;i++) {
            var p = enter();
            status(p,main,ACCEPTED);
            deadlines.removeLast().run();
        }
        var slow = enter();
        status(slow,main,ACCEPTED);
        delivery.routes.http.requested.accept(PANEL,slow.getName());
        deadlines.removeLast().run();
        var last = enter();
        sent(last,main,SITE+PANEL);
        status(last,main,ACCEPTED);
        deadlines.removeLast().run();
        verify(last).addResourcePack(any(),anyString(),any(),isNull(String.class),eq(false));
        sent(enter(),main,PanelSettings.RELEASE+PanelPack.FILE_NAME);
        sent(enter(player("other",UUID.randomUUID())),main,"http://other:24444"+PANEL);
    }
    @Test void globalStopCountsOnlyFinalFailures() throws Exception {
        start(false);
        for(int i=0;i<3;i++) {
            var p = enter();
            status(p,main,FAILED_DOWNLOAD);
            status(p,main,ACCEPTED);
            status(p,main,FAILED_DOWNLOAD);
        }
        verify(enter(player("other",UUID.randomUUID())),never())
            .addResourcePack(any(),anyString(),any(),isNull(String.class),eq(false));
    }
    @Test void disabledModesDoNotExposeDownloads() throws Exception {
        config.set("dialog-panel.mode","off");
        start(false);
        config.set("dialog-panel.mode","merged");
        config.set("dialog-panel.controls","merged");
        delivery.reload(config);
        verify(delivery.routes.http,never()).listen();
        verify(enter(),never()).addResourcePack(any(),anyString(),any(),isNull(String.class),eq(false));
    }
    @Test void staleLocalStatusAfterQuitCannotRetryOrPoisonAnotherConnection() throws Exception {
        start(false);
        var p = enter();
        status(p,main,ACCEPTED);
        var oldWatchdog = deadlines.removeLast();
        delivery.quit(new PlayerQuitEvent(p,Component.empty()));
        var next = enter(player("srv.example.org",p.getUniqueId()));
        status(p,main,FAILED_DOWNLOAD);
        oldWatchdog.run();
        verify(p).addResourcePack(any(),anyString(),any(),isNull(String.class),eq(false));
        sent(next,main,SITE+PANEL);
        assertThat(delivery.ready(next)).isFalse();
    }
    @Test void noListenerClassFallsBackWithoutPreventingLogin() throws Exception {
        delivery = new PanelDelivery(dir,"7.15.1",warnings::add,mock(DialogPresenter.class),
                ignored -> mock(PanelPresenter.class), () -> {});
        delivery.controls.plugin = mock(Plugin.class);
        when(delivery.controls.plugin.getServer()).thenReturn(server);
        delivery.reload(config);
        delivery.markUsed();
        sent(enter(),main,PanelSettings.RELEASE+PanelPack.FILE_NAME);
        assertThat(warnings).singleElement().asString().contains("listener");
    }
    @Test void perPackOverrideIsIndependentAndChangesInvalidatePendingRetry() throws Exception {
        config.set("dialog-panel.url","https://mirror.test/p.zip");
        start(false);
        var p = enter();
        sent(p,main,"https://mirror.test/p.zip");
        success(p,main);
        sent(p,controls,SITE+EXTRA);
        config.set("dialog-panel.controls-url","https://mirror.test/c.zip");
        delivery.reload(config);
        status(p,controls,FAILED_DOWNLOAD);
        verify(p,times(2)).addResourcePack(any(),anyString(),any(),isNull(String.class),eq(false));
    }
    @Test void missingAdapterOrLinkageErrorFallsBackOnce() throws Exception {
        config.set("dialog-panel.self-host",false);
        start(false);
        config.set("dialog-panel.self-host",true);
        doThrow(new NoClassDefFoundError()).when(delivery.routes.http).listen();
        delivery.reload(config);
        delivery.reload(config);
        sent(enter(),main,PanelSettings.RELEASE+PanelPack.FILE_NAME);
        assertThat(warnings).hasSize(1);
    }

    @Test void anotherPackDefersTheMissingRequestDeadline() throws Exception {
        start(false);
        for(int i=0;i<3;i++) {
            var p = enter();
            UUID a = UUID.randomUUID(), b = UUID.randomUUID();
            status(p,a,ACCEPTED);
            status(p,b,ACCEPTED);
            status(p,main,ACCEPTED);
            status(p,a,DOWNLOADED);
            List.copyOf(deadlines).forEach(Runnable::run);
            deadlines.clear();
            status(p,b,SUCCESSFULLY_LOADED);
            delivery.routes.http.requested.accept(PANEL,p.getName());
            List.copyOf(deadlines).forEach(Runnable::run);
            deadlines.clear();
        }
        sent(enter(),main,SITE+PANEL);
    }

    @Test void anotherPackFinishesThenDeadlineCanStillDetectAnUnreachableSite() throws Exception {
        start(false);
        for(int i=0;i<3;i++) {
            var p = enter();
            UUID a = UUID.randomUUID();
            status(p,a,ACCEPTED);
            status(p,main,ACCEPTED);
            status(p,a,DOWNLOADED);
            deadlines.removeLast().run();
        }
        sent(enter(),main,PanelSettings.RELEASE+PanelPack.FILE_NAME);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"503","closed","panel","controls","reload","queued","timeout"})
    void localFailuresAndAnUnavailableFallbackDoNotPauseOffers(String cause) throws Exception {
        start(false);
        var channels = new ArrayList<io.netty.channel.embedded.EmbeddedChannel>();
        try {
            for (int i=0;i<3;i++) {
                var p = enter();
                var id = cause.equals("controls") ? controls : main;
                if (id == controls) success(p,main);
                if (cause.equals("queued")) status(p,UUID.randomUUID(),ACCEPTED);
                status(p,id,ACCEPTED);
                switch (cause) {
                    case "panel","controls" -> delivery.routes.http.requested.accept(id == controls ? EXTRA : PANEL,p.getName());
                    case "closed" -> { delivery.routes.http.close(); delivery.reload(config); }
                    case "reload" -> {
                        config.set("dialog-panel.self-host",false);
                        delivery.reload(config);
                        status(p,id,FAILED_DOWNLOAD);
                        config.set("dialog-panel.self-host",true);
                        delivery.reload(config);
                        continue;
                    }
                    case "503","timeout" -> {
                        for(int j=0;j<(cause.equals("503") ? 5 : 1);j++) {
                            var ch = new io.netty.channel.embedded.EmbeddedChannel();
                            channels.add(ch);
                            delivery.routes.http.attach(ch);
                            ch.writeInbound(io.netty.buffer.Unpooled.copiedBuffer("GET "+PANEL+" ",java.nio.charset.StandardCharsets.US_ASCII));
                            if (cause.equals("timeout")) {
                                ch.advanceTimeBy(5,java.util.concurrent.TimeUnit.SECONDS);
                                ch.runScheduledPendingTasks();
                            }
                        }
                        assertThat(channels.getLast().isOpen()).isFalse();
                    }
                }
                List.copyOf(deadlines).forEach(Runnable::run);
                deadlines.clear();
                status(p,id,FAILED_DOWNLOAD);
                sent(p,id,id == main ? PanelSettings.RELEASE+PanelPack.FILE_NAME : ControlDelivery.URL);
                status(p,id,ACCEPTED);
                status(p,id,FAILED_DOWNLOAD);
            }
            var next=enter();
            sent(next,main,SITE+PANEL);
            success(next,main);
            sent(next,controls,SITE+EXTRA);
            assertThat(warnings).noneMatch(m -> m.contains("paused"));
        } finally {
            channels.forEach(io.netty.channel.embedded.EmbeddedChannel::finishAndReleaseAll);
        }
    }

    @Test void genuineExplicitMissesAlsoIncludeInvalidUrl() throws Exception {
        start(false);
        for (int i=0;i<3;i++) status(enter(),main,INVALID_URL);
        sent(enter(),main,PanelSettings.RELEASE+PanelPack.FILE_NAME);
    }
}
