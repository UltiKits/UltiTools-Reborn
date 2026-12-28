package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.services.GameMailService;
import com.ultikits.ultitools.services.MailResult;
import com.ultikits.ultitools.services.impl.NoOpGameMailService;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** A consumer can outlive the provider, so never retain it between calls. */
final class RegisteredGameMailService implements GameMailService {
    private final GameMailService fallback = new NoOpGameMailService();

    private GameMailService provider() {
        GameMailService service = Bukkit.getServicesManager().load(GameMailService.class);
        return service == null || service instanceof RegisteredGameMailService ? fallback : service;
    }

    @Override public String getName() { return provider().getName(); }
    @Override public String getResourceFolderName() { return provider().getResourceFolderName(); }
    @Override public String getAuthor() { return provider().getAuthor(); }
    @Override public int getVersion() { return provider().getVersion(); }
    @Override public boolean isAvailable() { return provider().isAvailable(); }
    @Override public int getUnreadCount(UUID player) { return provider().getUnreadCount(player); }
    @Override public void notifyNewMail(Player player) { provider().notifyNewMail(player); }

    @Override
    public boolean sendMail(UUID sender, String name, String receiver, String subject, String content) {
        return provider().sendMail(sender, name, receiver, subject, content);
    }

    @Override
    public boolean sendMail(UUID sender, String name, String receiver, String subject, String content, ItemStack[] items) {
        return provider().sendMail(sender, name, receiver, subject, content, items);
    }

    @Override
    public boolean sendSystemMail(String receiver, String subject, String content) {
        return provider().sendSystemMail(receiver, subject, content);
    }

    @Override
    public MailResult sendMailTo(UUID sender, String name, UUID receiver, String subject, String content,
                                 ItemStack... items) {
        return provider().sendMailTo(sender, name, receiver, subject, content, items);
    }

    @Override
    public MailResult sendSystemMailTo(UUID receiver, String subject, String content) {
        return provider().sendSystemMailTo(receiver, subject, content);
    }
}
