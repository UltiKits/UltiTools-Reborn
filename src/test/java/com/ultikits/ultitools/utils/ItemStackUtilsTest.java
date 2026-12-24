package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mockStatic;

import com.ultikits.ultitools.ui.ContainerSpec;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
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

    @SuppressWarnings("deprecation")
    private static String legacyString(Object[] items) throws IOException {
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
             BukkitObjectOutputStream output = new BukkitObjectOutputStream(bytes)) {
            output.writeInt(items.length);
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
