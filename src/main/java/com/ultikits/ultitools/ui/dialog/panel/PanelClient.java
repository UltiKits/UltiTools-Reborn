package com.ultikits.ultitools.ui.dialog.panel;

import java.util.UUID;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** Known Java clients only. A translating proxy can hide the original protocol from the backend. */
final class PanelClient {
    private static final int JAVA_26_3 = 777;

    private PanelClient() {}

    static boolean supported(Player player) {
        try {
            UUID id = player.getUniqueId();
            if (id.getMostSignificantBits() == 0 || "Geyser".equals(player.getClientBrandName())) return false;
            Plugin via = player.getServer().getPluginManager().getPlugin("ViaVersion");
            if (via == null) return player.getProtocolVersion() == JAVA_26_3;
            return via.isEnabled() && protocol(via.getClass().getClassLoader(), id) == JAVA_26_3;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return false;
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
