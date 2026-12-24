package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.ultikits.testfixtures.storeditems.StoredKit;
import com.ultikits.ultitools.ui.ContainerSpec;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.OptionalInt;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipException;
import net.kyori.adventure.text.Component;
import org.assertj.core.api.AbstractThrowableAssert;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.io.BukkitObjectOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockito.MockedStatic;
import org.yaml.snakeyaml.external.biz.base64Coder.Base64Coder;

@Timeout(30)
class ItemStackUtilsTest {
    private static final NamespacedKey TOKEN = new NamespacedKey("sample", "token");

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
    }

    @AfterEach
    void tearDown() {
        MockBukkitHelper.safeUnmock();
    }

    @Test
    void serializeItems_newFormat_roundTripsComponentsMarkersAndNullSlots() {
        ItemStack original = namedItem();
        String encoded = ItemStackUtils.serializeItems(new ItemStack[] {original, null, ItemStack.empty()});
        assertThat(encoded).isNotNull().doesNotContain("\n");
        byte[] bytes = Base64.getDecoder().decode(encoded);
        assertThat(bytes).isEqualTo(ItemStack.serializeItemsAsBytes(new ItemStack[] {original, null, ItemStack.empty()}));
        ItemStack[] restored = ItemStackUtils.deserializeItems(encoded);
        assertThat(restored).hasSize(3);
        assertNamedItem(restored[0]);
        assertThat(restored[1]).isNull();
        assertThat(restored[2]).isNull();
    }

    @Test
    void serializeItem_singleItem_roundTrips() {
        ItemStack restored = ItemStackUtils.deserializeItem(ItemStackUtils.serializeItem(namedItem()));
        assertNamedItem(restored);
    }

    @Test
    void toSlots_fillsEverySlotAndRoundTripsThroughStorage() {
        ItemStack[] stored = ItemStackUtils.deserializeItems(
                ItemStackUtils.serializeItems(new ItemStack[] {null, namedItem()}));
        List<ItemStack> slots = ItemStackUtils.toSlots(stored, 4);
        assertThat(slots).hasSize(4).doesNotContainNull();
        assertNamedItem(slots.get(1));
        assertThat(List.of(slots.get(0), slots.get(2), slots.get(3))).allMatch(ItemStack::isEmpty);

        assertThat(ContainerSpec.template(4).baseline(slots).build().baseline()).isEqualTo(slots);
        ItemStack[] again = ItemStackUtils.deserializeItems(
                ItemStackUtils.serializeItems(slots.toArray(ItemStack[]::new)));
        assertThat(ItemStackUtils.toSlots(again, 4)).isEqualTo(slots);
    }

    @Test
    void toSlots_dropsEmptySlotsBeyondTheSizeButNeverAnItem() {
        assertThat(ItemStackUtils.toSlots(new ItemStack[] {namedItem(), null, ItemStack.empty()}, 1)).hasSize(1);
        assertThatThrownBy(() -> ItemStackUtils.toSlots(new ItemStack[] {null, null, namedItem()}, 2))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Slot 2");
        assertThatThrownBy(() -> ItemStackUtils.toSlots(new ItemStack[0], -1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void serializeItems_nullInput_returnsNull() {
        assertThat(ItemStackUtils.serializeItems(null)).isNull();
        assertThat(ItemStackUtils.serializeItem(null)).isNull();
    }

    @Test
    void serializeItems_paperFailure_returnsNull() {
        try (MockedStatic<ItemStack> stacks = mockStatic(ItemStack.class)) {
            stacks.when(() -> ItemStack.serializeItemsAsBytes(any(ItemStack[].class)))
                    .thenThrow(new IllegalStateException("Paper write failed"));
            assertThat(ItemStackUtils.serializeItems(new ItemStack[0])).isNull();
        }
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"a", "AQ==", "!!!!"})
    void deserializeItems_absentOrMalformedInput_returnsNull(String encoded) {
        assertThat(ItemStackUtils.deserializeItems(encoded)).isNull();
        assertThat(ItemStackUtils.deserializeItem(encoded)).isNull();
        assertThat(ItemStackUtils.isValidSerialized(encoded)).isFalse();
    }

    @Test
    void deserializeItems_nonItemBytes_returnsNull() {
        String encoded = Base64.getEncoder().encodeToString("bad".getBytes(StandardCharsets.UTF_8));
        assertThat(ItemStackUtils.deserializeItems(encoded)).isNull();
    }

    @Test
    void deserializeItems_mimeLineBreaks_areAccepted() {
        byte[] bytes = ItemStack.serializeItemsAsBytes(new ItemStack[] {namedItem()});
        String encoded = Base64.getMimeEncoder(76, new byte[] {'\r', '\n'}).encodeToString(bytes);
        assertThat(encoded).contains("\r\n");
        assertNamedItem(ItemStackUtils.deserializeItem(encoded));
    }

    @Test
    void serializeItems_emptyArray_roundTripsAndHasNoFirstItem() {
        String encoded = ItemStackUtils.serializeItems(new ItemStack[0]);
        assertThat(ItemStackUtils.deserializeItems(encoded)).isEmpty();
        assertThat(ItemStackUtils.deserializeItem(encoded)).isNull();
        assertThat(ItemStackUtils.isValidSerialized(encoded)).isTrue();
    }

    @Test
    void isValidSerialized_itemArray_returnsTrue() {
        assertThat(ItemStackUtils.isValidSerialized(ItemStackUtils.serializeItem(namedItem()))).isTrue();
    }

    @Test
    void deserializeItems_legacyLineWrappedStream_roundTripsItemsAndNullSlots() throws IOException {
        String encoded = legacyString(new ItemStack[] {namedItem(), null});
        assertThat(encoded).contains("\n");
        assertThat(Base64.getMimeDecoder().decode(encoded)).startsWith((byte) 0xAC, (byte) 0xED);
        ItemStack[] restored = ItemStackUtils.deserializeItems(encoded);
        assertThat(restored).hasSize(2);
        assertNamedItem(restored[0]);
        assertThat(restored[1]).isNull();
        assertThat(ItemStackUtils.isValidSerialized(encoded)).isTrue();
    }

    /**
     * Reads captured bytes written by a 6.x module on Paper 1.21.11, not bytes generated by MockBukkit.
     * This sample has one occupied slot and no empty slots. Reading it proves the legacy stream path,
     * object-wrapper resolution and slot layout; MockBukkit does not run Paper's data fixer.
     * Upgrading named, enchanted, marked and container items from 1.21.11 must be proved by real-server UAT.
     */
    @Test
    void deserializeItems_real6xPaperString_usesLegacyReaderAndPreservesSlots() throws IOException {
        String encoded;
        try (InputStream input = ItemStackUtilsTest.class.getResourceAsStream(
                "/itemstackutils/legacy-6x-paper-1.21.11.txt")) {
            assertThat(input).isNotNull();
            encoded = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        byte[] bytes = Base64.getMimeDecoder().decode(encoded);
        assertThat(bytes).startsWith((byte) 0xAC, (byte) 0xED);
        // The new-format reader rejects the same bytes, so success below must use readLegacy.
        assertThatThrownBy(() -> ItemStack.deserializeItemsFromBytes(bytes)).isInstanceOf(IllegalArgumentException.class);
        ItemStack[] restored = ItemStackUtils.deserializeItems(encoded);
        assertThat(restored).hasSize(1).doesNotContainNull();
        assertThat(restored[0].getType()).isEqualTo(Material.STONE);
        assertThat(restored[0].getAmount()).isEqualTo(1);
        assertThat(ItemStackUtils.isValidSerialized(encoded)).isTrue();
    }

    @Test
    void deserializeItems_legacyWrongObjectType_returnsNull() throws IOException {
        assertThat(ItemStackUtils.deserializeItems(legacyString(new Object[] {"not an item"}))).isNull();
    }

    @Test
    void deserializeItems_legacyTruncatedStream_returnsNull() {
        String encoded = Base64.getEncoder().encodeToString(new byte[] {(byte) 0xAC, (byte) 0xED});
        assertThat(ItemStackUtils.deserializeItems(encoded)).isNull();
    }

    @Test
    void orThrow_roundTrip_matchesTheOlderMethods() throws ItemSerializationException {
        ItemStack[] items = {namedItem(), null, ItemStack.empty()};
        String encoded = ItemStackUtils.serializeItemsOrThrow(items);
        assertThat(encoded).isEqualTo(ItemStackUtils.serializeItems(items));
        ItemStack[] restored = ItemStackUtils.deserializeItemsOrThrow(encoded);
        assertThat(restored).hasSize(3);
        assertNamedItem(restored[0]);
        assertThat(restored[1]).isNull();
        assertThat(restored[2]).isNull();
        assertNamedItem(ItemStackUtils.deserializeItemOrThrow(ItemStackUtils.serializeItemOrThrow(namedItem())));
    }

    @Test
    void orThrow_nothingStored_isNotAFailure() throws ItemSerializationException {
        for (String absent : new String[] {null, ""}) {
            assertThat(ItemStackUtils.deserializeItemsOrThrow(absent)).isNull();
            assertThat(ItemStackUtils.deserializeItemOrThrow(absent)).isNull();
        }
        assertThat(ItemStackUtils.serializeItemsOrThrow(null)).isNull();
        assertThat(ItemStackUtils.serializeItemOrThrow(null)).isNull();
        String noSlots = ItemStackUtils.serializeItemsOrThrow(new ItemStack[0]);
        assertThat(ItemStackUtils.deserializeItemsOrThrow(noSlots)).isEmpty();
        assertThat(ItemStackUtils.deserializeItemOrThrow(noSlots)).isNull();
        assertThat(ItemStackUtils.deserializeItemOrThrow(
                ItemStackUtils.serializeItemsOrThrow(new ItemStack[] {null, namedItem()}))).isNull();
    }

    @Test
    void deserializeItemsOrThrow_damagedItem_namesItsSlot() {
        byte[] bytes = ItemStack.serializeItemsAsBytes(new ItemStack[] {namedItem(), null, namedItem()});
        int first = ByteBuffer.wrap(bytes).getInt(5);
        // Version and count take 5 bytes, slot 0 a length and its item, slot 1 a zero length, slot 2 its length.
        int damaged = 5 + Integer.BYTES + first + Integer.BYTES + Integer.BYTES;
        bytes[damaged] ^= 0x55;
        assertUnreadable(Base64.getEncoder().encodeToString(bytes), 2)
                .hasMessage("Stored items could not be read at slot 2 (the first slot is 0)")
                .hasCauseInstanceOf(RuntimeException.class);
    }

    @Test
    void deserializeItemsOrThrow_cutOffData_namesTheIncompleteSlot() {
        // The last byte belongs to an item in the first array and to the length field of an empty slot in the second.
        for (ItemStack[] items : List.of(new ItemStack[] {null, namedItem()}, new ItemStack[] {namedItem(), null})) {
            byte[] bytes = ItemStack.serializeItemsAsBytes(items);
            assertUnreadable(Base64.getEncoder().encodeToString(Arrays.copyOf(bytes, bytes.length - 1)), 1)
                    .hasMessage("Stored items could not be read: the data is cut off at slot 1 (the first slot is 0)");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"a", "AQ==", "!!!!", " ", "AQAAAAA=?", "AgAAAAA=", "AX////8=", "Af////8="})
    void deserializeItemsOrThrow_damageOutsideASlot_reportsNoSlot(String encoded) {
        assertUnreadable(encoded, -1);
    }

    @Test
    void deserializeItemsOrThrow_smallerSlotCount_isNotReadAsFewerItems() {
        byte[] bytes = ItemStack.serializeItemsAsBytes(new ItemStack[] {null, namedItem()});
        bytes[4] = 1;
        String encoded = Base64.getEncoder().encodeToString(bytes);
        assertThat(ItemStackUtils.deserializeItems(encoded)).as("the older method drops the item").hasSize(1);
        assertUnreadable(encoded, -1);
    }

    @Test
    void deserializeItemsOrThrow_itemBytesWithoutAnItem_areNotReadAsAnEmptySlot() {
        String encoded = ItemStackUtils.serializeItems(new ItemStack[] {null, namedItem()});
        ItemStack empty = ItemStack.empty();
        try (MockedStatic<ItemStack> stacks = mockStatic(ItemStack.class, CALLS_REAL_METHODS)) {
            // Paper returns an empty item when the decoded data lost its item type.
            stacks.when(() -> ItemStack.deserializeBytes(any())).thenReturn(empty);
            assertUnreadable(encoded, 1).hasMessage(
                    "Stored items could not be read: the item data holds no item at slot 1 (the first slot is 0)");
        }
    }

    @Test
    void deserializeItemsOrThrow_itemWithWrongChecksum_isReportedAlthoughPaperReadsIt() throws Exception {
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        try (GZIPOutputStream output = new GZIPOutputStream(compressed)) {
            output.write("item data".getBytes(StandardCharsets.UTF_8));
        }
        byte[] item = compressed.toByteArray();
        byte[] altered = item.clone();
        altered[altered.length - 8] ^= (byte) 0xFF;
        ItemStack read = namedItem();
        try (MockedStatic<ItemStack> stacks = mockStatic(ItemStack.class, CALLS_REAL_METHODS)) {
            stacks.when(() -> ItemStack.deserializeBytes(any())).thenReturn(read);
            assertThat(ItemStackUtils.deserializeItemsOrThrow(oneSlot(item))).containsExactly(read);
            assertUnreadable(oneSlot(altered), 0).hasCauseInstanceOf(ZipException.class);
        }
    }

    @Test
    void deserializeItemsOrThrow_legacyDataAfterTheLastSlot_isReported() throws Exception {
        byte[] whole = Base64.getMimeDecoder().decode(legacyString(new Object[] {namedItem()}));
        String trailing = Base64.getEncoder().encodeToString(Arrays.copyOf(whole, whole.length + 7));
        String smallerCount = legacyString(1, namedItem(), namedItem());
        for (String encoded : List.of(trailing, smallerCount)) {
            assertThat(ItemStackUtils.deserializeItems(encoded)).as("the older method is unchanged").hasSize(1);
            assertUnreadable(encoded, -1)
                    .hasMessage("Stored items could not be read: there is data after the last of its 1 slots");
        }
    }

    @Test
    void deserializeItemsOrThrow_real6xPaperString_hasNoRemainder() throws Exception {
        try (InputStream input = ItemStackUtilsTest.class.getResourceAsStream(
                "/itemstackutils/legacy-6x-paper-1.21.11.txt")) {
            String encoded = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            assertThat(ItemStackUtils.deserializeItemsOrThrow(encoded)).hasSize(1).doesNotContainNull();
        }
        assertThat(ItemStackUtils.deserializeItemsOrThrow(legacyString(new Object[0]))).isEmpty();
    }

    @Test
    void deserializeItemsOrThrow_lineBreaks_areAccepted() throws ItemSerializationException {
        byte[] bytes = ItemStack.serializeItemsAsBytes(new ItemStack[] {namedItem()});
        String encoded = Base64.getMimeEncoder(76, new byte[] {'\r', '\n'}).encodeToString(bytes);
        assertThat(encoded).contains("\r\n");
        assertNamedItem(ItemStackUtils.deserializeItemOrThrow(encoded + "\n"));
    }

    @Test
    void deserializeItemsOrThrow_legacyStream_isReadAndNamesTheDamagedSlot() throws Exception {
        ItemStack[] restored = ItemStackUtils.deserializeItemsOrThrow(legacyString(new Object[] {namedItem(), null}));
        assertThat(restored).hasSize(2);
        assertNamedItem(restored[0]);
        assertThat(restored[1]).isNull();
        assertUnreadable(legacyString(new Object[] {namedItem(), "not an item"}), 1);
        assertUnreadable(Base64.getEncoder().encodeToString(new byte[] {(byte) 0xAC, (byte) 0xED}), -1);
    }

    @Test
    void serializeItemsOrThrow_refusedItem_namesItsSlot() {
        ItemStack refused = mock(ItemStack.class);
        IllegalStateException failure = new IllegalStateException("Paper write failed");
        when(refused.serializeAsBytes()).thenThrow(failure);
        assertThatExceptionOfType(ItemSerializationException.class)
                .isThrownBy(() -> ItemStackUtils.serializeItemsOrThrow(new ItemStack[] {null, namedItem(), refused}))
                .withMessage("Items could not be written at slot 2 (the first slot is 0)")
                .withCause(failure)
                .satisfies(thrown -> assertThat(thrown.getSlot()).hasValue(2));
    }

    @Test
    void orThrow_newerItemArrayVersion_isReadByPaper() throws ItemSerializationException {
        byte[] newer = {2, 0, 0, 0, 0};
        ItemStack[] items = {namedItem()};
        try (MockedStatic<ItemStack> stacks = mockStatic(ItemStack.class)) {
            stacks.when(() -> ItemStack.deserializeItemsFromBytes(newer)).thenReturn(items);
            assertThat(ItemStackUtils.deserializeItemsOrThrow(Base64.getEncoder().encodeToString(newer)))
                    .isSameAs(items);
        }
    }

    @Test
    void thirdPartyRestore_keepsTheInventoryWhenTheStoredTextIsDamaged() throws ItemSerializationException {
        Inventory inventory = Bukkit.createInventory(null, 9);
        inventory.setItem(4, namedItem());
        String stored = StoredKit.save(inventory);
        assertThat(StoredKit.restore(inventory, null)).isEqualTo("nothing stored");
        assertThat(StoredKit.restore(inventory, stored.substring(0, stored.length() - 4)))
                .isEqualTo("could not be read, slot 8");
        assertNamedItem(inventory.getItem(4));
        inventory.clear();
        assertThat(StoredKit.restore(inventory, stored)).isEqualTo("restored");
        assertNamedItem(inventory.getItem(4));
    }

    private static AbstractThrowableAssert<?, ItemSerializationException> assertUnreadable(String encoded, int slot) {
        ItemSerializationException thrown = catchThrowableOfType(ItemSerializationException.class,
                () -> ItemStackUtils.deserializeItemsOrThrow(encoded));
        assertThat(thrown).isNotNull();
        assertThat(thrown.getSlot()).isEqualTo(slot < 0 ? OptionalInt.empty() : OptionalInt.of(slot));
        assertThatExceptionOfType(ItemSerializationException.class)
                .isThrownBy(() -> ItemStackUtils.deserializeItemOrThrow(encoded));
        return assertThat(thrown);
    }

    private static String oneSlot(byte[] item) {
        return Base64.getEncoder().encodeToString(ByteBuffer.allocate(9 + item.length)
                .put((byte) 1).putInt(1).putInt(item.length).put(item).array());
    }

    private static String legacyString(Object[] items) throws IOException {
        return legacyString(items.length, items);
    }

    @SuppressWarnings("deprecation")
    private static String legacyString(int count, Object... items) throws IOException {
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
             BukkitObjectOutputStream output = new BukkitObjectOutputStream(bytes)) {
            output.writeInt(count);
            for (Object item : items) {
                output.writeObject(item);
            }
            output.flush();
            return Base64Coder.encodeLines(bytes.toByteArray());
        }
    }

    private static ItemStack namedItem() {
        ItemStack stack = new ItemStack(Material.DIAMOND, 3);
        // MockBukkit's byte serializer reads ItemMeta, not its separate setData component map.
        stack.editMeta(meta -> {
            meta.itemName(Component.text("Saved diamond"));
            meta.lore(List.of(Component.text("Saved lore")));
        });
        stack.editPersistentDataContainer(data -> data.set(TOKEN, PersistentDataType.STRING, "saved-token"));
        return stack;
    }

    private static void assertNamedItem(ItemStack stack) {
        assertThat(stack).isNotNull();
        assertThat(stack.getType()).isEqualTo(Material.DIAMOND);
        assertThat(stack.getAmount()).isEqualTo(3);
        assertThat(stack.getItemMeta().itemName()).isEqualTo(Component.text("Saved diamond"));
        assertThat(stack.getItemMeta().lore()).containsExactly(Component.text("Saved lore"));
        assertThat(stack.getPersistentDataContainer().get(TOKEN, PersistentDataType.STRING)).isEqualTo("saved-token");
    }
}
