package com.ultikits.ultitools.services;

import com.ultikits.ultitools.text.Text;
import java.util.function.BooleanSupplier;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;

/**
 * Registers switches that each player can turn on or off for themselves, and stores what they chose.
 * Inject it into a module or into a connected external plugin.
 *
 * <p><b>Decide what happens while a player's choice is unknown.</b> That is so for as long as the database
 * cannot be read. As of 7.14.1, the choice is otherwise read while the player logs in, so a listener for
 * {@code PlayerJoinEvent} in a module or in a connected external plugin already gets the real answer. Version
 * 7.14.0 starts reading only when the player joins, so there such a listener must expect an unknown choice. As of
 * 7.14.1 the choice is still unknown for a moment longer, until it was read after the join, if reading took
 * longer than two seconds, if very many players log in at once, if more than ten minutes passed between login
 * and join, and for players who were online before the first toggle was registered. While the choice is unknown,
 * a toggle answers with your default value, which is right for anything that only changes what a player sees. If
 * the wrong answer could cost the player something, say which answer is safe with
 * {@link Builder#whenUnavailable}:
 * <pre>{@code
 * // Only looks: the default is fine while the choice is unknown.
 * board = toggles.define("scoreboard", messages.text("toggle.scoreboard"), config::isScoreboardShown)
 *         .register();
 * // Selling items the player wanted to keep cannot be undone, so do not sell while unsure.
 * autoSell = toggles.define("auto-sell", messages.text("toggle.auto-sell"), config::isAutoSell)
 *         .permission("mine.autosell")
 *         .whenUnavailable(false)
 *         .register();
 * // An unlocked chest can be emptied, so do lock while unsure.
 * autoLock = toggles.define("auto-lock", messages.text("toggle.auto-lock"), config::isAutoLock)
 *         .whenUnavailable(true)
 *         .register();
 * }</pre>
 *
 * <p>Register toggles once, for example in the constructor of a component, and keep the returned
 * {@link PlayerToggle} to ask it. An external plugin can also get this service after
 * {@code UltiToolsAPI.connect(this)} with
 * {@code UltiToolsAPI.getBeanRegistry(this).getBean(PlayerToggles.class)}.
 *
 * <p><b>The settings page.</b> Players change every registered toggle on one page, which the framework opens with
 * {@code /settings}. The command does not exist while no toggle is registered, and gives way to another plugin's
 * command of that name. Administrators can rename it, switch it off or set a toggle for all players who may use it in
 * {@code player-settings} of the framework's {@code config.yml}. The page cannot know rules of your own: do not
 * register a toggle that must not be changed at certain times, for example during a fight.
 *
 * <p><b>Storage.</b> Choices are stored in the configured data store, in one framework table that is created
 * when the first toggle is registered. Only what somebody chose is stored: a player who never chose follows
 * your default, also when it changes later. Choices belong to the module or external plugin by its name, and
 * stay stored while it is not installed. Servers that share one database share them. A player who is online
 * on two servers at once sees a choice made on the other one after joining again, or after
 * {@link PlayerToggle#storedChoice}. If the table cannot be opened, registering still works: the choices are
 * unknown until a later attempt succeeds.
 *
 * <p><b>Effects.</b> Nothing calls you back when an answer changes. Ask {@link PlayerToggle#isOn} whenever you
 * act or refresh, also for effects that last, such as flying.
 *
 * @since 7.14.0
 */
@ApiStatus.NonExtendable
public interface PlayerToggles {

    /**
     * Starts the definition of a toggle. It exists once {@link Builder#register} was called.
     *
     * @param id        identifies the toggle among those of this owner, in storage too: 1 to 64 characters
     *                  of {@code a-z}, {@code 0-9}, {@code _} and {@code -}. Changing it later loses the choices
     * @param name      what players see. Name what the toggle does when it is on
     * @param byDefault the value for players who never chose, asked each time it is needed and on the thread
     *                  that asks. Read it from a configuration value, so that administrators can change it
     * @return the definition
     * @throws IllegalArgumentException if {@code id} has another form
     */
    @NotNull Builder define(@NotNull String id, @NotNull Text name, @NotNull BooleanSupplier byDefault);

    /** The definition of one toggle. */
    @ApiStatus.NonExtendable
    interface Builder {
        /**
         * Makes the toggle off for players without this permission, whatever they chose. Their choice stays
         * stored and applies again once they have the permission. Without this call, no permission is checked.
         *
         * @param node the permission node
         * @return this definition
         * @throws IllegalArgumentException if {@code node} is blank
         */
        @NotNull Builder permission(@NotNull String node);

        /**
         * Sets the answer while the player's choice is unknown, see {@link PlayerToggles}. Without this call
         * it is the default value.
         *
         * @param on the answer that is safe
         * @return this definition
         */
        @NotNull Builder whenUnavailable(boolean on);

        /**
         * Registers the toggle until its owner is unloaded or disconnected.
         *
         * @return the toggle
         * @throws IllegalStateException if this owner has already registered a toggle with this id, or was
         *         unloaded
         */
        @NotNull PlayerToggle register();
    }
}
