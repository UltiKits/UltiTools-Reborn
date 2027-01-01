package com.ultikits.ultitools.ui.runtime;

import com.ultikits.ultitools.scheduling.TaskHandle;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.layout.Theme;
import com.ultikits.ultitools.text.internal.Refusals;
import com.ultikits.ultitools.ui.Ack;
import com.ultikits.ultitools.ui.Form;
import com.ultikits.ultitools.ui.FormInput;
import com.ultikits.ultitools.ui.TextInput;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.layout.FormPage;
import com.ultikits.ultitools.ui.FormResponse;
import com.ultikits.ultitools.ui.CloseCause;
import com.ultikits.ultitools.ui.CloseReason;
import com.ultikits.ultitools.ui.dialog.DialogMapper.Retry;
import com.ultikits.ultitools.ui.dialog.DialogPresenter;
import java.util.function.Consumer;
import java.util.function.Supplier;
import com.ultikits.ultitools.ui.Notice;
import com.ultikits.ultitools.ui.ShowOptions;
import com.ultikits.ultitools.ui.UiIntent;
import com.ultikits.ultitools.ui.UiPage;
import com.ultikits.ultitools.ui.UiResult;
import com.ultikits.ultitools.ui.dialog.DialogAnswers;
import com.ultikits.ultitools.ui.dialog.DialogBackend;
import com.ultikits.ultitools.ui.dialog.DialogModel;
import com.ultikits.ultitools.ui.dialog.LayoutFallback;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;

/** Each idle page and each pending action owns a new generation of viewer-lane work. */
@ApiStatus.Internal
final class RuntimePageSession<S, A, R> extends RuntimeSession<R> implements LayoutFallback.Navigation {
    private static final Duration IDLE = Duration.ofMinutes(10);
    private static final Duration WAIT = Duration.ofSeconds(1);
    private static final Duration LIMIT = Duration.ofSeconds(10);
    private final UiPage.Labels labels;
    private final UiPage<S, A> page;
    private final R completionValue;
    private Duration idle = IDLE;
    private final AtomicReference<Runnable> exit = new AtomicReference<>(() -> requestClose(CloseReason.PLAYER));
    private final List<TaskHandle> timers = new ArrayList<>();
    private AtomicReference<BiConsumer<Optional<S>, Throwable>> receiver = new AtomicReference<>();
    private DialogBackend dialogs;
    private volatile long generation;
    // Resolve an implicit page again after reload. A dialog never becomes the source for another dialog.
    private Supplier<Theme> pageTheme = () -> null;
    private Form draftForm;
    private FormResponse draft;
    private boolean sensitiveSubmission;

    private RuntimePageSession(RuntimeUiService service, Player viewer, UiIntent<R> intent,
                               RuntimeGridSession asker, UiPage<S, A> page, R completionValue) {
        super(service, viewer, intent, asker);
        this.page = page;
        labels = page == null ? UiPage.Labels.DEFAULT : page.labels();
        this.completionValue = completionValue;
    }

    static <S, A> RuntimeSession<Ack> flow(RuntimeUiService service, Player viewer, UiPage<S, A> page) {
        return new RuntimePageSession<>(service, viewer, Notice.builder(page.labels().processing()).build(), null, page, Ack.ACK);
    }

    static <R> RuntimeSession<R> single(RuntimeUiService service, Player viewer, UiIntent<R> intent,
                                        RuntimeGridSession asker) {
        return intent instanceof Layout<?> || intent instanceof Form form && (form.hasRules() || form.inputs().stream()
                .anyMatch(i -> i instanceof com.ultikits.ultitools.ui.TextInput t && t.maxLines()>1 && t.initial().length()>=t.maxLines()))
                ? new RuntimePageSession<>(service, viewer, intent, asker, null, null)
                : new RuntimeSession<>(service, viewer, intent, asker);
    }

