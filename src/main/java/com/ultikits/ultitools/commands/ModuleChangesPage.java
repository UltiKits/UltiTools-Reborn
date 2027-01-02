package com.ultikits.ultitools.commands;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.commands.AdminPages.Background;
import com.ultikits.ultitools.commands.AdminPages.Waiting;
import com.ultikits.ultitools.entities.UpdateInfo;
import com.ultikits.ultitools.manager.UpdateManager;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.UiPage;
import com.ultikits.ultitools.utils.ModuleContent;
import com.ultikits.ultitools.utils.ModuleContentLedgers;
import com.ultikits.ultitools.utils.ModuleFileTransactions.StartOutcome;
import com.ultikits.ultitools.utils.ModuleNames;
import com.ultikits.ultitools.utils.PendingChanges;
import com.ultikits.ultitools.utils.PendingChanges.PendingChange;
import com.ultikits.ultitools.utils.PendingChanges.State;
import com.ultikits.ultitools.utils.PluginInstallUtils;
import com.ultikits.ultitools.utils.PluginInstallUtils.PendingReply;
import com.ultikits.ultitools.utils.PluginInstallUtils.PendingResult;
import com.ultikits.ultitools.utils.UpmKeys;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * Lets an operator update modules, undo changes that wait for a restart and uninstall a module. Every button acts only
 * on what it was drawn for. If that has changed since, nothing is done and the page shows the current state.
 *
 * @param worker runs the changes
 * @param from   where the market goes on
 */
record ModuleChangesPage(Player player, Executor worker, ModuleMarketPage market, ModuleMarketPage.Action from) {
    private static final Logger LOGGER = Logger.getLogger(ModuleChangesPage.class.getName());

    /** Stands for the page of the pending changes on which the results of the last start begin. */
    static final int LAST_START = 0;

    /** One module that the start-up check found a newer version for, with the change that waits for the restart. */
    record Update(String module, String identifier, String current, String latest, PendingChange pending) {
        boolean open() { return pending == null || pending.state() == State.FAILED; }
    }

    /** One screen. */
    sealed interface View { }
    /** {@code note} says what the last click did, or is null. */
    record Updates(UpdateInfo framework, List<Update> modules, List<String> unconfirmed, int page, PendingReply note) implements View {
        List<Update> open() { return modules.stream().filter(Update::open).toList(); }
    }
    record UpdateAll(List<Update> updates, Updates from) implements View { }
    record Pending(List<StartOutcome> outcomes, PendingChanges.Snapshot changes, int page, PendingReply note) implements View { }
    record Uninstall(String argument, String module, String version, PendingChange pending, ModuleContent content)
            implements View { }
    record Result(List<Outcome> outcomes, int page) implements View { }
    /** {@code retry} is null if trying again cannot help. */
    record Message(Text title, Text detail, Action retry) implements View { }

    record Outcome(boolean queued, List<PendingReply> lines) {
        static Outcome of(PendingResult result) { return new Outcome(result.queued(), PluginInstallCommands.lines(result)); }
    }

    /** What a click does. */
    sealed interface Action { }
    record Show(View view) implements Action { }
    record OpenUpdates(int page) implements Action { }
    record OpenPending(int page) implements Action { }
    record OpenUninstall(String argument) implements Action { }
    record Apply(List<Update> updates) implements Action, AdminPages.Decision { }
    record Revoke(PendingChange change, int page) implements Action, AdminPages.Decision { }
    record Remove(Uninstall module) implements Action, AdminPages.Decision { }
    record ToMarket() implements Action { }

    void open(Action first) {
        AdminPages.open(player, waiting(first), () -> answer(first), busy(first), busy(first), this::page);
    }

    /** Replaces a page of the market. */
    <T> CompletionStage<Optional<T>> turn(Action first, UiPage.Context context) {
        return AdminPages.turn(player, context, waiting(first), read(first), this::page);
    }

    private UiPage<View, Action> page(View first) {
        return AdminPages.<View, Action>guarded(player, first, ModuleChangesViews::draw,
                (view, action, context) -> act(action, context));
    }

