package com.ultikits.ultitools.commands;

import com.ultikits.ultitools.abstracts.command.CommandKeys;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.utils.UpmKeys;
import java.time.Duration;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;

/**
 * Chat texts that open an administration page. A click runs no command, so nothing but the text leads to the page, and
 * it only opens the page. Operator status is checked at every click.
 */
@ApiStatus.Internal
public final class PageLinks {
    /** The page that a notice opens. */
    public enum Target { UPDATES, PENDING, LAST_START }

    /** An operator can come back to a notice long after joining. */
    private static final Duration NOTICE_LIFETIME = Duration.ofDays(365);
    private static final Duration BUTTON_LIFETIME = Duration.ofDays(1);
    /** The server keeps every link until it expires, so all notices of one kind share one. */
    private static final ClickEvent<?> UPDATES = link(new ModuleChangesPage.OpenUpdates(1), NOTICE_LIFETIME);
    private static final ClickEvent<?> PENDING = link(new ModuleChangesPage.OpenPending(1), NOTICE_LIFETIME);
    private static final ClickEvent<?> LAST_START = link(new ModuleChangesPage.OpenPending(ModuleChangesPage.LAST_START), NOTICE_LIFETIME);

    private static volatile ModuleMarketPage market;

    private PageLinks() {
    }

    static void use(ModuleMarketPage current) {
        market = current;
    }

    /** Sends a notice that opens a page wherever the player clicks it. */
    public static void send(Messages messages, Player player, Target target, Text notice) {
        player.sendMessage(text(messages, player, notice, ChangesKeys.OPEN_PAGE, switch (target) {
            case UPDATES -> UPDATES;
            case PENDING -> PENDING;
            case LAST_START -> LAST_START;
        }));
    }

    /** A button that asks whether to uninstall a loaded module. */
    static Component uninstall(Audience viewer, String module) {
        return text(CommandRuntime.messages(), viewer, Text.of(UpmKeys.LIST_ENTRY_UNINSTALL_BUTTON), UpmKeys.LIST_ENTRY_UNINSTALL_HOVER,
                link(new ModuleChangesPage.OpenUninstall(module), BUTTON_LIFETIME));
    }

    static Component text(Messages messages, Audience viewer, Text text, MessageKey hover, ClickEvent<?> click) {
        return messages.render(text, viewer).hoverEvent(messages.render(Text.of(hover), viewer)).clickEvent(click);
    }

    private static ClickEvent<?> link(ModuleChangesPage.Action page, Duration lifetime) {
        return ClickEvent.callback(viewer -> open(viewer, page), ClickCallback.Options.builder()
                .uses(ClickCallback.UNLIMITED_USES).lifetime(lifetime).build());
    }

    private static void open(Audience viewer, ModuleChangesPage.Action page) {
        if (!(viewer instanceof Player player) || AdminPages.stopped()) {
            return;
        }
        if (player.isOp()) {
            market.open(player, page);
        } else {
            CommandRuntime.messages().send(player, CommandKeys.OP_REQUIRED);
        }
    }
}
