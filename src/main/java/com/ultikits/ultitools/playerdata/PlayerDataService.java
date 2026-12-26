package com.ultikits.ultitools.playerdata;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import java.util.concurrent.RejectedExecutionException;
import org.jetbrains.annotations.ApiStatus;

/**
 * Opens {@link PlayerData} for the entities of one module or one connected external plugin.
 * Inject it into a component, and open the data in its constructor so that rows load from the
 * first join on:
 * <pre>{@code
 * @Service
 * public class TradeSettingsService {
 *     private final PlayerData<TradeSettings> settings;
 *
 *     public TradeSettingsService(PlayerDataService players) {
 *         settings = players.of(TradeSettings.class);
 *     }
 *
 *     public boolean acceptsTrades(UUID player) {
 *         return settings.get(player).row().map(TradeSettings::isEnabled).orElse(true);
 *     }
 *
 *     public void block(UUID player, UUID target) {
 *         settings.change(player, row -> row.block(target));   // block returns true if it added one
 *     }
 * }
 * }</pre>
 * It ends with its owner: the copies are dropped when the module is unloaded or the external
 * plugin is disconnected.
 * <p>
 * <b>Replacing a running module</b> through {@code PluginManager#register} with a copy from another
 * class loader keeps the last changes of the old copy. With the storage type {@code json}, this needs
 * 7.12.1 or later. On every storage type, stop the server for an update that converts stored values.
 * Updates installed through {@code /upm} take effect at a restart, so they are not affected.
 *
 * @since 7.10.0
 */
@ApiStatus.NonExtendable
public interface PlayerDataService {

    /**
     * Returns the player data of {@code entity}. The first call opens the table, as
     * {@code getDataOperator} does, and rows of players who are already online start loading on the
     * next tick. Later calls return the same object.
     * <p>
     * <b>The id of a row must be its player's UUID</b> in the form of {@link java.util.UUID#toString()}.
     * A table whose rows have another id and keep the player in a separate column cannot be used
     * here: every player would look as if they had no row.
     *
     * @param entity the entity class, with a constructor without parameters
     * @param <T>    the entity type
     * @return the player data
     * @throws IllegalArgumentException if {@code entity} has no constructor without parameters
     * @throws com.ultikits.ultitools.exceptions.DataAccessException if {@code entity} does not belong
     *         to this owner, or its table cannot be opened
     * @throws RejectedExecutionException if the owner is unloaded, or if its unload has started and this
     *         is the first call for {@code entity}. A callback that gives something back during the unload
     *         therefore needs data that was opened before, for example in a constructor
     */
    <T extends BaseDataEntity<String>> PlayerData<T> of(Class<T> entity);
}
