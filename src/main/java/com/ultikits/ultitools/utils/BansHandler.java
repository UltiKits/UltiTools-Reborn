package com.ultikits.ultitools.utils;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.google.gson.JsonArray;
import com.google.gson.JsonIOException;
import com.google.gson.JsonObject;
import com.ultikits.ultitools.entities.Capability;
import com.ultikits.ultitools.manager.RemoteActionLog;
import com.ultikits.ultitools.websocket.CloudChannel;
import com.ultikits.ultitools.websocket.CloudRequest;
import com.ultikits.ultitools.websocket.CloudRequestHandler;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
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
 * <p><b>Failed writes.</b> Paper changes the list in memory first. A failed write is mostly only logged, and the
 * change stays in force until a restart undoes it. Each change is therefore read back from the file. When it is not
 * there it is not taken back, which would need another write: the request is answered {@code internal_error} with a
 * message that says the change is in force, a banned player is disconnected, and the action log records it as made.
 * The next write that succeeds saves it too.</p>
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
    private static final String REPAIR = " The server could not save its ban list, and banned-players.json may be cut"
            + " short. Free disk space or make the file writable, then ban or lift any one player before the next"
            + " restart.";
    static final String BANNED_NOT_SAVED =
            "The player is banned, but the ban is lost when the server restarts." + REPAIR;
    static final String LIFTED_NOT_SAVED = "The ban is lifted, but it may return when the server restarts." + REPAIR;
    static final String ALREADY_EXPIRED = "The end of the ban has already passed; nothing was changed.";

    private static final String INTERNAL_ERROR = "internal_error";
    private static final String PANEL_ACTOR = "panel";
    private static final int MAX_TOTAL = 10_000_000;
    /** Newest first, an unknown time last; the player id makes the order total, so a cursor names one place in it. */
    private static final Comparator<ServerBan> NEWEST_FIRST = Comparator
            .comparing(ServerBan::createdAt, Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(ServerBan::uuid);
    private static final Pattern CURSOR = Pattern.compile("(-|[0-9]{1,15}):([0-9a-f-]{36})");
    /** How the server writes a time into the file. */
    private static final DateTimeFormatter SAVED_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss Z", Locale.ROOT);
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
        if (cursor != null && !isCursor(cursor)) {
            channel.replyError(request.id(), LIST + ".result", "invalid_cursor",
                    "The cursor is not one this server issued; read from the first page.", null);
            return;
        }
        List<ServerBan> matching = matching(query);
        List<ServerBan> rest = cursor == null ? matching : after(cursor, matching);
        JsonArray page = new JsonArray();
        rest.stream().limit(limit).forEach(ban -> page.add(ban.toJson()));
        JsonObject data = new JsonObject();
        data.add("bans", page);
        data.addProperty("nextCursor", rest.size() > limit ? cursorAt(rest.get(limit - 1)) : null);
        data.addProperty("total", Math.min(matching.size(), MAX_TOTAL));
        data.addProperty("writable", switches.test(Capability.PLAYER_BANS));
        data.addProperty("setting", Capability.PLAYER_BANS.getConfigPath());
        channel.replyOk(request.id(), LIST + ".result", data);
    }

    /** The bans in force whose name contains the query, newest first. */
    private List<ServerBan> matching(String query) {
        String wanted = query == null ? "" : query.toLowerCase(Locale.ROOT);
        return ServerBan.active(clock.getAsLong()).values().stream()
                .filter(ban -> wanted.isEmpty()
                        || ban.name() != null && ban.name().toLowerCase(Locale.ROOT).contains(wanted))
                .sorted(NEWEST_FIRST).toList();
    }

    private static boolean isCursor(String cursor) {
        Matcher position = CURSOR.matcher(cursor);
        return position.matches() && ContractPrimitives.MC_UUID.matcher(position.group(2)).matches();
    }

    /** The cursor names the last ban of a page, so bans added or lifted meanwhile shift nothing. */
    private static String cursorAt(ServerBan last) {
        return (last.createdAt() == null ? "-" : last.createdAt()) + ":" + last.uuid();
    }

    /** The bans that follow the one a valid cursor names. */
    private static List<ServerBan> after(String cursor, List<ServerBan> bans) {
        int colon = cursor.indexOf(':');
        String createdAt = cursor.substring(0, colon);
        ServerBan last = new ServerBan(UUID.fromString(cursor.substring(colon + 1)), null, null, null,
                "-".equals(createdAt) ? null : Long.valueOf(createdAt), null);
        return bans.stream().filter(ban -> NEWEST_FIRST.compare(ban, last) > 0).toList();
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
        boolean saved = write(list, target, () -> list.addBan(target, reason, expires, BANNED_BY));
        ServerBan ban = ServerBan.of(uuid, target.getName(), list.getBanEntry(target), now);
        boolean kicked = kick(uuid, ban.reason());
        record(request, uuid, null);
        if (!saved) {
            channel.replyError(request.id(), ADD + ".result", INTERNAL_ERROR, BANNED_NOT_SAVED, null);
            return;
        }
        JsonObject data = new JsonObject();
        data.add("ban", ban.toJson());
        data.addProperty("kicked", kicked);
        channel.replyOk(request.id(), ADD + ".result", data);
    }

    private void unban(CloudRequest request, CloudChannel channel, UUID uuid) {
        BanList<PlayerProfile> list = Bukkit.getBanList(BanList.Type.PROFILE);
        PlayerProfile target = profile(uuid, null);
        if (!inForce(uuid, list.getBanEntry(target), clock.getAsLong())) {
            refuse(request, channel, uuid, "not_banned", "The player is not banned.");
            return;
        }
        boolean saved = write(list, target, () -> list.pardon(target));
        record(request, uuid, null);
        if (!saved) {
            channel.replyError(request.id(), REMOVE + ".result", INTERNAL_ERROR, LIFTED_NOT_SAVED, null);
            return;
        }
        channel.replyOk(request.id(), REMOVE + ".result", new JsonObject());
    }

    /** The server's list keeps expired bans; they count as no ban. */
    private static boolean inForce(UUID uuid, BanEntry<PlayerProfile> entry, long now) {
        return entry != null && ServerBan.of(uuid, entry.getTarget(), entry, now) != null;
    }

    /**
     * The name is only a label in the list. Paper builds no profile for an offline player's name of over 16
     * characters or outside printable ASCII. Paper 26.3 lets nobody join under a name outside printable ASCII, but
     * older records can hold one; the name the server remembers for that player is used then, and none when it
     * remembers none. Looks only in memory.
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

    /** Makes one change and tells whether the file has it; the server has made it in memory either way. */
    private boolean write(BanList<PlayerProfile> list, PlayerProfile target, Runnable change) {
        try {
            change.run();
        } catch (JsonIOException cutShort) {
            LOGGER.log(Level.WARNING, "UltiCloud: the server could not write its ban list.", cutShort);
            return false;
        }
        return saved(target.getId(), list.getBanEntry(target));
    }

    /**
     * Whether the file is complete and holds this ban, or none of the player after a lift. The time tells the ban from
     * an older record of the player that a failed write left behind. A quotation mark inside a name or reason is
     * escaped in the file, so only a record's own keys match.
     */
    private boolean saved(UUID uuid, BanEntry<PlayerProfile> ban) {
        try {
            String text = Files.readString(banFile);
            Matcher saved = Pattern.compile("\"uuid\"\\s*:\\s*\"" + uuid
                    + "\"(?:[\\s\\S]*?\"created\"\\s*:\\s*\"([^\"]*)\")?").matcher(text);
            boolean complete = text.stripTrailing().endsWith("]");
            boolean listed = saved.find();
            if (ban == null) {
                return complete && !listed;
            }
            return complete && listed && saved.group(1) != null && OffsetDateTime.parse(saved.group(1), SAVED_TIME)
                    .toEpochSecond() == Math.floorDiv(ban.getCreated().getTime(), 1000L);
        } catch (IOException | DateTimeException unreadable) {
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
