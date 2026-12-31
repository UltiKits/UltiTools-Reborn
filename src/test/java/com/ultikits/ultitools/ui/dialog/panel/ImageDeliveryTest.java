package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.context.PluginCodeSource;
import com.ultikits.ultitools.ui.dialog.DialogPresenter;
import com.ultikits.ultitools.ui.dialog.layout.*;
import com.ultikits.ultitools.ui.layout.*;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.text.Text;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import io.papermc.paper.event.player.PlayerClientLoadedWorldEvent;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;
import net.kyori.adventure.resource.ResourcePackRequest;
import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.text.Component;
import org.bukkit.Server;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.player.*;
import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status;
import org.bukkit.event.server.ServerLoadEvent;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import static org.bukkit.event.player.PlayerResourcePackStatusEvent.Status.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class ImageDeliveryTest {
    @TempDir Path dir;
    final Server server = mock(Server.class);
    final YamlConfiguration config = new YamlConfiguration();
    final List<String> warnings = new ArrayList<>();
    PanelDelivery panels;
    ImageDelivery images;
    ImageRegistry.Entry a;
    ImageRegistry.Entry b;
    Object first = new Object();
    Object second = new Object();

    @BeforeEach void start() throws Exception {
        Files.createFile(dir.resolve("dialog-used"));
        when(server.getPluginManager()).thenReturn(mock(PluginManager.class));
        panels = new PanelDelivery(dir, "7.15.0", warnings::add, mock(DialogPresenter.class), t -> mock(PanelPresenter.class));
        panels.reload(config);
        images = panels.images;
        var image = new BufferedImage(20, 10, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(19, 9, 0xffffffff);
        ImageIO.write(image, "png", Files.createDirectory(dir.resolve("dialog-images")).resolve("badge.png").toFile());
        ImageIO.write(image, "png", Files.createDirectory(dir.resolve("dialog-images/background")).resolve("bay.png").toFile());
        a = register(first, "module:Harbor");
        b = register(second, "plugin:Harbor");
        warnings.clear();
    }

    ImageRegistry.Entry register(Object owner, String key) throws Exception {
        var source = PluginCodeSource.fromPath(dir);
        var pack = ImagePack.generate(key, source);
        panels.imageRegistry().bind(owner, key, source, () -> dir.resolve("out"), (level, text) -> {
            if (level == java.util.logging.Level.WARNING) warnings.add(text);
        })
                .offer("https://example.org/" + pack.file(), pack.zip().sha1());
        return panels.imageRegistry().entries.get(owner);
    }

    Player join(UUID id) {
        var viewer = mock(Player.class);
        when(viewer.getServer()).thenReturn(server);
        when(viewer.getScheduler()).thenReturn(mock(io.papermc.paper.threadedregions.scheduler.EntityScheduler.class));
        when(viewer.isOnline()).thenReturn(true);
        when(viewer.getProtocolVersion()).thenReturn(777);
        when(viewer.getUniqueId()).thenReturn(id);
        panels.join(new PlayerJoinEvent(viewer, Component.empty()));
        panels.loaded(new PlayerClientLoadedWorldEvent(viewer, false));
        return viewer;
    }

    void report(Player viewer, UUID id, Status state) {
        panels.status(new PlayerResourcePackStatusEvent(viewer, id, state));
    }

    Player loaded() {
        var viewer = join(UUID.randomUUID());
        report(viewer, PanelPack.ID, SUCCESSFULLY_LOADED);
        return viewer;
    }

    List<UUID> batch(Player player, int count) {
        var requests = ArgumentCaptor.forClass(ResourcePackRequest.class);
        verify(player, times(count)).sendResourcePacks(requests.capture());
        var request = requests.getValue();
        assertThat(request.replace()).isFalse();
        assertThat(request.required()).isFalse();
        assertThat(request.packs()).allSatisfy(pack -> {
            assertThat(pack.hash()).hasSize(40);
            assertThat(pack.uri().getScheme()).isEqualTo("https");
        });
        return request.packs().stream().map(ResourcePackInfo::id).toList();
    }

    @Test void oneBatchAfterFrameworkSuccessAndPerOwnerReadiness() {
        var p = join(UUID.randomUUID());
        verify(p).addResourcePack(eq(PanelPack.ID), any(), any(), isNull(), eq(false));
        report(p, PanelPack.ID, ACCEPTED);
        report(p, PanelPack.ID, DOWNLOADED);
        verify(p, never()).sendResourcePacks(any(ResourcePackRequest.class));
        report(p, PanelPack.ID, SUCCESSFULLY_LOADED);
        report(p, PanelPack.ID, SUCCESSFULLY_LOADED);
        assertThat(batch(p, 1)).containsExactly(a.id, b.id);
        report(p, a.id, DOWNLOADED);
        assertThat(images.available(p, first)).isNull();
        report(p, a.id, SUCCESSFULLY_LOADED);
        assertThat(images.available(p, first)).isSameAs(a);
        assertThat(images.available(p, second)).isNull();
        report(p, a.id, DISCARDED);
        report(p, a.id, SUCCESSFULLY_LOADED);
        assertThat(images.available(p, first)).isNull();
    }

    @Test void retriesOnlyDiscardedSiblingsOnceRegardlessOfReportOrder() throws Exception {
        var c = register(new Object(), "plugin:Other");
        for (boolean reverse : List.of(true, false)) {
            var p = loaded();
            if (reverse) report(p, a.id, FAILED_DOWNLOAD);
            report(p, b.id, DISCARDED);
            report(p, c.id, DISCARDED);
            if (!reverse) report(p, a.id, FAILED_DOWNLOAD);
            assertThat(batch(p, 2)).containsExactly(b.id, c.id);
            report(p, b.id, FAILED_DOWNLOAD);
            report(p, c.id, DISCARDED);
            assertThat(batch(p, 2)).containsExactly(b.id, c.id);
            assertThat(images.available(p, second)).isNull();
        }
        assertThat(warnings.stream().filter(s -> s.contains(a.key))).hasSize(1);
    }

    @Test void threeDistinctFailuresPauseOnlyOnePack() {
        for (int i = 0; i < 3; i++) {
            var p = loaded();
            report(p, a.id, FAILED_DOWNLOAD);
            report(p, b.id, DISCARDED);
            assertThat(batch(p, 2)).containsExactly(b.id);
            report(p, b.id, SUCCESSFULLY_LOADED);
            assertThat(images.available(p, second)).isSameAs(b);
        }
        assertThat(batch(loaded(), 1)).containsExactly(b.id);
        assertThat(warnings).anyMatch(w -> w.contains(a.key) && w.contains("paused"));
    }

    @Test void refusalAndDisconnectAreFinal() {
        var refused = join(UUID.randomUUID());
        report(refused, PanelPack.ID, DECLINED);
        report(refused, PanelPack.ID, SUCCESSFULLY_LOADED);
        verify(refused, never()).sendResourcePacks(any(ResourcePackRequest.class));
        var old = loaded();
        report(old, a.id, FAILED_DOWNLOAD);
        panels.quit(new PlayerQuitEvent(old, Component.empty()));
        var p = join(old.getUniqueId());
        report(old, b.id, DISCARDED);
        report(p, PanelPack.ID, SUCCESSFULLY_LOADED);
        report(old, b.id, SUCCESSFULLY_LOADED);
        assertThat(images.available(p, second)).isNull();
        assertThat(batch(old, 1)).hasSize(2);
        assertThat(batch(p, 1)).containsExactly(a.id, b.id);
        report(p, b.id, DECLINED);
        report(p, b.id, SUCCESSFULLY_LOADED);
        assertThat(images.available(p, second)).isNull();
        assertThat(batch(p, 1)).hasSize(2);
    }

    @Test void disabledSourceDoesNotSuggestRepairingTheDownload() {
        config.set("dialog-panel.images.disabled", List.of(a.key));
        panels.reload(config);
        var frame = panels.imageFrame(mock(Player.class), first);
        assertThat(frame.image("badge", new Rect(0, 0, 20, 10), 0)).isNull();
        assertThat(warnings).noneMatch(message -> message.contains("Check pack delivery"));
    }

    @Test void mergedDisabledMalformedAndReload() {
        var p = loaded();
        report(p, a.id, SUCCESSFULLY_LOADED);
        config.set("dialog-panel.colors.text", "#111111");
        panels.reload(config);
        assertThat(images.available(p, first)).isSameAs(a);
        config.set("dialog-panel.images.disabled", List.of(a.key));
        config.set("dialog-panel.images.merged", List.of(a.key, b.key));
        panels.reload(config);
        assertThat(images.available(p, first)).isNull();
        assertThat(images.available(p, second)).isSameAs(b);
        verify(loaded(), never()).sendResourcePacks(any(ResourcePackRequest.class));
        config.set("dialog-panel.mode", "merged");
        panels.reload(config);
        assertThat(images.available(p, second)).isSameAs(b);
        config.set("dialog-panel.images.disabled", "invalid");
        panels.reload(config);
        assertThat(images.available(p, second)).isNull();
        config.set("dialog-panel.mode", "auto");
        panels.reload(config);
        verify(loaded(), never()).sendResourcePacks(any(ResourcePackRequest.class));
    }

    @Test void boundedAndStableOrderAndRemoval() throws Exception {
        for (int i = 0; i < 7; i++) register(new Object(), "plugin:z" + i);
        var p = loaded();
        var ids = batch(p, 1);
        assertThat(ids).hasSize(8).startsWith(a.id, b.id);
        assertThat(batch(loaded(), 1)).isEqualTo(ids);
        assertThat(warnings.stream().filter(s -> s.contains("plugin:z6") && s.contains("limit"))).hasSize(1);
        panels.imageRegistry().remove(first);
        report(p, a.id, SUCCESSFULLY_LOADED);
        assertThat(images.available(p, first)).isNull();
        var next = register(first, a.key);
        assertThat(next.id).isEqualTo(a.id);
        assertThat(images.available(p, first)).isNull();
    }

    @Test void mergedSourcesUseNeitherSlotsNorDownloadBytes() throws Exception {
        var merged = new LinkedHashMap<Object, ImageRegistry.Entry>();
        for (int i = 0; i < 9; i++) {
            Object owner = new Object();
            var item = register(owner, "module:A" + i);
            item.bytes = 2_000_000;
            merged.put(owner, item);
        }
        for (int i = 0; i < 6; i++) register(new Object(), "plugin:y" + i);
        config.set("dialog-panel.images.merged", merged.values().stream().map(e -> e.key).toList());
        panels.reload(config);
        var p = loaded();
        assertThat(batch(p, 1)).hasSize(8).contains(a.id, b.id);
        merged.forEach((owner, item) -> assertThat(images.available(p, owner)).isSameAs(item));
        config.set("dialog-panel.mode", "merged");
        panels.reload(config);
        var next = join(UUID.randomUUID());
        merged.forEach((owner, item) -> assertThat(images.available(next, owner)).isSameAs(item));
        assertThat(warnings).isEmpty();
    }

    @Test void mergedSourcesStillRequireOneGeneratedPackPerKey() throws Exception {
        var duplicate = new Object();
        register(duplicate, a.key);
        var empty = new Object();
        images.registry.bind(empty, "plugin:Empty", PluginCodeSource.fromPath(dir), () -> dir, (level, text) -> {});
        config.set("dialog-panel.images.merged", List.of(a.key, "plugin:Empty"));
        panels.reload(config);
        var p = loaded();
        assertThat(images.available(p, first)).isNull();
        assertThat(images.available(p, empty)).isNull();
        assertThat(batch(p, 1)).containsExactly(b.id);
        images.registry.remove(duplicate);
        assertThat(images.available(p, first)).isSameAs(a);
    }

    @Test void exactSpacedNamesCanBeDisabledAndMerged() throws Exception {
        var owner = new Object();
        var item = register(owner, "module:Star Bay");
        config.set("dialog-panel.images.disabled", List.of(item.key));
        panels.reload(config);
        assertThat(batch(loaded(), 1)).containsExactly(a.id, b.id);
        config.set("dialog-panel.images.disabled", List.of());
        config.set("dialog-panel.images.merged", List.of(item.key));
        panels.reload(config);
        var p = loaded();
        assertThat(batch(p, 1)).containsExactly(a.id, b.id);
        assertThat(images.available(p, owner)).isSameAs(item);
        assertThat(warnings).isEmpty();
    }

    @Test void checkBothListsAfterStartupRegistrationAndOncePerReload() throws Exception {
        config.set("dialog-panel.images.disabled", List.of("module:harbor", "plugin:Late"));
        config.set("dialog-panel.images.merged", List.of("module:harbor", "plugin:Other"));
        panels.reload(config);
        register(new Object(), "plugin:Late");
        assertThat(warnings).isEmpty();
        panels.serverLoaded(mock(ServerLoadEvent.class));
        assertThat(warnings).hasSize(2);
        loaded();
        loaded();
        assertThat(warnings).hasSize(2).anyMatch(s -> s.contains("module:harbor"))
                .anyMatch(s -> s.contains("plugin:Other"));
        warnings.clear();
        panels.reload(config);
        assertThat(warnings).hasSize(2);
    }

    @Test void invalidSettingsAreReportedOnEveryReload() {
        config.set("dialog-panel.images.disabled", List.of("module:  "));
        for (int i = 0; i < 2; i++) {
            warnings.clear();
            panels.reload(config);
            assertThat(warnings).singleElement().asString().contains("Invalid dialog-panel.images");
            verify(loaded(), never()).sendResourcePacks(any(ResourcePackRequest.class));
        }
    }

    @Test void repeatedFailuresFromOnePlayerDoNotPauseTheSource() {
        var id = UUID.randomUUID();
        for (int i = 0; i < 4; i++) {
            var p = join(id);
            report(p, PanelPack.ID, SUCCESSFULLY_LOADED);
            report(p, a.id, FAILED_DOWNLOAD);
            report(p, PanelPack.ID, SUCCESSFULLY_LOADED);
            assertThat(batch(p, 1)).containsExactly(a.id, b.id);
            panels.quit(new PlayerQuitEvent(p, Component.empty()));
        }
        report(loaded(), a.id, FAILED_DOWNLOAD);
        var third = loaded();
        assertThat(batch(third, 1)).contains(a.id);
        report(third, a.id, FAILED_DOWNLOAD);
        assertThat(batch(loaded(), 1)).containsExactly(b.id);
    }

    @Test void downloadsSortByNameAcrossBothOwnerKinds() throws Exception {
        for (int i = 7; i >= 0; i--) register(new Object(), "module:z" + i);
        var early = register(new Object(), "plugin:A");
        var ids = batch(loaded(), 1);
        assertThat(ids).hasSize(8).startsWith(early.id, a.id, b.id);
        assertThat(batch(loaded(), 1)).isEqualTo(ids);
    }

    @Test void sourceRemovalWhileWaitingStillLetsTheOtherOwnerRecover() {
        var p = loaded();
        report(p, b.id, DISCARDED);
        panels.imageRegistry().remove(first);
        report(p, a.id, FAILED_DOWNLOAD);
        assertThat(batch(p, 2)).containsExactly(b.id);
        report(p, b.id, SUCCESSFULLY_LOADED);
        assertThat(images.available(p, second)).isSameAs(b);
    }

    @Test void refusalNeverRetriesEvenWhenAnotherDownloadFails() throws Exception {
        var c = register(new Object(), "plugin:Third");
        var p = loaded();
        report(p, c.id, DECLINED);
        report(p, a.id, FAILED_DOWNLOAD);
        report(p, b.id, DISCARDED);
        assertThat(batch(p, 1)).hasSize(3);
    }

    @Test void aSendExceptionOrRequiredPackNeverGrantsReadiness() {
        var p = join(UUID.randomUUID());
        doThrow(new IllegalStateException()).when(p).sendResourcePacks(any(ResourcePackRequest.class));
        report(p, PanelPack.ID, SUCCESSFULLY_LOADED);
        report(p, a.id, SUCCESSFULLY_LOADED);
        assertThat(images.available(p, first)).isNull();
        assertThat(panels.ready(p)).isTrue();
        assertThat(warnings).anyMatch(w -> w.contains(a.key) && w.contains("Cannot send"));
        var next = join(UUID.randomUUID());
        when(server.isResourcePackRequired()).thenReturn(true);
        report(next, PanelPack.ID, SUCCESSFULLY_LOADED);
        verify(next, never()).sendResourcePacks(any(ResourcePackRequest.class));
    }

    @Test void rendersOnlyThisOwnersLoadedImagesAndKeepsActionsAndBackgroundSeparate() {
        var p = loaded();
        report(p, a.id, SUCCESSFULLY_LOADED);
        var fonts = LayoutFonts.INSTANCE;
        var scope = BuildScope.of(Theme.LIGHT, 288, Locale.ENGLISH, fonts, text -> Component.text("Harbor"));
        var json = GsonComponentSerializer.gson();
        for (var mode : Layout.Appearance.values()) {
            var page = Layout.<String>builder(Text.plain("Harbor")).appearance(mode).backgroundImage("bay")
                    .root(Node.column(4, Node.image("badge", 20, 10, Text.plain("Badge")),
                            Controls.button(Text.plain("Go"), "go"))).build();
            var drawing = Drawing.layout(page, scope.locale(), fonts, scope.resolve());
            var hits = LayoutHits.of(drawing, 18, null);
            var renderer = new LayoutRenderer(fonts, LayoutSprites.INSTANCE, panels.imageFrame(p, first));
            var rendered = renderer.compile(page, drawing, hits, scope, Component.text("Leave"), warnings::add);
            assertThat(json.serialize(rendered.title())).contains(a.namespace + ".background.bay.0").doesNotContain(b.namespace);
            assertThat(json.serialize(rendered.body())).contains(a.namespace + ".badge.", hits.tokens().get(0))
                    .doesNotContain(".background.", b.namespace);
            var other = new LayoutRenderer(fonts, LayoutSprites.INSTANCE, panels.imageFrame(p, second))
                    .compile(page, drawing, hits, scope, Component.text("Leave"), warnings::add);
            assertThat(json.serialize(other.body())).contains(hits.tokens().get(0)).doesNotContain(a.namespace, b.namespace);
            assertThat(json.serialize(other.title())).doesNotContain(a.namespace, b.namespace);
        }
    }

    @Test void transparentImagesEmitNoTranslationKeys() throws Exception {
        var blank = new BufferedImage(20, 10, BufferedImage.TYPE_INT_ARGB);
        ImageIO.write(blank, "png", dir.resolve("dialog-images/blank.png").toFile());
        ImageIO.write(blank, "png", dir.resolve("dialog-images/background/blank.png").toFile());
        var owner = new Object();
        var entry = register(owner, "plugin:Blank");
        var p = loaded();
        report(p, entry.id, SUCCESSFULLY_LOADED);
        var frame = panels.imageFrame(p, owner);
        assertThat(frame.image("blank", new Rect(0, 0, 20, 10), 0).glyph()).isEqualTo(Component.empty());
        assertThat(frame.background("blank").glyph()).isEqualTo(Component.empty());
        assertThat(frame.image("badge", new Rect(0, 0, 20, 10), 0).glyph()).isNotEqualTo(Component.empty());
        assertThat(warnings).isEmpty();
    }

    @Test void allOffsetsExactDimensionsAndPageBudget() {
        var p = loaded();
        report(p, a.id, SUCCESSFULLY_LOADED);
        var frame = panels.imageFrame(p, first);
        assertThat(frame.image("badge", new Rect(0, 0, 19, 10), 0)).isNull();
        assertThat(frame.image("background/bay", new Rect(0, 0, 20, 10), 0)).isNull();
        for (int i = 0; i < 128; i++) {
            var tile = frame.image("badge", new Rect(268, i%9, 20, 10), i%9);
            var glyph = (net.kyori.adventure.text.TranslatableComponent) tile.glyph();
            assertThat(glyph.key()).isEqualTo(a.namespace + ".badge." + i%9);
            assertThat(glyph.fallback()).isEmpty();
            assertThat(tile.glyph().font().asString()).isEqualTo(a.namespace + ":images");
        }
        assertThat(frame.background("bay")).isNull();
        assertThat(panels.imageFrame(p, first).background("bay").width()).isEqualTo(20);
        assertThat(warnings).anyMatch(w -> w.contains(a.key) && w.contains("128"));
    }
    @Test void controlsWaitForImagesAndPauseAfterThreeFailedDownloads() throws Exception {
        panels.controls.plugin = mock(org.bukkit.plugin.Plugin.class);
        for (int i = 0; i < 4; i++) {
            var player = loaded();
            report(player, a.id, SUCCESSFULLY_LOADED);
            verify(player, never()).addResourcePack(eq(ControlDelivery.ID), anyString(), any(), isNull(), eq(false));
            report(player, b.id, SUCCESSFULLY_LOADED);
            verify(player, times(i < 3 ? 1 : 0)).addResourcePack(eq(ControlDelivery.ID), anyString(), any(), isNull(), eq(false));
            report(player, ControlDelivery.ID, FAILED_DOWNLOAD);
            assertThat(images.available(player, first)).isSameAs(a);
        }
    }
    @Test void missingImageStatusStillOffersControlsAfterEntityRetirement() {
        panels.controls.plugin = mock(org.bukkit.plugin.Plugin.class);
        var global = mock(io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler.class);
        when(server.getGlobalRegionScheduler()).thenReturn(global);
        var player = loaded();
        var retired = ArgumentCaptor.forClass(Runnable.class);
        verify(player.getScheduler()).runDelayed(eq(panels.controls.plugin), any(), retired.capture(), eq(1200L));
        when(player.isDead()).thenReturn(true);
        if (retired.getValue() != null) retired.getValue().run();
        var fallback = ArgumentCaptor.forClass(Runnable.class);
        verify(global).execute(eq(panels.controls.plugin), fallback.capture());
        verify(player, never()).addResourcePack(eq(ControlDelivery.ID), anyString(), any(), isNull(), eq(false));
        fallback.getValue().run();
        verify(player).addResourcePack(eq(ControlDelivery.ID), anyString(), any(), isNull(), eq(false));
    }

    @Test void missingImageStatusEventuallyOffersControlsAndRecoversDiscardedImages() {
        panels.controls.plugin = mock(org.bukkit.plugin.Plugin.class);
        var player = loaded();
        ArgumentCaptor<java.util.function.Consumer<io.papermc.paper.threadedregions.scheduler.ScheduledTask>> task = ArgumentCaptor.captor();
        verify(player.getScheduler()).runDelayed(eq(panels.controls.plugin), task.capture(), any(), eq(1200L));
        task.getValue().accept(null);
        verify(player).addResourcePack(eq(ControlDelivery.ID), anyString(), any(), isNull(), eq(false));
        report(player, a.id, DISCARDED);
        report(player, ControlDelivery.ID, FAILED_DOWNLOAD);
        report(player, b.id, DISCARDED);
        assertThat(batch(player, 2)).containsExactly(a.id, b.id);
    }
}
