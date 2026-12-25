package com.ultikits.ultitools.utils;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.google.gson.JsonObject;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.bukkit.BanEntry;
import org.bukkit.BanList;
import org.bukkit.Bukkit;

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
        Map<UUID, ServerBan> bans = new HashMap<>();
        BanList<PlayerProfile> list = Bukkit.getBanList(BanList.Type.PROFILE);
        for (BanEntry<PlayerProfile> entry : list.<BanEntry<PlayerProfile>>getEntries()) {
            ServerBan ban = of(entry, now);
            if (ban != null) {
                bans.put(ban.uuid(), ban);
            }
        }
        return bans;
    }

    /**
     * @param entry a record of the server's player ban list
     * @param now   epoch milliseconds
     * @return the ban, or {@code null} when it has expired or names no player id
     */
    static ServerBan of(BanEntry<PlayerProfile> entry, long now) {
        PlayerProfile target = entry.getBanTarget();
        Date expires = entry.getExpiration();
        if (target.getId() == null || (expires != null && expires.getTime() <= now)) {
            return null;
        }
        Date created = entry.getCreated();
        return new ServerBan(target.getId(), playerName(target.getName()), text(entry.getReason(), MAX_REASON),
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
