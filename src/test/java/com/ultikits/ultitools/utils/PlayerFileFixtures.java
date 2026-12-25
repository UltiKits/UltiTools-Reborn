package com.ultikits.ultitools.utils;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.zip.GZIPOutputStream;

/** Writes player and statistics files laid out as Paper 26.3 saves them. */
final class PlayerFileFixtures {

    private PlayerFileFixtures() { }

    /** A player file with every NBT tag type around the values the directory reads. */
    static void player(Path world, UUID id, String name, long firstPlayed, long lastSeen, byte[] filler)
            throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(bytes))) {
            tag(out, 10, "");
            tag(out, 1, "OnGround"); out.writeByte(1);
            tag(out, 2, "Air"); out.writeShort(300);
            tag(out, 3, "DataVersion"); out.writeInt(4800);
            tag(out, 4, "Seed"); out.writeLong(7);
            tag(out, 5, "Health"); out.writeFloat(20);
            tag(out, 6, "fall_distance"); out.writeDouble(0);
            tag(out, 7, "filler"); out.writeInt(filler.length); out.write(filler);
            tag(out, 11, "UUID"); out.writeInt(4); out.write(new byte[16]);
            tag(out, 12, "longs"); out.writeInt(1); out.writeLong(1);
            tag(out, 9, "empty"); out.writeByte(0); out.writeInt(0);
            tag(out, 9, "Inventory"); out.writeByte(10); out.writeInt(2);
            for (int i = 0; i < 2; i++) {
                tag(out, 8, "lastKnownName"); out.writeUTF("not-the-player");
                tag(out, 10, "bukkit"); tag(out, 4, "firstPlayed"); out.writeLong(1); out.writeByte(0);
                out.writeByte(0);
            }
            tag(out, 10, "bukkit");
            tag(out, 3, "newExp"); out.writeInt(0);
            tag(out, 4, "firstPlayed"); out.writeLong(firstPlayed);
            tag(out, 4, "lastPlayed"); out.writeLong(lastSeen);
            if (name != null) {
                tag(out, 8, "lastKnownName"); out.writeUTF(name);
            }
            out.writeByte(0);
            tag(out, 10, "Paper"); tag(out, 4, "LastSeen"); out.writeLong(lastSeen); out.writeByte(0);
            out.writeByte(0);
        }
        write(world.resolve("players/data").resolve(id + ".dat"), bytes.toByteArray());
    }

    /** Writes the tags inside the unnamed root of a player file. */
    interface Tags {
        void write(DataOutputStream out) throws IOException;
    }

    static void raw(Path world, UUID id, Tags tags) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(bytes))) {
            tag(out, 10, "");
            tags.write(out);
            out.writeByte(0);
        }
        write(world.resolve("players/data").resolve(id + ".dat"), bytes.toByteArray());
    }

    /** A file last written before Paper recorded {@code LastSeen}. */
    static void old(Path world, UUID id, String name, Long lastPlayed) throws IOException {
        raw(world, id, out -> {
            tag(out, 10, "bukkit");
            tag(out, 8, "lastKnownName"); out.writeUTF(name);
            if (lastPlayed != null) {
                tag(out, 4, "lastPlayed"); out.writeLong(lastPlayed);
            }
            out.writeByte(0);
        });
    }

    static void statistics(Path world, UUID id, String custom) throws IOException {
        write(world.resolve("players/stats").resolve(id + ".json"),
                ("{\"stats\":{\"minecraft:custom\":" + custom + "},\"DataVersion\":4800}").getBytes());
    }

    static void write(Path file, byte[] content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.write(file, content);
    }

    static void tag(DataOutputStream out, int type, String name) throws IOException {
        out.writeByte(type);
        out.writeUTF(name);
    }
}
