package com.ultikits.ultitools.utils;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.google.gson.JsonObject;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.bukkit.BanEntry;
import org.bukkit.BanList;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;

/**
 * One ban in force from the server's own player ban list, already narrowed to the contract's ban object: text is cut,
 * a name outside the contract's format and a time it cannot carry are {@code null}. One value the contract refuses
 * would make the gateway drop the whole answer. Package-private framework plumbing; not for module use.
 *
 * @param uuid      the banned player
 * @param name      the player's name, or {@code null}
 * @param reason    the reason, or {@code null}
 * @param bannedBy  who banned, as the server recorded it, or {@code null}
 * @param createdAt when, in epoch milliseconds, or {@code null}
 * @param expiresAt when the ban ends, or {@code null} for a permanent ban
 */
record ServerBan(UUID uuid, String name, String reason, String bannedBy, Long createdAt, Long expiresAt) {

    /** The last instant of the year 9999: the largest player and ban time the contract carries. */
    static final long MAX_TIME = 253_402_300_799_999L;
    private static final int MAX_NAME = 32;
    private static final int MAX_REASON = 256;
    private static final int MAX_BANNED_BY = 64;

    /**
     * Reads the server's list. Paper keeps it in a concurrent map in memory, so any thread may call this.
     *
     * @param now epoch milliseconds, to leave out expired bans, which the server's list still contains
     * @return the bans in force by player
     */
    static Map<UUID, ServerBan> active(long now) {
        return active(Bukkit.<BanList<PlayerProfile>>getBanList(BanList.Type.PROFILE).getEntries(),
                () -> Bukkit.getBannedPlayers().stream().map(OfflinePlayer::getUniqueId).collect(Collectors.toSet()),
                now);
    }

    /** @param bannedIds the ids of everyone on the list, read only when an entry does not give its own */
    static Map<UUID, ServerBan> active(Collection<BanEntry<PlayerProfile>> entries, Supplier<Set<UUID>> bannedIds,
                                       long now) {
        Map<UUID, ServerBan> bans = new HashMap<>();
        Set<UUID> confirmed = null;
        for (BanEntry<PlayerProfile> entry : entries) {
            UUID id;
            try {
                id = entry.getBanTarget().getId();
            } catch (IllegalArgumentException noProfile) {
                // Paper builds no profile for a name outside printable ASCII, which an offline-mode server lets join.
                // There the id follows from the name; anyone else with such a name is left out.
                confirmed = confirmed == null ? bannedIds.get() : confirmed;
                id = UUID.nameUUIDFromBytes(("OfflinePlayer:" + entry.getTarget()).getBytes(StandardCharsets.UTF_8));
                id = confirmed.contains(id) ? id : null;
            }
            ServerBan ban = of(id, entry, now);
            if (ban != null) {
                bans.put(id, ban);
            }
        }
        return bans;
    }

    /**
     * @param entry a record whose player has an ordinary name, such as one just added by id
     * @param now   epoch milliseconds
     * @return the ban, or {@code null} when it has expired or names no player id
     */
    static ServerBan of(BanEntry<PlayerProfile> entry, long now) {
        return of(entry.getBanTarget().getId(), entry, now);
    }

    /**
     * @param uuid  the banned player, or {@code null} when unknown
     * @param entry that player's record in the server's player ban list
     * @param now   epoch milliseconds
     * @return the ban, or {@code null} when it has expired or the player is unknown
     */
    private static ServerBan of(UUID uuid, BanEntry<PlayerProfile> entry, long now) {
        Date expires = entry.getExpiration();
        if (uuid == null || (expires != null && expires.getTime() <= now)) {
            return null;
        }
        Date created = entry.getCreated();
        return new ServerBan(uuid, playerName(entry.getTarget()), text(entry.getReason(), MAX_REASON),
                text(entry.getSource(), MAX_BANNED_BY), created == null ? null : time(created.getTime()),
                expires == null ? null : time(expires.getTime()));
    }

    /** @return the contract's ban object */
    JsonObject toJson() {
        JsonObject source = new JsonObject();
        source.addProperty("kind", "server");
        JsonObject ban = new JsonObject();
        ban.addProperty("uuid", uuid.toString());
        ban.addProperty("name", name);
        ban.addProperty("reason", reason);
        ban.addProperty("bannedBy", bannedBy);
        ban.addProperty("createdAt", createdAt);
        ban.addProperty("expiresAt", expiresAt);
        ban.add("source", source);
        ban.addProperty("removable", true);
        return ban;
    }

    /** @return the name, or {@code null} when the contract cannot carry it; a name is never cut */
    static String playerName(String name) {
        return name != null && name.length() <= MAX_NAME && ContractPrimitives.MC_NAME.matcher(name).matches()
                ? name : null;
    }

    /** @return the time, or {@code null} when the contract cannot carry it */
    static Long time(long epochMillis) {
        return epochMillis < 0 || epochMillis > MAX_TIME ? null : epochMillis;
    }

    /** Cuts to {@code max} UTF-16 units, the contract's measure, without splitting a surrogate pair. */
    private static String text(String value, int max) {
        if (value == null || value.isBlank()) {
            return null;
        }
        if (value.length() <= max) {
            return value;
        }
        return value.substring(0, Character.isHighSurrogate(value.charAt(max - 1)) ? max - 1 : max);
    }
}
