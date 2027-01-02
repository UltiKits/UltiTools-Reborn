package com.ultikits.ultitools.commands;

import static com.ultikits.ultitools.commands.AdminPages.oneLine;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.commands.AdminPages.Background;
import com.ultikits.ultitools.commands.AdminPages.Waiting;
import com.ultikits.ultitools.manager.PluginManager;
import com.ultikits.ultitools.manager.ReloadLines;
import com.ultikits.ultitools.manager.StartProblem;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.UiPage;
import com.ultikits.ultitools.utils.CloudAuthManager;
import com.ultikits.ultitools.utils.CloudAuthManager.CloudStatus;
import com.ultikits.ultitools.utils.ModuleFileTransactions.StartOutcome;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Stream;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;

/** Shows an operator what runs, what did not start and why, and reloads on a click. */
final class ServerStatusPage {
    private static final Logger LOGGER = Logger.getLogger(ServerStatusPage.class.getName());
    private static final Waiting LOADING = new Waiting(Text.of(StatusKeys.TITLE), Text.of(StatusKeys.LOADING));
    private static final Waiting RELOADING = new Waiting(Text.of(StatusKeys.TITLE), Text.of(StatusKeys.RELOADING));
    private static final Waiting CONNECTING = new Waiting(Text.of(StatusKeys.CLOUD_TITLE), Text.of(StatusKeys.LOADING));
    private static final List<Integer> TOP = List.of(0);
    private static final int LABEL = 80;

    private final Consumer<Player> market;

    /** @param market opens the module market */
    ServerStatusPage(Consumer<Player> market) {
        this.market = market;
    }

    /** What a line is about and how that is. */
    enum Kind {
        FAILED(StatusKeys.MODULE, StatusKeys.STATE_FAILED, StatusKeys.STATE_FAILED_SHORT),
        UNCONNECTED(StatusKeys.PLUGIN, StatusKeys.STATE_UNCONNECTED, StatusKeys.STATE_UNCONNECTED_SHORT),
        CHANGE(StatusKeys.CHANGE, StatusKeys.STATE_UNAPPLIED, StatusKeys.STATE_UNAPPLIED),
        MODULE(StatusKeys.MODULE, StatusKeys.STATE_RUNNING, StatusKeys.STATE_RUNNING),
        PLUGIN(StatusKeys.PLUGIN, StatusKeys.STATE_RUNNING, StatusKeys.STATE_RUNNING);

        final Text what;
        final Text state;
        /** The state for a button that also has the name on it. */
        final Text brief;

        Kind(MessageKey what, MessageKey state, MessageKey brief) {
            this.what = Text.of(what);
            this.state = Text.of(state);
            this.brief = Text.of(brief);
        }
    }

    /**
     * One line of the list.
     *
     * @param note  one line about it
     * @param lines everything about it
     * @param host  the running module or plugin; weak, so that an open page does not keep an unloaded one in memory
     * @param changed whether the last start did not apply a queued change of it
     */
    record Entry(Kind kind, String name, @Nullable String version, Text note, List<Text> lines, @Nullable WeakReference<Object> host,
                 boolean changed) {
        Entry(Kind kind, String name, @Nullable String version, Text note, List<Text> lines, @Nullable WeakReference<Object> host) {
            this(kind, name, version, note, lines, host, false);
        }

        boolean runs() { return host != null; }
        boolean wrong() { return kind != Kind.MODULE && kind != Kind.PLUGIN; }

        /** The same module with a queued change that was not applied. If it did not start, that stays the first thing said. */
        Entry with(Text change) {
            var about = List.of(change, Text.of(StatusKeys.CHANGE_HINT));
            return kind == Kind.FAILED ? new Entry(kind, name, version, note, join(lines, about), host, true)
                    : new Entry(Kind.CHANGE, name, version, change, join(about, lines), host, true);
        }

        private static List<Text> join(List<Text> first, List<Text> second) { return Stream.concat(first.stream(), second.stream()).distinct().toList(); }
    }

    /** One screen. {@code page} is the list page to go back to. */
    sealed interface View { }
    record Listing(List<Entry> entries, CloudStatus cloud, int page) implements View {
        static final int SIZE = 4;

