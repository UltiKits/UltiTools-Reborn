package com.ultikits.ultitools.ui.layout;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ultikits.testfixtures.itemnames.ItemNameExamples;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.text.internal.VanillaNamesFixture;
import com.ultikits.ultitools.ui.dialog.layout.LayoutFonts;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.translation.GlobalTranslator;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ItemNamesTest {
    private static final Component SWORD = Component.translatable("item.minecraft.diamond_sword", "Diamond Sword");
    @TempDir Path root;
    private AutoCloseable names;

    @BeforeEach
    void publish() throws Exception {
        names = VanillaNamesFixture.publish(root, Map.of(
                Locale.SIMPLIFIED_CHINESE, "{\"item.minecraft.diamond_sword\":\"钻石剑\",\"block.minecraft.player_head.named\":\"%s的头\"}",
                Locale.of("ar", "SA"), "{\"item.minecraft.diamond_sword\":\"سيف\"}"));
    }

    @AfterEach
    void withdraw() throws Exception { names.close(); }

    private static ItemStack unnamed(Component vanilla) {
        var item = mock(ItemStack.class);
        // Paper wraps the name in an empty component with the rarity color.
        when(item.effectiveName()).thenReturn(Component.empty().color(NamedTextColor.AQUA).append(vanilla));
        return item;
    }

    private static ItemStack custom(Component name) {
        var item = mock(ItemStack.class);
        var meta = mock(ItemMeta.class);
        when(item.hasItemMeta()).thenReturn(true);
        when(item.getItemMeta()).thenReturn(meta);
        when(meta.hasCustomName()).thenReturn(true);
        when(meta.customName()).thenReturn(name);
        return item;
    }

    private static BuildScope scope(Locale locale) {
        return BuildScope.of(Theme.LIGHT, 100, locale, LayoutFonts.INSTANCE, text -> ((Text.Literal) text).component());
    }

    private static Component name(ItemStack item, Locale locale) {
        return ((Text.Literal) ItemNames.of(item, scope(locale))).component();
    }

    @Test
    void anUnnamedItemFollowsThePageLanguageWithoutTheRarityColor() {
        assertThat(name(unnamed(SWORD), Locale.SIMPLIFIED_CHINESE)).isEqualTo(Component.text("钻石剑"));
        assertThat(name(unnamed(SWORD), Locale.CHINESE)).isEqualTo(Component.text("钻石剑"));
        assertThat(name(unnamed(SWORD), Locale.US)).isEqualTo(Component.text("Diamond Sword"));
    }

    @Test
    void argumentsAreKeptAndAnUnknownNameIsEnglish() {
        var head = Component.translatable("block.minecraft.player_head.named", "", Component.text("Notch"));
        assertThat(name(unnamed(head), Locale.SIMPLIFIED_CHINESE)).isEqualTo(Component.text("Notch的头"));
        var stick = Component.translatable("item.minecraft.stick", "Stick");
        assertThat(name(unnamed(stick), Locale.SIMPLIFIED_CHINESE)).isEqualTo(Component.text("Stick"));
    }

    @Test
    void aGivenNameKeepsTextColorAndBoldOnly() {
        var given = Component.text("Ex", NamedTextColor.RED, TextDecoration.ITALIC, TextDecoration.BOLD)
                .append(Component.text("calibur", NamedTextColor.GOLD, TextDecoration.UNDERLINED)
                        .clickEvent(ClickEvent.runCommand("/stop")))
                .append(SWORD);
        assertThat(name(custom(given), Locale.SIMPLIFIED_CHINESE)).isEqualTo(
                Component.text("Ex", NamedTextColor.RED, TextDecoration.BOLD)
                        .append(Component.text("calibur", NamedTextColor.GOLD)).append(Component.text("钻石剑")));
    }

    @Test
    void anItemNameSetByAPluginCountsAsGiven() {
        var item = mock(ItemStack.class);
        var meta = mock(ItemMeta.class);
        when(item.hasItemMeta()).thenReturn(true);
        when(item.getItemMeta()).thenReturn(meta);
        when(meta.hasItemName()).thenReturn(true);
        when(meta.itemName()).thenReturn(Component.text("Ticket", NamedTextColor.GREEN));
        assertThat(name(item, Locale.SIMPLIFIED_CHINESE)).isEqualTo(Component.text("Ticket", NamedTextColor.GREEN));
    }

    /** The module and the connected plugin run the same code, in a page and outside one. */
    @ParameterizedTest
    @ValueSource(classes = {ItemNameExamples.Module.class, ItemNameExamples.Plugin.class})
    void bothKindsOfDevelopersGetNamesThePageCanDraw(Class<? extends ItemNameExamples> host) {
        var code = mock(host, CALLS_REAL_METHODS);
        for (Locale locale : new Locale[] {Locale.SIMPLIFIED_CHINESE, Locale.of("ar", "SA"), Locale.US}) {
            assertThatCode(() -> Drawing.record(code.row(unnamed(SWORD), scope(locale)), scope(locale), 40))
                    .doesNotThrowAnyException();
        }
        var viewer = mock(Player.class);
        when(viewer.locale()).thenReturn(Locale.SIMPLIFIED_CHINESE);
        assertThat(PlainTextComponentSerializer.plainText().serialize(code.message(unnamed(SWORD), viewer)))
                .isEqualTo("> 钻石剑");
    }

    @Test
    void minecraftsOwnMessagesAreNotTranslatedOnTheServer() {
        assertThat(GlobalTranslator.render(SWORD, Locale.SIMPLIFIED_CHINESE)).isEqualTo(SWORD);
    }

    @Test
    void withoutARunningFrameworkTheNameIsEnglish() throws Exception {
        names.close();
        assertThat(name(unnamed(SWORD), Locale.SIMPLIFIED_CHINESE)).isEqualTo(Component.text("Diamond Sword"));
    }
}
