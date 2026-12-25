package com.ultikits.ultitools.utils;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.ultikits.ultitools.entities.Capability;
import com.ultikits.ultitools.manager.RemoteActionLog;
import com.ultikits.ultitools.websocket.CloudChannel;
import com.ultikits.ultitools.websocket.CloudRequest;
import com.ultikits.ultitools.websocket.CloudRequestHandler;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import org.bukkit.BanEntry;
import org.bukkit.BanList;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerKickEvent;

/**
 * Handles {@code bans.list}, {@code bans.add} and {@code bans.remove} on the server's own player ban list, by player
 * id. No console command is assembled, so a name and a reason are always data.
 *
 * <p><b>Switches.</b> The {@code players:bans} capability is always declared. Reading follows {@code monitoring},
 * changing follows {@code player-bans}; a switched-off request is answered {@code disabled_by_config} with the key.</p>
 *
 * <p><b>Threads.</b> Paper keeps the list in a concurrent map, so {@code bans.list} reads, sorts and searches it on
 * the calling thread. Paper writes the whole file on every change without a lock and with a shared date format, and
 * the game's own ban command does that on the main thread. A change here therefore runs there too, which also makes
 * the check and the write one step: of two requests for one player only the first changes anything.</p>
 *
 * <p><b>Failed writes.</b> Paper only logs a failed write and keeps the change in memory, where a restart would undo
 * it. Each change is therefore read back from the file; when it is not there, the change is taken back and the
 * request answered {@code internal_error}.</p>
 *
 * <p>Package-private framework plumbing; not for module use.</p>
 */
final class BansHandler implements CloudRequestHandler {

    /** The contract capability of the three requests. */
    static final String CAPABILITY = "players:bans";
    static final String LIST = "bans.list";
    static final String ADD = "bans.add";
    static final String REMOVE = "bans.remove";
    /**
     * The source written into the server's ban list. The panel compares {@code bannedBy} with this exact,
     * case-sensitive text to tell its own bans from others: never translate or change it.
     */
    static final String BANNED_BY = "UltiPanel";
    static final String NOT_SAVED =
            "The server could not save its ban list, so nothing was changed. The server log has the cause.";
    static final String ALREADY_EXPIRED = "The end of the ban has already passed; nothing was changed.";

