package com.ultikits.ultitools.utils;

import java.math.BigDecimal;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.services.EconomyProvider;

/**
 * One charge followed by its delivery or its refund, behind {@link EconomyUtils#purchase}. The economy is
 * called on the server thread only. A charge is refunded from exactly one place: either the delivery
 * claimed it and failed, or it can never be claimed again.
 */
final class Purchase {
    private final EconomyProvider economy;
    private final Scheduler scheduler;
    private final Player player;
    private final double price;
    private final FailedDelivery onFailure;
    private final Runnable delivery;
    private final AtomicBoolean claimed = new AtomicBoolean();
    private final CompletableFuture<PurchaseResult> result = new CompletableFuture<>();
    /** The economy that took the money. A refund never goes to another one. */
    private String charged;

    Purchase(EconomyProvider economy, Scheduler scheduler, Player player, double price,
             FailedDelivery onFailure, Runnable delivery) {
        this.economy = economy;
        this.scheduler = scheduler;
        this.player = player;
        this.price = price;
        this.onFailure = onFailure;
        this.delivery = delivery;
    }

    static boolean onServerThread() {
        return Bukkit.getServer() == null || Bukkit.isPrimaryThread();
    }

    CompletionStage<PurchaseResult> start() {
        PurchaseResult refused = charge();
        if (refused != null) {
            result.complete(refused);
            return result.minimalCompletionStage();
        }
        try {
            scheduler.entity(player).runOrElse(this::deliver, reason -> notStarted("the delivery did not start: " + reason));
        } catch (Throwable failure) {
            notStarted("the delivery could not be submitted");
            throw failure;
        }
        return result.minimalCompletionStage();
    }

    /** Takes the money. Returns null if that worked, or how the purchase ends if it did not. */
    private PurchaseResult charge() {
        try {
            charged = economy.describeActiveProvider();
            if (charged == null || !economy.has(player, price)) {
                return PurchaseResult.DECLINED;
            }
        } catch (Throwable failure) {
            warn("could not check whether " + buyer() + " can pay " + amount() + ". Nothing was taken.", failure);
            return PurchaseResult.DECLINED;
        }
        try {
            return economy.withdraw(player, price) ? null : PurchaseResult.DECLINED;
        } catch (Throwable failure) {
            // The exception may come from after the balance changed, so this is not a refusal.
            warn("charging " + buyer() + " " + amount() + " failed with an exception, so the money may or may not have "
                    + "been taken. Nothing was delivered or refunded. Check the balance in " + charged + ".", failure);
            return PurchaseResult.CHARGE_UNKNOWN;
        }
    }

    private void deliver() {
        if (!claimed.compareAndSet(false, true)) {
            return;
        }
        // Paper runs entity tasks until the death animation ends, although the inventory is already dropped.
        if (player.isDead()) {
            refund("the delivery did not start: the player is dead");
            return;
        }
        try {
            delivery.run();
        } catch (Throwable failure) {
            if (onFailure == FailedDelivery.REFUND) {
                refund("the delivery failed");
            } else {
                result.complete(PurchaseResult.DELIVERY_FAILED);
            }
            throw failure; // The scheduler logs it with the owner's name.
        }
        result.complete(PurchaseResult.DELIVERED);
    }

    private void notStarted(String why) {
        if (claimed.compareAndSet(false, true)) {
            refund(why);
        }
    }

    private void refund(String why) {
        String problem = null;
        Throwable cause = null;
        try {
            if (!onServerThread()) {
                problem = "the purchase ended off the server thread, where the economy must not be called";
            } else {
                String active = economy.describeActiveProvider();
                if (!charged.equals(active)) {
                    problem = "the active economy is now " + (active == null ? "none" : active);
                } else if (!economy.deposit(player, price)) {
                    problem = "the economy refused the deposit";
                }
            }
        } catch (Throwable failure) {
            problem = "the economy failed with an exception";
            cause = failure;
        }
        if (problem == null) {
            result.complete(PurchaseResult.REFUNDED);
            return;
        }
        warn("could not confirm the refund of " + amount() + " to " + buyer() + ": " + problem + ". It was due because "
                + why + ". Check the balance in " + charged + " and correct it by hand.", cause);
        result.complete(PurchaseResult.REFUND_UNCONFIRMED);
    }

    /** The price without an exponent, for the administrator who corrects the balance. */
    private String amount() {
        return BigDecimal.valueOf(price).toPlainString();
    }

    private String buyer() {
        return player.getName() + " (" + player.getUniqueId() + ")";
    }

    private void warn(String message, Throwable cause) {
        EconomyUtils.warn("[UltiTools-API] Purchase through '" + scheduler.owner() + "': " + message, cause);
    }
}
