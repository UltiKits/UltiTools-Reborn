package com.ultikits.ultitools.commands;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.command.CommandKeys;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.exceptions.Refusal;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Choice;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.UiIntent;
import com.ultikits.ultitools.ui.UiPage;
import com.ultikits.ultitools.ui.UiService;
import com.ultikits.ultitools.ui.UiSession;
import com.ultikits.ultitools.ui.layout.EmptyState;
import com.ultikits.ultitools.ui.layout.Node;
import com.ultikits.ultitools.ui.layout.Spinner;
import com.ultikits.ultitools.ui.layout.Theme;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

/**
 * What the framework's administration pages share: threads, the operator check, the waiting screen and the
 * frame around a page. Nothing here knows about a particular page.
 */
final class AdminPages {
    private static final Logger LOGGER = Logger.getLogger(AdminPages.class.getName());
    /** Shorter than the time after which a waiting screen closes. */
    private static final Duration READ_LIMIT = Duration.ofSeconds(8);
    private static final int READS = 4;
    private static final Semaphore READING = new Semaphore(READS);
    /** The framework shows its own notice after one second, which cannot say what the player waits for. */
    private static final Duration SHOW_WAITING = Duration.ofMillis(700);
    private static final Duration CLOSE_WAITING = Duration.ofSeconds(10);

    private AdminPages() {
    }

    /** The screen shown while the player waits. */
    record Waiting(Text title, Text message) {
    }

    /** Work that goes on after its page has closed: what chat says then, and who reports the outcome. */
    record Background<S>(Text closing, Consumer<S> report) {
    }

    private static UiService ui() {
        return UltiTools.getInstance().getPluginManager().frameworkUi();
    }

    /**
     * Runs blocking work off the server thread. Answers {@code late} if it takes too long, or at once if
     * {@value #READS} reads are running. A read cannot be stopped, so it keeps its place until it ends. It runs on a
     * virtual thread, which a server that stops does not wait for.
     */
    static <T> CompletableFuture<T> read(Supplier<T> work, T late) {
        return read(work, late, READ_LIMIT);
    }

    static <T> CompletableFuture<T> read(Supplier<T> work, T late, Duration limit) {
        if (!READING.tryAcquire()) {
            return CompletableFuture.completedFuture(late);
        }
        return CompletableFuture.supplyAsync(() -> {
            try {
                return work.get();
            } finally {
                READING.release();
            }
        }, Thread.ofVirtual().name("UltiTools-Page-Read")::start)
                .completeOnTimeout(late, limit.toMillis(), TimeUnit.MILLISECONDS);
    }

    /** A page that checks operator status again on every click, because it can have been open for a long time. */
    static <S, A> UiPage<S, A> guarded(Player player, UiPage.Actions<S, A> views,
                                       UiPage.AsyncAction<S, A, Optional<S>> action) {
        return views.onAsyncWithContext((state, answer, context) -> {
            if (!player.isOp()) {
                throw Refusal.of(Text.of(CommandKeys.OP_REQUIRED));
            }
            return action.apply(state, answer, context);
        }).labels(UiPage.Labels.DEFAULT.withCancel(UiPage.Labels.DEFAULT.leave()));
    }

    /** Shows the waiting screen, then the page for what {@code first} answers unless the player has left. */
    static <S> void open(Player player, Waiting waiting, Supplier<S> first, S late, Function<S, UiPage<S, ?>> page) {
        var viewer = CommandRuntime.scheduler().entity(player);
        viewer.execute(() -> {
            var session = show(player, waiting);
            read(first, late).whenCompleteAsync((state, failure) ->
                    resume(player, session, state, failure, page, null), viewer);
        });
    }

    /**
     * Continues a page with the state that {@code work} answers. If that takes a while, the waiting screen
     * replaces the page and a page with the new state replaces the waiting screen.
     *
     * @param background for work that cannot be stopped; without it, an answer nobody waits for is dropped
     */
    static <S> CompletionStage<Optional<S>> next(Player player, UiPage.Context context, Waiting waiting,
                                                 CompletableFuture<S> work, Function<S, UiPage<S, ?>> page,
                                                 @Nullable Background<S> background) {
        var viewer = CommandRuntime.scheduler().entity(player);
        var replaced = new AtomicBoolean();
        viewer.runLater(SHOW_WAITING, () -> {
            if (work.isDone() || !context.isCurrent()) {
                return;
            }
            replaced.set(true);
            var session = show(player, waiting);
            work.whenComplete((state, failure) -> viewer.runOrElse(
                    () -> resume(player, session, state, failure, page, background),
                    left -> report(background, state)));
            viewer.runLater(CLOSE_WAITING.minus(SHOW_WAITING), () -> {
                if (session.isOpen()) {
                    session.close();
                    CommandRuntime.messages().send(player,
                            background == null ? UiPage.Labels.DEFAULT.pending() : background.closing());
                }
            });
        });
        return work.thenApply(state -> {
            if (!replaced.get() && !context.isCurrent()) {
                report(background, state);
            }
            return UiPage.next(state);
        });
    }

    /** @param state null if the work failed */
    private static <S> void report(@Nullable Background<S> background, @Nullable S state) {
        if (background != null && state != null) {
            background.report().accept(state);
        }
    }

    private static UiSession<Object> show(Player player, Waiting waiting) {
        Text message = waiting.message();
        return ui().show(player, frame(waiting.title(),
                EmptyState.builder(message).icon(Spinner.of(message)).build(), null,
                Choice.builder(waiting.title()).emptyMessage(message).cancel(UiPage.Labels.DEFAULT.leave()).build()));
    }

    private static <S> void resume(Player player, UiSession<?> waiting, S state, Throwable failure,
                                   Function<S, UiPage<S, ?>> page, @Nullable Background<S> background) {
        if (!waiting.isOpen()) {
            report(background, state);
            return;
        }
        if (failure == null && player.isOp()) {
            page.apply(state).show(ui(), player);
            return;
        }
        waiting.close();
        if (failure != null) {
            LOGGER.log(Level.WARNING, "An administration page failed", failure);
        }
        CommandRuntime.messages().send(player,
                failure == null ? Text.of(CommandKeys.OP_REQUIRED) : UiPage.Labels.DEFAULT.error());
    }

    /** The common look. The plain dialog is derived from the nodes unless {@code plain} replaces it. */
    static <A> Layout<A> frame(Text title, Node<A> body, @Nullable Node<A> footer, @Nullable UiIntent<? extends A> plain) {
        return Layout.<A>builder(title).theme(Theme.serverOr(Theme.DARK)).fadeIn(Duration.ZERO)
                .root(body).footer(footer).fallback(plain).build();
    }
}
