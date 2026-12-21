package com.ultikits.ultitools.ui;

import static org.assertj.core.api.Assertions.assertThat;

import com.ultikits.ultitools.abstracts.gui.declarative.core.BuildContext;
import com.ultikits.ultitools.abstracts.gui.declarative.core.Widget;
import com.ultikits.ultitools.abstracts.gui.declarative.engine.DeclarativeGui;
import com.ultikits.ultitools.abstracts.gui.declarative.widgets.ItemDisplay;
import com.ultikits.ultitools.item.ItemSpec;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.chest.ChestListener;
import org.bukkit.Material;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class DeclarativeFrameLaneTest extends ChestTestFixture {
    private final class Page extends DeclarativeGui {
        int builds;
        int amount = 1;
        int buildsBeforeReturn;
        int repeatUntil;
        Runnable afterRequest = () -> { };

        Page() {
            super(service, clock.scheduler("PageOwner"), player, "counter", Text.plain("Counter"), 1);
        }

        @Override public Widget build(BuildContext context) {
            builds++;
            if (builds > 1 && builds < repeatUntil) { markNeedsBuild(); }
            return ItemDisplay.builder(ItemSpec.builder(Material.STONE).amount(amount).build())
                    .onClick(() -> {
                        setState(() -> amount++);
                        setState(() -> amount++);
                        buildsBeforeReturn = builds;
                        afterRequest.run();
                    }).build();
        }

        void request() { markNeedsBuild(); }
    }

    private void click() {
        InventoryClickEvent event = new InventoryClickEvent(player.getOpenInventory(), InventoryType.SlotType.CONTAINER,
                0, ClickType.LEFT, InventoryAction.PICKUP_ALL);
        new ChestListener(runtime).onClick(event);
        assertThat(event.isCancelled()).isTrue();
    }

    @Test void clickCoalescesAfterTheHandlerAndChangesTheDisplayedStackInOneTick() {
        Page page = new Page();
        page.open();
        tick();
        click();
        assertThat(page.buildsBeforeReturn).isZero();
        assertThat(top().getItem(0)).isEqualTo(stack(Material.STONE, 1));
        tick();
        assertThat(page.buildsBeforeReturn).isOne();
        assertThat(page.builds).isEqualTo(2);
        assertThat(top().getItem(0)).isEqualTo(stack(Material.STONE, 3));
        tick();
        assertThat(page.builds).isEqualTo(2);
    }

    @Test void aReentrantBuildRequestCannotExtendTheViewerDrain() {
        Page page = new Page();
        page.repeatUntil = 10;
        page.open();
        tick();
        click();
        for (int expected = 2; expected <= 5; expected++) {
            tick();
            assertThat(page.builds).isEqualTo(expected);
        }
    }

    @ParameterizedTest
    @EnumSource(value = CloseReason.class, names = {"CLOSED_BY_CODE", "DISCONNECTED", "OWNER_UNLOADED"})
    void aCloseChosenInsideTheHandlerDiscardsTheQueuedFrame(CloseReason reason) {
        Page page = new Page();
        GridSession opened = page.open();
        tick();
        page.afterRequest = () -> {
            switch (reason) {
                case CLOSED_BY_CODE -> opened.close();
                case DISCONNECTED -> {
                    player.disconnect();
                    runtime.quit(player);
                    clock.retire(player);
                }
                case OWNER_UNLOADED -> runtime.unload(service);
                default -> throw new AssertionError(reason);
            }
        };
        click();
        clock.advanceTicks(4);
        assertThat(page.buildsBeforeReturn).isOne();
        assertThat(page.builds).isOne();
        assertThat(page.isInitialized()).isFalse();
        assertThat(opened.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Closed<Ack>(reason));
    }

    @Test void aPendingFrameCannotBuildAfterCloseOrLeakIntoAReopenedPage() {
        Page page = new Page();
        GridSession session = page.open();
        tick();
        page.request();
        session.close();
        tick();
        assertThat(page.builds).isOne();
        assertThat(page.isInitialized()).isFalse();
        page.open();
        tick();
        click();
        tick();
        assertThat(page.builds).isEqualTo(3);
        assertThat(top().getItem(0)).isEqualTo(stack(Material.STONE, 3));
    }
}
