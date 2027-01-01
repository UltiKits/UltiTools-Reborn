package com.ultikits.ultitools.commands;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.command.CommandKeys;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.exceptions.Refusal;
import com.ultikits.ultitools.scheduling.TaskContext;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Choice;
import com.ultikits.ultitools.ui.ChoiceOption;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.Tone;
import com.ultikits.ultitools.ui.UiIcon;
import com.ultikits.ultitools.ui.UiIntent;
import com.ultikits.ultitools.ui.UiPage;
import com.ultikits.ultitools.ui.UiService;
import com.ultikits.ultitools.ui.UiSession;
import com.ultikits.ultitools.ui.layout.Controls;
import com.ultikits.ultitools.ui.layout.EmptyState;
import com.ultikits.ultitools.ui.layout.Node;
import com.ultikits.ultitools.ui.layout.Spinner;
import com.ultikits.ultitools.ui.layout.Style;
import com.ultikits.ultitools.ui.layout.Theme;
import com.ultikits.ultitools.ui.layout.UiComponent;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

/**
 * What the framework's administration pages share: threads, the operator check, the waiting screen and the
 * frame around a page. Nothing here knows about a particular page.
 */
final class AdminPages {
    static final int PAGE_SIZE = 5;
    private static final Logger LOGGER = Logger.getLogger(AdminPages.class.getName());
    /** Shorter than the time after which a waiting screen closes. */
    private static final Duration READ_LIMIT = Duration.ofSeconds(8);
    private static final String FAILED = "An administration page failed";
    private static final int READS = 4;
    private static final Semaphore READING = new Semaphore(READS);
    /** The framework shows its own notice after one second, which cannot say what the player waits for. */
    private static final Duration SHOW_WAITING = Duration.ofMillis(700);
    private static final Duration CLOSE_WAITING = Duration.ofSeconds(10);
    /** A double click takes up to half a second. Its second half must not answer the question that the first half opened. */
    private static final Duration READ_QUESTION = Duration.ofSeconds(1);

    private AdminPages() {
    }

    /** A view drawn by {@link #confirm}. A {@link Decision} counts only after the question was open for a second. */
    interface Question { }

    /** The action of a {@link Question} that does what was asked. */
    interface Decision { }

    /** The screen shown while the player waits. */
    record Waiting(Text title, Text message) {
    }

    /** Work that goes on after its page has closed: what chat says then, and who tells the outcome to whom. */
    record Background<S>(Text closing, BiConsumer<CommandSender, S> report) {
    }

    private static UiService ui() {
        return UltiTools.getInstance().getPluginManager().frameworkUi();
    }

    /**
     * Whether UltiTools is disabled, which it already is while a stopping server waits for running commands.
     * Paper then refuses every task of the plugin, so a result goes straight to the console.
     */
    static boolean stopped() {
        UltiTools framework = UltiTools.getInstance();
        return framework == null || !framework.isEnabled();
    }

    /**
     * Runs blocking work off the server thread. Answers {@code late} if it takes too long, or {@code busy} at once if
     * {@value #READS} reads are running. A read cannot be stopped, so it keeps its place until it ends. It runs on a
     * virtual thread, which a server that stops does not wait for.
     */
    static <T> CompletableFuture<T> read(Supplier<T> work, T late, T busy) {
        return read(work, late, busy, READ_LIMIT);
    }

