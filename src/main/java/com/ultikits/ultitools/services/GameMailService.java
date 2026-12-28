package com.ultikits.ultitools.services;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import com.ultikits.ultitools.interfaces.BaseService;

/**
 * Game mail service interface for in-game mail system.
 * As of 7.15.0, the shared service injected into modules and connected external plugins looks up
 * the current provider in Bukkit's {@link org.bukkit.plugin.ServicesManager} on each call.
 * Without a provider, {@link #isAvailable()} returns false. To share mail, register your implementation
 * under {@code GameMailService.class} and unregister the same instance on unload. A local
 * {@code @Service} alone is visible only inside its own container.
 *
 * @author wisdomme
 * @version 1.0.0
 */
public interface GameMailService extends BaseService {

    /**
     * Send a simple text mail.
     *
     * @param senderUuid sender's UUID (can be null for system mail)
     * @param senderName sender's name
     * @param receiverName receiver's name
     * @param subject mail subject
     * @param content mail content
     * @return true if sent successfully
     */
    boolean sendMail(UUID senderUuid, String senderName, String receiverName, String subject, String content);

    /**
     * Send a mail with attachments.
     *
     * @param senderUuid sender's UUID (can be null for system mail)
     * @param senderName sender's name
     * @param receiverName receiver's name
     * @param subject mail subject
     * @param content mail content
     * @param items attached items
     * @return true if sent successfully
     */
    boolean sendMail(UUID senderUuid, String senderName, String receiverName, String subject, String content, ItemStack[] items);

    /**
     * Send a system notification mail.
     *
     * @param receiverName receiver's name
     * @param subject mail subject
     * @param content mail content
     * @return true if sent successfully
     */
    boolean sendSystemMail(String receiverName, String subject, String content);

    /**
     * Sends a mail to the player with this UUID and says why if it was not accepted. Call it on the
     * server thread, like the methods that take a name. It does not wait for the network to find the
     * receiver.
     *
     * <p>Mail services written before 7.10.0 only know receivers by name. For them this default method
     * takes the player's name from the server's profile cache and calls {@link #sendMail(UUID, String,
     * String, String, String, ItemStack[])}, or the overload without items if there are none. It does so
     * only while that name also leads back to this UUID, so mail does not go to another player the server
     * knows under the name. In any other case it returns {@link MailResult#UNKNOWN_RECEIVER}. The cache
     * does not learn about a rename until a player with the old or new name joins or is looked up. Until
     * then the mail goes to the old name. A {@code false} from the mail service is reported as
     * {@link MailResult#REFUSED}.
     *
     * <p>Mail service authors should override this method, store the mail under the UUID and return the
     * actual reason. If you cannot tell whether the mail was stored, throw an exception instead of
     * returning a result, because callers give items back for every result except {@link MailResult#SENT}.
     *
     * @param senderUuid   sender's UUID, or {@code null} for system mail
     * @param senderName   sender's name
     * @param receiverUuid receiver's UUID
     * @param subject      mail subject
     * @param content      mail content
     * @param items        attached items, if any
     * @return what happened to the mail
     * @throws NullPointerException if {@code receiverUuid} is {@code null}
     * @since 7.10.0
     */
    default MailResult sendMailTo(@Nullable UUID senderUuid, String senderName, UUID receiverUuid,
                                  String subject, String content, ItemStack... items) {
        return sendByName(receiverUuid, name -> items == null || items.length == 0
                ? sendMail(senderUuid, senderName, name, subject, content)
                : sendMail(senderUuid, senderName, name, subject, content, items));
    }

    /**
     * Sends a system notification mail to the player with this UUID and says why if it was not
     * accepted. The rules of {@link #sendMailTo} apply; for mail services that only know names it calls
     * {@link #sendSystemMail(String, String, String)}.
     *
     * @param receiverUuid receiver's UUID
     * @param subject      mail subject
     * @param content      mail content
     * @return what happened to the mail
     * @throws NullPointerException if {@code receiverUuid} is {@code null}
     * @since 7.10.0
     */
    default MailResult sendSystemMailTo(UUID receiverUuid, String subject, String content) {
        return sendByName(receiverUuid, name -> sendSystemMail(name, subject, content));
    }

    private MailResult sendByName(UUID receiverUuid, Predicate<String> send) {
        Objects.requireNonNull(receiverUuid, "receiverUuid");
        if (!isAvailable()) return MailResult.UNAVAILABLE;
        // With a UUID, completeFromCache only fills in a cached name. Neither call here uses the network.
        var profile = Bukkit.createProfile(receiverUuid);
        profile.completeFromCache();
        String name = profile.getName();
        if (name == null) return MailResult.UNKNOWN_RECEIVER;
        var owner = Bukkit.getOfflinePlayerIfCached(name);
        if (owner == null || !owner.getUniqueId().equals(receiverUuid)) return MailResult.UNKNOWN_RECEIVER;
        return send.test(name) ? MailResult.SENT : MailResult.REFUSED;
    }

    /**
     * Get unread mail count for a player.
     *
     * @param playerUuid player's UUID
     * @return unread mail count
     */
    int getUnreadCount(UUID playerUuid);

    /**
     * Check if the mail service is available and functional.
     *
     * @return true if available
     */
    boolean isAvailable();

    /**
     * Notify a player about new mail.
     *
     * @param player the player to notify
     */
    void notifyNewMail(Player player);
}
