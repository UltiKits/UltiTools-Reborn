package com.ultikits.ultitools.ui.runtime;

import com.ultikits.ultitools.scheduling.TaskHandle;
import com.ultikits.ultitools.ui.ClickKind;
import com.ultikits.ultitools.ui.CloseCause;
import com.ultikits.ultitools.ui.CloseReason;
import com.ultikits.ultitools.ui.Grid;
import com.ultikits.ultitools.ui.GridSlot;
import com.ultikits.ultitools.ui.ShowOptions;
import com.ultikits.ultitools.ui.UiBackend;
import com.ultikits.ultitools.ui.UiIntent;
import com.ultikits.ultitools.ui.UiResult;
import com.ultikits.ultitools.ui.UiSession;
import com.ultikits.ultitools.ui.dialog.DialogBackend;
import com.ultikits.ultitools.ui.dialog.DialogModel;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * Outcome selection is synchronous; screen cleanup and result delivery are ordered continuations.
 * Existing screens close on the viewer lane (or the global pump after retirement), except owner unload,
 * which closes them synchronously on the unloading thread. A show rejected during or after unload has
 * neither a backend nor bindings and completes inline on its caller's thread, including an async caller.
 * Future dependents run without the runtime lock.
 * @param <R> the intent's answer type
 */
@ApiStatus.Internal
class RuntimeSession<R> implements UiSession<R> {
    final RuntimeUiService service;
    final UiRuntime runtime;
    final Player viewer;
    final UUID viewerId;
    private final ViewerLane lane;
    private final UiIntent<R> intent;
    /** The grid that waits behind this session, if it is a question. */
    final @Nullable RuntimeGridSession asker;
    private final CompletableFuture<UiResult<R>> completion = new CompletableFuture<>();
    @Nullable UiBackend backend;
    /** Text rendered before the previous session ended, so that opening does not render it again. */
    private @Nullable DialogModel prepared;
    private @Nullable TaskHandle timeout;
    private @Nullable UiResult<R> chosen;
    private @Nullable CloseCause cause;
    private boolean shown;
    boolean finished;
    /** Whether an open grid's screen is put away behind a question. */
    boolean suspended;

    RuntimeSession(RuntimeUiService service, Player viewer, UiIntent<R> intent, @Nullable RuntimeGridSession asker) {
        this.service = service;
        runtime = service.runtime;
        this.viewer = viewer;
        viewerId = viewer.getUniqueId();
        lane = runtime.lane(viewer);
        this.intent = intent;
        this.asker = asker;
    }
    @Override public Player viewer() { return viewer; }
    @Override public UiIntent<R> intent() { return intent; }
    @Override public CompletionStage<UiResult<R>> result() { return completion.minimalCompletionStage(); }
    @Override public boolean isOpen() { synchronized (runtime.lock) { return isOpenLocked(); } }
    boolean isOpenLocked() { return chosen == null; }
    @Override public boolean wasShown() { synchronized (runtime.lock) { return shown; } }
    @Override public Optional<CloseCause> closeCause() { synchronized (runtime.lock) { return Optional.ofNullable(cause); } }
    @Override public void close() { requestClose(CloseReason.CLOSED_BY_CODE); }

    final void requestClose(CloseReason reason) { requestChoose(new UiResult.Closed<>(Objects.requireNonNull(reason, "reason"))); }
    final void dispatch(Runnable task) { lane.execute(task); }
    final void dispatchFrame(Runnable task) { lane.executeFrame(task); }
    final void requestChoose(UiResult<R> result) {
        if (choose(result)) { dispatch(this::closeAndComplete); }
    }
    final boolean choose(UiResult<R> result) {
        return choose(result, result instanceof UiResult.Closed<R> closed && closed.reason() == CloseReason.INTERRUPTED
                ? CloseCause.OTHER : null);
    }
    private boolean choose(UiResult<R> result, @Nullable CloseCause interruption) {
        TaskHandle cancel;
        synchronized (runtime.lock) {
            if (chosen != null) { return false; }
            chosen = result;
            cause = interruption;
            cancel = timeout;
            timeout = null;
        }
        if (cancel != null) { cancelTimeout(cancel); }
        return true;
    }

