package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.services.PlayerHolds.Part;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;
import java.util.stream.Collectors;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * What one owner took from a player, in the player's own persistent data. It outlives framework versions: never
 * rename, retype or reuse a key, and raise {@link #FORMAT} when the meaning of one changes. A version leaves a
 * record alone if it does not know its format or one of its parts.
 *
 * @param taken epoch milliseconds
 * @param due   whether it is to be given back as soon as the player is alive
 * @param items the bytes of {@link ItemStack#serializeItemsAsBytes} for every slot, never a string: the server
 *              silently drops strings above 65,535 bytes. Null without {@link Part#INVENTORY}
 */
@ApiStatus.Internal
record PlayerHoldRecord(String owner, long taken, boolean due, Set<Part> parts, byte @Nullable [] items,
                        int level, float progress, int total) {
    static final int FORMAT = 1;
    static final NamespacedKey KEY = key("player_hold");
    private static final NamespacedKey FORMAT_KEY = key("format");
    private static final NamespacedKey OWNER = key("owner");
    private static final NamespacedKey TAKEN = key("taken");
    private static final NamespacedKey DUE = key("due");
    private static final NamespacedKey PARTS = key("parts");
    private static final NamespacedKey ITEMS = key("items");
    private static final NamespacedKey LEVEL = key("level");
    private static final NamespacedKey PROGRESS = key("exp");
    private static final NamespacedKey TOTAL = key("total");

    /** A record that must stay as it is. */
    static final class Unreadable extends Exception {
        private static final long serialVersionUID = 1L;
        final boolean newer;

        Unreadable(boolean newer, String reason, @Nullable Throwable cause) {
            super(reason, cause);
            this.newer = newer;
        }
    }

    private static NamespacedKey key(String name) { return new NamespacedKey("ultitools", name); }

    static boolean exists(Player player) { return player.getPersistentDataContainer().has(KEY); }

    /** Whether what the player carries belongs to a game. An unreadable record counts: the originals may be in it. */
    static boolean coversInventory(Player player) {
        if (!exists(player)) { return false; }
        try {
            return read(player).parts.contains(Part.INVENTORY);
        } catch (Unreadable unknown) {
            return true;
        }
    }

    /** The owner, also of a record from a newer version; null if there is none or it cannot be told. */
    static @Nullable String ownerOf(Player player) {
        try {
            PersistentDataContainer data = player.getPersistentDataContainer().get(KEY, PersistentDataType.TAG_CONTAINER);
            return data == null ? null : data.get(OWNER, PersistentDataType.STRING);
        } catch (IllegalArgumentException wrongType) {
            return null;
        }
    }

    static PlayerHoldRecord read(Player player) throws Unreadable {
        try {
            PersistentDataContainer data = required(player.getPersistentDataContainer(), KEY, PersistentDataType.TAG_CONTAINER);
            int format = required(data, FORMAT_KEY, PersistentDataType.INTEGER);
            if (format > FORMAT) { throw new Unreadable(true, "its format is " + format + ", this version reads " + FORMAT, null); }
            Set<Part> parts = EnumSet.noneOf(Part.class);
            for (String name : required(data, PARTS, PersistentDataType.STRING).split(",")) {
                parts.add(Arrays.stream(Part.values()).filter(part -> part.name().equals(name)).findFirst()
                        .orElseThrow(() -> new Unreadable(true, "it contains the unknown part '" + name + "'", null)));
            }
            boolean experience = parts.contains(Part.EXPERIENCE);
            return new PlayerHoldRecord(required(data, OWNER, PersistentDataType.STRING),
                    required(data, TAKEN, PersistentDataType.LONG), data.has(DUE), parts,
                    parts.contains(Part.INVENTORY) ? required(data, ITEMS, PersistentDataType.BYTE_ARRAY) : null,
                    experience ? required(data, LEVEL, PersistentDataType.INTEGER) : 0,
                    experience ? required(data, PROGRESS, PersistentDataType.FLOAT) : 0,
                    experience ? required(data, TOTAL, PersistentDataType.INTEGER) : 0);
        } catch (IllegalArgumentException wrongType) {
            throw new Unreadable(false, "one of its entries has the wrong type", wrongType);
        }
    }

    private static <T> T required(PersistentDataContainer data, NamespacedKey key, PersistentDataType<?, T> type) throws Unreadable {
        T value = data.get(key, type);
        if (value == null) { throw new Unreadable(false, "'" + key.getKey() + "' is missing", null); }
        return value;
    }

    void write(Player player) {
        PersistentDataContainer outer = player.getPersistentDataContainer();
        PersistentDataContainer data = outer.getAdapterContext().newPersistentDataContainer();
        data.set(FORMAT_KEY, PersistentDataType.INTEGER, FORMAT);
        data.set(OWNER, PersistentDataType.STRING, owner);
        data.set(TAKEN, PersistentDataType.LONG, taken);
        if (due) { data.set(DUE, PersistentDataType.BYTE, (byte) 1); }
        data.set(PARTS, PersistentDataType.STRING, parts.stream().map(Part::name).collect(Collectors.joining(",")));
        if (items != null) { data.set(ITEMS, PersistentDataType.BYTE_ARRAY, items); }
        if (parts.contains(Part.EXPERIENCE)) {
            data.set(LEVEL, PersistentDataType.INTEGER, level);
            data.set(PROGRESS, PersistentDataType.FLOAT, progress);
            data.set(TOTAL, PersistentDataType.INTEGER, total);
        }
        outer.set(KEY, PersistentDataType.TAG_CONTAINER, data);
    }

    static void remove(Player player) { player.getPersistentDataContainer().remove(KEY); }

    PlayerHoldRecord asDue() { return new PlayerHoldRecord(owner, taken, true, parts, items, level, progress, total); }

    /** Every slot of an inventory of this size, or null without {@link Part#INVENTORY}. */
    ItemStack @Nullable [] readItems(int slots) throws Unreadable {
        if (items == null) { return null; }
        ItemStack[] stacks;
        try {
            stacks = ItemStack.deserializeItemsFromBytes(items);
        } catch (RuntimeException failure) { // NOPMD - Paper throws unspecified unchecked exceptions for item bytes it cannot read
            // Paper's wording for items saved by a newer Minecraft version; it has no exception type of its own.
            boolean newer = String.valueOf(failure.getMessage()).contains("Newer version");
            throw new Unreadable(newer, newer ? "its items were saved by a newer Minecraft version" : "its items cannot be read", failure);
        }
        if (stacks.length > slots) {
            throw new Unreadable(true, "it has " + stacks.length + " slots, this version " + slots, null);
        }
        return stacks;
    }
}
