package com.ultikits.testfixtures.offlineplayers;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import com.ultikits.ultitools.services.GameMailService;

/** A mail service as a third party wrote it before 7.10.0: it implements only the methods that take a name. */
public class NameOnlyMailService implements GameMailService {
    private final List<String> stored = new ArrayList<>();
    private boolean accepting = true;

    public List<String> stored() {
        return stored;
    }

    public void refuseEverything() {
        accepting = false;
    }

    private boolean store(String mail) {
        if (accepting) stored.add(mail);
        return accepting;
    }

    @Override
    public boolean sendMail(UUID senderUuid, String senderName, String receiverName, String subject, String content) {
        return store(senderName + " > " + receiverName + ": " + subject + "/" + content);
    }

    @Override
    public boolean sendMail(UUID senderUuid, String senderName, String receiverName, String subject, String content,
                            ItemStack[] items) {
        return store(senderName + " > " + receiverName + ": " + subject + "/" + content + " +" + items.length);
    }

    @Override
    public boolean sendSystemMail(String receiverName, String subject, String content) {
        return store("system > " + receiverName + ": " + subject + "/" + content);
    }

    @Override public int getUnreadCount(UUID playerUuid) { return stored.size(); }
    @Override public boolean isAvailable() { return true; }
    @Override public void notifyNewMail(Player player) { /* This fixture sends no notices. */ }
    @Override public String getName() { return "NameOnlyMailService"; }
    @Override public String getAuthor() { return "third party"; }
    @Override public int getVersion() { return 1; }
}
