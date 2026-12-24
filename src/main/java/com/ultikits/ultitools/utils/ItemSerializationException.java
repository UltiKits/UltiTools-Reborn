package com.ultikits.ultitools.utils;

import java.util.OptionalInt;
import org.jetbrains.annotations.Nullable;

/**
 * Stored items could not be read, or items could not be written, by one of the {@code OrThrow} methods of
 * {@link ItemStackUtils}. It never means that nothing was stored: those methods return {@code null} for that.
 *
 * <p>The message names the slot when it is known, and the cause holds Paper's own reason. Keep the stored
 * text when you catch this, because it is the only copy of the items.
 *
 * @since 7.10.0
 */
public final class ItemSerializationException extends Exception {
    private static final long serialVersionUID = 1L;
    private static final int UNKNOWN_SLOT = -1;

    private final int slot;

    ItemSerializationException(String message, @Nullable Throwable cause) {
        super(message, cause);
        this.slot = UNKNOWN_SLOT;
    }

    ItemSerializationException(String message, int slot, @Nullable Throwable cause) {
        super(message + " at slot " + slot + " (the first slot is 0)", cause);
        this.slot = slot;
    }

    /**
     * Returns the first slot that failed.
     *
     * @return the index in the item array, counted from 0, or empty when the failure is not tied to one
     *         slot, for example when the stored text is not valid Base64
     */
    public OptionalInt getSlot() {
        return slot == UNKNOWN_SLOT ? OptionalInt.empty() : OptionalInt.of(slot);
    }
}
