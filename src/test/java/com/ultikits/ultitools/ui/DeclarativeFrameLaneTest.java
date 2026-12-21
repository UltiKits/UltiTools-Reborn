package com.ultikits.ultitools.ui;

import static org.assertj.core.api.Assertions.assertThat;

import com.ultikits.ultitools.abstracts.gui.declarative.core.BuildContext;
import com.ultikits.ultitools.abstracts.gui.declarative.core.Widget;
import com.ultikits.ultitools.abstracts.gui.declarative.engine.DeclarativeGui;
import com.ultikits.ultitools.abstracts.gui.declarative.engine.GuiScheduler;
import com.ultikits.ultitools.abstracts.gui.declarative.widgets.ItemDisplay;
import com.ultikits.ultitools.abstracts.gui.declarative.widgets.ItemSlotArea;
import com.ultikits.ultitools.item.ItemSpec;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.chest.ChestListener;
import com.ultikits.ultitools.ui.container.FrameworkContainerRuntime;
import com.ultikits.ultitools.ui.runtime.ContainerRuntime;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class DeclarativeFrameLaneTest extends ChestTestFixture {
    @Override ContainerRuntime createContainerRuntime() {
        return new FrameworkContainerRuntime(() -> true, (viewer, text) -> { });
    }

    private final class Page extends DeclarativeGui {
        int builds;
        int amount = 1;
        int buildsBeforeReturn;
        int repeatUntil;
        boolean stock;
        boolean deliver;
        boolean requestOnOpen;
        Runnable afterRequest = () -> { };

        Page() {
            super(service, clock.scheduler("PageOwner"), player, "counter", Text.plain("Counter"), 1);
        }

        @Override public Widget build(BuildContext context) {
            builds++;
            if (builds == 1 && requestOnOpen) { markNeedsBuild(); }
            if (stock) {
                SlotContainer box = service.container(ContainerSpec.storage(1)
                        .disposition(Disposition.RETURN_TO_CONTRIBUTORS)
                        .baseline(List.of(stack(Material.STONE, 3)))
                        .undelivered((id, items) -> refreshFromCallback()).build());
                return ItemSlotArea.builder(box).build();
            }
            if (deliver && builds > 1) {
                service.deliver(player, List.of()).thenAccept(result -> refreshFromCallback());
            }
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
        GuiScheduler frames() { return getRenderer().getScheduler(); }
        void refreshFromCallback() {
            if (builds < 10) { setState(() -> amount++); }
        }
        void passFrameTo(Page next, List<Page> order) {
            frames().scheduleFrame(() -> {
                order.add(this);
                if (order.size() < 4) {
                    next.open();
                    next.passFrameTo(this, order);
                }
            });
        }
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

    @Test void undeliveredAfterDetachCanOnlyRefreshOncePerTick() {
        Page page = new Page();
        page.stock = true;
        assertOneBuildEachTick(page);
    }

    @Test void deliveryContinuationCanOnlyRefreshOncePerTick() {
        Page page = new Page();
        page.deliver = true;
        assertOneBuildEachTick(page);
    }

    private void assertOneBuildEachTick(Page page) {
        page.open();
        tick();
        page.request();
        for (int expected = 2; expected <= 5; expected++) {
            tick();
            assertThat(page.builds).isEqualTo(expected);
        }
    }

    @Test void alternatingPagesCannotExtendTheDrainByRequestingEachOthersFrames() {
        Page first = new Page();
        Page second = new Page();
        List<Page> order = new ArrayList<>();
        first.open();
        tick();
        first.passFrameTo(second, order);
        for (int count = 1; count <= 4; count++) {
            tick();
            assertThat(order).hasSize(count);
        }
        assertThat(order).containsExactly(first, second, first, second);
    }

    @Test void alreadyQueuedAndInitialBuildRequestsShareTheViewerBudget() {
        Page first = new Page();
        Page second = new Page();
        first.open();
        tick();
        first.request();
        second.requestOnOpen = true;
        second.open();
        tick();
        assertThat(first.builds).isEqualTo(2);
        assertThat(second.builds).isOne();
        assertThat(first.isInitialized()).isFalse();
        first.open();
        first.request();
        tick();
        assertThat(second.builds).isEqualTo(2);
        assertThat(first.builds).isEqualTo(3);
        tick();
        assertThat(first.builds).isEqualTo(4);
    }

    @Test void aFlushedLaneTicketCannotStealWorkQueuedAfterAnInterveningDelivery() {
        Page page = new Page();
        page.open();
        tick();
        List<String> order = new ArrayList<>();
        page.frames().scheduleFrame(() -> order.add("flushed"));
        page.frames().flush();
        service.deliver(player, List.of()).thenAccept(result -> order.add("delivery"));
        page.frames().scheduleFrame(() -> order.add("next"));
        clock.advanceTicks(2);
        assertThat(order).containsExactly("flushed", "delivery", "next");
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
