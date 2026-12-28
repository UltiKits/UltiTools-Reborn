package com.ultikits.ultitools.ui.runtime;

import com.ultikits.ultitools.text.internal.FrameworkMessages;
import com.ultikits.ultitools.text.internal.Refusals;
import com.ultikits.ultitools.ui.Ack;
import com.ultikits.ultitools.ui.ClickKind;
import com.ultikits.ultitools.ui.CloseReason;
import com.ultikits.ultitools.ui.ContainerState;
import com.ultikits.ultitools.ui.Grid;
import com.ultikits.ultitools.ui.GridAction;
import com.ultikits.ultitools.ui.GridClick;
import com.ultikits.ultitools.ui.GridItem;
import com.ultikits.ultitools.ui.GridSession;
import com.ultikits.ultitools.ui.GridSlot;
import com.ultikits.ultitools.ui.ShowOptions;
import com.ultikits.ultitools.ui.SlotContainer;
import com.ultikits.ultitools.ui.UiBackend;
import com.ultikits.ultitools.ui.UiIntent;
import com.ultikits.ultitools.ui.UiResult;
import com.ultikits.ultitools.ui.UiSession;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.ApiStatus;

/** Separates the module's latest snapshot from the backend's rendered snapshot. */
@ApiStatus.Internal
final class RuntimeGridSession extends RuntimeSession<Ack> implements GridSession {
    private Grid current;
    private Grid rendered;
    private Map<GridSlot, ItemStack> picture = Map.of();
    private boolean updateQueued;
    private final Set<SlotContainer> attached = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<SlotContainer> expected = Collections.newSetFromMap(new IdentityHashMap<>());

    RuntimeGridSession(RuntimeUiService service, Player viewer, Grid grid) {
        super(service, viewer, grid, null);
        current = grid;
        rendered = grid;
    }

    @Override public Grid current() { synchronized (runtime.lock) { return current; } }
    Grid renderedLocked() { return rendered; }

    @Override public void update(Grid next) {
        Objects.requireNonNull(next, "next");
        synchronized (runtime.lock) { if (!isOpenLocked()) { return; } }
        if (next.rows() != current().rows()) {
            throw new IllegalArgumentException("A grid update must retain the row count");
        }
        if (runtime.isServerThread()) { validateContainers(next); }
        boolean queue;
        synchronized (runtime.lock) {
            if (!isOpenLocked()) { return; }
            current = next;
            queue = !updateQueued;
            updateQueued = true;
        }
        if (runtime.isServerThread()) { expectBindings(); }
        if (queue) { dispatch(this::notifyBackend); }
    }

    @Override public <R> UiSession<R> ask(UiIntent<R> question, ShowOptions options) {
        Objects.requireNonNull(question, "question");
        Objects.requireNonNull(options, "options");
        if (question instanceof Grid) { throw new IllegalArgumentException("A grid cannot be asked; use UiService.show"); }
        return service.start(RuntimePageSession.single(service, viewer, question, this), options);
    }

    /** Puts the screen away for a question. Bindings stay attached, so their containers stay viewed. */
    void suspend() {
        UiBackend showing;
        synchronized (runtime.lock) {
            if (suspended || !isOpenLocked() || backend == null) { return; }
            suspended = true;
            showing = backend;
        }
        showing.close(this);
    }

    /** Queued behind the question's dependents, so what they update, close or ask counts first. */
    void questionEnded() { if (isOpen()) { dispatch(this::resume); } }

    private void resume() {
        UiBackend selected;
        synchronized (runtime.lock) {
            if (!suspended || !isOpenLocked() || !runtime.questionsLocked(this).isEmpty()) { return; }
            selected = backend;
        }
        if (!viewer.isOnline()) { requestClose(CloseReason.DISCONNECTED); return; }
        notifyBackend();
        synchronized (runtime.lock) {
            if (!isOpenLocked()) { return; }
            suspended = false;
        }
        try {
            drawPicture();
            selected.open(this, callbacks());
            renderPicture();
        } catch (Throwable failure) {
            runtime.warn(service.owner(), "Grid reopen after a question failed", failure);
            requestClose(CloseReason.UNSUPPORTED);
            UiRuntime.rethrowFatal(failure);
        }
    }

    @Override void endQuestions() {
        List<RuntimeSession<?>> questions;
        synchronized (runtime.lock) { questions = runtime.questionsLocked(this); }
        for (RuntimeSession<?> question : questions) {
            question.chooseLike(this);
            question.closeAndComplete();
        }
    }

    static void validateContainers(Grid grid) {
        for (SlotContainer container : boundContainers(grid)) {
            if (container.state() == ContainerState.ENDED) {
                throw new IllegalStateException("Cannot show an ended container");
            }
        }
    }

    static Set<SlotContainer> boundContainers(Grid grid) {
        Set<SlotContainer> containers = Collections.newSetFromMap(new IdentityHashMap<>());
        grid.bindings().values().forEach(binding -> containers.add(binding.container()));
        return containers;
    }

    @Override void expectBindings() {
        List<SlotContainer> added;
        synchronized (runtime.lock) {
            added = boundContainers(current).stream()
                    .filter(container -> !attached.contains(container) && expected.add(container)).toList();
        }
        added.forEach(container -> runtime.containers.expect(container, this));
    }

    @Override void takeBindings() {
        Grid snapshot;
        synchronized (runtime.lock) {
            rendered = current;
            snapshot = rendered;
        }
        attachBindings(snapshot);
        detachExcept(boundContainers(snapshot));
        drawPicture();
    }

