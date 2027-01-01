package com.ultikits.ultitools.commands;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.command.CommandKeys;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.exceptions.Refusal;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.UiIntent;
import com.ultikits.ultitools.ui.UiPage;
import com.ultikits.ultitools.ui.UiService;
import com.ultikits.ultitools.ui.UiSession;
import com.ultikits.ultitools.ui.layout.Node;
import com.ultikits.ultitools.ui.layout.Spinner;
import com.ultikits.ultitools.ui.layout.Theme;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.entity.Player;

/** What the framework's administration pages share: threads, the operator check and the frame around a page. */
final class AdminPages {
    private static final Logger LOGGER = Logger.getLogger(AdminPages.class.getName());
    /** A page closes an action after ten seconds, so a slow read must answer before that. */
    private static final int READ_SECONDS = 8;

    private AdminPages() {
    }

    static Text text(String key, Arg... args) {
        return Text.of(MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, key), args);
    }

    private static UiService ui() {
        return UltiTools.getInstance().getPluginManager().frameworkUi();
    }

    /** Runs blocking work off the server thread and answers {@code late} if it takes too long. */
    static <T> CompletableFuture<T> read(Supplier<T> work, T late) {
        return CompletableFuture.supplyAsync(work, CommandRuntime.scheduler().async())
                .completeOnTimeout(late, READ_SECONDS, TimeUnit.SECONDS);
    }

    /** A page that checks operator status again on every click, because it can have been open for a long time. */
    static <S, A> UiPage<S, A> guarded(Player player, UiPage.Actions<S, A> views,
                                       UiPage.AsyncAction<S, A, Optional<S>> action) {
        return views.onAsyncWithContext((state, answer, context) -> {
            if (!player.isOp()) {
                throw Refusal.of(Text.of(CommandKeys.OP_REQUIRED));
            }
            return action.apply(state, answer, context);
        });
    }

    /** Shows a loading screen, then the page for what {@code first} answers unless the player has left. */
    static <S> void open(Player player, Text title, Supplier<S> first, S late, Function<S, UiPage<S, ?>> page) {
        var viewer = CommandRuntime.scheduler().entity(player);
        viewer.execute(() -> {
            UiSession<Object> waiting = ui().show(player, frame(title,
                    Node.align(Node.Alignment.CENTER, Node.Alignment.CENTER,
                            Spinner.of(text("market.loading"))), null, null));
            read(first, late).whenCompleteAsync((state, failure) -> {
                if (!waiting.isOpen()) {
                    return;
                }
                if (failure != null) {
                    LOGGER.log(Level.WARNING, "Could not open an administration page", failure);
                    waiting.close();
                    CommandRuntime.messages().send(player, UiPage.Labels.DEFAULT.error());
                } else if (player.isOp()) {
                    page.apply(state).show(ui(), player);
                } else {
                    waiting.close();
                    CommandRuntime.messages().send(player, Text.of(CommandKeys.OP_REQUIRED));
                }
            }, viewer);
        });
    }

    /** The common look. The plain dialog is derived from the nodes unless {@code plain} replaces it. */
    static <A> Layout<A> frame(Text title, Node<A> body, Node<A> footer, UiIntent<? extends A> plain) {
        return Layout.<A>builder(title).theme(Theme.serverOr(Theme.DARK)).fadeIn(Duration.ZERO)
                .root(body).footer(footer).fallback(plain).build();
    }
}
