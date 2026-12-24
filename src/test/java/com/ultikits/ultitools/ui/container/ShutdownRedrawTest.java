package com.ultikits.ultitools.ui.container;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;

import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.TaskContext;
import com.ultikits.ultitools.ui.AbstractUiServiceContractTest.ProbeBackend;
import com.ultikits.ultitools.ui.CommitOutcome;
import com.ultikits.ultitools.ui.ContainerState;
import com.ultikits.ultitools.ui.EndOutcome;
import com.ultikits.ultitools.ui.FrameworkRuntimeFixture;
import com.ultikits.ultitools.ui.Grid;
import com.ultikits.ultitools.ui.GridSession;
import com.ultikits.ultitools.ui.SlotContainer;
import com.ultikits.ultitools.ui.StoreAnswer;
import com.ultikits.ultitools.ui.UiService;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.logging.LogRecord;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A menu left open when the server stops: Paper disables the plugin first, so no viewer task can be registered (#1811). */
class ShutdownRedrawTest extends FrameworkContainerTestSupport {
    private final List<List<ItemStack>> writes = new ArrayList<>();
    private boolean disabled;
    private int viewerSubmissions;

    @BeforeEach void useSchedulerOfADisablingPlugin() {
        fixture.close();
        fixture = new FrameworkRuntimeFixture(containers, this::refuseWhenDisabled);
        fixture.register(new ProbeBackend("probe", 0, Grid.class));
        service = fixture.service("ContainerModule");
    }

    @Test void stopSavesAnOpenMenuOnceWithoutALogRecord() {
        SlotContainer container = open(StoreAnswer.written());

        stop();

        assertThat(writes).containsExactly(List.of(stone(8)));
        assertThat(completed(container.end())).isEqualTo(EndOutcome.COMMITTED);
        assertInventoryHoldsOnly(null);
        assertThat(fixture.warnings()).isEmpty();
    }

    @Test void stopReturnsRefusedItemsOnceWithoutALogRecord() {
        SlotContainer container = open(StoreAnswer.refused(List.of(stone(2))));

        stop();

        assertThat(writes).containsExactly(List.of(stone(8)));
        assertThat(completed(container.end())).isEqualTo(EndOutcome.REFUSED_RETURNED);
        assertInventoryHoldsOnly(stone(8));
        assertThat(fixture.warnings()).isEmpty();
    }

    @Test void stopWithAnUnknownAnswerLogsOnlyThatAnswer() {
        SlotContainer container = open(StoreAnswer.unknown(null));

        stop();

        assertThat(writes).containsExactly(List.of(stone(8)));
        assertThat(completed(container.end())).isEqualTo(EndOutcome.UNKNOWN_KEPT_BY_STORE);
        assertInventoryHoldsOnly(null);
        assertThat(fixture.warnings()).singleElement().extracting(LogRecord::getMessage).asString()
                .contains("Store answer unknown");
    }

    @Test void stopWithAnotherOwnersViewerStillOpenLogsNothing() {
        SlotContainer container = contributed(store(StoreAnswer.written()));
        // The runtime unloads the container's owner first, while the other owner's view is still open.
        UiService observer = fixture.anotherService("Observer");
        GridSession session = observer.show(viewer, grid(container));
        fixture.advanceTicks(3);
        assertThat(container.isViewed()).isTrue();

        stop();

        assertThat(writes).containsExactly(List.of(stone(8)));
        assertThat(completed(container.end())).isEqualTo(EndOutcome.COMMITTED);
        assertThat(session.result().toCompletableFuture()).isDone();
        assertInventoryHoldsOnly(null);
        assertThat(fixture.warnings()).isEmpty();
    }

    @Test void liveUnloadCommitSubmitsNoRedrawForItsClosingMenu() {
        SlotContainer container = open(StoreAnswer.written());
        int before = viewerSubmissions;

        fixture.unload(service);

        assertThat(viewerSubmissions).isEqualTo(before);
        assertThat(writes).containsExactly(List.of(stone(8)));
        assertThat(completed(container.end())).isEqualTo(EndOutcome.COMMITTED);
        assertThat(container.state()).isEqualTo(ContainerState.ENDED);
    }

    @Test void commitWhileRunningStillRedrawsTheMenu() {
        SlotContainer container = contributed(store(StoreAnswer.refused(List.of(stone(2)))));
        GridSession session = service.show(viewer, grid(container));
        fixture.advanceTicks(3);
        assertThat(fixture.shown(session, FIRST)).isEqualTo(stone(8));

        var outcome = container.commit();
        fixture.advanceTicks(3);

        assertThat(completed(outcome)).isEqualTo(CommitOutcome.REFUSED);
        assertThat(fixture.shown(session, FIRST)).isEqualTo(stone(2));
        assertInventoryHoldsOnly(stone(8));
    }

    private SlotContainer open(StoreAnswer answer) {
        SlotContainer container = contributed(store(answer));
        service.show(viewer, grid(container));
        fixture.advanceTicks(3);
        assertThat(container.isViewed()).isTrue();
        assertThat(fixture.warnings()).isEmpty();
        return container;
    }

    private com.ultikits.ultitools.ui.ContainerStore store(StoreAnswer answer) {
        return snapshot -> {
            writes.add(snapshot.contents());
            return CompletableFuture.completedFuture(answer);
        };
    }

    private void stop() {
        disabled = true;
        fixture.close();
    }

    private void assertInventoryHoldsOnly(ItemStack expected) {
        List<ItemStack> held = new ArrayList<>();
        for (ItemStack item : viewer.getInventory().getStorageContents()) {
            if (item != null && !item.isEmpty()) { held.add(item); }
        }
        assertThat(held).isEqualTo(expected == null ? List.of() : List.of(expected));
        assertThat(undelivered).isEmpty();
    }

    private Scheduler refuseWhenDisabled(Scheduler scheduler) {
        Scheduler decorated = spy(scheduler);
        doAnswer(call -> {
            TaskContext context = spy(scheduler.entity(call.<Player>getArgument(0)));
            doAnswer(run -> {
                if (disabled) { throw new IllegalPluginAccessException("Plugin attempted to register task while disabled"); }
                viewerSubmissions++;
                return run.callRealMethod();
            }).when(context).run(any());
            return context;
        }).when(decorated).entity(any());
        return decorated;
    }
}
