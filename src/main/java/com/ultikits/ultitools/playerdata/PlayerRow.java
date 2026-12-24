package com.ultikits.ultitools.playerdata;

import java.util.Optional;
import org.jetbrains.annotations.Nullable;

/**
 * What {@link PlayerData} knows about one player's row at one moment. There are three cases:
 * <ul>
 *   <li>not loaded: {@link #isLoaded()} is {@code false} and {@link #row()} is empty. The player is
 *       offline, the row is still loading, or storage could not be read.</li>
 *   <li>loaded, no row: {@link #isLoaded()} is {@code true} and {@link #row()} is empty. Storage was
 *       read and has nothing for this player.</li>
 *   <li>loaded: {@link #isLoaded()} is {@code true} and {@link #row()} holds the row.</li>
 * </ul>
 *
 * @param <T> the entity type
 * @since 7.10.0
 */
public final class PlayerRow<T> {
    private static final PlayerRow<?> NOT_LOADED = new PlayerRow<>(false, null);

    private final boolean loaded;
    private final @Nullable T row;

    private PlayerRow(boolean loaded, @Nullable T row) {
        this.loaded = loaded;
        this.row = row;
    }

    /**
     * The answer while storage has not been read. Public so that tests can stub {@link PlayerData}.
     *
     * @param <T> the entity type
     * @return a result that is not loaded
     */
    @SuppressWarnings("unchecked") // Holds no row.
    public static <T> PlayerRow<T> notLoaded() {
        return (PlayerRow<T>) NOT_LOADED;
    }

    /**
     * The answer after storage was read. Public so that tests can stub {@link PlayerData}.
     *
     * @param row the row, or {@code null} if storage has none for this player
     * @param <T> the entity type
     * @return a loaded result
     */
    public static <T> PlayerRow<T> loaded(@Nullable T row) {
        return new PlayerRow<>(true, row);
    }

    /**
     * Whether storage was read. Check this before you treat an empty {@link #row()} as "this player
     * has no data".
     *
     * @return {@code true} if {@link #row()} reflects what was stored
     */
    public boolean isLoaded() {
        return loaded;
    }

    /**
     * The row, shared by every caller. Do not edit it: an edit is neither stored nor visible after
     * the next load. Use {@link PlayerData#change} instead.
     *
     * @return the row, or empty if it is not loaded or does not exist
     */
    public Optional<T> row() {
        return Optional.ofNullable(row);
    }

    @Override
    public String toString() {
        return loaded ? "PlayerRow[" + (row == null ? "no row" : row) + "]" : "PlayerRow[not loaded]";
    }
}