    /** Ends this session with the reason and cause that {@code grid} already ended with. */
    final boolean chooseLike(RuntimeGridSession grid) {
        RuntimeSession<?> ended = grid;
        UiResult<R> result;
        CloseCause interruption;
        synchronized (runtime.lock) {
            result = new UiResult.Closed<>(((UiResult.Closed<?>) Objects.requireNonNull(ended.chosen, "grid outcome")).reason());
            interruption = ended.cause;
        }
        return choose(result, interruption);
    }
    final void interrupt(CloseCause interruption) {
        if (choose(new UiResult.Closed<>(CloseReason.INTERRUPTED), interruption)) { dispatch(this::closeAndComplete); }
    }

    final void closeAndComplete() {
        UiResult<R> result;
        UiBackend closing;
        synchronized (runtime.lock) {
            if (finished || chosen == null) { return; }
            finished = true;
            runtime.removeLocked(this);
            result = chosen;
            closing = suspended ? null : backend;
        }
        try {
            endQuestions();
            if (closing != null) {
                try { closing.close(this); } catch (Throwable failure) {
                    runtime.warn(service.owner(), "Backend close failed", failure);
                    UiRuntime.rethrowFatal(failure);
                }
            }
        } finally {
            try { detachBindings(); } catch (Throwable failure) {
                runtime.warn(service.owner(), "Container detach failed", failure);
                UiRuntime.rethrowFatal(failure);
            } finally {
                // Coming back would cover the screen, or the death, that took the question away.
                if (asker != null && result instanceof UiResult.Closed<R> closed
                        && closed.reason() == CloseReason.INTERRUPTED) {
                    asker.interrupt(closeCause().orElseThrow());
                }
                completion.complete(result);
                if (asker != null) { asker.questionEnded(); }
            }
        }
    }

    /**
     * No supporting backend, or a dialog whose text cannot be rendered or sent, leaves the previous session
     * untouched. After that, replacement is committed before calling open: an open failure leaves the old session
     * REPLACED and never restores its screen. Backends may select an outcome first (chests use INTERRUPTED for rejected
     * opens); an otherwise unhandled open exception selects UNSUPPORTED.
     */
    void openTask(ShowOptions options) {
        if (!isOpen()) { return; }
        try {
            // Reserve replacement now. The viewer lane resumes this same selection after a pack reply.
            if (backend == null && !activateBackend()) { return; }
            if (backend instanceof DialogBackend dialogs) {
                var model = prepared;
                prepared = null;
                // Render again after a pack reply: the viewer's language can change while they answer.
                if (deferDialog(dialogs, () -> openTask(options))) return;
                dialogs.open(this, callbacks(), model);
            } else { backend.open(this, callbacks()); }
            if (this instanceof RuntimeGridSession grid) { grid.renderPicture(); }
        } catch (Throwable failure) {
            runtime.warn(service.owner(), "UI open failed", failure);
            requestClose(CloseReason.UNSUPPORTED);
            UiRuntime.rethrowFatal(failure);
            return;
        }
        try { scheduleTimeout(options); } catch (Throwable failure) {
            runtime.warn(service.owner(), "UI timeout scheduling failed", failure);
            requestClose(CloseReason.UNSUPPORTED);
            UiRuntime.rethrowFatal(failure);
        }
    }

    final boolean deferDialog(DialogBackend dialogs, Runnable render) {
        return dialogs.defer(this, this::dispatch, () -> {
            // A grid can close after the reply but before this turn. Its endQuestions owns the result.
            if (asker == null || asker.isOpen()) render.run();
        }, this::interrupt);
    }

