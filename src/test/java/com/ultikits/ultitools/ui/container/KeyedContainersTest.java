package com.ultikits.ultitools.ui.container;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.CommitPendingException;
import com.ultikits.ultitools.ui.ContainerSpec;
import com.ultikits.ultitools.ui.ContainerState;
import com.ultikits.ultitools.ui.EndOutcome;
import com.ultikits.ultitools.ui.Gesture;
import com.ultikits.ultitools.ui.Grid;
import com.ultikits.ultitools.ui.GridSession;
import com.ultikits.ultitools.ui.SlotContainer;
import com.ultikits.ultitools.ui.StoreAnswer;
import com.ultikits.ultitools.ui.AbstractUiServiceContractTest.ProbeBackend;
import com.ultikits.ultitools.ui.UiService;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Supplier;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/** A stored page opened by key: author code is the fake store below plus the public UI service. */
class KeyedContainersTest extends FrameworkContainerTestSupport {
    private static final String KEY = "bag:alice:1";
    private List<ItemStack> stored;
    private int loads;
    private final List<CompletableFuture<StoreAnswer>> writes = new ArrayList<>();
    private final List<List<ItemStack>> written = new ArrayList<>();

    @BeforeEach void storeEightStone() { stored = List.of(stone(8)); }

    @Test void aSecondCallReturnsTheLiveContainerWithoutLoading() {
        SlotContainer first = opened();
        assertThat(opened()).isSameAs(first);
        assertThat(service.findContainer(KEY)).containsSame(first);
        assertThat(service.findContainer("bag:alice:2")).isEmpty();
        assertThat(loads).isEqualTo(1);
    }

    @Test void callersDuringALoadShareItAndTheContainerIsMadeOnTheServerThread() throws InterruptedException {
        CompletableFuture<ContainerSpec> load = new CompletableFuture<>();
        CompletableFuture<SlotContainer> first = service.container(KEY, () -> load).toCompletableFuture();
        CompletableFuture<SlotContainer> second = service.container(KEY, this::load).toCompletableFuture();
        assertThat(service.findContainer(KEY)).isEmpty();
        Thread worker = new Thread(() -> load.complete(spec()));
        worker.start();
        worker.join();
        assertThat(first).isNotDone();
        fixture.advanceTicks(1);
        assertThat(first).isCompleted();
        assertThat(second.join()).isSameAs(first.join());
        assertThat(loads).isZero();
    }

    @Test void reopeningWhileTheOldContainerSavesWaitsAndLoadsTheSavedContents() {
        fixture.register(new ProbeBackend("container", 0, Grid.class));
        SlotContainer old = edited();
        var session = service.show(viewer, grid(old));
        fixture.advanceTicks(1);
        assertThat(old.isViewed()).isTrue();
        session.close();
        fixture.advanceTicks(1);
        assertThat(old.state()).isEqualTo(ContainerState.COMMITTING);

        CompletableFuture<SlotContainer> reopened = service.container(KEY, this::load).toCompletableFuture();
        assertThat(reopened).isNotDone();
        assertThat(loads).as("no load may read the store before the save is answered").isEqualTo(1);
        assertThat(service.findContainer(KEY)).containsSame(old);

        stored = written.getFirst();
        writes.getFirst().complete(StoreAnswer.written());
        SlotContainer next = reopened.join();
        assertThat(next).isNotSameAs(old);
        assertThat(loads).isEqualTo(2);
        assertThat(next.contents()).isEqualTo(stored);
        assertThat(old.state()).isEqualTo(ContainerState.ENDED);
        assertThat(service.findContainer(KEY)).containsSame(next);
    }

    @Test void aCommittingOrFailedContainerThatIsNotEndingIsStillTheOneForItsKey() {
        SlotContainer box = edited();
        box.commit();
        assertThat(opened()).isSameAs(box);
        writes.getFirst().complete(StoreAnswer.unknown(null));
        assertThat(opened()).isSameAs(box);
        assertThat(box.state()).isEqualTo(ContainerState.FAILED);
        box.end();
        assertThat(service.findContainer(KEY)).isEmpty();
        assertThat(opened()).isNotSameAs(box);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void endingOrDrainingFreesTheKey(boolean drain) {
        SlotContainer box = opened();
        if (drain) { box.drain(); } else { box.end(); }
        assertThat(service.findContainer(KEY)).isEmpty();
        assertThat(opened()).isNotSameAs(box);
        assertThat(loads).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"throws", "null stage", "fails", "null spec"})
    void aFailedLoadFailsItsCallersAndTheNextCallLoadsAgain(String kind) {
        Supplier<CompletionStage<ContainerSpec>> broken = () -> switch (kind) {
            case "throws" -> throw new IllegalStateException("load");
            case "null stage" -> null;
            case "fails" -> CompletableFuture.failedFuture(new IllegalStateException("load"));
            default -> CompletableFuture.completedFuture(null);
        };
        assertThat(service.container(KEY, broken).toCompletableFuture()).isCompletedExceptionally();
        assertThat(service.findContainer(KEY)).isEmpty();
        assertThat(opened().contents()).isEqualTo(stored);
    }

