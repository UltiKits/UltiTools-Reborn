package com.ultikits.ultitools.text;

import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import me.clip.placeholderapi.PlaceholderAPI;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

/**
 * Replaces PlaceholderAPI placeholders, such as {@code %player_name%}, when that plugin is installed.
 * Module authors and external plugin developers can call it without declaring a dependency on
 * PlaceholderAPI. An external plugin needs {@code depend: [UltiTools]}, but no connection.
 *
 * <p><b>The result is untrusted.</b> Expansions often return text that players choose, such as a nickname.
 * Never pass the result to a MiniMessage parser or join it into a message template. Insert it as a value:
 * <pre>{@code
 * String rank = PlaceholderApiText.resolve(player, "%vault_rank%");
 * messages.sendPath(player, "profile.rank", Arg.string("rank", rank));
 *
 * // Keeps '&' color codes. Use legacySection() for an expansion that returns section signs.
 * Component colored = LegacyComponentSerializer.legacyAmpersand().deserialize(rank);
 * messages.sendPath(player, "profile.rank", Arg.component("rank", colored));
 * }</pre>
 *
 * <p>For a MiniMessage string in which an operator chooses the placeholders, let them write
 * {@code <papi:player_name>} and resolve each tag to plain text:
 * <pre>{@code
 * TagResolver papi = TagResolver.resolver("papi", (arguments, context) ->
 *         Tag.selfClosingInserting(Component.text(PlaceholderApiText.resolve(player,
 *                 "%" + arguments.popOr("placeholder name").value() + "%"))));
 * Component line = MiniMessage.miniMessage().deserialize(operatorText, papi);
 * }</pre>
 *
 * @since 7.10.0
 */
public final class PlaceholderApiText {
    /** Server thread only. Limits the log when a repeating task keeps meeting the same broken expansion. */
    static long quietUntil = System.nanoTime();

    private PlaceholderApiText() {
    }

    /**
     * Returns {@code text} with each {@code %identifier_parameters%} placeholder replaced for {@code viewer}.
     *
     * <p>The text comes back unchanged if PlaceholderAPI is missing or disabled. A placeholder that no
     * expansion answers stays as written. Placeholders inside a result are not replaced again.
     * PlaceholderAPI loads the expansions in its own folder only after every plugin is enabled, so do not
     * resolve and keep a text while your module or plugin is still starting.
     *
     * <p>If an expansion throws, or the installed PlaceholderAPI is incompatible, the whole text comes back
     * unchanged and a warning with the stack trace is logged, at most once a minute for the server.
     *
     * @param viewer the player the values are for; may be offline. Without an online player, many expansions
     *               return empty text and others leave their placeholder as written
     * @param text   text that you or the server operator wrote. Never pass text typed by a player, who
     *               could then read any placeholder on the server
     * @return the text with raw placeholder values, untrusted as described above
     * @throws IllegalStateException if called off the server thread, whether or not PlaceholderAPI is
     *                               installed. PlaceholderAPI runs expansions on the calling thread, and
     *                               they may read Bukkit state. From an asynchronous task or event, move
     *                               the call to the server thread first
     */
    public static String resolve(@Nullable OfflinePlayer viewer, String text) {
        Objects.requireNonNull(text, "text");
        if (!Bukkit.isPrimaryThread()) {
            throw new IllegalStateException("PlaceholderApiText.resolve must be called on the server thread, not on "
                    + Thread.currentThread().getName());
        }
        Plugin placeholderApi = Bukkit.getPluginManager().getPlugin("PlaceholderAPI");
        if (placeholderApi == null || !placeholderApi.isEnabled()) {
            return text;
        }
        try {
            return PlaceholderAPI.setPlaceholders(viewer, text);
        } catch (Exception | LinkageError failure) {
            report(text, failure);
            return text;
        }
    }

    private static void report(String text, Throwable failure) {
        long now = System.nanoTime();
        if (now - quietUntil < 0) {
            return;
        }
        quietUntil = now + TimeUnit.MINUTES.toNanos(1);
        Bukkit.getLogger().log(Level.WARNING, "[UltiTools-API] Could not resolve the PlaceholderAPI placeholders in \""
                + text + "\"; the text is shown unchanged. The stack trace names the expansion at fault. "
                + "Further failures are not logged for one minute.", failure);
    }
}
