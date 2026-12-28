package com.ultikits.ultitools.ui.runtime;

import com.ultikits.ultitools.scheduling.TaskHandle;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Ack;
import com.ultikits.ultitools.ui.Choice;
import com.ultikits.ultitools.ui.CloseCause;
import com.ultikits.ultitools.ui.CloseReason;
import com.ultikits.ultitools.ui.Confirm;
import com.ultikits.ultitools.ui.Notice;
import com.ultikits.ultitools.ui.ShowOptions;
import com.ultikits.ultitools.ui.UiIntent;
import com.ultikits.ultitools.ui.UiPage;
import com.ultikits.ultitools.ui.UiResult;
import com.ultikits.ultitools.ui.dialog.DialogBackend;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;

/** Each idle page and each pending action owns a new generation of viewer-lane work. */
@ApiStatus.Internal
final class RuntimePageSession<S, A> extends RuntimeSession<Ack> {
    private static final Duration IDLE = Duration.ofMinutes(10);
    private static final Duration WAIT = Duration.ofSeconds(1);
    private static final Duration LIMIT = Duration.ofSeconds(10);
    private static final Notice PROCESSING = Notice.builder(message("ui.processing")).build();
    private final UiPage<S, A> page;
    private final AtomicReference<Runnable> exit = new AtomicReference<>(() -> requestClose(CloseReason.PLAYER));
    private final List<TaskHandle> timers = new ArrayList<>();
    private AtomicReference<BiConsumer<Optional<S>, Throwable>> receiver = new AtomicReference<>();
    private DialogBackend dialogs;
    private long generation;

    RuntimePageSession(RuntimeUiService service, Player viewer, UiPage<S, A> page) {
        super(service, viewer, PROCESSING, null);
        this.page = page;
    }

    private static Text message(String key) { return Text.of(MessageKey.of("ultitools", key)); }

    @Override void openTask(ShowOptions options) {
        runIfCurrent(generation, () -> {
            if (runtime.select(this) instanceof DialogBackend selected) {
                dialogs = selected;
                display(page.initial());
            } else {
                requestClose(CloseReason.UNSUPPORTED);
            }
        });
    }

    private boolean active() {
        if (!isOpen()) { return false; }
        if (!runtime.isConnected(viewer)) { requestClose(CloseReason.DISCONNECTED); return false; }
        if (viewer.isDead()) { interrupt(wasShown() ? CloseCause.DEATH : CloseCause.OPEN_REFUSED); return false; }
        return true;
    }

    private void display(S state) {
        UiIntent<? extends A> content = page.view(state);
        if (!active()) { return; }
        if (!(content instanceof Choice<?> || content instanceof Confirm || content instanceof Notice)) {
            requestClose(CloseReason.UNSUPPORTED);
            return;
        }
        if (!wasShown()) {
            runtime.replacePrevious(this);
            if (!runtime.activate(this, dialogs)) { return; }
            PlayerInventoryPreparation.beforeShow(viewer);
            if (!active()) { return; }
        }
        advance();
        long frame = generation;
        dialogs.page(this, content, exit, answer -> {
            long started = runtime.nowNanos();
            dispatch(() -> runIfCurrent(frame, () -> begin(state, answer, started)));
        }, callbacks());
        if (isOpen()) { later(IDLE, () -> requestClose(CloseReason.TIMED_OUT)); }
    }

    private void begin(S state, A answer, long started) {
        advance();
        if (expired(started)) { return; }
        long operation = generation;
        later(WAIT, () -> {
            if (!expired(started)) { dialogs.page(this, PROCESSING, exit, ignored -> { }, callbacks()); }
        });
        later(LIMIT, this::timedOut);
        var stage = page.on(state, answer);
        if (!active()) { return; }
        receiver = new AtomicReference<>((value, failure) -> dispatch(() -> runIfCurrent(operation, () -> {
            if (expired(started)) { return; }
            if (failure != null) { fail(failure); }
            else if (value.isEmpty()) { requestChoose(new UiResult.Completed<>(Ack.ACK)); }
            else { display(value.orElseThrow()); }
        })));
        // An unfinished stage must not keep the viewer or the owner's class loader alive after close.
        var target = receiver;
        stage.whenComplete((value, failure) -> {
            var receive = target.getAndSet(null);
            if (receive != null) { receive.accept(value, failure); }
        });
    }

    private boolean expired(long started) {
        if (runtime.nowNanos() - started < LIMIT.toNanos()) { return false; }
        timedOut();
        return true;
    }

    private void timedOut() { finish(CloseReason.TIMED_OUT, "ui.pending"); }

    private void fail(Throwable failure) {
        runtime.warn(service.owner(), "Page failed", failure);
        finish(CloseReason.INTERRUPTED, "ui.error");
        UiRuntime.rethrowFatal(failure);
    }

    private void finish(CloseReason reason, String key) {
        if (!choose(new UiResult.Closed<>(reason))) { return; }
        closeAndComplete();
        if (dialogs != null && runtime.isConnected(viewer)) { dialogs.notifyViewer(viewer, message(key)); }
    }

    private void runIfCurrent(long expected, Runnable body) {
        if (expected != generation || !active()) { return; }
        try { body.run(); } catch (Throwable failure) { fail(failure); }
    }

    private void later(Duration delay, Runnable body) {
        long expected = generation;
        TaskHandle timer = runtime.scheduler.global().runLater(delay,
                () -> dispatch(() -> runIfCurrent(expected, body)));
        timers.add(timer);
        timer.completion().whenComplete((ignored, failure) -> {
            if (failure != null && isOpen()) {
                dispatch(() -> runIfCurrent(expected, () -> fail(failure)));
            }
        });
    }

    private void advance() {
        generation++;
        receiver.set(null);
        timers.forEach(this::cancelTimeout);
        timers.clear();
    }

    @Override void detachBindings() {
        exit.set(null);
        advance();
    }
}