    @Test void theCallbackOfTheOpenedContainerSeesItAndMayAskAgain() {
        CompletableFuture<SlotContainer> nested = new CompletableFuture<>();
        SlotContainer box = service.container(KEY, this::load).thenApply(made -> {
            service.container(KEY, this::load).thenAccept(nested::complete);
            return made;
        }).toCompletableFuture().join();
        assertThat(nested.join()).isSameAs(box);
        assertThat(loads).isEqualTo(1);
    }

    @Test void keysArePrivateToOneOwnerEvenForCopiesWithTheSameName() {
        SlotContainer box = opened();
        UiService copy = fixture.anotherService("ContainerModule");
        assertThat(copy.findContainer(KEY)).isEmpty();
        assertThat(copy.container(KEY, this::load).toCompletableFuture().join()).isNotSameAs(box);
    }

    @Test void unloadFailsWaitingCallersDropsLateLoadsAndForgetsTheKeys() {
        CompletableFuture<ContainerSpec> load = new CompletableFuture<>();
        CompletableFuture<SlotContainer> waiting = service.container(KEY, () -> load).toCompletableFuture();
        SlotContainer live = service.container("other", this::load).toCompletableFuture().join();
        fixture.unload(service);
        assertThat(waiting).isCompletedExceptionally();
        assertThatThrownBy(waiting::join).hasRootCauseInstanceOf(IllegalStateException.class);
        load.complete(spec());
        fixture.advanceTicks(1);
        assertThat(live.state()).isEqualTo(ContainerState.ENDED);
        assertThat(service.findContainer(KEY)).isEmpty();
        assertThat(service.findContainer("other")).isEmpty();
        assertThatThrownBy(() -> service.container(KEY, this::load)).isInstanceOf(IllegalStateException.class);
        assertThat(fixture.warnings()).isEmpty();
    }

    @Test void unloadWhileACallerWaitsForTheOldContainerFailsThatCaller() {
        edited().end();
        CompletableFuture<SlotContainer> waiting = service.container(KEY, this::load).toCompletableFuture();
        writes.getFirst().complete(StoreAnswer.written());
        assertThat(waiting).isCompleted();
        SlotContainer second = waiting.join();
        put(second);
        second.end();
        CompletableFuture<SlotContainer> late = service.container(KEY, this::load).toCompletableFuture();
        writes.get(1).complete(StoreAnswer.written());
        assertThat(late).isCompleted();
        put(late.join());
        late.join().end();
        CompletableFuture<SlotContainer> unloaded = service.container(KEY, this::load).toCompletableFuture();
        Thread answer = new Thread(() -> writes.get(2).complete(StoreAnswer.written()));
        answer.start();
        fixture.unload(service);
        assertThat(unloaded).isCompletedExceptionally();
        assertThat(loads).isEqualTo(3);
    }

    @Test void theDocumentedPatternEndsAContainerWhoseViewerLeftBeforeItWasShown() {
        viewer.disconnect();
        SlotContainer bag = opened();
        service.show(viewer, grid(bag)).result().thenRun(() -> {
            if (!bag.isViewed()) { bag.end(); }
        });
        fixture.advanceTicks(2);
        assertThat(service.findContainer(KEY)).isEmpty();
    }

