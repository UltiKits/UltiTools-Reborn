package com.ultikits.ultitools.listeners;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.commands.PageLinks;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.utils.ModuleFileTransactions;
import com.ultikits.ultitools.utils.ModuleFileTransactions.StartOutcome;
import com.ultikits.ultitools.utils.PendingChanges;
import com.ultikits.ultitools.utils.UpmKeys;

/** Reminds operators at join time, without pushing more messages to already online players. */
@ApiStatus.Internal
public final class PendingChangesJoinListener implements Listener {
    private static final Logger LOGGER = Logger.getLogger(PendingChangesJoinListener.class.getName());

    private final ModuleFileTransactions transactions;
    private final Map<UUID, Long> remindedAt = new ConcurrentHashMap<>();
    private CompletableFuture<Notice> cachedNotice;

    public PendingChangesJoinListener(ModuleFileTransactions transactions) {
        this.transactions = transactions;
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (!player.isOp()) {
            return;
        }
        Long last = remindedAt.get(player.getUniqueId());
        if (last != null && transactions.pendingGeneration() <= last) {
            return;
        }
        var entity = CommandRuntime.scheduler().entity(player);
        notice().thenAccept(copy -> entity.runLater(Duration.ofMillis(50), () -> notifyOperator(player, copy)));
    }

    private record Notice(PendingChanges.Snapshot pending, List<StartOutcome> outcomes) {}

    private synchronized CompletableFuture<Notice> notice() {
        if (cachedNotice == null || cachedNotice.isDone()) {
            cachedNotice = CommandRuntime.scheduler().async().supply(this::readNotice);
            cachedNotice.whenComplete((notice, failure) -> {
                if (failure != null && !(failure instanceof CancellationException)) {
                    LOGGER.log(Level.WARNING, "Could not read pending module changes for the join reminder", failure);
                }
            });
        }
        return cachedNotice;
    }

    private Notice readNotice() {
        var outcomes = transactions.startOutcomes();
        // Close the batch before reading. Revocations do not advance the reminder generation.
        synchronized (this) {
            cachedNotice = null;
        }
        return new Notice(new PendingChanges(transactions).snapshot(), outcomes);
    }

    private void notifyOperator(Player player, Notice copy) {
        if (!player.isOnline() || !player.isOp()) {
            return;
        }
        UUID id = player.getUniqueId();
        Long last = remindedAt.get(id);
        var pending = copy.pending();
        if (last != null && pending.generation() <= last) {
            return;
        }
        List<StartOutcome> outcomes = last == null ? copy.outcomes() : List.of();
        if (pending.total() == 0 && outcomes.isEmpty()) {
            return;
        }
        sendNotice(player, pending.total(), outcomes);
        remindedAt.put(id, pending.generation());
    }

    private static void sendNotice(Player player, int pendingCount, List<StartOutcome> outcomes) {
        if (pendingCount != 0) {
            send(player, PageLinks.Target.PENDING, UpmKeys.PENDING_NOTICE_WAITING, pendingCount);
        }
        if (!outcomes.isEmpty()) {
            sendStartSummary(player, outcomes);
        }
    }

    private static void sendStartSummary(Player player, List<StartOutcome> outcomes) {
        long problems = outcomes.stream().filter(outcome -> outcome.result() != StartOutcome.Result.APPLIED).count();
        if (problems != 0) {
            send(player, PageLinks.Target.LAST_START, UpmKeys.PENDING_NOTICE_LAST_START_PROBLEMS, problems);
        } else {
            send(player, PageLinks.Target.LAST_START, UpmKeys.PENDING_NOTICE_LAST_START_OK, outcomes.size());
        }
    }

    private static void send(Player player, PageLinks.Target target, MessageKey notice, long count) {
        PageLinks.send(CommandRuntime.messages(), player, target, Text.of(notice, Arg.number("count", count)));
    }
}