    private void attachBindings(Grid snapshot) {
        for (SlotContainer container : boundContainers(snapshot)) {
            boolean added;
            synchronized (runtime.lock) {
                if (!isOpenLocked()) { return; }
                // Record the attempt first: attach may have side effects before throwing.
                added = attached.add(container);
                expected.remove(container);
            }
            if (added) { runtime.containers.attach(container, this); }
        }
    }

    @Override boolean showsContainers() {
        synchronized (runtime.lock) { return !attached.isEmpty() || !expected.isEmpty(); }
    }

    @Override boolean returnsDuringQuit() {
        Set<SlotContainer> shown;
        Set<SlotContainer> waiting;
        synchronized (runtime.lock) {
            shown = Set.copyOf(attached);
            waiting = Set.copyOf(expected);
        }
        return Stream.concat(shown.stream(), waiting.stream()).anyMatch(runtime.containers::returnsDuringQuit);
    }

    @Override void detachBindings() { detachExcept(Set.of()); }

    private void detachExcept(Set<SlotContainer> retained) {
        List<SlotContainer> removed;
        synchronized (runtime.lock) {
            removed = Stream.concat(attached.stream(), expected.stream())
                    .filter(container -> !retained.contains(container)).toList();
            attached.removeAll(removed);
            expected.removeAll(removed);
        }
        RuntimeCleanup cleanup = new RuntimeCleanup(runtime, service.owner());
        removed.forEach(container -> cleanup.run("Container detach failed", () -> runtime.containers.detach(container, this)));
        cleanup.finish();
    }

    private void notifyBackend() {
        Grid previous;
        Grid next;
        UiBackend selected;
        synchronized (runtime.lock) {
            updateQueued = false;
            if (!isOpenLocked() || backend == null) { return; }
            previous = rendered;
            next = current;
            selected = backend;
        }
        if (next == previous) { // NOPMD - snapshot identity defines an update chain
            detachExcept(boundContainers(next));
            return;
        }
        try {
            attachBindings(next);
            boolean showing;
            synchronized (runtime.lock) {
                if (!isOpenLocked()) { return; }
                rendered = next;
                showing = !suspended;
            }
            drawPicture();
            if (showing) { selected.update(this, previous, next); }
            detachExcept(boundContainers(next));
            renderPicture();
        } catch (Throwable failure) {
            runtime.warn(service.owner(), "Grid update failed", failure);
            // Cleanup uses the explicit attempted-attachment set, not either grid snapshot.
            requestClose(CloseReason.UNSUPPORTED);
            UiRuntime.rethrowFatal(failure);
        }
    }

    void drawPicture() {
        Grid snapshot;
        synchronized (runtime.lock) { snapshot = rendered; }
        Map<GridSlot, ItemStack> drawn = new LinkedHashMap<>();
        snapshot.bindings().forEach((slot, binding) -> drawn.put(slot,
                binding.container().state() == ContainerState.ENDED ? ItemStack.empty()
                        : binding.container().get(binding.index()).clone()));
        synchronized (runtime.lock) { picture = drawn; }
    }

    Map<GridSlot, ItemStack> pictureCopy() {
        Map<GridSlot, ItemStack> result = new LinkedHashMap<>();
        synchronized (runtime.lock) { picture.forEach((slot, item) -> result.put(slot, item.clone())); }
        return Collections.unmodifiableMap(result);
    }

    void redraw() {
        if (!isOpen()) { return; }
        try {
            drawPicture();
            renderPicture();
        } catch (Throwable failure) {
            runtime.warn(service.owner(), "Bound slot refresh failed", failure);
            requestClose(CloseReason.UNSUPPORTED);
            UiRuntime.rethrowFatal(failure);
        }
    }

    void renderPicture() {
        UiBackend selected;
        synchronized (runtime.lock) {
            if (!isOpenLocked() || suspended) { return; }
            selected = backend;
        }
        if (selected instanceof BoundSlotRenderer renderer) {
            try { renderer.redraw(this, pictureCopy()); } catch (Throwable failure) {
                runtime.warn(service.owner(), "Bound slot redraw failed", failure);
                UiRuntime.rethrowFatal(failure);
            }
        }
    }

    @Override void clicked(GridSlot slot, ClickKind kind, long arrivedAtNanos) {
        GridAction action;
        synchronized (runtime.lock) {
            if (!isOpenLocked()) { return; }
            action = rendered.item(slot).flatMap(GridItem::action).orElse(null);
        }
        if (action != null) { dispatch(() -> runAction(action, new Click(viewer, slot, kind, arrivedAtNanos, this))); }
    }

    private void runAction(GridAction action, GridClick click) {
        synchronized (runtime.lock) {
            // A click queued before the question must not act behind it, or ask twice.
            if (!isOpenLocked() || suspended || !runtime.questionsLocked(this).isEmpty()) { return; }
        }
        try { action.onClick(click); } catch (Throwable failure) {
            if (Refusals.reply(FrameworkMessages::messages, viewer, failure)) { return; }
            runtime.warn(service.owner(), "Grid action failed", failure);
            UiRuntime.rethrowFatal(failure);
        }
    }

    private static final class Click implements GridClick {
        private final Player viewer;
        private final GridSlot slot;
        private final ClickKind kind;
        private final long arrivedAtNanos;
        private final GridSession session;
        Click(Player viewer, GridSlot slot, ClickKind kind, long arrivedAtNanos, GridSession session) {
            this.viewer = viewer;
            this.slot = slot;
            this.kind = kind;
            this.arrivedAtNanos = arrivedAtNanos;
            this.session = session;
        }
        @Override public Player viewer() { return viewer; }
        @Override public GridSlot slot() { return slot; }
        @Override public ClickKind kind() { return kind; }
        @Override public long arrivedAtNanos() { return arrivedAtNanos; }
        @Override public GridSession session() { return session; }
    }
}
