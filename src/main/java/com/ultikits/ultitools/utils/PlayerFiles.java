package com.ultikits.ultitools.utils;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.Reader;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.zip.GZIPInputStream;

/**
 * Reads the few facts the player directory needs from the player files of the main world. Never call it on the server
 * thread.
 * <p>
 * It does not go through {@code OfflinePlayer}: on Paper 26.3 every one of its getters decompresses and converts the
 * whole player file again, looks the player up in a map only the server thread may use, and copies a damaged file into
 * the world folder on every read. This class opens each file once and never writes. Package-private framework
 * plumbing; not for module use.
 */
final class PlayerFiles {

    /** The folders of Minecraft 26.1 and later, and those before it. */
    private static final String DATA = "players/data";
    private static final String STATISTICS = "players/stats";
    private static final String OLD_DATA = "playerdata";
    private static final String OLD_STATISTICS = "stats";
    private static final String SUFFIX = ".dat";
    /** The only values kept in memory, whatever else a file holds. */
    private static final Set<String> KEYS = Set.of("lastKnownName", "firstPlayed", "lastPlayed", "LastSeen");
    private static final int COMPOUND = 10;
    private static final int LIST = 9;
    /** The nesting limit of Minecraft's own NBT reader. */
    private static final int MAX_DEPTH = 512;
    private static final int TICKS_PER_SECOND = 20;

    private final Supplier<Path> levelDirectory;

    /** @param levelDirectory the main world's folder */
    PlayerFiles(Supplier<Path> levelDirectory) {
        this.levelDirectory = levelDirectory;
    }

    /** What one player file says; {@code null} for what it does not. */
    record Saved(String name, Long firstSeen, Long lastSeen) { }

    /** Offline statistics, all {@code null} when the player has no readable statistics file. */
    record Statistics(Long playSeconds, Long deaths, Long playerKills, Long mobKills, Long sessions) {
        private static final Statistics UNKNOWN = new Statistics(null, null, null, null, null);
    }

    /** @return the ids that have a player file */
    List<UUID> ids() throws IOException {
        List<UUID> ids = new ArrayList<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(folder(DATA, OLD_DATA), "*" + SUFFIX)) {
            for (Path file : files) {
                String name = file.getFileName().toString();
                String id = name.substring(0, name.length() - SUFFIX.length());
                if (ContractPrimitives.MC_UUID.matcher(id).matches()) {
                    ids.add(UUID.fromString(id));
                }
            }
        } catch (java.nio.file.DirectoryIteratorException failure) {
            throw failure.getCause();
        }
        return ids;
    }

    boolean exists(UUID id) {
        return Files.isRegularFile(dataFile(id));
    }

    /** @return what the file says; a file without a last visit counts as last seen when it was written, as on Paper */
    Saved read(UUID id) throws IOException {
        Path file = dataFile(id);
        Map<String, Object> values = new HashMap<>();
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(
                new GZIPInputStream(Files.newInputStream(file), 8192)))) {
            if (in.readByte() != COMPOUND) {
                throw new IOException("not a compound tag");
            }
            in.readUTF();
            int sections = 0;
            int type;
            while (sections < 2 && (type = in.readByte()) != 0) {
                String name = in.readUTF();
                if (type == COMPOUND && ("bukkit".equals(name) || "Paper".equals(name))) {
                    section(in, values);
                    sections++;
                } else {
                    skip(in, type, 1);
                }
            }
        }
        Long lastSeen = values.get("LastSeen") instanceof Long paper ? paper : positive(values.get("lastPlayed"));
        return new Saved(values.get("lastKnownName") instanceof String name ? name : null,
                positive(values.get("firstPlayed")),
                lastSeen == null ? Long.valueOf(Files.getLastModifiedTime(file).toMillis()) : lastSeen);
    }

    /**
     * @return the player's saved statistics; a counter the file does not mention is 0. A file without a
     *         {@code stats} section is one from before Minecraft 1.13, which the server converts when the player joins
     */
    Statistics statistics(UUID id) {
        Path file = folder(STATISTICS, OLD_STATISTICS).resolve(id + ".json");
        try (Reader reader = Files.newBufferedReader(file)) {
            JsonObject stats = JsonParser.parseReader(reader).getAsJsonObject().getAsJsonObject("stats");
            if (stats == null) {
                return Statistics.UNKNOWN;
            }
            JsonElement section = stats.get("minecraft:custom");
            JsonObject custom = section == null ? new JsonObject() : section.getAsJsonObject();
            // Files last written before Minecraft 1.17 use the older name.
            long ticks = custom.has("minecraft:play_time") ? count(custom, "play_time")
                    : count(custom, "play_one_minute");
            return new Statistics(ticks / TICKS_PER_SECOND, count(custom, "deaths"), count(custom, "player_kills"),
                    count(custom, "mob_kills"), count(custom, "leave_game"));
        } catch (IOException | RuntimeException unreadable) {
            return Statistics.UNKNOWN;
        }
    }

    private Path dataFile(UUID id) {
        return folder(DATA, OLD_DATA).resolve(id + SUFFIX);
    }

    /** The server creates its player folder when it starts, and Minecraft 26.1 moves the old one. */
    private Path folder(String name, String oldName) {
        Path level = levelDirectory.get();
        return level.resolve(Files.isDirectory(level.resolve(DATA)) ? name : oldName);
    }

    private static long count(JsonObject custom, String name) {
        JsonElement value = custom.get("minecraft:" + name);
        return value == null ? 0L : value.getAsLong();
    }

    private static Long positive(Object value) {
        return value instanceof Long number && number > 0 ? number : null;
    }

    private static void section(DataInputStream in, Map<String, Object> values) throws IOException {
        int type;
        while ((type = in.readByte()) != 0) {
            String name = in.readUTF();
            if (type == 4 && KEYS.contains(name)) {
                values.put(name, in.readLong());
            } else if (type == 8 && KEYS.contains(name)) {
                values.put(name, in.readUTF());
            } else {
                skip(in, type, 2);
            }
        }
    }

    /** Skips the payload of one NBT tag. */
    private static void skip(DataInputStream in, int type, int depth) throws IOException {
        if (depth > MAX_DEPTH) {
            throw new IOException("nested too deeply");
        }
        switch (type) {
            case 1, 2, 3, 4, 5, 6 -> in.skipNBytes(width(type));
            case 7 -> in.skipNBytes(in.readInt());
            case 8 -> in.skipNBytes(in.readUnsignedShort());
            case LIST -> {
                int element = in.readByte();
                int size = in.readInt();
                in.skipNBytes((long) width(element) * size);
                for (int i = 0; element > 6 && i < size; i++) {
                    skip(in, element, depth + 1);
                }
            }
            case COMPOUND -> {
                int child;
                while ((child = in.readByte()) != 0) {
                    in.skipNBytes(in.readUnsignedShort());
                    skip(in, child, depth + 1);
                }
            }
            case 11 -> in.skipNBytes(4L * in.readInt());
            case 12 -> in.skipNBytes(8L * in.readInt());
            default -> throw new IOException("unknown tag type");
        }
    }

    /** @return the size of a number tag's payload, or 0 for any other type */
    private static int width(int type) {
        return switch (type) {
            case 1 -> 1;
            case 2 -> 2;
            case 3, 5 -> 4;
            case 4, 6 -> 8;
            default -> 0;
        };
    }
}
