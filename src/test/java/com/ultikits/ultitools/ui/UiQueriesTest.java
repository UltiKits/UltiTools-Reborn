package com.ultikits.ultitools.ui;

import com.ultikits.testfixtures.uiqueries.LoginGate;
import com.ultikits.testfixtures.uiqueries.Shop;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.UiResult.Closed;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.entity.Item;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.inventory.Inventory;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

import static org.assertj.core.api.Assertions.assertThat;

/** Screen ownership and the space check as a listener or a shop uses them, on the production runtime and chest backend. */
class UiQueriesTest extends ChestTestFixture {
    private static final Grid GRID = Grid.builder(Text.plain("Login"), 1).build();

    private static CloseReason reason(UiSession<?> session) {
        return ((Closed<?>) session.result().toCompletableFuture().join()).reason();
    }

    @Test
    void owns_letsAListenerAdmitOnlyItsOwnScreens() {
        Bukkit.getPluginManager().registerEvents(new LoginGate(service), MockBukkit.createMockPlugin());

        GridSession own = open(GRID);
        assertThat(own.isOpen()).isTrue();
        assertThat(service.owns(top())).isTrue();

        // The same name, as after replacing a module, is still a different owner.
        GridSession other = runtime.service("chest-test").show(player, GRID);
        tick();
        tick();
        assertThat(other.isOpen()).isFalse();
        assertThat(reason(other)).isEqualTo(CloseReason.INTERRUPTED);
    }

    @Test
    void owns_staysTrueWhileATitleChangeReopensTheScreen() {
        List<Boolean> observed = new ArrayList<>();
        Bukkit.getPluginManager().registerEvents(new Listener() {
            @EventHandler public void onOpen(InventoryOpenEvent event) { observed.add(service.owns(event.getInventory())); }
        }, MockBukkit.createMockPlugin());
        GridSession session = open(GRID);
        Inventory first = top();
        session.update(Grid.builder(Text.plain("Again"), 1).build());
        tick();
        tick();
        assertThat(top()).isNotSameAs(first);
        assertThat(observed).containsExactly(true, true);
    }

    @Test
    void owns_isFalseForForeignInventories() {
        assertThat(service.owns(player.getInventory())).isFalse();
        assertThat(service.owns(Bukkit.createInventory(null, 9))).isFalse();
        assertThat(service.owns(Bukkit.createInventory(player, 9))).isFalse();
        open(GRID);
        assertThat(runtime.service("another").owns(top())).isFalse();
        assertThat(service.owns(player.getOpenInventory().getBottomInventory())).isFalse();
    }

    @Test
    void shop_chargesOnlyForGoodsThatFit_evenTwiceInOneTick() {
        for (int slot = 1; slot < 36; slot++) { player.getInventory().setItem(slot, UiTestItems.dirt(64)); }
        Shop shop = new Shop(service, 10);

        assertThat(shop.buy(player, 5, List.of(UiTestItems.stone(64)))).isTrue();
        assertThat(shop.buy(player, 5, List.of(UiTestItems.stone(64)))).isFalse();
        tick();

        assertThat(shop.balance()).isEqualTo(5);
        assertThat(player.getInventory().getItem(0)).isEqualTo(UiTestItems.stone(64));
        assertThat(player.getWorld().getEntitiesByClass(Item.class)).isEmpty();
    }
}
