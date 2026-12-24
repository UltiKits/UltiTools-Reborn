package com.ultikits.ultitools.abstracts.command;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import com.ultikits.ultitools.ui.UiService;
import org.jetbrains.annotations.ApiStatus;

/**
 * What only the command's registration knows about one call.
 *
 * @param active whether the original command is still bound and enabled
 * @param permitted whether it is active and its root still accepts the sender
 * @param ui the owner's UI service; supplies null if the owner has none
 * @param panel whether the panel sent the command
 * @param tick the server tick in which a {@code @CmdConfirm} command arrived, because a player lookup can end
 *             several ticks later; otherwise {@link #UNKNOWN_TICK}
 */
@ApiStatus.Internal
public record CommandOrigin(BooleanSupplier active, BooleanSupplier permitted, Supplier<UiService> ui, boolean panel,
        int tick) {
    /** Earlier than every tick, so the call never confirms by repeating. */
    public static final int UNKNOWN_TICK = Integer.MIN_VALUE;
    static final CommandOrigin UNKNOWN = of(() -> true);

    static CommandOrigin of(BooleanSupplier active) {
        return new CommandOrigin(active, active, () -> null, false, UNKNOWN_TICK);
    }
}