    @Override void openTask(ShowOptions options) {
        idle = options.timeout().orElse(IDLE);
        if (asker != null && !asker.isOpen()) {
            if (chooseLike(asker)) { dispatch(this::closeAndComplete); }
            return;
        }
        runIfCurrent(generation, () -> {
            if (runtime.select(this) instanceof DialogBackend selected) {
                dialogs = selected;
                if (page == null) {
                    frame(intent(), value -> requestChoose(new UiResult.Completed<>(value)), null);
                } else { display(page.initial()); }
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

    private boolean defer(Runnable render) {
        return defer(render, false);
    }

    private boolean defer(Runnable render, boolean replaceFrame) {
        long expected = replaceFrame ? generation + 1 : generation;
        if (!deferDialog(dialogs, () -> runIfCurrent(expected, render))) return false;
        if (replaceFrame) advance(); // Stop the previous idle timer or action deadline and waiting notice.
        if (backend == null) {
            runtime.replacePrevious(this);
            if (!runtime.activate(this, dialogs)) dialogs.close(this);
        }
        return true;
    }

    private void display(S state) {
        if (defer(() -> display(state), wasShown())) return;
        var content = page.view(state);
        Retry retained = null;
        if (draftForm != null && content instanceof Layout<?> layout && layout.root() instanceof FormPage<?> root
                && draftForm == root.form()) {
            retained = new Retry(draft, null);
        }
        draftForm = null;
        draft = null;
        frame(content, answer -> begin(state, answer), retained);
    }

    private <V> void frame(UiIntent<V> content, Consumer<? super V> accepted, Retry retry) {
        if (!active()) { return; }
        // No pack reply can change these, so find out while the previous screen is still open.
        var root = formRoot(content);
        boolean unsupported = root != null && !dialogs.supports(root.form(), viewer);
        boolean layout = content instanceof Layout<?>;
        if (layout ? unsupported && ((Layout<?>) content).fallback() == null : !dialogs.supports(content, viewer)) {
            requestClose(CloseReason.UNSUPPORTED);
            return;
        }
        var model = layout ? null : dialogs.preflight(this, content, retry, labels, pageTheme.get());
        if (!active()) { return; }
        if (defer(() -> frame(content, accepted, retry), wasShown())) return;
        if (content instanceof Layout<V> pageLayout) {
            var declared = pageLayout.explicitTheme();
            pageTheme = declared == null ? dialogs::defaultTheme : () -> declared;
        }
        var prepared = content instanceof Layout<V> page ? dialogs.prepare(this, page, labels, retry) : null;
        if (!active()) { return; }
        if (showFallback(accepted, retry, prepared, unsupported)) return;
        if (unsupported) {
            requestClose(CloseReason.UNSUPPORTED);
            return;
        }
        LayoutFallback<V> plain = null;
        if (prepared != null && root == null && prepared.drawing() == null) {
            plain = LayoutFallback.of(prepared.layout(), prepared.scope(), labels);
            model = plain.preflight(dialogs, this, labels);
        } else if (prepared != null) { dialogs.check(prepared); }
        if (!active()) { return; }
        showFrame(content, accepted, retry, new Frame<>(prepared, root, plain, model));
    }

    /** One rendered and checked frame: a prepared layout, its plain pages or an ordinary dialog. */
    private record Frame<V>(DialogBackend.Prepared<V> prepared, FormPage<V> root, LayoutFallback<V> plain,
                            DialogModel model) {}

    private <V> void showFrame(UiIntent<V> content, Consumer<? super V> accepted, Retry retry, Frame<V> frame) {
        var prepared = frame.prepared();
        var root = frame.root();
        if (!wasShown()) {
            if (backend == null) {
                runtime.replacePrevious(this);
                if (!runtime.activate(this, dialogs)) { return; }
            }
            PlayerInventoryPreparation.beforeShow(viewer);
            if (!active()) { return; }
        }
        advance();
        sensitiveSubmission = false;
        long current = generation;
        Consumer<V> answer = value -> dispatchFrame(() -> runIfCurrent(current,
                () -> validateAnswer(content, accepted, value, retry)));
        if (prepared == null) dialogs.showPage(this, content, exit, answer, callbacks(), retry, labels, frame.model());
        else if (frame.plain() != null) frame.plain().show(dialogs, this, exit, answer, callbacks(), labels, frame.model());
        else if (root != null) dialogs.layout(this, prepared, exit, answer, callbacks(),
                values -> dispatch(() -> runIfCurrent(current, () -> validate(root.form(), values,
                        next -> frame(content, accepted, next), () -> accepted.accept(root.submit(values))))),
                (button,values) -> dispatchFrame(() -> runIfCurrent(current, () -> {
                    draftForm = root.form();
                    draft = values;
                    accepted.accept(root.draftAction(button.key(),prepared.controls().get(button.index()),values));
                })));
        else dialogs.layout(this, prepared, exit, answer, callbacks());
        if (isOpen()) { later(idle, () -> requestClose(CloseReason.TIMED_OUT)); }
    }

    private static <V> FormPage<V> formRoot(UiIntent<V> content) {
        return content instanceof Layout<V> layout && layout.root() instanceof FormPage<V> form ? form : null;
    }

    private <V> boolean showFallback(Consumer<? super V> accepted, Retry retry,
                                     DialogBackend.Prepared<V> prepared, boolean unsupported) {
        // Retry values belong to the original fields, never to an alternative intent.
        if ((retry == null || retry.error() == null) && prepared != null && (prepared.drawing() == null || unsupported)
                && prepared.layout().fallback() != null) {
            var alternative = prepared.layout().fallback();
            frame(alternative, accepted, null);
            return true;
        }
        return false;
    }

    private <V> void validateAnswer(UiIntent<V> content, Consumer<? super V> accepted, V answer, Retry previous) {
        if (content instanceof Form form && answer instanceof FormResponse response) {
            validate(form, response, next -> frame(content, accepted, previous == null ? next
                    : new Retry(next.values(),next.error(),previous.source())), () -> accepted.accept(answer));
        } else accepted.accept(answer);
    }

    private void validate(Form form, FormResponse response, Consumer<Retry> retry, Runnable valid) {
        Text error;
        try { error = form.firstError(response); }
        catch (Throwable failure) {
            UiRuntime.rethrowFatal(failure);
            fail(DialogAnswers.diagnostic(failure));
            return;
        }
        if (!active()) { return; }
        if (error != null) {
            retry.accept(new Retry(retryValues(form, response), error));
            return;
        }
        sensitiveSubmission = form.hasSensitiveInputs();
        valid.run();
    }

    private static FormResponse retryValues(Form form, FormResponse submitted) {
        if (!form.hasSensitiveInputs()) return submitted;
        var values = new java.util.IdentityHashMap<FormInput<?>, Object>();
        for (var input : form.inputs()) {
            values.put(input, input instanceof TextInput text && text.sensitive()
                    ? "" : submitted.get(input));
        }
        return FormResponse.decode(form, values, true);
    }

    private long now() {
        return viewer.getServer() instanceof DialogPresenter.TestServer test ? test.dialogNanos() : runtime.nowNanos();
    }

    private void begin(S state, A answer) {
        advance();
        long started = now();
        long operation = generation;
        later(WAIT, () -> {
            Runnable waiting = () -> {
                if (!expired(started)) dialogs.page(this, intent(), exit, ignored -> { }, callbacks(), null, labels, pageTheme.get());
            };
            if (!defer(waiting)) waiting.run();
        });
        later(LIMIT, this::timedOut);
        CompletionStage<Optional<S>> stage;
        try {
            stage = page.on(state, answer, context(operation));
        } catch (Throwable failure) {
            actionFailed(failure);
            return;
        }
        if (!active()) { return; }
        receiver = new AtomicReference<>((value, failure) -> dispatch(() -> runIfCurrent(operation, () -> {
            if (expired(started)) { return; }
            if (failure != null) { actionFailed(failure); }
            else if (value.isEmpty()) { requestChoose(new UiResult.Completed<>(completionValue)); }
            else { display(value.orElseThrow()); }
        })));
        // An unfinished stage must not keep the viewer or the owner's class loader alive after close.
        var target = receiver;
        // Only a completion delivered inline can carry rapid repeats across this transition.
        // A CompletionStage need not expose a CompletableFuture.
        long caller = Thread.currentThread().threadId();
        var inline = new java.util.concurrent.atomic.AtomicBoolean();
        stage.whenComplete((value, failure) -> {
            if (Thread.currentThread().threadId() == caller) inline.set(true);
            var receive = target.getAndSet(null);
            if (receive != null) { receive.accept(value, failure); }
        });
        if (!inline.get()) dialogs.pending(this);
    }

    private UiPage.Context context(long operation) {
        // A callback retained by an unfinished stage must not retain a closed session.
        var reference = new java.lang.ref.WeakReference<>(this);
        return () -> {
            var session = reference.get();
            return session != null && session.isOpen() && session.generation == operation;
        };
    }

    private boolean expired(long started) {
        if (now() - started < LIMIT.toNanos()) { return false; }
        timedOut();
        return true;
    }

    private void timedOut() {
        if (finish(CloseReason.TIMED_OUT)) {
            dialogs.notifyViewer(viewer, labels.pending());
        }
    }

    private void actionFailed(Throwable failure) {
        if (Refusals.find(failure) == null) { fail(failure); }
        else if (finish(CloseReason.INTERRUPTED)) {
            if (sensitiveSubmission) dialogs.replyToRefusal(viewer, failure, DialogAnswers::diagnostic);
            else dialogs.replyToRefusal(viewer, failure);
        }
    }

    private void fail(Throwable failure) {
        runtime.warn(service.owner(), "Page failed", sensitiveSubmission ? DialogAnswers.diagnostic(failure) : failure);
        if (finish(page == null ? CloseReason.UNSUPPORTED : CloseReason.INTERRUPTED)) {
            dialogs.notifyViewer(viewer, labels.error());
        }
        UiRuntime.rethrowFatal(failure);
    }

    private boolean finish(CloseReason reason) {
        if (!choose(new UiResult.Closed<>(reason))) { return false; }
        closeAndComplete();
        return dialogs != null && runtime.isConnected(viewer);
    }

    @Override public void navigate(Runnable render) {
        long expected = generation;
        dispatch(() -> runIfCurrent(expected, () -> { if (!defer(render)) render.run(); }));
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