    /** The pattern of the UiService Javadoc: a viewer who left must not end what the other one is about to see. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aViewerWhoLeftDuringTheLoadDoesNotEndTheOtherViewersContainer(boolean leaverAskedFirst) {
        fixture.register(new ProbeBackend("container", 0, Grid.class));
        PlayerMock other = server.addPlayer("Other");
        CompletableFuture<ContainerSpec> load = new CompletableFuture<>();
        List<SlotContainer> opened = new ArrayList<>();
        for (PlayerMock player : leaverAskedFirst ? List.of(viewer, other) : List.of(other, viewer)) {
            service.container(KEY, () -> load).thenAccept(bag -> {
                opened.add(bag);
                service.show(player, grid(bag)).result().thenRun(() -> {
                    if (!bag.isViewed()) { bag.end(); }
                });
            });
        }
        viewer.disconnect();
        load.complete(spec());
        fixture.advanceTicks(3);
        assertThat(opened).hasSize(2);
        assertThat(opened.getFirst().state()).isEqualTo(ContainerState.EDITABLE);
        assertThat(opened.getFirst().isViewed()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aViewerAcceptedInTheTickTheLastOneClosesKeepsTheContainer(boolean byUpdate) {
        fixture.register(new ProbeBackend("container", 0, Grid.class));
        PlayerMock other = server.addPlayer("Other");
        SlotContainer box = opened();
        GridSession first = service.show(viewer, grid(box));
        GridSession second = byUpdate ? service.show(other, Grid.builder(Text.plain("Menu"), 1).build()) : null;
        fixture.advanceTicks(1);
        first.close();
        if (byUpdate) { second.update(grid(box)); } else { second = service.show(other, grid(box)); }
        fixture.advanceTicks(3);
        assertThat(box.state()).isEqualTo(ContainerState.EDITABLE);
        assertThat(second.isOpen()).isTrue();
        second.close();
        fixture.advanceTicks(2);
        assertThat(box.state()).as("the real last close still ends it").isEqualTo(ContainerState.ENDED);
    }

    @Test void aSessionThatNeverOpenedStopsCountingButDoesNotEndTheContainer() {
        SlotContainer box = opened();
        GridSession unsupported = service.show(viewer, grid(box));
        assertThat(box.isViewed()).isTrue();
        fixture.advanceTicks(2);
        assertThat(unsupported.isOpen()).isFalse();
        assertThat(box.isViewed()).isFalse();
        assertThat(box.state()).isEqualTo(ContainerState.EDITABLE);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aTimedOutSaveBlocksTheKeyUntilTheStoreAnswers(boolean failedBeforeItEnded) {
        SlotContainer box = edited();
        if (failedBeforeItEnded) { box.commit(); } else { box.end(); }
        CompletableFuture<SlotContainer> waiting = failedBeforeItEnded ? null
                : service.container(KEY, this::load).toCompletableFuture();
        fixture.advanceTicks(601);
        if (failedBeforeItEnded) {
            assertThat(box.state()).isEqualTo(ContainerState.FAILED);
            box.end();
        } else {
            assertThatThrownBy(waiting::join).hasCauseInstanceOf(CommitPendingException.class);
        }
        assertThat(service.findContainer(KEY)).isEmpty();
        assertThatThrownBy(() -> service.container(KEY, this::load).toCompletableFuture().join())
                .hasCauseInstanceOf(CommitPendingException.class).hasMessageContaining(KEY);
        assertThat(service.container("other", this::load).toCompletableFuture()).isCompleted();
        assertThat(loads).as("the first open and the other key").isEqualTo(2);

        stored = written.getFirst();
        writes.getFirst().complete(StoreAnswer.written());
        assertThat(opened().contents()).isEqualTo(stored);
    }

    @Test void aStoreThatAnswersUnknownDoesNotBlockTheKey() {
        SlotContainer box = edited();
        box.end();
        writes.getFirst().complete(StoreAnswer.unknown(null));
        assertThat(completed(box.end())).isEqualTo(EndOutcome.UNKNOWN_KEPT_BY_STORE);
        assertThat(opened()).isNotSameAs(box);
    }

    @Test void aContainerWhoseEndFailedHalfwayIsNeverLoadedASecondTime() {
        KeyedContainers keyed = new KeyedContainers();
        FrameworkSlotContainer stuck = mock(FrameworkSlotContainer.class);
        assertThat(keyed.open(KEY, this::load, spec -> stuck, Runnable::run).toCompletableFuture()).isCompletedWithValue(stuck);
        when(stuck.ending()).thenReturn(CompletableFuture.failedFuture(new IllegalStateException("half ended")));
        assertThatThrownBy(() -> keyed.open(KEY, this::load, spec -> stuck, Runnable::run).toCompletableFuture().join())
                .hasCauseInstanceOf(IllegalStateException.class).hasRootCauseMessage("half ended");
        assertThat(loads).isEqualTo(1);
    }

    @Test void callsOffTheServerThreadAreRefused() {
        CompletableFuture<Throwable> refused = new CompletableFuture<>();
        Thread worker = new Thread(() -> {
            try {
                service.container(KEY, this::load);
                refused.complete(null);
            } catch (IllegalStateException failure) { refused.complete(failure); }
        });
        worker.start();
        assertThat(refused.join()).isInstanceOf(IllegalStateException.class);
        assertThat(loads).isZero();
    }

    private SlotContainer opened() { return service.container(KEY, this::load).toCompletableFuture().join(); }
    private CompletionStage<ContainerSpec> load() {
        loads++;
        return CompletableFuture.completedFuture(spec());
    }
    private ContainerSpec spec() {
        return committed(1, snapshot -> {
            written.add(snapshot.contents());
            CompletableFuture<StoreAnswer> answer = new CompletableFuture<>();
            writes.add(answer);
            return answer;
        }).endWhenUnviewed(true).baseline(stored).build();
    }
    private SlotContainer edited() {
        SlotContainer box = opened();
        put(box);
        return box;
    }
    /** One real transfer, so the container has something to save. */
    private void put(SlotContainer box) {
        var side = side();
        side.cursor(stone(4));
        assertThat(fixture.engine().apply(grid(box), viewer, side,
                new Gesture.Place(FIRST, false))).isTrue();
    }
}