    private boolean activateBackend() {
        if (!runtime.isConnected(viewer)) {
            takeBindings();
            requestClose(CloseReason.DISCONNECTED);
            return false;
        }
        if (asker != null && !asker.isOpen()) {
            if (chooseLike(asker)) { dispatch(this::closeAndComplete); }
            return false;
        }
        UiBackend selected = runtime.select(this);
        if (!isOpen()) { return false; }
        if (selected == null) { requestClose(CloseReason.UNSUPPORTED); return false; }
        if (selected instanceof DialogBackend dialogs) {
            prepared = dialogs.preflight(this);
            if (!isOpen()) { return false; }
        }
        takeBindings();
        runtime.replacePrevious(this);
        return runtime.activate(this, selected);
    }

    void endQuestions() { /* Only a grid can ask. */ }
    /** Registers with the containers of an accepted grid before its screen opens. Server thread. */
    void expectBindings() { /* Non-grid intents have no bindings. */ }
    void takeBindings() { /* Non-grid intents have no bindings. */ }
    /** Whether a shown container wants the quitting viewer's items back before the server saves. */
    boolean returnsDuringQuit() { return false; }
    /** Whether ending this session can make a container return items. */
    boolean showsContainers() { return false; }
    void detachBindings() { /* Non-grid intents have no bindings. */ }
    void clicked(GridSlot slot, ClickKind kind, long arrivedAtNanos) { /* Non-grid intents have no grid actions. */ }

    private void scheduleTimeout(ShowOptions options) {
        Optional<Duration> delay = intent instanceof Grid ? options.timeout()
                : Optional.of(options.timeout().orElse(Duration.ofMinutes(10)));
        if (!isOpen() || delay.isEmpty()) { return; }
        TaskHandle handle = runtime.scheduler.global().runLater(delay.orElseThrow(), () -> requestClose(CloseReason.TIMED_OUT));
        boolean cancel;
        synchronized (runtime.lock) {
            cancel = !isOpenLocked();
            if (!cancel) { timeout = handle; }
        }
        if (cancel) { cancelTimeout(handle); }
        handle.completion().whenComplete((ignored, failure) -> {
            if (failure != null && isOpen()) {
                Throwable cause = failure instanceof CompletionException wrapped
                        && wrapped.getCause() != null ? wrapped.getCause() : failure;
                runtime.warn(service.owner(), "UI timeout task failed", cause);
                requestClose(CloseReason.UNSUPPORTED);
            }
        });
    }

    final void cancelTimeout(TaskHandle handle) {
        try { handle.cancel(); } catch (Throwable failure) {
            // Cancellation is best-effort; the chosen outcome must still be delivered.
            runtime.warn(service.owner(), "UI timeout cancellation failed", failure);
        }
    }

    final UiBackend.BackendCallbacks<R> callbacks() {
        return new UiBackend.BackendCallbacks<>() {
            @Override public void completed(R value) {
                Objects.requireNonNull(value, "value");
                if (!(intent instanceof Grid)) { requestChoose(new UiResult.Completed<>(value)); }
            }
            @Override public void closed(CloseReason reason) { requestClose(reason); }
            @Override public void interrupted(CloseCause cause) {
                interrupt(Objects.requireNonNull(cause, "cause"));
            }
            @Override public void shown() {
                // The answer must not change after the result was delivered, even if an open is still returning.
                synchronized (runtime.lock) { if (!finished) { shown = true; } }
            }
            @Override public void clicked(GridSlot slot, ClickKind kind) { clicked(slot, kind, System.nanoTime()); }
            @Override public void clicked(GridSlot slot, ClickKind kind, long arrivedAtNanos) {
                RuntimeSession.this.clicked(Objects.requireNonNull(slot, "slot"), Objects.requireNonNull(kind, "kind"),
                        arrivedAtNanos);
            }
        };
    }
}