    private static final String INTERNAL_ERROR = "internal_error";
    private static final String PANEL_ACTOR = "panel";
    private static final int MAX_TOTAL = 10_000_000;
    /** Newest first, an unknown time last; the player id makes the order total, so a cursor names one place in it. */
    private static final Comparator<ServerBan> NEWEST_FIRST = Comparator
            .comparing(ServerBan::createdAt, Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(ServerBan::uuid);
    private static final Pattern CURSOR = Pattern.compile("(-|[0-9]{1,15}):([0-9a-f-]{36})");
    private static final Logger LOGGER = Logger.getLogger(BansHandler.class.getName());

    private final Executor mainThread;
    private final Path banFile;
    private final Predicate<Capability> switches;
    private final Consumer<RemoteActionLog.Entry> actionLog;
    private final LongSupplier clock;

    /**
     * @param mainThread runs every change of the ban list
     * @param banFile    the file the server saves its player ban list to
     * @param switches   whether an operator switch is on now
     * @param actionLog  receives one entry per change made or refused; reads are not recorded
     * @param clock      epoch milliseconds, to tell a ban in force from an expired one
     */
    BansHandler(Executor mainThread, Path banFile, Predicate<Capability> switches,
                Consumer<RemoteActionLog.Entry> actionLog, LongSupplier clock) {
        this.mainThread = mainThread;
        this.banFile = banFile;
        this.switches = switches;
        this.actionLog = actionLog;
        this.clock = clock;
    }

    @Override
    public void handle(CloudRequest request, CloudChannel channel) {
        PayloadReader reader = new PayloadReader(request.id(), request.payload());
        if (LIST.equals(request.type())) {
            reader.keys(new String[] {"query", "cursor", "limit"});
            list(request, channel, nullable(reader, "query", 0, 32), nullable(reader, "cursor", 1, 128),
                    (int) reader.integer("limit", 1, 50));
        } else if (ADD.equals(request.type())) {
            reader.keys(new String[] {"uuid", "name", "reason", "expiresAt"});
            UUID uuid = uuid(reader);
            String name = reader.required("name").isJsonNull() ? null
                    : reader.string("name", 1, 32, ContractPrimitives.MC_NAME);
            String reason = nullable(reader, "reason", 1, 256);
            Date expires = reader.required("expiresAt").isJsonNull() ? null
                    : new Date(reader.integer("expiresAt", 0, ServerBan.MAX_TIME));
            change(request, channel, uuid, () -> ban(request, channel, uuid, name, reason, expires));
        } else {
            reader.keys(new String[] {"uuid"});
            UUID uuid = uuid(reader);
            change(request, channel, uuid, () -> unban(request, channel, uuid));
        }
    }

    private void list(CloudRequest request, CloudChannel channel, String query, String cursor, int limit) {
        if (!switches.test(Capability.MONITORING)) {
            disabled(request, channel, Capability.MONITORING);
            return;
        }
        Matcher position = CURSOR.matcher(cursor == null ? "" : cursor);
        if (cursor != null && !(position.matches() && ContractPrimitives.MC_UUID.matcher(position.group(2)).matches())) {
            channel.replyError(request.id(), LIST + ".result", "invalid_cursor",
                    "The cursor is not one this server issued; read from the first page.", null);
            return;
        }
        String wanted = query == null ? "" : query.toLowerCase(Locale.ROOT);
        List<ServerBan> matching = ServerBan.active(clock.getAsLong()).values().stream()
                .filter(ban -> wanted.isEmpty()
                        || ban.name() != null && ban.name().toLowerCase(Locale.ROOT).contains(wanted))
                .sorted(NEWEST_FIRST).toList();
        List<ServerBan> rest = matching;
        if (cursor != null) {
            // The cursor is the last ban of the page before, so bans added or lifted meanwhile shift nothing.
            ServerBan last = new ServerBan(UUID.fromString(position.group(2)), null, null, null,
                    "-".equals(position.group(1)) ? null : Long.valueOf(position.group(1)), null);
            rest = matching.stream().filter(ban -> NEWEST_FIRST.compare(ban, last) > 0).toList();
        }
        JsonArray page = new JsonArray();
        rest.stream().limit(limit).forEach(ban -> page.add(ban.toJson()));
        String next = null;
        if (rest.size() > limit) {
            ServerBan last = rest.get(limit - 1);
            next = (last.createdAt() == null ? "-" : last.createdAt()) + ":" + last.uuid();
        }
        JsonObject data = new JsonObject();
        data.add("bans", page);
        data.addProperty("nextCursor", next);
        data.addProperty("total", Math.min(matching.size(), MAX_TOTAL));
        data.addProperty("writable", switches.test(Capability.PLAYER_BANS));
        data.addProperty("setting", Capability.PLAYER_BANS.getConfigPath());
        channel.replyOk(request.id(), LIST + ".result", data);
    }

    /** Runs one change on the main thread, or refuses it while the switch is off. */
    @SuppressWarnings("PMD.AvoidCatchingGenericException") // a failing server call must still be answered
    private void change(CloudRequest request, CloudChannel channel, UUID uuid, Runnable change) {
        if (!switches.test(Capability.PLAYER_BANS)) {
            record(request, uuid, Capability.PLAYER_BANS.refusalMessage());
            disabled(request, channel, Capability.PLAYER_BANS);
            return;
        }
        mainThread.execute(() -> {
            if (!channel.isOpen()) {
                return; // nobody can be told the outcome any more, so nothing is changed
            }
            try {
                change.run();
            } catch (RuntimeException failure) {
                LOGGER.log(Level.WARNING, "UltiCloud: " + request.type() + " failed (exception="
                        + failure.getClass().getName() + ").", failure);
                refuse(request, channel, uuid, INTERNAL_ERROR, PlayerActionHandler.INTERNAL_ERROR_MESSAGE);
            }
        });
    }

    private void ban(CloudRequest request, CloudChannel channel, UUID uuid, String name, String reason,
                     Date expires) {
        long now = clock.getAsLong();
        if (expires != null && expires.getTime() <= now) {
            refuse(request, channel, uuid, INTERNAL_ERROR, ALREADY_EXPIRED);
            return;
        }
        BanList<PlayerProfile> list = Bukkit.getBanList(BanList.Type.PROFILE);
        PlayerProfile target = profile(uuid, name);
        if (inForce(uuid, list.getBanEntry(target), now)) {
            refuse(request, channel, uuid, "already_banned",
                    "The player is already banned; the existing ban was not changed.");
            return;
        }
        BanEntry<PlayerProfile> entry = list.addBan(target, reason, expires, BANNED_BY);
        if (!saved(uuid, true)) {
            list.pardon(target);
            refuse(request, channel, uuid, INTERNAL_ERROR, NOT_SAVED);
            return;
        }
        ServerBan ban = ServerBan.of(uuid, entry.getTarget(), entry, now);
        JsonObject data = new JsonObject();
        data.add("ban", ban.toJson());
        data.addProperty("kicked", kick(uuid, ban.reason()));
        record(request, uuid, null);
        channel.replyOk(request.id(), ADD + ".result", data);
    }

    private void unban(CloudRequest request, CloudChannel channel, UUID uuid) {
        BanList<PlayerProfile> list = Bukkit.getBanList(BanList.Type.PROFILE);
        PlayerProfile target = profile(uuid, null);
        BanEntry<PlayerProfile> current = list.getBanEntry(target);
        if (!inForce(uuid, current, clock.getAsLong())) {
            refuse(request, channel, uuid, "not_banned", "The player is not banned.");
            return;
        }
        list.pardon(target);
        if (!saved(uuid, false)) {
            current.save();
            refuse(request, channel, uuid, INTERNAL_ERROR, NOT_SAVED);
            return;
        }
        record(request, uuid, null);
        channel.replyOk(request.id(), REMOVE + ".result", new JsonObject());
    }

    /** The server's list keeps expired bans; they count as no ban. */
    private static boolean inForce(UUID uuid, BanEntry<PlayerProfile> entry, long now) {
        return entry != null && ServerBan.of(uuid, entry.getTarget(), entry, now) != null;
    }

    /**
     * The name is only a label in the list. Paper builds no profile for an offline player's name of over 16
     * characters or outside printable ASCII, which offline-mode servers let join; the name it remembers from the
     * player's last visit is used then, and none when it remembers none. Looks only in memory.
     */
    private static PlayerProfile profile(UUID uuid, String name) {
        if (name != null) {
            try {
                return Bukkit.createProfile(uuid, name);
            } catch (IllegalArgumentException refusedName) {
                LOGGER.fine("UltiCloud: the server builds no profile for the name of a player to ban.");
            }
        }
        PlayerProfile profile = Bukkit.createProfile(uuid);
        profile.completeFromCache();
        return profile;
    }

    /**
     * Whether the file is complete and has, or no longer has, the player. A quotation mark inside a name or reason is
     * escaped in the file, so only a record's own id matches.
     */
    private boolean saved(UUID uuid, boolean banned) {
        try {
            String text = Files.readString(banFile);
            return text.stripTrailing().endsWith("]")
                    && Pattern.compile("\"uuid\"\\s*:\\s*\"" + uuid + "\"").matcher(text).find() == banned;
        } catch (IOException unreadable) {
            return false;
        }
    }

    /**
     * Disconnects the banned player with the text the server shows when they try to join again.
     *
     * @return whether a player was removed; {@code false} when nobody was online or another plugin cancelled the kick,
     *         and the ban is in force either way
     */
    @SuppressWarnings("PMD.AvoidCatchingGenericException") // the ban is already in force and must be reported
    private static boolean kick(UUID uuid, String reason) {
        try {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) {
                return false;
            }
            Component shown = Component.translatable("multiplayer.disconnect.banned.reason", reason == null
                    ? Component.translatable("multiplayer.disconnect.banned.reason.default") : Component.text(reason));
            return PlayerActionHandler.kick(player, () -> player.kick(shown, PlayerKickEvent.Cause.BANNED)).stream()
                    .anyMatch(event -> !event.isCancelled());
        } catch (RuntimeException failure) {
            LOGGER.log(Level.WARNING, "UltiCloud: a banned player could not be disconnected (exception="
                    + failure.getClass().getName() + ").", failure);
            return false;
        }
    }