        Listing { page = Math.clamp(page, 1, pages(entries)); }
        private static int pages(List<Entry> entries) { return Math.max(1, Math.ceilDiv(entries.size(), SIZE)); }
        int pages() { return pages(entries); }
        Listing page(int value) { return new Listing(entries, cloud, value); }
        List<Entry> shown() { return entries.subList((page - 1) * SIZE, Math.min(entries.size(), page * SIZE)); }
        List<Entry> running() { return entries.stream().filter(Entry::runs).toList(); }
    }
    record Details(Entry entry, int page, List<Integer> starts) implements View { }
    record ConfirmAll(Listing from) implements View { }
    record Result(Text title, List<Text> lines, @Nullable Action again, int page, List<Integer> starts) implements View { }
    /** {@code notice} is the answer to the last click, or null. */
    record Cloud(CloudStatus status, @Nullable Text notice, int page, List<Integer> starts) implements View { }
    record Problem(MessageKey title, Text detail, MessageKey button, Action next) implements View { }

    /** What a click does. */
    sealed interface Action { }
    record Show(View view) implements Action { }
    record Load(int page) implements Action { }
    record Reload(Entry entry, int page) implements Action, AdminPages.Decision { }
    record ReloadAll(Listing from) implements Action, AdminPages.Decision { }
    record OpenCloud(int page) implements Action { }
    record Reconnect(Cloud from) implements Action, AdminPages.Decision { }
    record OpenMarket() implements Action { }
    record OpenPending() implements Action { }

    static Show details(Entry entry, int page) { return new Show(new Details(entry, page, TOP)); }

    /** Call it on the server thread. */
    void open(Player player) {
        var running = running();
        var retry = new Load(1);
        AdminPages.open(player, LOADING, () -> load(running, 1), late(retry), busy(retry), first -> page(player, first));
    }

    private UiPage<View, Action> page(Player player, View first) {
        return AdminPages.<View, Action>guarded(player, first, ServerStatusViews::draw,
                (view, action, context) -> act(player, action, context));
    }

    private CompletionStage<Optional<View>> act(Player player, Action action, UiPage.Context context) {
        return switch (action) {
            case Show show -> CompletableFuture.completedFuture(UiPage.next(show.view()));
            case Load load -> {
                var running = running();
                yield read(player, context, load, () -> load(running, load.page()));
            }
            case OpenCloud cloud -> read(player, context, cloud, () -> new Cloud(CloudAuthManager.status(), null, cloud.page(), TOP));
            case Reconnect reconnect -> next(player, context, CONNECTING, AdminPages.work(
                    () -> reconnect(reconnect.from()), busy(reconnect)), StatusKeys.STILL_CONNECTING);
            case Reload reload -> onServerThread(player, context, () -> reload(reload));
            case ReloadAll reload -> onServerThread(player, context, () -> reloadAll(reload.from()));
            case OpenMarket ignored -> {
                market.accept(player);
                yield CompletableFuture.completedFuture(UiPage.end());
            }
            case OpenPending ignored -> {
                PageLinks.open(player, new ModuleChangesPage.OpenPending(1));
                yield CompletableFuture.completedFuture(UiPage.end());
            }
        };
    }

    // ------------------------------------------------------------------ reading

    private CompletionStage<Optional<View>> read(Player player, UiPage.Context context, Action retry, Supplier<View> work) {
        return AdminPages.next(player, context, LOADING, AdminPages.read(() -> orProblem(work, retry), late(retry), busy(retry)),
                view -> page(player, view), null);
    }

    private static View orProblem(Supplier<View> work, Action retry) {
        try {
            return work.get();
        } catch (RuntimeException failure) {
            LOGGER.log(Level.WARNING, "The server status could not be read", failure);
            return unread(StatusKeys.PROBLEM_FAILED, retry);
        }
    }

    private static View late(Action retry) { return unread(StatusKeys.PROBLEM_LATE, retry); }

    private static View busy(Action retry) { return unread(MarketKeys.PROBLEM_BUSY, retry); }

    private static View unread(MessageKey why, Action retry) {
        return new Problem(StatusKeys.PROBLEM_TITLE, Text.of(why), MarketKeys.RETRY, retry);
    }

