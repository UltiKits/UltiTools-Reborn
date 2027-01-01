package com.ultikits.ultitools.commands;

import static com.ultikits.ultitools.commands.CoreCommandKeys.UL_OWED_CONFIRM_REDELIVER;
import static com.ultikits.ultitools.commands.CoreCommandKeys.UL_OWED_CONFIRM_VOID;
import static com.ultikits.ultitools.commands.CoreCommandKeys.UL_OWED_ENTRY;
import static com.ultikits.ultitools.commands.CoreCommandKeys.UL_OWED_FAILED;
import static com.ultikits.ultitools.commands.CoreCommandKeys.UL_OWED_NEXT;
import static com.ultikits.ultitools.commands.CoreCommandKeys.UL_OWED_NONE;
import static com.ultikits.ultitools.commands.CoreCommandKeys.UL_OWED_REDELIVERED;
import static com.ultikits.ultitools.commands.CoreCommandKeys.UL_OWED_RUNNING;
import static com.ultikits.ultitools.commands.CoreCommandKeys.UL_OWED_SUBMITTED;
import static com.ultikits.ultitools.commands.CoreCommandKeys.UL_OWED_UNCHANGED;
import static com.ultikits.ultitools.commands.CoreCommandKeys.UL_OWED_UNCONFIRMED;
import static com.ultikits.ultitools.commands.CoreCommandKeys.UL_OWED_VOIDED;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.exceptions.CommitOutcomeUnknownException;
import com.ultikits.ultitools.manager.OwedItemManager;
import com.ultikits.ultitools.manager.OwedItemManager.Unfinished;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** {@code /ul owed}: lists deliveries with an unknown result and applies the administrator's decision. */
final class OwedItemsAdmin {
    static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss z");

    /** For tab completion, which cannot wait for the database. */
    private volatile List<String> listed = List.of();

    List<String> listed() { return listed; }

    void list(CommandSender requester) {
        CommandSender sender = recipient(requester);
        reply(sender, manager().unfinished(), all -> {
            listed = all.stream().map(Unfinished::id).toList();
            all.forEach(entry -> show(sender, entry));
            send(sender, all.isEmpty() ? UL_OWED_NONE : UL_OWED_NEXT);
        });
    }

    /** Shows the record and the command that confirms the decision about exactly this attempt. */
    void ask(CommandSender requester, String id, boolean redeliver) {
        CommandSender sender = recipient(requester);
        reply(sender, manager().unfinished(), all -> all.stream().filter(entry -> entry.id().equals(id)).findFirst()
                .ifPresentOrElse(entry -> {
                    show(sender, entry);
                    if (!entry.running()) {
                        send(sender, redeliver ? UL_OWED_CONFIRM_REDELIVER : UL_OWED_CONFIRM_VOID,
                                Arg.string("server", entry.server()), Arg.string("id", id), Arg.string("code", entry.code()));
                    }
                }, () -> send(sender, UL_OWED_UNCHANGED, Arg.string("id", id))));
    }

    void decide(CommandSender requester, String id, String code, boolean redeliver) {
        CommandSender sender = recipient(requester);
        reply(sender, manager().resolve(id, code, redeliver, requester.getName()), changed -> {
            MessageKey decided = redeliver ? UL_OWED_REDELIVERED : UL_OWED_VOIDED;
            send(sender, changed ? decided : UL_OWED_UNCHANGED, Arg.string("id", id));
        });
    }

    private static void show(CommandSender sender, Unfinished entry) {
        String name = Bukkit.getOfflinePlayer(entry.player()).getName();
        send(sender, UL_OWED_ENTRY, Arg.string("id", entry.id()),
                Arg.string("player", name == null ? entry.player().toString() : name + " (" + entry.player() + ")"),
                Arg.string("items", entry.items()), Arg.string("owner", entry.owner()), Arg.string("reason", entry.reason()),
                Arg.string("server", entry.server()),
                Arg.string("started", TIME.format(entry.started().atZone(ZoneId.systemDefault()))));
        if (entry.running()) { send(sender, UL_OWED_RUNNING); }
    }

    /** RCON and the panel close their reply when the command returns, before the result is known. */
    static CommandSender recipient(CommandSender requester) {
        CommandSender console = Bukkit.getConsoleSender();
        if (requester instanceof Player || requester == console) { return requester; }
        send(requester, UL_OWED_SUBMITTED);
        return console;
    }

    private static <T> void reply(CommandSender sender, CompletionStage<T> stage, Consumer<T> onSuccess) {
        stage.thenAccept(onSuccess).whenComplete((ignored, failure) -> {
            if (failure != null) { send(sender, problem(failure)); }
        });
    }

    /** Logs why the records could not be read or changed, and answers what to tell the operator. */
    static MessageKey problem(Throwable failure) {
        if (failure.getCause() instanceof CommitOutcomeUnknownException) { return UL_OWED_UNCONFIRMED; } // Already logged with the decision.
        Bukkit.getLogger().log(Level.WARNING, "[UltiTools-API] /ul owed failed", failure);
        return UL_OWED_FAILED;
    }

    private static void send(CommandSender sender, MessageKey key, Arg... arguments) {
        CommandRuntime.messages().send(sender, key, arguments);
    }

    static OwedItemManager manager() {
        return UltiTools.getInstance().getPluginManager().getOwedItems();
    }
}
