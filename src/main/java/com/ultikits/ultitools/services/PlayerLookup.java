package com.ultikits.ultitools.services;

import java.util.Optional;
import java.util.concurrent.CompletionStage;

import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.ApiStatus;

/**
 * Finds a player by name, online or offline, without making the calling thread wait for the network.
 * {@code Bukkit.getOfflinePlayer(name)} can do that for a name the server has not cached.
 *
 * <p>Module authors inject {@code PlayerLookup}. External plugins inject it into their beans or call
 * {@code UltiToolsAPI.getBeanRegistry(this).getBean(PlayerLookup.class)} after connecting.
 *
 * <p>The returned stage completes on a worker thread, or is already complete, so a plain
 * {@code thenAccept} runs on either the worker or the calling thread. Continue on your own scheduler
 * instead. The action then runs on the server thread, and never runs once your module or plugin is
 * unloaded:
 * <pre>{@code
 * players.find(name).thenAcceptAsync(
 *         found -> found.ifPresentOrElse(this::open, this::tellNotFound), scheduler.global());
 * }</pre>
 *
 * @since 7.10.0
 */
@ApiStatus.NonExtendable
public interface PlayerLookup {
    /**
     * Finds the player with this name, ignoring case. Online players and the server's profile cache
     * answer at once. Other names are looked up one at a time in the background, because the server
     * handles one uncached name at a time. Every uncached name waits for the ones before it, so limit
     * how often one player can cause a lookup, for example with a command cooldown.
     *
     * <p>If the server or its proxy authenticates players, the result of a background lookup is empty
     * when no account has this name and also when the profile service could not be reached; the server
     * does not tell the two apart. {@code Bukkit.getOfflinePlayer(name)} returns a player with a made-up
     * offline UUID in both cases. A later version may make the stage fail when the service could not be
     * reached, so handle a failed stage too. Without authentication every name that is not blank gives a
     * player, with a UUID derived from the name as typed.
     *
     * <p>A player who is found may never have joined this server. Check
     * {@link OfflinePlayer#hasPlayedBefore()} if that matters. Cached players are returned as the server
     * remembers them: the name can be out of date if its owner was renamed after last joining, and the
     * UUID can be an offline one if the server did not authenticate players at the time.
     *
     * @param name full player name; a blank name finds nobody
     * @return a stage with the player, or empty if none was found. It fails if the server's lookup
     *         throws or the framework is shutting down. It cannot be cancelled.
     * @throws NullPointerException if {@code name} is {@code null}
     */
    CompletionStage<Optional<OfflinePlayer>> find(String name);
}