    private static View changed(MessageKey what, Arg... args) {
        return new Problem(StatusKeys.CHANGED_TITLE, Text.of(what, args), StatusKeys.REFRESH, new Load(1));
    }

    /** What did not work comes first. Waits for module files and can read the credentials, so call it off the server thread. */
    private static View load(List<Entry> running, int page) {
        return orProblem(() -> {
            var entries = new ArrayList<Entry>();
            UltiTools.getInstance().getPluginManager().getStartProblems().forEach(problem -> entries.add(failed(problem)));
            entries.addAll(running);
            UltiToolsCommands.unappliedChanges().stream().distinct().forEach(outcome -> addChange(entries, outcome));
            // Two equal lines say nothing more than one, and a dialog refuses two equal choices.
            return new Listing(entries.stream().distinct().sorted(Comparator.comparing(entry -> entry.kind() == Kind.CHANGE ? 1
                    : entry.wrong() ? 0 : 2)).toList(), CloudAuthManager.status(), page);
        }, new Load(page));
    }

    /** A module that did not start or runs in its old version has one line, which then also tells about the change. */
    private static void addChange(List<Entry> entries, StartOutcome outcome) {
        String name = label(outcome.module());
        Entry known = entries.stream().filter(entry -> entry.name().equals(name)
                        && (entry.changed() || entry.kind().what.equals(Kind.MODULE.what)))
                .min(Comparator.comparingInt(ServerStatusPage::distanceFromChanges)).orElse(null);
        Text change = PluginInstallCommands.describe(outcome);
        if (known == null) {
            entries.add(new Entry(Kind.CHANGE, name, null, change, List.of(), null).with(change));
        } else {
            entries.set(entries.indexOf(known), known.with(change));
        }
    }

    /** A module can also have a copy in {@code plugins/}, and {@code /upm} only changes the one in the modules folder. */
    private static int distanceFromChanges(Entry entry) {
        if (entry.changed()) {
            return 0;
        }
        return !entry.runs() ? 2 : entry.host().get() instanceof UltiToolsPlugin module
                && UltiTools.getInstance().getPluginManager().pluginsFolderJar(module) != null ? 3 : 1;
    }

    private static Entry failed(StartProblem problem) {
        var lines = new ArrayList<Text>();
        if (problem.getFile() != null) {
            lines.add(Text.of(StatusKeys.FILE, Arg.string("file", problem.getFile())));
        }
        lines.add(Text.of(CoreCommandKeys.UL_LIST_FAILED_REASON, Arg.string("reason", problem.getReason())));
        lines.add(UltiToolsCommands.howToFix(problem));
        return new Entry(problem.isExternal() ? Kind.UNCONNECTED : Kind.FAILED, label(problem.getName()), version(problem.getVersion()),
                Text.plain(oneLine(problem.getReason())), List.copyOf(lines), null);
    }

    /** The loaded modules and the connected external plugins. Call it on the server thread. */
    private static List<Entry> running() {
        PluginManager manager = UltiTools.getInstance().getPluginManager();
        return Stream.concat(
                manager.getPluginList().stream().map(module -> running(module, manager.pluginsFolderJar(module), manager.missingOnServer(module))),
                UltiToolsCommands.connectedExternalPlugins().stream()
                        .map(plugin -> running(Kind.PLUGIN, plugin.getName(), plugin.getPluginMeta().getVersion(), plugin,
                                List.of(Text.of(StatusKeys.RELOAD_HINT))))).toList();
    }

    private static Entry running(UltiToolsPlugin module, @Nullable File inPlugins, @Nullable Text missing) {
        var lines = new ArrayList<Text>();
        if (missing != null) {
            lines.add(missing);
        }
        lines.add(Text.of(StatusKeys.RELOAD_HINT));
        if (inPlugins != null) {
            lines.add(Text.of(StatusKeys.IN_PLUGINS, Arg.string("file", inPlugins.getName())));
        }
        return running(Kind.MODULE, module.getPluginName(), module.getVersion(), module, List.copyOf(lines));
    }

    private static Entry running(Kind kind, String name, String version, Object host, List<Text> lines) {
        return new Entry(kind, label(String.valueOf(name)), version(version), kind.what, lines, new WeakReference<>(host));
    }