    static <T> CompletableFuture<T> read(Supplier<T> work, T late, T busy, Duration limit) {
        if (!READING.tryAcquire()) {
            return CompletableFuture.completedFuture(busy);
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

    /**
     * A page that checks operator status again on every click, because it can have been open for a long time. It
     * shows a {@link Question} again if the answer comes too early. That second is counted in ticks: a click that
     * waited while the server was held up is still early.
     */
    static <S, A> UiPage<S, A> guarded(Player player, UiPage.Actions<S, A> views,
                                       UiPage.AsyncAction<S, A, Optional<S>> action) {
        var readable = new AtomicReference<S>(); // The question that was open long enough.
        return views.onAsyncWithContext((state, answer, context) -> {
            if (!player.isOp()) {
                throw Refusal.of(Text.of(CommandKeys.OP_REQUIRED));
            }
            if (state instanceof Question && answer instanceof Decision && readable.get() != state) { // NOPMD - this very question
                return CompletableFuture.completedFuture(UiPage.next(state));
            }
            var result = action.apply(state, answer, context);
            result.thenAccept(next -> next.filter(Question.class::isInstance).ifPresent(question -> CommandRuntime.scheduler()
                    .entity(player).runLater(READ_QUESTION, () -> readable.set(question))));
            return result;
        }).labels(UiPage.Labels.DEFAULT.withCancel(UiPage.Labels.DEFAULT.leave()));
    }

    /** Shows the waiting screen, then the page for what {@code first} answers unless the player has left. */
    static <S> void open(Player player, Waiting waiting, Supplier<S> first, S late, S busy, Function<S, UiPage<S, ?>> page) {
        var viewer = CommandRuntime.scheduler().entity(player);
        viewer.execute(() -> {
            var session = show(player, waiting);
            read(first, late, busy).whenCompleteAsync((state, failure) ->
                    resume(player, session, state, failure, page, null), viewer);
        });
    }

    /**
     * Continues a page with the state that {@code work} answers. If that takes a while, the waiting screen
     * replaces the page and a page with the new state replaces the waiting screen.
     *
     * @param background for work that cannot be stopped: its outcome is reported unless a page has shown it.
     *                   Without it, an answer nobody waits for is dropped
     */
    static <S> CompletionStage<Optional<S>> next(Player player, UiPage.Context context, Waiting waiting,
                                                 CompletableFuture<S> work, Function<S, UiPage<S, ?>> page,
                                                 @Nullable Background<S> background) {
        var viewer = CommandRuntime.scheduler().entity(player);
        var step = new Step<>(player, context, work, page, background, new AtomicReference<>(), new CompletableFuture<>());
        if (background != null) {
            work.whenComplete(step::deliver);
        }
        viewer.runLater(SHOW_WAITING, () -> step.showWaiting(waiting));
        // A page whose outcome must not get lost is shown by display, which learns whether it appeared.
        return background == null ? work.thenApply(UiPage::next) : step.answer();
    }

    /** One wait between two pages. {@code screen} holds the waiting screen once it is shown. */
    private record Step<S>(Player player, UiPage.Context context, CompletableFuture<S> work, Function<S, UiPage<S, ?>> page,
                           @Nullable Background<S> background, AtomicReference<UiSession<?>> screen,
                           CompletableFuture<Optional<S>> answer) {
        private TaskContext viewer() {
            return CommandRuntime.scheduler().entity(player);
        }

        /** Takes the outcome from any thread. */
        void deliver(S state, Throwable failure) {
            if (stopped()) {
                report(background, player, state, failure);
                return;
            }
            viewer().runOrElse(() -> {
                if (screen.get() != null) {
                    resume(player, screen.get(), state, failure, page, background);
                } else if (context.isCurrent()) {
                    leavePage(state, failure);
                } else {
                    report(background, player, state, failure);
                }
            }, left -> report(background, player, state, failure));
        }

        /** The outcome came before the waiting screen, so the page that was clicked is still open. */
        private void leavePage(S state, Throwable failure) {
            if (failure != null) {
                answer.completeExceptionally(failure);
            } else if (player.isOp()) {
                display(player, state, page, background);
            } else {
                report(background, player, state, null);
                answer.completeExceptionally(Refusal.of(Text.of(CommandKeys.OP_REQUIRED)));
            }
        }

        void showWaiting(Waiting waiting) {
            if (work.isDone() || !context.isCurrent()) {
                return;
            }
            var session = show(player, waiting);
            screen.set(session);
            if (background == null) {
                work.whenComplete(this::deliver);
            }
            viewer().runLater(CLOSE_WAITING.minus(SHOW_WAITING), () -> giveUp(session));
        }

        private void giveUp(UiSession<?> session) {
            if (session.isOpen()) {
                session.close();
                CommandRuntime.messages().send(player,
                        background == null ? UiPage.Labels.DEFAULT.pending() : background.closing());
            }
        }
    }

    /** Shows the page for a state and reports the state after all if the page ends before the player saw it. */
    private static <S> void display(Player player, S state, Function<S, UiPage<S, ?>> page,
                                    @Nullable Background<S> background) {
        var session = page.apply(state).show(ui(), player);
        session.result().thenRun(() -> {
            if (!session.wasShown()) {
                report(background, player, state, null);
            }
        });
    }

    /** Tells the outcome of background work: to the player, or to the console without one who may know it. */
    private static <S> void report(@Nullable Background<S> background, Player player, S state, Throwable failure) {
        if (background == null) {
            return;
        }
        boolean present = !stopped() && player.isOp() && Bukkit.getPlayer(player.getUniqueId()) == player; // NOPMD - a rejoin is another player object
        if (failure == null) {
            background.report().accept(present ? player : Bukkit.getConsoleSender(), state);
            return;
        }
        LOGGER.log(Level.WARNING, FAILED, failure);
        if (present) {
            CommandRuntime.messages().send(player, UiPage.Labels.DEFAULT.error());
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
            report(background, player, state, failure);
            return;
        }
        waiting.close();
        if (failure != null) {
            LOGGER.log(Level.WARNING, FAILED, failure);
            CommandRuntime.messages().send(player, UiPage.Labels.DEFAULT.error());
        } else if (player.isOp()) {
            display(player, state, page, background);
        } else {
            report(background, player, state, null);
            CommandRuntime.messages().send(player, Text.of(CommandKeys.OP_REQUIRED));
        }
    }

    /** The common look. The plain dialog is derived from the nodes unless {@code plain} replaces it. */
    static <A> Layout<A> frame(Text title, Node<A> body, @Nullable Node<A> footer, @Nullable UiIntent<? extends A> plain) {
        return Layout.<A>builder(title).theme(Theme.serverOr(Theme.DARK)).fadeIn(Duration.ZERO)
                .root(body).footer(footer).fallback(plain).build();
    }

    /** One entry of a {@link #list}: {@code lines} in the panel, {@code option} with {@code tooltip} without it. */
    record Row<A>(Text name, A open, Node<A> lines, Text option, Text tooltip) { }

    /** A list with pages. A {@code notice} takes the place of the summary, so that a full page still fits. */
    static <A> Layout<A> list(Text title, Text summary, @Nullable Text notice, List<Row<A>> rows, int page, int pages,
                              IntFunction<A> turn, @Nullable ChoiceOption<A> extra) {
        var plain = Choice.<A>builder(title).columns(2).summary(summary);
        if (notice != null) {
            plain.addBody(notice);
        }
        if (pages > 1) {
            plain.addBody(Text.of(MarketKeys.PAGE, Arg.number("page", page), Arg.number("pages", pages)));
        }
        rows.forEach(row -> plain.option(ChoiceOption.builder(row.open(), row.option()).tooltip(row.tooltip()).build()));
        ModuleMarketViews.addPages(plain, page, pages, turn);
        var footer = new ArrayList<Node<A>>();
        if (pages > 1) {
            footer.add(Node.fill(Controls.pages(page, pages, turn)));
        }
        if (extra != null) {
            footer.add(Controls.button(extra.label(), extra.value(), extra.tone()));
            plain.option(extra);
        }
        Node<A> cards = Node.column(ModuleMarketViews.GAP,
                rows.stream().map(row -> ModuleMarketViews.card(row.name(), row.open(), row.lines())).toList());
        // Pages of one list keep one height, so that the page buttons stay under the pointer.
        int height = PAGE_SIZE * (ModuleMarketViews.ROW + ModuleMarketViews.GAP) - ModuleMarketViews.GAP;
        return frame(title, Node.column(3, notice == null ? ModuleMarketViews.small(summary, Theme::muted)
                        : ModuleMarketViews.small(notice, Theme::warning),
                pages == 1 ? cards : Node.box(Style.builder().height(height).build(), cards)),
                footer.isEmpty() ? null : Node.row(4, footer), plain.build());
    }

    /** Says why there is nothing to list, below a {@code notice}, with a button to try again if that can help. */
    static <A> Layout<A> nothing(Text title, @Nullable Text notice, Material icon, Text what, Text why, @Nullable A retry) {
        var state = EmptyState.<A>builder(what).icon(Node.icon16(UiIcon.item(icon))).description(why);
        if (retry != null) {
            state.action(Text.of(MarketKeys.RETRY), retry);
        }
        return frame(title, notice == null ? state.build()
                : Node.column(3, ModuleMarketViews.small(notice, Theme::warning), state.build()), null, null);
    }

    /**
     * Asks before something that cannot be undone or affects much. Both looks mark the action as dangerous. The
     * view must be a {@link Question} and {@code action} a {@link Decision}, so that a double click does not answer it.
     */
    static <A> Layout<A> confirm(Text title, List<Text> body, A back, Text label, A action) {
        Text goBack = Text.of(MarketKeys.BACK);
        var plain = Choice.<A>builder(title).body(body).option(ChoiceOption.<A>builder(action, label).tone(Tone.DANGER).build())
                .option(back, goBack).build();
        UiComponent<A> words = scope -> ModuleMarketViews.panel(scope.width(), 0, scope.theme(),
                Node.column(5, body.stream().map(Node::<A>text).toList()));
        return frame(title, words, Node.row(4, Node.fill(Controls.button(goBack, back)),
                Node.fill(Controls.button(label, action, Tone.DANGER))), plain);
    }
}
