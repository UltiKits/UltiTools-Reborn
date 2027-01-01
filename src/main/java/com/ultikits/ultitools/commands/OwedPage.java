package com.ultikits.ultitools.commands;

import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.commands.AdminPages.Background;
import com.ultikits.ultitools.commands.AdminPages.Waiting;
import com.ultikits.ultitools.manager.OwedItemManager.Unfinished;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.UiPage;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

/** Shows an operator the deliveries with an unknown result and applies the decision about one of them. */
final class OwedPage {
    private static final int MAX_LINE = 60;
    private static final int MAX_ITEMS = 5_000;
    private static final Text TITLE = Text.of(OwedKeys.TITLE);

    /**
     * One delivery, with texts that are ready to be drawn.
     *
     * @param id    names the record
     * @param code  names the attempt that the operator has seen. A decision carries both to the record, so it cannot
     *              apply to a later attempt
     * @param brief the start of {@code items}
     */
    record Item(String id, String code, String player, String uuid, String items, String brief, String owner, String reason,
                String server, String started, boolean running) {
        static Item of(Unfinished entry) {
            String uuid = entry.player().toString();
            String name = Bukkit.getOfflinePlayer(entry.player()).getName();
            String items = ModuleMarketPage.oneLine(entry.items());
            return new Item(entry.id(), entry.code(), name == null ? uuid : name, uuid, cut(items, MAX_ITEMS), cut(items, MAX_LINE),
                    ModuleMarketPage.oneLine(entry.owner()), ModuleMarketPage.oneLine(entry.reason()),
                    cut(ModuleMarketPage.oneLine(entry.server()), MAX_LINE),
                    OwedItemsAdmin.TIME.format(entry.started().atZone(ZoneId.systemDefault())), entry.running());
        }

        private static String cut(String text, int length) {
            return text.codePointCount(0, text.length()) <= length ? text
                    : text.substring(0, text.offsetByCodePoints(0, length)) + "…";
        }
    }

    /** One screen. */
    sealed interface View { }
    /** {@code changed} is the delivery that could not be decided because it was not the same any more, or null. */
    record Listing(List<Item> items, int page, int pages, int total, @Nullable Item changed) implements View { }
    record Details(Item item, int from, List<Integer> starts) implements View { }
    record Confirm(Details from, boolean redeliver) implements View, AdminPages.Question { }
    /** {@code chat} is what the command answers in the same case. */
    record Result(Item item, MessageKey title, MessageKey message, MessageKey chat) implements View { }
    record Failure(MessageKey problem, int page) implements View { }

    /** What a click does. */
    sealed interface Action { }
    record Show(View view) implements Action { }
    record Load(int page) implements Action { }
    record Decide(Item item, boolean redeliver) implements Action, AdminPages.Decision { }

    void open(Player player) {
        AdminPages.open(player, new Waiting(TITLE, Text.of(OwedKeys.LOADING)), () -> load(1, null),
                new Failure(OwedKeys.PROBLEM_SLOW, 1), new Failure(MarketKeys.PROBLEM_BUSY, 1), first -> page(player, first));
    }

    private static UiPage<View, Action> page(Player player, View first) {
        return AdminPages.<View, Action>guarded(player, UiPage.of(first).view(OwedViews::draw),
                (view, action, context) -> act(player, action, context));
    }

    private static CompletionStage<Optional<View>> act(Player player, Action action, UiPage.Context context) {
        return switch (action) {
            case Show show -> CompletableFuture.completedFuture(UiPage.next(show.view()));
            case Load load -> AdminPages.next(player, context, new Waiting(TITLE, Text.of(OwedKeys.LOADING)),
                    AdminPages.read(() -> load(load.page(), null), new Failure(OwedKeys.PROBLEM_SLOW, load.page()),
                            new Failure(MarketKeys.PROBLEM_BUSY, load.page())), view -> page(player, view), null);
            case Decide decide -> AdminPages.next(player, context, new Waiting(TITLE, Text.of(OwedKeys.SAVING)),
                    decide(decide.item(), decide.redeliver(), player.getName()), view -> page(player, view),
                    new Background<>(Text.of(OwedKeys.STILL_SAVING), (recipient, view) -> {
                        MessageKey answer = view instanceof Result result ? result.chat() : CoreCommandKeys.UL_OWED_UNCHANGED;
                        CommandRuntime.messages().send(recipient, answer, Arg.string("id", decide.item().id()));
                    }));
        };
    }

    /** Waits for the database. */
    private static View load(int page, @Nullable Item changed) {
        List<Unfinished> all;
        try {
            all = OwedItemsAdmin.manager().unfinished().toCompletableFuture().join();
        } catch (CompletionException failure) {
            OwedItemsAdmin.problem(failure);
            return new Failure(OwedKeys.PROBLEM_FAILED, page);
        }
        int pages = Math.max(1, Math.ceilDiv(all.size(), AdminPages.PAGE_SIZE));
        int shown = Math.min(page, pages);
        // The server may look up a name on the disk, so only the records of this page get one.
        return new Listing(all.stream().skip((shown - 1L) * AdminPages.PAGE_SIZE).limit(AdminPages.PAGE_SIZE).map(Item::of).toList(),
                shown, pages, all.size(), changed);
    }

    /**
     * Applies the decision to the attempt on the page. The record manager compares the code with the stored attempt and
     * replaces it in one step, so of several decisions about one attempt only the first changes anything. Closing the
     * manager waits for this, so a server that stops does too.
     */
    private static CompletableFuture<View> decide(Item item, boolean redeliver, String decidedBy) {
        var unchanged = new Result(item, OwedKeys.NOT_DONE, OwedKeys.UNCHANGED, CoreCommandKeys.UL_OWED_UNCHANGED);
        return OwedItemsAdmin.manager().resolve(item.id(), item.code(), redeliver, decidedBy).toCompletableFuture()
                .handle((changed, failure) -> {
                    if (failure != null) {
                        MessageKey problem = OwedItemsAdmin.problem(failure);
                        boolean unknown = problem == CoreCommandKeys.UL_OWED_UNCONFIRMED; // NOPMD - one constant for each case
                        return CompletableFuture.<View>completedFuture(new Result(item, unknown ? OwedKeys.NOT_SURE : OwedKeys.NOT_DONE,
                                unknown ? OwedKeys.UNCONFIRMED : OwedKeys.FAILED, problem));
                    }
                    if (changed) {
                        return CompletableFuture.<View>completedFuture(redeliver
                                ? new Result(item, OwedKeys.DONE, OwedKeys.REDELIVERED, CoreCommandKeys.UL_OWED_REDELIVERED)
                                : new Result(item, OwedKeys.DONE, OwedKeys.VOIDED, CoreCommandKeys.UL_OWED_VOIDED));
                    }
                    return AdminPages.<View>read(() -> load(1, item) instanceof Listing list ? list : unchanged, unchanged, unchanged);
                }).thenCompose(Function.identity());
    }
}