    private static void disabled(CloudRequest request, CloudChannel channel, Capability capability) {
        JsonObject details = new JsonObject();
        details.addProperty("setting", capability.getConfigPath());
        channel.replyError(request.id(), request.type() + ".result", "disabled_by_config",
                capability.refusalMessage(), details);
    }

    private void refuse(CloudRequest request, CloudChannel channel, UUID uuid, String code, String message) {
        record(request, uuid, message);
        channel.replyError(request.id(), request.type() + ".result", code, message, null);
    }

    /** The reason of the ban is not recorded, as for a kick. */
    private void record(CloudRequest request, UUID uuid, String refusal) {
        actionLog.accept(refusal == null
                ? RemoteActionLog.Entry.allowed(Capability.PLAYER_BANS, request.type(), uuid.toString(), PANEL_ACTOR)
                : RemoteActionLog.Entry.denied(Capability.PLAYER_BANS, request.type(), uuid.toString(), PANEL_ACTOR,
                        refusal));
    }

    private static UUID uuid(PayloadReader reader) {
        return UUID.fromString(reader.string("uuid", 36, 36, ContractPrimitives.MC_UUID));
    }

    private static String nullable(PayloadReader reader, String key, int min, int max) {
        return reader.required(key).isJsonNull() ? null : reader.string(key, min, max, null);
    }
}
