package com.ultikits.ultitools.utils;

/**
 * How a purchase started with {@link EconomyUtils#purchase} ended: where the money is and whether the
 * delivery ran. Constants may be added in a minor release, so a {@code switch} over them needs a default
 * branch.
 *
 * @since 7.10.0
 */
public enum PurchaseResult {
    /**
     * Nothing was taken and nothing was delivered: the player cannot pay, the economy refused the charge or
     * could not check the balance, or there is no economy. {@link EconomyUtils#isAvailable()} tells the last
     * case apart.
     */
    DECLINED,
    /**
     * The economy plugin threw while it was being charged, so the money may or may not have been taken.
     * Nothing was delivered or refunded. The server log names the player, the amount and the exception.
     */
    CHARGE_UNKNOWN,
    /** The player paid and the delivery returned normally. */
    DELIVERED,
    /** The player paid, the delivery did not start or failed, and the economy confirmed the refund. */
    REFUNDED,
    /** The player paid, the delivery threw, and {@link FailedDelivery#KEEP_CHARGE} kept the money. */
    DELIVERY_FAILED,
    /**
     * The player paid, a refund was due, and the economy did not confirm it: it refused, it threw, or the
     * economy that took the money is no longer active. The refund is not tried again. The server log names
     * the player, the amount and the reason, so that an administrator can correct the balance.
     */
    REFUND_UNCONFIRMED
}
