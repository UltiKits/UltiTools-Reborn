package com.ultikits.ultitools.utils;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.zip.GZIPInputStream;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.io.BukkitObjectInputStream;
import org.jetbrains.annotations.Nullable;

/**
 * Utility class for ItemStack serialization and deserialization.
 * Uses Base64 encoding of Paper's item bytes for storage.
 *
 * @author wisdomme
 * @version 1.0.0
 * @since 6.2.0
 */
public final class ItemStackUtils {
    private static final Logger LOGGER = Logger.getLogger(ItemStackUtils.class.getName());
    private static final byte PAPER_ARRAY_VERSION = 1;
    private static final String UNREADABLE = "Stored items could not be read";
    private static final String UNWRITABLE = "Items could not be written";

    private ItemStackUtils() {
        // Utility class, prevent instantiation.
    }

    /**
     * Turns an item array, such as {@link #deserializeItems(String)} or {@code Inventory.getContents()} returns, into
     * a list with exactly {@code size} slots, such as the {@code baseline} of a {@code ContainerSpec} needs. A null or
     * empty element and every missing slot becomes {@link ItemStack#empty()}. The stacks themselves are not copied.
     * <p>
     * The other direction needs no helper: {@code container.contents().toArray(ItemStack[]::new)}.
     *
     * @param items the array; check for the null of a failed {@code deserializeItems} first
     * @param size  the number of slots
     * @return a new, modifiable list
     * @throws IllegalArgumentException if {@code size} is negative or an item lies beyond it, which would be lost
     * @since 7.10.0
     */
    public static List<ItemStack> toSlots(@Nullable ItemStack[] items, int size) {
        List<ItemStack> slots = new ArrayList<>(size);
        for (int index = 0; index < Math.max(size, items.length); index++) {
            ItemStack item = index < items.length && items[index] != null ? items[index] : ItemStack.empty();
            if (index < size) {
                slots.add(item);
            } else if (!item.isEmpty()) {
                throw new IllegalArgumentException("Slot " + index + " holds an item, but there are only " + size + " slots");
            }
        }
        return slots;
    }

    /**
     * Serializes an array using Paper's item byte format and Base64 encoding.
     *
     * @param items the array to serialize, including null or empty slots
     * @return the Base64-encoded string, or null for null input or a serialization failure
     */
    public static @Nullable String serializeItems(@Nullable ItemStack @Nullable [] items) {
        if (items == null) {
            return null;
        }
        try {
            return Base64.getEncoder().encodeToString(ItemStack.serializeItemsAsBytes(items));
        } catch (RuntimeException e) { // NOPMD - Paper throws unspecified unchecked exceptions for malformed item bytes
            LOGGER.log(Level.SEVERE, "Failed to serialize ItemStack array", e);
            return null;
        }
    }

    /**
     * Deserializes a Base64-encoded array of Paper item bytes, accepting MIME line breaks.
     * Empty items are returned as null slots. Legacy Bukkit object streams saved by 6.x are also accepted.
     *
     * @param data the Base64-encoded string
     * @return the item array, or null for absent input or a deserialization failure
     */
    public static @Nullable ItemStack @Nullable [] deserializeItems(@Nullable String data) {
        if (data == null || data.isEmpty()) {
            return null;
        }
        try {
            byte[] bytes = Base64.getMimeDecoder().decode(data);
            return emptySlotsAsNull(isLegacy(bytes) ? readLegacy(bytes, false) : ItemStack.deserializeItemsFromBytes(bytes));
        } catch (ItemSerializationException | RuntimeException e) { // NOPMD - Paper throws unspecified unchecked exceptions for malformed item bytes
            LOGGER.log(Level.SEVERE, "Failed to deserialize ItemStack array", e);
            return null;
        }
    }

    private static boolean isLegacy(byte[] bytes) {
        return bytes.length >= 2 && bytes[0] == (byte) 0xAC && bytes[1] == (byte) 0xED;
    }

    private static ItemStack[] emptySlotsAsNull(ItemStack[] items) {
        for (int index = 0; index < items.length; index++) {
            if (items[index] != null && items[index].isEmpty()) {
                items[index] = null;
            }
        }
        return items;
    }

