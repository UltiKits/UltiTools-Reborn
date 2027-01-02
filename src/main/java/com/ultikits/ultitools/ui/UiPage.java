package com.ultikits.ultitools.ui;

import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Function;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;

/**
 * A sequence of dialogs in one session. Supply immutable states. The framework invokes the view and
 * action on the viewer's entity thread. Never block it. A returned stage may finish on any thread.
 *
 * <p>Each new page waits up to ten minutes for one answer. Escape or the exit button leaves the whole
 * session, even while waiting for the next page. A choice keeps its cancel label. A confirmation or
 * notice gains a separate Leave button so Escape cannot trigger No or acknowledge the notice.
 *
 * <p>Timing starts when the action runs. After about one second a pending action shows a waiting screen. After about ten seconds the
 * dialog closes and asks the player to check later. Closing never cancels background work. Opening
 * another session can submit it again. Deduplicate charges and similar operations by business ID.
 * The first page accepts answers immediately. For 300 ms after sending each subsequent page,
 * even after a waiting screen, the server ignores answers except for unique, unchanged
 * layout keys with the same visible bounds and page position after an immediate action.
 * A row count change keeps that exception only on two non-form panels with at most 13 rendered rows each.
 * In that case a delayed click runs the current action. A layout accepts one click per frame.
 * Buttons below the inputs of the same {@link Form} can queue clicks for later frames.
 * An unfinished action discards queued repeats and resets the guard even for unchanged keys.
 * Change the key when an operation changes. Players can retry on the same page.
 * Escape and Leave work immediately. An action that throws or completes with a
 * {@link com.ultikits.ultitools.exceptions.Refusal} interrupts the session and sends its text.
 * Any other action or view error closes the page, warns the player and logs the owner.
 *
 * <p>Death, another framework screen, disconnect and owner unload end the session. World changes,
 * respawns and inventory opens interrupt after the first page appears or while a page waits
 * for a framework pack prompt (as of 7.15.2). The framework does not track other plugins calling {@code Player.showDialog}.
 * A later result may cover that dialog and a timeout may dismiss it.
 *
 * <p>For example, a counter can keep the same target across updates:
 * <pre>{@code
 * var add = Text.plain("Add");
 * UiPage.of(0).<Integer>view(n -> Layout.<Integer>builder(Text.plain("Count " + n))
 *     .root(Node.target(add, 1, Node.text(add)).key("add")).build())
 *     .on((n, step) -> UiPage.next(n + step)).show(ui, viewer);
 * }</pre>
 *
 * @param <S> state
 * @param <A> answer shared by the views
 * @since 7.15.0
 */
@ApiStatus.Experimental
public final class UiPage<S, A> {
    private final Labels labels;
    private final S initial;
    private final Function<S, UiIntent<? extends A>> view;
    private final AsyncAction<S, A, Optional<S>> action;

