package com.ultikits.ultitools.utils;

/**
 * What {@link EconomyUtils#purchase} does with the money when the delivery started and then threw. The
 * framework cannot tell how much of the delivery took effect, so the caller decides. A delivery that never
 * started is always refunded.
 *
 * @since 7.10.0
 */
public enum FailedDelivery {
    /** Give the money back. The player keeps whatever was delivered before the failure. */
    REFUND,
    /** Keep the money. Choose this if a failure can come after something of value was handed over. */
    KEEP_CHARGE
}
