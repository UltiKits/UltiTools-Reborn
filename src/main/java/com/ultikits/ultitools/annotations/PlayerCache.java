package com.ultikits.ultitools.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a field for automatic cleanup when a player quits.
 * <p>
 * Three field shapes are accepted, and {@link com.ultikits.ultitools.manager.PlayerCacheManager}
 * refuses (throws at registration) any other shape rather than silently ignoring it:
 * <ul>
 *   <li>{@code Map<UUID, ?>} -- the whole entry (key and value, including a nested value such as
 *       {@code Map<UUID, Map<String, Long>>}) is removed via {@code remove(uuid)}.</li>
 *   <li>{@code Set<UUID>} -- the UUID itself is removed via {@code remove(uuid)}.</li>
 *   <li>{@code Map<?, UUID>} -- every entry whose VALUE equals the quitting player's UUID is
 *       removed; entries belonging to other players are left intact.</li>
 * </ul>
 * This only removes entries. To load a stored row for each online player, use
 * {@link com.ultikits.ultitools.playerdata.PlayerDataService}.
 *
 * <p>As of 7.14.1, entries are removed at {@code EventPriority.MONITOR} of {@code PlayerQuitEvent}.
 * Use a lower priority to read them. {@link PlayerCacheSaver#savePlayerData} still runs at
 * {@code NORMAL}, before module and external plugin listeners of that priority, so later changes
 * are not saved. A bean with several {@code saveBeforeRemove = true} fields is still cleaned
 * field by field at {@code NORMAL}.
 *
 * @since 6.2.0
 */
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
public @interface PlayerCache {

    /**
     * If true, the framework will call the bean's {@code savePlayerData(UUID)}
     * method before removing the entry. The bean must implement {@link PlayerCacheSaver};
     * as of 6.5.0, registration throws
     * {@link com.ultikits.ultitools.exceptions.PluginModuleException} if it does not,
     * naming the bean class and field. The default {@code false} does not require a saver.
     * <p>
     * This orders the save before the removal; it does not make the removal conditional on the
     * save. If {@code savePlayerData} throws, the failure is logged as a WARNING naming the bean
     * class, the field and the player, the entry is removed anyway, and the cleanup of every other
     * {@code @PlayerCache} field continues (as of 6.3.0, #643; maintainer decision, 2026-10-08).
     * The framework does not retry the save; a module that must not lose the data retries or
     * persists it itself, inside {@code savePlayerData}.
     *
     * @return whether to save before removing
     */
    boolean saveBeforeRemove() default false;
}
