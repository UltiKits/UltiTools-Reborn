package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ultikits.testfixtures.uisession.ShopScreens;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.item.ItemRenderer;
import com.ultikits.ultitools.item.ItemSpec;
import com.ultikits.ultitools.scheduling.ManualScheduler;
import com.ultikits.ultitools.text.FixedLocaleResolver;
import com.ultikits.ultitools.text.InMemoryMessages;
import com.ultikits.ultitools.ui.GridSession;
import com.ultikits.ultitools.ui.UiService;
import com.ultikits.ultitools.ui.dialog.DialogPresenter;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import java.util.logging.Logger;
import net.kyori.adventure.audience.Audience;
import org.bukkit.Material;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/** Drives a public-API-only fixture through the real UI assembly, for a module and for a connected plugin. */
@Timeout(20)
class UiSessionDetailsFixtureTest {
    private final ServerMock server = MockBukkit.mock();
    private final PlayerMock viewer = server.addPlayer("Alice");
    private final ManualScheduler.Engine clock = new ManualScheduler.Engine();
    private final UiManager manager = manager();

    private UiManager manager() {
        ItemRenderer items = mock(ItemRenderer.class);
        when(items.render(any(ItemSpec.class), any(Audience.class))).thenAnswer(call -> new ItemStack(Material.EMERALD));
        UiManager created = UiManager.create(clock.scheduler("UiSessionDetails"),
                new InMemoryMessages("test", new FixedLocaleResolver(Locale.ENGLISH, Optional.empty())), items,
                Logger.getAnonymousLogger(), Thread.currentThread(), mock(DialogPresenter.class));
        created.registerListeners(MockBukkit.createMockPlugin());
        return created;
    }

    @AfterEach
    void dispose() {
        try {
            manager.close();
            clock.close();
        } finally {
            MockBukkit.unmock();
        }
    }

    private ShopScreens screens(boolean module) {
        UiService service;
        if (module) {
            UltiToolsPlugin plugin = mock(UltiToolsPlugin.class);
            when(plugin.getPluginName()).thenReturn("Shop");
            service = manager.serviceFor(plugin);
        } else {
            service = manager.serviceFor(MockBukkit.createMockPlugin("ShopPlugin"), "ShopPlugin");
        }
        // Clicks use the real clock here, so the window must outlast any pause of the machine.
        return new ShopScreens(service, Duration.ofMinutes(10));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aSecondQuickClickDoesNotBuyFromTheNextMenu(boolean module) {
        ShopScreens shop = screens(module);
        shop.openCategories(viewer);
        tick();
        click();
        tick();
        tick();
        assertThat(shop.log).containsExactly("categories:ended");
        click();
        tick();
        assertThat(shop.log).containsExactly("categories:ended");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void deathAndARefusedOpenAreToldApart(boolean module) {
        ShopScreens shop = screens(module);
        shop.openGoods(viewer);
        tick();
        viewer.closeInventory(InventoryCloseEvent.Reason.DEATH);
        tick();
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler public void refuse(InventoryOpenEvent event) { event.setCancelled(true); }
        }, MockBukkit.createMockPlugin("Refuser"));
        GridSession refused = shop.openGoods(viewer);
        tick();
        tick();
        assertThat(refused.isOpen()).isFalse();
        assertThat(shop.log).containsExactly("goods:died", "goods:never shown");
    }

    private void click() {
        server.getPluginManager().callEvent(new InventoryClickEvent(viewer.getOpenInventory(),
                InventoryType.SlotType.CONTAINER, 0, ClickType.LEFT, InventoryAction.PICKUP_ALL));
    }

    private void tick() { clock.advanceTicks(1); }
}
