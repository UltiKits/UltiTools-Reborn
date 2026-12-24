package com.ultikits.ultitools.ui.container;

import com.ultikits.ultitools.ui.CommitPendingException;
import com.ultikits.ultitools.ui.ContainerSpec;
import com.ultikits.ultitools.ui.EndOutcome;
import com.ultikits.ultitools.ui.SlotContainer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.function.Function;
import java.util.function.Supplier;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * One owner's live containers by key. Confined to the container thread.
 * An entry leaves when its container ends; the whole registry goes with the owner's unload.
 */
@ApiStatus.Internal
final class KeyedContainers {
    private final Map<String, FrameworkSlotContainer> live = new HashMap<>();
    private final Map<String, Opening> openings = new HashMap<>();
    /** Writes that timed out and that the store has not answered yet. Answered ones are dropped on the next use. */
    private final Map<String, CompletableFuture<?>> unanswered = new HashMap<>();

    Optional<SlotContainer> find(String key) { return Optional.ofNullable(live.get(key)); }

    /**
     * @param create makes and registers the container on the container thread
     * @param onThread runs work on the container thread, inline when already there
     */
    CompletionStage<SlotContainer> open(String key, Supplier<? extends CompletionStage<ContainerSpec>> loader,
            Function<ContainerSpec, FrameworkSlotContainer> create, Executor onThread) {
        Opening opening = openings.get(key);
        if (opening == null) {
            opening = new Opening(key, loader, create, onThread);
            // Registered first: the loader itself may ask for the same key.
            openings.put(key, opening);
            advance(opening);
        }
        return opening.result.minimalCompletionStage();
    }

    private void advance(Opening opening) {
        if (opening.result.isDone()) { return; }
        FrameworkSlotContainer container = live.get(opening.key);
        if (container == null) {
            unanswered.values().removeIf(CompletableFuture::isDone);
            if (unanswered.containsKey(opening.key)) {
                finish(opening, null, new CommitPendingException("The previous save has no result yet: " + opening.key));
            } else {
                load(opening);
            }
            return;
        }
        CompletionStage<EndOutcome> ending = container.ending();
        if (ending == null) {
            finish(opening, container, null);
        } else {
            ending.whenComplete((outcome, failure) -> opening.onThread.execute(() -> {
                if (container.equals(live.get(opening.key)) && container.ending() != null) {
                    // The end failed halfway. Loading now could make a second copy of the items.
                    finish(opening, null, new IllegalStateException("Container could not end: " + opening.key, failure));
                } else {
                    advance(opening);
                }
            }));
        }
    }

    private void load(Opening opening) {
        CompletionStage<ContainerSpec> loading;
        try {
            loading = Objects.requireNonNull(opening.loader.get(), "loader stage");
        } catch (VirtualMachineError fatal) {
            finish(opening, null, fatal);
            throw fatal;
        } catch (Throwable failure) {
            finish(opening, null, failure);
            return;
        }
        loading.whenComplete((spec, failure) -> {
            if (!opening.result.isDone()) { opening.onThread.execute(() -> loaded(opening, spec, failure)); }
        });
    }

    private void loaded(Opening opening, @Nullable ContainerSpec spec, @Nullable Throwable failure) {
        if (opening.result.isDone()) { return; }
        if (failure != null) {
            finish(opening, null, failure);
            return;
        }
        FrameworkSlotContainer container;
        try {
            container = opening.create.apply(Objects.requireNonNull(spec, "loaded spec"));
        } catch (Exception | LinkageError refused) {
            finish(opening, null, refused);
            return;
        }
        live.put(opening.key, container);
        finish(opening, container, null);
    }

    private void finish(Opening opening, @Nullable SlotContainer container, @Nullable Throwable failure) {
        openings.remove(opening.key, opening);
        if (failure == null) { opening.result.complete(container); }
        else { opening.result.completeExceptionally(failure); }
    }

    /** @param write the container's last write if the store has not answered it yet */
    void ended(FrameworkSlotContainer container, @Nullable CompletableFuture<?> write) {
        live.entrySet().removeIf(entry -> {
            if (!entry.getValue().equals(container)) { return false; }
            if (write != null) { unanswered.put(entry.getKey(), write); }
            return true;
        });
    }

    /** Fails every request that has no container yet; the owner is unloading. */
    void close(String owner) {
        for (Opening opening : List.copyOf(openings.values())) {
            finish(opening, null, new IllegalStateException("Owner unloading: " + owner));
        }
    }

    private static final class Opening {
        final String key;
        final Supplier<? extends CompletionStage<ContainerSpec>> loader;
        final Function<ContainerSpec, FrameworkSlotContainer> create;
        final Executor onThread;
        final CompletableFuture<SlotContainer> result = new CompletableFuture<>();
        Opening(String key, Supplier<? extends CompletionStage<ContainerSpec>> loader,
                Function<ContainerSpec, FrameworkSlotContainer> create, Executor onThread) {
            this.key = key;
            this.loader = loader;
            this.create = create;
            this.onThread = onThread;
        }
    }
}