    @SuppressWarnings("deprecation")
    private static ItemStack[] readLegacy(byte[] bytes, boolean refuseRemainder) throws ItemSerializationException {
        int slot = -1;
        ByteArrayInputStream source = new ByteArrayInputStream(bytes);
        try (BukkitObjectInputStream input = new BukkitObjectInputStream(source)) {
            ItemStack[] items = new ItemStack[input.readInt()];
            for (slot = 0; slot < items.length; slot++) {
                items[slot] = (ItemStack) input.readObject();
            }
            if (refuseRemainder && source.available() > 0) {
                throw dataAfterLastSlot(items.length);
            }
            return items;
        } catch (IOException | ClassNotFoundException | RuntimeException e) { // NOPMD - Bukkit throws unspecified unchecked exceptions for malformed items
            throw slot < 0 ? new ItemSerializationException(UNREADABLE, e)
                    : new ItemSerializationException(UNREADABLE, slot, e);
        }
    }

    /**
     * Serializes an array like {@link #serializeItems(ItemStack[])}, but reports a failure to the caller
     * instead of logging it and returning null.
     *
     * @param items the array to serialize, including null or empty slots
     * @return the Base64-encoded string, or null only for null input
     * @throws ItemSerializationException if an item cannot be written; it names the first such slot
     * @since 7.10.0
     */
    public static @Nullable String serializeItemsOrThrow(@Nullable ItemStack @Nullable [] items)
            throws ItemSerializationException {
        if (items == null) {
            return null;
        }
        try {
            return Base64.getEncoder().encodeToString(ItemStack.serializeItemsAsBytes(items));
        } catch (RuntimeException e) { // NOPMD - Paper throws unspecified unchecked exceptions for items it cannot write
            for (int slot = 0; slot < items.length; slot++) {
                try {
                    ItemStack.serializeItemsAsBytes(new ItemStack[] {items[slot]});
                } catch (RuntimeException slotFailure) { // NOPMD - this is the slot that Paper refuses
                    throw new ItemSerializationException(UNWRITABLE, slot, slotFailure);
                }
            }
            throw new ItemSerializationException(UNWRITABLE, e);
        }
    }

    /**
     * Deserializes an array like {@link #deserializeItems(String)}, but tells "nothing stored" from "could not
     * be read". It accepts the same formats, including the 6.x object stream, and does not log.
     * <p>
     * Read first and change the inventory only after this returns, so damaged data never costs a player
     * their items:
     * <pre>{@code
     * ItemStack[] items = ItemStackUtils.deserializeItemsOrThrow(stored); // throws before anything is cleared
     * if (items != null) {
     *     inventory.setContents(items);
     * }
     * }</pre>
     * It is stricter than {@link #deserializeItems(String)} in three cases that show the text was damaged:
     * characters that are neither Base64 nor whitespace, bytes left over after the last slot, and an item whose
     * bytes no longer match their checksum or hold no item. The 6.x object stream has no checksum, so a change
     * that still decodes is not noticed there.
     *
     * @param data the Base64-encoded string
     * @return the item array with empty items as null slots, or null only for null or empty input
     * @throws ItemSerializationException if the data is damaged or was written by a newer game version; it
     *         names the first slot that failed when that is known
     * @since 7.10.0
     */
    public static @Nullable ItemStack @Nullable [] deserializeItemsOrThrow(@Nullable String data)
            throws ItemSerializationException {
        if (data == null || data.isEmpty()) {
            return null;
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(data.replaceAll("\\s", ""));
        } catch (IllegalArgumentException e) {
            throw new ItemSerializationException(UNREADABLE + ": the text is not valid Base64", e);
        }
        return emptySlotsAsNull(isLegacy(bytes) ? readLegacy(bytes, true) : readSlots(bytes));
    }

    /**
     * Reads Paper's item array slot by slot, so that a failure can name its slot. The layout is that of
     * {@link ItemStack#serializeItemsAsBytes(ItemStack[])}: a version byte, the slot count, then for each slot
     * the length of its item bytes, 0 for an empty slot, and those bytes. Paper reads any other version itself.
     */
    private static ItemStack[] readSlots(byte[] bytes) throws ItemSerializationException {
        ByteBuffer input = ByteBuffer.wrap(bytes);
        if (bytes.length < 1 + Integer.BYTES || input.get() != PAPER_ARRAY_VERSION) {
            return readOtherVersion(bytes);
        }
        int count = input.getInt();
        if (count < 0 || count > input.remaining() / Integer.BYTES) {
            throw new ItemSerializationException(UNREADABLE + ": the data ends before its " + count + " slots", null);
        }
        ItemStack[] items = new ItemStack[count];
        for (int slot = 0; slot < count; slot++) {
            items[slot] = readSlot(input, slot);
        }
        if (input.hasRemaining()) {
            throw dataAfterLastSlot(count);
        }
        return items;
    }

