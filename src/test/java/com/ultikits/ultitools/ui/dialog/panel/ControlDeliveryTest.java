package com.ultikits.ultitools.ui.dialog.panel;

import java.nio.file.*;
import java.util.*;
import org.bukkit.Server;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ControlDeliveryTest {
    @Test void unknownPackWarningsAreBoundedAcrossReconnectsAndReloads() {
        var delivery = new ControlDelivery(new java.util.concurrent.atomic.AtomicBoolean());
        delivery.plugin = mock(Plugin.class);
        var warnings = new ArrayList<String>();
        var registry = new ImageRegistry();
        for (int i = 0; i < 10; i++) {
            var player = mock(Player.class);
            when(player.getServer()).thenReturn(mock(Server.class));
            var event = mock(PlayerResourcePackStatusEvent.class);
            when(event.getPlayer()).thenReturn(player);
            delivery.reload(new YamlConfiguration(), "7.15.0", warnings::add);
            for (int j = 0; j < 50; j++) {
                when(event.getID()).thenReturn(UUID.randomUUID());
                delivery.status(event, registry);
                delivery.offer(player, warnings::add);
            }
            verify(player, never()).addResourcePack(any(), anyString(), any(), isNull(String.class), anyBoolean());
            delivery.quit(player);
        }
        assertEquals(1, warnings.size());
    }

    @Test void fixedOverlayFitsAlongsideMainPack() throws Exception {
        var pack = ControlDelivery.pack();
        assertEquals("f9aa8e3216f3b834446e26b261f583e342a8ccb2",pack.sha1());
        assertArrayEquals(pack.bytes(), ControlDelivery.pack().bytes());
        assertArrayEquals(pack.bytes(), Files.readAllBytes(Path.of("target/ultitools-dialog-controls-1.zip")));
        // Keep about 5% headroom, well below the combined 5 MB limit.
        assertTrue(pack.bytes().length + PanelPack.generate().bytes().length <= 2_210_000);
    }

    @Test void unknownPackWarnsOnceUnlessAdministratorConfirmsCompatibility() {
        var delivery = new ControlDelivery(new java.util.concurrent.atomic.AtomicBoolean());
        delivery.plugin = mock(Plugin.class);
        var player = mock(Player.class);
        when(player.getServer()).thenReturn(mock(Server.class));
        var event = mock(PlayerResourcePackStatusEvent.class);
        var id = UUID.randomUUID();
        when(event.getPlayer()).thenReturn(player);
        when(event.getID()).thenReturn(id);
        delivery.status(event,new ImageRegistry());
        var config = new YamlConfiguration();
        var warnings = new ArrayList<String>();
        for (String mode : List.of("auto","auto","off")) {
            config.set("dialog-panel.controls",mode);
            delivery.reload(config, "7.15.0", warnings::add);
            delivery.offer(player,warnings::add);
        }
        assertEquals(1,warnings.size());
        for (String s : List.of(id.toString(),"assets/minecraft/shaders/core/","text","position_tex_color","gui","overlay","'on'"))
            assertTrue(warnings.getFirst().contains(s));
        verify(player,never()).addResourcePack(any(),anyString(),any(),isNull(String.class),anyBoolean());
        config.set("dialog-panel.controls","on");
        config.set("dialog-panel.controls-url","");
        delivery.reload(config, "7.15.0", warnings::add);
        delivery.offer(player,warnings::add);
        verify(player).addResourcePack(eq(ControlDelivery.ID),eq(ControlDelivery.URL),any(),isNull(String.class),eq(false));
        assertFalse(delivery.ready(player));
        when(event.getID()).thenReturn(ControlDelivery.ID);
        when(event.getStatus()).thenReturn(PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED);
        delivery.status(event,new ImageRegistry());
        assertTrue(delivery.ready(player));
        when(event.getStatus()).thenReturn(PlayerResourcePackStatusEvent.Status.DISCARDED);
        delivery.status(event,new ImageRegistry());
        assertFalse(delivery.ready(player));
    }
    @Test void mergedSkipsDeliveryEvenOnRequiredServersAndOffDisablesIt() throws Exception {
        var config = new YamlConfiguration();
        var delivery = new ControlDelivery();
        delivery.plugin = mock(Plugin.class);
        var player = mock(Player.class);
        when(player.getServer()).thenReturn(mock(Server.class));
        when(player.getServer().isResourcePackRequired()).thenReturn(true);
        var warnings = new ArrayList<String>();
        for (String value : List.of("merged", "off", "\"off\"")) {
            config.loadFromString("dialog-panel:\n  controls: " + value + "\n  controls-url: invalid");
            delivery.reload(config, "7.15.0-SNAPSHOT", warnings::add);
            delivery.offer(player, warnings::add);
            assertEquals(value.equals("merged"), delivery.ready(player));
        }
        verify(player, never()).addResourcePack(any(), anyString(), any(), isNull(String.class), anyBoolean());
        assertTrue(warnings.isEmpty());
    }

    @Test void quotedAndUnquotedOnUseDefaultUrlEvenWithAnotherPack() throws Exception {
        for (String value : List.of("on", "\"on\"")) {
            var delivery = new ControlDelivery();
            delivery.plugin = mock(Plugin.class);
            var player = mock(Player.class);
            when(player.getServer()).thenReturn(mock(Server.class));
            var event = mock(PlayerResourcePackStatusEvent.class);
            when(event.getPlayer()).thenReturn(player);
            when(event.getID()).thenReturn(UUID.randomUUID());
            delivery.status(event, new ImageRegistry());
            var config = new YamlConfiguration();
            config.loadFromString("dialog-panel:\n  controls: " + value + "\n  controls-url: \"\"");
            delivery.reload(config, "7.15.0", message -> fail(message));
            delivery.offer(player, message -> fail(message));
            verify(player).addResourcePack(eq(ControlDelivery.ID), eq(ControlDelivery.URL), any(), isNull(String.class), eq(false));
        }
    }

    @Test void snapshotNeedsMirrorAndInvalidSettingsWarnWithoutEchoingUrl() {
        var config = new YamlConfiguration();
        var warnings = new ArrayList<String>();
        var delivery = new ControlDelivery(new java.util.concurrent.atomic.AtomicBoolean());
        delivery.plugin = mock(Plugin.class);
        var player = mock(Player.class);
        when(player.getServer()).thenReturn(mock(Server.class));
        config.set("dialog-panel.controls-url", ControlDelivery.URL);
        delivery.reload(config, "7.15.0-SNAPSHOT", warnings::add);
        delivery.offer(player, warnings::add);
        verify(player, never()).addResourcePack(any(), anyString(), any(), isNull(String.class), anyBoolean());
        config.set("dialog-panel.controls", "atuo");
        config.set("dialog-panel.controls-url", "bad address");
        delivery.reload(config, "7.15.0-SNAPSHOT", warnings::add);
        assertEquals(1, warnings.size());
        assertFalse(warnings.toString().contains("bad address"));
        config.set("dialog-panel.controls", "auto");
        config.set("dialog-panel.controls-url", "https://example.org/controls.zip");
        delivery.reload(config, "7.15.0-SNAPSHOT", warnings::add);
        delivery.offer(player, warnings::add);
        verify(player).addResourcePack(eq(ControlDelivery.ID), eq("https://example.org/controls.zip"), any(), isNull(String.class), eq(false));
    }
}