    /** Viewer-localized page text. A choice's own cancel label takes precedence.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class Labels {
        /** Framework translations for all page controls and messages.
         * @since 7.15.0 */
        @ApiStatus.Experimental public static final Labels DEFAULT = new Labels(java.util.Map.of(
                "cancel", Text.of(MessageKey.of("ultitools", "ui.cancel")),
                "leave", Text.of(MessageKey.of("ultitools", "ui.leave")),
                "processing", Text.of(MessageKey.of("ultitools", "ui.processing")),
                "pending", Text.of(MessageKey.of("ultitools", "ui.pending")),
                "error", Text.of(MessageKey.of("ultitools", "ui.error")),
                "next", Text.of(MessageKey.of("ultitools", "ui.next")),
                "previous", Text.of(MessageKey.of("ultitools", "ui.previous")),
                "ok", Text.of(MessageKey.of("ultitools", "ui.ok"))));
        private final java.util.Map<String, Text> texts;
        private Labels(java.util.Map<String, Text> values) { texts = java.util.Map.copyOf(values); }
        private Labels with(String key, Text value) {
            var copy = new java.util.HashMap<>(texts);
            copy.put(key, Objects.requireNonNull(value));
            return new Labels(copy);
        }
        private Text label(String key) {
            return texts.get(key);
        }
        /** Overrides the default cancel button on a choice or form.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Labels withCancel(Text text) { return with("cancel", text); }
        /** Returns the default cancel button on a choice or form.
         * @since 7.15.0 */
        @ApiStatus.Internal @ApiStatus.Experimental public Text cancel() { return label("cancel"); }
        /** Overrides the exit button on a notice, confirmation or waiting screen.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Labels withLeave(Text text) { return with("leave", text); }
        /** Returns the exit button on a notice, confirmation or waiting screen.
         * @since 7.15.0 */
        @ApiStatus.Internal @ApiStatus.Experimental public Text leave() { return label("leave"); }
        /** Overrides the waiting title shown after one second.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Labels withProcessing(Text text) { return with("processing", text); }
        /** Returns the waiting title shown after one second.
         * @since 7.15.0 */
        @ApiStatus.Internal @ApiStatus.Experimental public Text processing() { return label("processing"); }
        /** Overrides the chat message when an action times out.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Labels withPending(Text text) { return with("pending", text); }
        /** Returns the chat message when an action times out.
         * @since 7.15.0 */
        @ApiStatus.Internal @ApiStatus.Experimental public Text pending() { return label("pending"); }
        /** Overrides the chat message when a page fails.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Labels withError(Text text) { return with("error", text); }
        /** Returns the chat message when a page fails.
         * @since 7.15.0 */
        @ApiStatus.Internal @ApiStatus.Experimental public Text error() { return label("error"); }
        /** Overrides the forward button on a plain layout.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Labels withNext(Text text) { return with("next", text); }
        /** Returns the forward button on a plain layout.
         * @since 7.15.0 */
        @ApiStatus.Internal @ApiStatus.Experimental public Text next() { return label("next"); }
        /** Overrides the back button on a plain layout.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Labels withPrevious(Text text) { return with("previous", text); }
        /** Returns the back button on a plain layout.
         * @since 7.15.0 */
        @ApiStatus.Internal @ApiStatus.Experimental public Text previous() { return label("previous"); }
        /** Overrides the acknowledgement button on a single text-only layout.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Labels withOk(Text text) { return with("ok", text); }
        /** Returns the acknowledgement button on a single text-only layout.
         * @since 7.15.0 */
        @ApiStatus.Internal @ApiStatus.Experimental public Text ok() { return label("ok"); }
    }

    private UiPage(Actions<S, A> builder, AsyncAction<S, A, Optional<S>> action) {
        labels = Labels.DEFAULT;
        initial = builder.initial;
        view = builder.view;
        this.action = Objects.requireNonNull(action, "action");
    }

    private UiPage(UiPage<S, A> source, Labels labels) {
        initial = source.initial;
        view = source.view;
        action = source.action;
        this.labels = Objects.requireNonNull(labels);
    }

    /** Returns a copy with different labels, e.g. {@code page.labels(UiPage.Labels.DEFAULT.withCancel(cancel))}.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public UiPage<S, A> labels(Labels value) { return new UiPage<>(this, value); }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public Labels labels() { return labels; }

    /** Starts a page definition.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <S> Initial<S> of(S initial) { return new Initial<>(Objects.requireNonNull(initial, "initial")); }

    /** Displays the given state next.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <S> Optional<S> next(S state) { return Optional.of(state); }

    /** Ends the session successfully.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <S> Optional<S> end() { return Optional.empty(); }

    /** One pending action. Safe to retain on a worker thread. Supplied by the framework. Do not implement.
     * @since 7.16.0 */
    @ApiStatus.Experimental
    @ApiStatus.NonExtendable
    public interface Context {
        /** True only while this action is current, including its waiting screen. This is a
         * snapshot, never a lock. Recheck on the server thread before charging or giving items:
         * <pre>{@code
         * lookup.thenAcceptAsync(order -> {
         *     if (context.isCurrent()) chargeAndDeliverOnce(order);
         * }, scheduler.entity(viewer));
         * }</pre>
         * A delayed server tick can leave the action current past its wall-clock
         * deadline. A late result can still time out. Deduplicate by business ID across sessions.
         * @since 7.16.0 */
        @ApiStatus.Experimental boolean isCurrent();
    }

    /** Handles one answer and returns a stage for its transition.
     * @since 7.16.0 */
    @ApiStatus.Experimental
    @FunctionalInterface
    public interface AsyncAction<S, A, T> {
        /** @since 7.16.0 */
        @ApiStatus.Experimental CompletionStage<T> apply(S state, A answer, Context context);
    }

    /** A transition for a page with a typed result.
     * @since 7.16.0 */
    @ApiStatus.Experimental
    public static final class Step<S, R> {
        private final Optional<S> next;
        private final R value;
        private Step(Optional<S> next, R value) {
            this.next = next;
            this.value = value;
        }
    }

    /** Displays the next state of a page with a typed result.
     * @since 7.16.0 */
    @ApiStatus.Experimental
    public static <S, R> Step<S, R> continueWith(S state) { return new Step<>(next(state), null); }

    /** Ends a result page with a non-null value.
     * @since 7.16.0 */
    @ApiStatus.Experimental
    public static <S, R> Step<S, R> end(R value) { return new Step<>(end(), Objects.requireNonNull(value, "result")); }

    /** A reusable definition. Each call to show owns its result independently.
     * @since 7.16.0 */
    @ApiStatus.Experimental
    public static final class WithResult<S, A, R> {
        private final Actions<S, A> actions;
        private final AsyncAction<S, A, Step<S, R>> action;
        private final Labels labels;

        private WithResult(Actions<S, A> actions, AsyncAction<S, A, Step<S, R>> action, Labels labels) {
            this.actions = actions;
            this.action = Objects.requireNonNull(action, "action");
            this.labels = Objects.requireNonNull(labels, "labels");
        }

        /** Returns a copy with different labels.
         * @since 7.16.0 */
        @ApiStatus.Experimental
        public WithResult<S, A, R> labels(Labels value) { return new WithResult<>(actions, action, value); }

        /** Starts a normal page session. Only a successful end publishes the typed result.
         * @since 7.16.0 */
        @ApiStatus.Experimental
        public ResultSession<R> show(UiService ui, Player viewer) {
            var value = new AtomicReference<R>();
            var page = actions.onAsyncWithContext((state, answer, context) ->
                    action.apply(state, answer, context).thenApply(step -> {
                        if (step.next.isEmpty()) value.set(step.value);
                        return step.next;
                    }));
            return new ResultSession<>(page.labels(labels).show(ui, viewer), value);
        }
    }

    /** The normal session handle and its typed outcome.
     * @since 7.16.0 */
    @ApiStatus.Experimental
    public static final class ResultSession<R> {
        private final UiSession<Ack> session;
        private final CompletionStage<UiResult<R>> result;

        private ResultSession(UiSession<Ack> session, AtomicReference<R> value) {
            this.session = session;
            result = session.result().thenApply(outcome -> switch (outcome) {
                case UiResult.Completed<Ack> ignored -> new UiResult.Completed<>(value.get());
                case UiResult.Closed<Ack> closed -> new UiResult.Closed<>(closed.reason());
            });
        }

        /** Use this handle to close or inspect the session.
         * @since 7.16.0 */
        @ApiStatus.Experimental public UiSession<Ack> session() { return session; }

        /** Returns the value passed to end, or the original close reason.
         * @since 7.16.0 */
        @ApiStatus.Experimental public CompletionStage<UiResult<R>> result() { return result; }
    }

    /** Initial state awaiting a view.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class Initial<S> {
        private final S initial;
        private Initial(S initial) { this.initial = initial; }

        /** Returns a layout, choice, confirmation, form or notice for each state. Other intents end as unsupported.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public <A> Actions<S, A> view(Function<S, UiIntent<? extends A>> view) {
            return new Actions<>(initial, Objects.requireNonNull(view, "view"));
        }
    }

    /** View awaiting an action.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class Actions<S, A> {
        private final S initial;
        private final Function<S, UiIntent<? extends A>> view;
        private Actions(S initial, Function<S, UiIntent<? extends A>> view) {
            this.initial = initial;
            this.view = view;
        }

        /** Handles an answer immediately with {@link UiPage#next} or {@link UiPage#end}.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public UiPage<S, A> on(BiFunction<S, A, Optional<S>> action) {
            Objects.requireNonNull(action, "action");
            return onAsync((state, answer) -> CompletableFuture.completedFuture(action.apply(state, answer)));
        }

        /** Starts an action that supplies the next state or ends the session asynchronously.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public UiPage<S, A> onAsync(BiFunction<S, A, CompletionStage<Optional<S>>> action) {
            Objects.requireNonNull(action, "action");
            return onAsyncWithContext((state, answer, context) -> action.apply(state, answer));
        }

        /** Starts an asynchronous action with a current-page check.
         * @since 7.16.0 */
        @ApiStatus.Experimental
        public UiPage<S, A> onAsyncWithContext(AsyncAction<S, A, Optional<S>> action) {
            return new UiPage<>(this, action);
        }

        /** Returns a typed value on success. For example,
         * {@code .<String>onResult((state, yes) -> yes ? UiPage.end("saved") : UiPage.continueWith(state))}.
         * @since 7.16.0 */
        @ApiStatus.Experimental
        public <R> WithResult<S, A, R> onResult(BiFunction<S, A, Step<S, R>> action) {
            Objects.requireNonNull(action, "action");
            return onResultAsync((state, answer, context) -> CompletableFuture.completedFuture(action.apply(state, answer)));
        }

        /** Asynchronous version of onResult, including the current-page check.
         * @since 7.16.0 */
        @ApiStatus.Experimental
        public <R> WithResult<S, A, R> onResultAsync(AsyncAction<S, A, Step<S, R>> action) {
            return new WithResult<>(this, action, Labels.DEFAULT);
        }
    }

    /** Initial state of each independent session.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public S initial() { return initial; }

    /** Invokes the supplied view directly on the caller's thread.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public UiIntent<? extends A> view(S state) { return Objects.requireNonNull(view.apply(state), "view result"); }

    /** Invokes the supplied action directly on the caller's thread, outside session click protection.
     * A direct call has no current session and its context always returns false.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public CompletionStage<Optional<S>> on(S state, A answer) {
        return on(state, answer, () -> false);
    }

    /** Invoked by the runtime with the current action generation.
     * @since 7.16.0 */
    @ApiStatus.Internal @ApiStatus.Experimental
    public CompletionStage<Optional<S>> on(S state, A answer, Context context) {
        return Objects.requireNonNull(action.apply(state, answer, context), "action stage");
    }

    /** Starts a session. Only {@link #end()} yields {@link Ack#ACK}. Errors interrupt the session.
     * The session's {@link UiSession#intent()} is the framework waiting notice throughout the flow.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public UiSession<Ack> show(UiService ui, Player viewer) { return ui.page(viewer, this); }
}
