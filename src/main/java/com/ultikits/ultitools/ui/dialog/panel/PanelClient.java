package com.ultikits.ultitools.ui.dialog.panel;

import java.util.Set;
import java.util.UUID;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** Known Java clients only. A translating proxy can hide the original protocol from the backend. */
final class PanelClient {
    /** 26.3, 26.4 and 26.4.1. {@link ControlDelivery} needs a shader set for each resource pack format. */
    private static final Set<Integer> PROTOCOLS = Set.of(777, 778, 779);

    /** From 26.4 on, a client does not draw a widget that is completely outside the scroll area. */
    private static final int SKIPS_HIDDEN_WIDGETS = 778;

    private PanelClient() {}

    static boolean supported(Player player) { return PROTOCOLS.contains(protocol(player)); }

    static boolean skipsHiddenWidgets(Player player) { return protocol(player) >= SKIPS_HIDDEN_WIDGETS; }

    /** The protocol of the player's own client, or -1 if it is unknown or not a Java client. */
    private static int protocol(Player player) {
        try {
            UUID id = player.getUniqueId();
            if (id.getMostSignificantBits() == 0 || "Geyser".equals(player.getClientBrandName())) return -1;
            Plugin via = player.getServer().getPluginManager().getPlugin("ViaVersion");
            if (via == null) return player.getProtocolVersion();
            return via.isEnabled() ? protocol(via.getClass().getClassLoader(), id) : -1;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return -1;
        }
    }

    // Only consult the optional plugin's public API. Never substitute the translated handshake on failure.
    private static int protocol(ClassLoader loader, UUID id) throws ReflectiveOperationException {
        String prefix = "com.viaversion.viaversion.api.";
        Object api = loader.loadClass(prefix + "Via").getMethod("getAPI").invoke(null);
        var lookup = loader.loadClass(prefix + "ViaAPI").getMethod("getPlayerProtocolVersion", UUID.class);
        var version = loader.loadClass(prefix + "protocol.version.ProtocolVersion");
        return (int) version.getMethod("getVersion").invoke(lookup.invoke(api, id));
    }
}
