package com.ultikits.testfixtures.offlineplayers;

import java.util.ArrayList;
import java.util.List;

import org.bukkit.OfflinePlayer;

import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.services.GameMailService;
import com.ultikits.ultitools.services.MailResult;
import com.ultikits.ultitools.services.PlayerLookup;

/**
 * Gives a player named in chat or a command a gift by mail, as a third party writes it with only the
 * published API. A module gets the services by constructor injection; a connected external plugin can
 * pass {@code getBeanRegistry(this).getBean(...)}.
 */
public class WelcomeGifts {
    private final PlayerLookup players;
    private final GameMailService mail;
    private final Scheduler scheduler;
    private final List<String> replies = new ArrayList<>();

    public WelcomeGifts(PlayerLookup players, GameMailService mail, Scheduler scheduler) {
        this.players = players;
        this.mail = mail;
        this.scheduler = scheduler;
    }

    public void give(String name) {
        players.find(name).thenAcceptAsync(
                found -> found.ifPresentOrElse(this::send, () -> replies.add("nobody is called " + name)),
                scheduler.global());
    }

    private void send(OfflinePlayer player) {
        MailResult result = mail.sendMailTo(null, "Harbour", player.getUniqueId(), "Welcome", "A gift for you");
        replies.add(switch (result) {
            case SENT -> "sent";
            case UNAVAILABLE -> "mail is off";
            case UNKNOWN_RECEIVER -> "no mailbox";
            default -> "not accepted";
        });
    }

    public List<String> replies() {
        return replies;
    }
}