    private CompletionStage<Optional<View>> act(Action action, UiPage.Context context) {
        return switch (action) {
            case Show show -> CompletableFuture.completedFuture(UiPage.next(show.view()));
            case OpenUpdates ignored ->
                    AdminPages.next(player, context, waiting(action), read(action), this::page, null);
            case OpenPending ignored ->
                    AdminPages.next(player, context, waiting(action), read(action), this::page, null);
            case OpenUninstall ignored ->
                    AdminPages.next(player, context, waiting(action), read(action), this::page, null);
            case ToMarket ignored -> market.turn(player, from, context);
            case Apply apply -> change(context, title(action), apply.updates().size() == 1
                    ? Text.of(MarketKeys.INSTALLING, Arg.string("module", apply.updates().getFirst().module()),
                            ModuleMarketPage.version(apply.updates().getFirst().latest()))
                    : Text.of(ChangesKeys.UPDATING_ALL, Arg.number("count", apply.updates().size())), () -> update(apply.updates()));
            case Revoke revoke -> change(context, title(action), Text.of(ChangesKeys.UNDOING,
                    Arg.string("module", revoke.change().module())), () -> revoke(revoke));
            case Remove remove -> change(context, title(action), Text.of(ChangesKeys.UNINSTALLING,
                    Arg.string("module", remove.module().module())), () -> uninstall(remove.module()));
        };
    }

    private CompletionStage<Optional<View>> change(UiPage.Context context, Text title, Text message, Supplier<View> work) {
        return AdminPages.next(player, context, new Waiting(title, message), CompletableFuture.supplyAsync(work, worker),
                this::page, new Background<>(UiPage.Labels.DEFAULT.pending(), ModuleChangesPage::report));
    }

    /** Tells in chat or on the console what no page has shown. */
    private static void report(CommandSender recipient, View view) {
        switch (view) {
            case Result result -> {
                result.outcomes().forEach(outcome -> outcome.lines().forEach(line -> PluginInstallCommands.send(recipient, line)));
                if (result.outcomes().size() > 1) {
                    PluginInstallCommands.send(recipient, summary(result));
                }
            }
            case Updates updates -> PluginInstallCommands.send(recipient, updates.note());
            case Pending pending -> PluginInstallCommands.send(recipient, pending.note());
            case UpdateAll ignored -> { /* No change ends with one of these. */ }
            case Uninstall ignored -> { /* No change ends with one of these. */ }
            case Message ignored -> { /* No change ends with one of these. */ }
        }
    }

    static PendingReply summary(Result result) {
        long queued = result.outcomes().stream().filter(Outcome::queued).count();
        return PluginInstallCommands.line(UpmKeys.UPDATE_ALL_DONE, Arg.number("staged", queued),
                Arg.number("not_staged", result.outcomes().size() - queued));
    }

    // ------------------------------------------------------------------ reading

    private static Text title(Action action) {
        return switch (action) {
            case OpenUpdates ignored -> Text.of(ChangesKeys.UPDATES_TITLE);
            case Apply ignored -> Text.of(ChangesKeys.UPDATES_TITLE);
            case OpenUninstall ignored -> Text.of(ChangesKeys.UNINSTALL);
            case Remove ignored -> Text.of(ChangesKeys.UNINSTALL);
            default -> Text.of(ChangesKeys.PENDING_TITLE);
        };
    }

    private static Waiting waiting(Action action) {
        return new Waiting(title(action), Text.of(ChangesKeys.LOADING));
    }

    private static View busy(Action action) {
        return new Message(title(action), Text.of(MarketKeys.PROBLEM_BUSY), action);
    }

    private static CompletableFuture<View> read(Action action) {
        return AdminPages.read(() -> answer(action), busy(action), busy(action));
    }

    private static View answer(Action action) {
        return switch (action) {
            case OpenUpdates updates -> updates(updates.page(), null);
            case OpenPending pending -> pending(pending.page(), null);
            case OpenUninstall uninstall -> askUninstall(uninstall.argument());
            default -> throw new IllegalArgumentException("Not a page: " + action);
        };
    }

    static View updates(int page, PendingReply note) {
        UpdateManager check = UltiTools.getInstance().getUpdateManager();
        if (check == null || !check.isCheckComplete()) {
            boolean failed = check != null && check.isCheckFailed();
            return new Message(Text.of(ChangesKeys.UPDATES_TITLE),
                    Text.of(failed ? UpmKeys.CHECK_FAILED : UpmKeys.CHECK_RUNNING), failed ? null : new OpenUpdates(page));
        }
        return new Updates(check.getFrameworkUpdate(), found(check), check.getUnconfirmed(), page, note);
    }