    private static ItemSerializationException dataAfterLastSlot(int count) {
        return new ItemSerializationException(UNREADABLE + ": there is data after the last of its " + count
                + " slots", null);
    }

    private static ItemStack[] readOtherVersion(byte[] bytes) throws ItemSerializationException {
        try {
            return ItemStack.deserializeItemsFromBytes(bytes);
        } catch (RuntimeException e) { // NOPMD - Paper throws unspecified unchecked exceptions for malformed item bytes
            throw new ItemSerializationException(UNREADABLE, e);
        }
    }

    private static @Nullable ItemStack readSlot(ByteBuffer input, int slot) throws ItemSerializationException {
        int length = input.remaining() < Integer.BYTES ? -1 : input.getInt();
        if (length < 0 || length > input.remaining()) {
            throw new ItemSerializationException(UNREADABLE + ": the data is cut off", slot, null);
        }
        if (length == 0) {
            return null;
        }
        byte[] item = new byte[length];
        input.get(item);
        ItemStack read;
        try {
            verifyChecksum(item);
            read = ItemStack.deserializeBytes(item);
        } catch (IOException | RuntimeException e) { // NOPMD - Paper throws unspecified unchecked exceptions for malformed item bytes
            throw new ItemSerializationException(UNREADABLE, slot, e);
        }
        if (read.isEmpty()) {
            // An empty slot is stored without item bytes, so these bytes described an item.
            throw new ItemSerializationException(UNREADABLE + ": the item data holds no item", slot, null);
        }
        return read;
    }

    /**
     * Paper stores each item as gzip data but stops reading before its checksum, so altered bytes can decode to a
     * different item, or to none. Reading to the end makes the JDK compare the checksum.
     */
    private static void verifyChecksum(byte[] item) throws IOException {
        if (item.length >= 2 && item[0] == (byte) 0x1F && item[1] == (byte) 0x8B) {
            try (GZIPInputStream input = new GZIPInputStream(new ByteArrayInputStream(item))) {
                input.transferTo(OutputStream.nullOutputStream());
            }
        }
    }

    /**
     * Serializes a single ItemStack to a Base64-encoded string.
     *
     * @param item the item to serialize
     * @return the Base64-encoded string, or null for null input or a serialization failure
     */
    public static @Nullable String serializeItem(@Nullable ItemStack item) {
        if (item == null) {
            return null;
        }
        return serializeItems(new ItemStack[] {item});
    }

    /**
     * Deserializes a Base64-encoded string back to a single ItemStack.
     *
     * @param data the Base64-encoded string
     * @return the first item, or null for a deserialization failure, empty array or empty slot
     */
    public static @Nullable ItemStack deserializeItem(@Nullable String data) {
        ItemStack[] items = deserializeItems(data);
        if (items != null && items.length > 0) {
            return items[0];
        }
        return null;
    }

    /**
     * Serializes a single item like {@link #serializeItem(ItemStack)}, but reports a failure to the caller
     * instead of logging it and returning null.
     *
     * @param item the item to serialize
     * @return the Base64-encoded string, or null only for null input
     * @throws ItemSerializationException if the item cannot be written
     * @since 7.10.0
     */
    public static @Nullable String serializeItemOrThrow(@Nullable ItemStack item) throws ItemSerializationException {
        return item == null ? null : serializeItemsOrThrow(new ItemStack[] {item});
    }

    /**
     * Deserializes a single item like {@link #deserializeItem(String)}, but tells "no item" from "could not be
     * read". See {@link #deserializeItemsOrThrow(String)} for what counts as damaged.
     *
     * @param data the Base64-encoded string
     * @return the first item, or null when nothing is stored, the array is empty or its first slot is empty
     * @throws ItemSerializationException if the data is damaged or was written by a newer game version
     * @since 7.10.0
     */
    public static @Nullable ItemStack deserializeItemOrThrow(@Nullable String data) throws ItemSerializationException {
        ItemStack[] items = deserializeItemsOrThrow(data);
        return items == null || items.length == 0 ? null : items[0];
    }

    /**
     * Checks whether a string can be deserialized as an item array.
     *
     * @param data the Base64-encoded string to check
     * @return true if the string can be deserialized, false otherwise
     */
    public static boolean isValidSerialized(@Nullable String data) {
        if (data == null || data.isEmpty()) {
            return false;
        }
        return deserializeItems(data) != null;
    }
}