    private static @Nullable String version(@Nullable String value) {
        return value == null || value.isBlank() ? null : label(value);
    }

    /** A name or version that a stranger chose, short enough for a row that repeats it for every place to click. */
    private static String label(String value) {
        String line = oneLine(value);
        return line.codePointCount(0, line.length()) <= LABEL ? line : line.substring(0, line.offsetByCodePoints(0, LABEL)) + "…";
    }

    // ------------------------------------------------------------------ reloading

    /** Runs a reload where the commands run it. Its result is told in chat if the reload took the page away. */
    private CompletionStage<Optional<View>> onServerThread(Player player, UiPage.Context context, Supplier<View> reload) {
        return next(player, context, RELOADING, CompletableFuture.supplyAsync(reload, CommandRuntime.scheduler().global()),
                StatusKeys.STILL_RELOADING);
    }

    private CompletionStage<Optional<View>> next(Player player, UiPage.Context context, Waiting waiting,
                                                 CompletableFuture<View> work, MessageKey closing) {
        return AdminPages.next(player, context, waiting, work, view -> page(player, view),
                new Background<>(Text.of(closing), ServerStatusPage::tell));
    }

    private static View reload(Reload action) {
        Entry entry = action.entry();
        Object host = Objects.requireNonNull(entry.host(), "host").get();
        if (host == null || running().stream().noneMatch(current -> current.host().refersTo(host))) {
            return changed(StatusKeys.CHANGED_ONE, Arg.string("name", entry.name()));
        }
        ReloadReplies.Answer answer;
        if (host instanceof UltiToolsPlugin module) {
            answer = ReloadReplies.run(module.getPluginName(), module.getPluginName(), module::reloadWithReport, false);
        } else {
            var plugin = (JavaPlugin) host;
            answer = ReloadReplies.run(plugin.getName(), plugin.getName(), () -> UltiToolsAPI.reload(plugin), true);
        }
        return new Result(Text.of(switch (answer.outcome()) {
            case DONE -> StatusKeys.RESULT_DONE;
            case PARTIAL -> StatusKeys.RESULT_PARTIAL;
            case FAILED -> StatusKeys.RESULT_FAILED;
        }), List.of(answer.text()), answer.outcome() == ReloadReplies.Outcome.DONE ? null : action, action.page(), TOP);
    }

    private static View reloadAll(Listing from) {
        if (!hosts(from.running()).equals(hosts(running()))) {
            return changed(StatusKeys.CHANGED_ALL);
        }
        try {
            return new Result(Text.of(StatusKeys.RESULT_ALL), ReloadLines.texts(
                    UltiTools.getInstance().reloadPluginsAndReport()), null, from.page(), TOP);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    /** The same objects count, not their order: the list shows modules with a problem first. */
    private static Set<Object> hosts(List<Entry> running) {
        Set<Object> hosts = Collections.newSetFromMap(new IdentityHashMap<>());
        running.forEach(entry -> hosts.add(entry.host().get()));
        return hosts;
    }

    // ------------------------------------------------------------------ UltiCloud

    /** Reconnects the link on the page, never one that was made since. */
    private static View reconnect(Cloud from) {
        if (!Objects.equals(CloudAuthManager.status().getServerId(), from.status().getServerId())) {
            return new Cloud(CloudAuthManager.status(), Text.of(StatusKeys.CHANGED_CLOUD), from.page(), TOP);
        }
        Text answer = CloudLoginCommand.answer(CloudAuthManager.reconnect());
        return new Cloud(CloudAuthManager.status(), answer, from.page(), TOP);
    }

    /** Tells what a page that nobody saw would have said. */
    private static void tell(CommandSender recipient, View view) {
        var lines = switch (view) {
            case Result result -> result.lines();
            case Problem problem -> List.of(problem.detail());
            case Cloud cloud -> Stream.ofNullable(cloud.notice()).toList();
            case Listing ignored -> List.<Text>of();
            case Details ignored -> List.<Text>of();
            case ConfirmAll ignored -> List.<Text>of();
        };
        lines.forEach(line -> CommandRuntime.messages().send(recipient, line));
    }
}