    private static List<Update> found(UpdateManager check) {
        var pending = PluginInstallUtils.pendingChanges();
        return check.getModuleUpdates().values().stream().map(info -> new Update(info.getPluginName(), info.getIdentifyString(),
                info.getCurrentVersion(), info.getLatestVersion(), pending.findByModule(info.getIdentifyString())))
                .sorted(Comparator.comparing(Update::module, String.CASE_INSENSITIVE_ORDER)).toList();
    }

    /** How many updates an operator can still act on, the one of UltiTools included. */
    static int updateCount() {
        return updates(1, null) instanceof Updates updates
                ? updates.open().size() + (updates.framework() == null ? 0 : 1) : 0;
    }

    static Pending pending(int page, PendingReply note) {
        var transactions = UltiTools.getInstance().getModuleFileTransactions();
        return new Pending(transactions == null ? List.of() : transactions.startOutcomes(),
                PluginInstallUtils.pendingChanges().snapshot(), page, note);
    }

    static View askUninstall(String argument) {
        var found = ModuleNames.find(argument, UltiTools.getInstance().getPluginManager().getPluginList());
        if (found.size() != 1) {
            return new Message(Text.of(ChangesKeys.UNINSTALL), Text.of(ChangesKeys.UNCLEAR, Arg.string("module", argument)), null);
        }
        var module = found.getFirst();
        String identifier = ModuleNames.normalize(module.getIdentifyString());
        var change = PluginInstallUtils.pendingChanges().findByModule(identifier == null ? module.getPluginName() : identifier);
        if (change != null && change.state() != State.FAILED) {
            return pending(1, PluginInstallCommands.line(ChangesKeys.WAITING_MODULE, Arg.string("module", module.getPluginName())));
        }
        return new Uninstall(argument, module.getPluginName(), module.getVersion(), change,
                ModuleContentLedgers.contentOf(identifier, module.getPluginName()));
    }

    private static PendingReply changed() {
        return PluginInstallCommands.line(ChangesKeys.CHANGED);
    }

    // ------------------------------------------------------------------ changing

    /** Installs the versions on the page, never whatever is newest by now. A stopping server starts no further module. */
    private View update(List<Update> updates) {
        var outcomes = new ArrayList<Outcome>();
        for (Update drawn : updates) {
            try {
                if (AdminPages.stopped()) {
                    outcomes.add(skipped(ChangesKeys.STOPPED_MODULE, drawn));
                } else if (Objects.equals(drawn.pending(), PluginInstallUtils.pendingChanges().findByModule(drawn.identifier()))) {
                    outcomes.add(Outcome.of(PluginInstallUtils.installReporting(drawn.identifier(), drawn.latest(), player)));
                } else if (updates.size() == 1) {
                    return updates(1, changed());
                } else {
                    outcomes.add(skipped(ChangesKeys.CHANGED_MODULE, drawn));
                }
            } catch (RuntimeException failure) { // NOPMD - the other modules keep their results
                LOGGER.log(Level.WARNING, failure, () -> "Could not update " + drawn.module());
                outcomes.add(skipped(ChangesKeys.FAILED_MODULE, drawn));
            }
        }
        return new Result(List.copyOf(outcomes), 1);
    }

    private static Outcome skipped(MessageKey reason, Update drawn) {
        return new Outcome(false, List.of(PluginInstallCommands.line(reason, Arg.string("module", drawn.module()))));
    }

    private static View revoke(Revoke revoke) {
        var change = revoke.change();
        var result = PluginInstallUtils.pendingChanges().revoke(change.id(), change.revision(), true);
        return pending(revoke.page(), switch (result.outcome()) {
            case NOT_FOUND, CHANGED -> changed();
            case REVOKED, NOT_REVOCABLE, FAILED -> PluginInstallCommands.revokeLine(change.module(), result);
        });
    }

    private View uninstall(Uninstall drawn) {
        return askUninstall(drawn.argument()).equals(drawn)
                ? new Result(List.of(Outcome.of(PluginInstallUtils.requestUninstall(drawn.argument(), player))), 1)
                : pending(1, changed());
    }
}
