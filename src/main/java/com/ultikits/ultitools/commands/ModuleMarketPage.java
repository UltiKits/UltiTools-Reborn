package com.ultikits.ultitools.commands;

import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.commands.AdminPages.Background;
import com.ultikits.ultitools.commands.AdminPages.Waiting;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.UiPage;
import com.ultikits.ultitools.utils.ModuleListings;
import com.ultikits.ultitools.utils.ModuleListings.Answer;
import com.ultikits.ultitools.utils.ModuleListings.Problem;
import com.ultikits.ultitools.utils.ModuleListings.Sort;
import com.ultikits.ultitools.utils.PluginInstallUtils;
import com.ultikits.ultitools.utils.PluginInstallUtils.PendingResult;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import org.bukkit.entity.Player;

/** Lets an operator search the module catalogue, read about a module and queue its installation. */
final class ModuleMarketPage {
    static final int PAGE_SIZE = 5;
    private static final Waiting LOADING = new Waiting(Text.of(MarketKeys.TITLE), Text.of(MarketKeys.LOADING));

    private final BiConsumer<Player, PendingResult> chat;

    /** @param chat reports an installation that finished after its page closed */
    ModuleMarketPage(BiConsumer<Player, PendingResult> chat) {
        this.chat = chat;
    }

    record Query(String text, Sort sort, int page) {
        static final Query FIRST = new Query("", Sort.POPULAR, 1);

        Query search(String value) { return new Query(value.strip(), sort, 1); }
        Query sort(Sort value) { return new Query(text, value, 1); }
        Query page(int value) { return new Query(text, sort, value); }
    }

    /** One screen. */
    sealed interface View { }
    record Listing(Query query, ModuleListings.Page page, Map<String, LocalModule> local, boolean sorting) implements View {
        int pages() { return Math.max(1, Math.ceilDiv(page.total(), PAGE_SIZE)); }
        Listing sorting(boolean open) { return new Listing(query, page, local, open); }
    }
    record Search(Listing from) implements View { }
    /** {@code version} is the chosen one, or null if none can be installed; {@code starts} are the offsets of the text pages read. */
    record Details(Query from, ModuleListings.Details module, LocalModule local, String version, List<Integer> starts) implements View {
        Details version(String value) { return new Details(from, module, local, value, starts); }
        Details more(int start) {
            var next = new ArrayList<>(starts);
            next.add(start);
            return new Details(from, module, local, version, List.copyOf(next));
        }
        Details earlier() { return new Details(from, module, local, version, starts.subList(0, starts.size() - 1)); }
    }
    record Versions(Details of, int page) implements View { }
    record Result(Details of, PendingResult result) implements View { }
    /** {@code back} is where the player came from, or null if the list itself could not be read. */
    record Failure(Problem problem, int status, Action retry, Query back) implements View { }

    /** What a click does. */
    sealed interface Action { }
    record Show(View view) implements Action { }
    record Load(Query query) implements Action { }
    record Open(Query from, String identifier) implements Action { }
    record Install(Details details) implements Action { }

    void open(Player player) {
        AdminPages.open(player, LOADING, () -> load(Query.FIRST),
                unreachable(new Load(Query.FIRST), null), first -> page(player, first));
    }

    private UiPage<View, Action> page(Player player, View first) {
        return AdminPages.<View, Action>guarded(player, UiPage.of(first).view(ModuleMarketViews::draw),
                (view, action, context) -> act(player, action, context));
    }

    private CompletionStage<Optional<View>> act(Player player, Action action, UiPage.Context context) {
        return switch (action) {
            case Show show -> CompletableFuture.completedFuture(UiPage.next(show.view()));
            case Load load -> read(player, context, () -> load(load.query()), unreachable(load, null));
            case Open open -> read(player, context, () -> details(open), unreachable(open, open.from()));
            case Install install -> install(player, install.details(), context);
        };
    }

    private CompletionStage<Optional<View>> read(Player player, UiPage.Context context, Supplier<View> work, View late) {
        return AdminPages.next(player, context, LOADING, AdminPages.read(work, late), view -> page(player, view), null);
    }

    private static Failure unreachable(Action retry, Query back) {
        return new Failure(Problem.UNREACHABLE, 0, retry, back);
    }

    static View load(Query query) {
        Answer<ModuleListings.Page> answer = ModuleListings.search(query.text(), query.sort(), query.page(), PAGE_SIZE);
        if (answer.problem() != null) {
            return new Failure(answer.problem(), answer.status(), new Load(query), null);
        }
        var page = answer.value();
        int last = Math.max(1, Math.ceilDiv(page.total(), PAGE_SIZE));
        if (page.modules().isEmpty() && query.page() > last) {
            return load(query.page(last)); // The catalogue became shorter since the page was drawn.
        }
        Map<String, LocalModule> local = new LinkedHashMap<>();
        page.modules().forEach(module -> local.put(module.identifier(), LocalModule.of(module)));
        return new Listing(query, page, Map.copyOf(local), false);
    }

    static View details(Open open) {
        Answer<ModuleListings.Details> answer = ModuleListings.details(open.identifier());
        if (answer.problem() != null) {
            return new Failure(answer.problem(), answer.status(), open, open.from());
        }
        var module = answer.value();
        return new Details(open.from(), module, LocalModule.of(module.module()),
                module.versions().isEmpty() ? null : module.versions().getFirst(), List.of(0));
    }

    /** Installs the version on the page, never whatever is newest by now. */
    private CompletionStage<Optional<View>> install(Player player, Details details, UiPage.Context context) {
        var module = details.module().module();
        CompletableFuture<View> work = CompletableFuture.supplyAsync(() -> new Result(details,
                PluginInstallUtils.installReporting(module.identifier(), details.version(), player)),
                CommandRuntime.scheduler().async());
        var waiting = new Waiting(Text.plain(module.name()), Text.of(MarketKeys.INSTALLING,
                Arg.string("module", module.name()), version(details.version())));
        return AdminPages.next(player, context, waiting, work, view -> page(player, view),
                new Background<>(Text.of(MarketKeys.STILL_INSTALLING),
                        view -> chat.accept(player, ((Result) view).result())));
    }

    static Arg version(String value) {
        return Arg.string("version", value);
    }
}
