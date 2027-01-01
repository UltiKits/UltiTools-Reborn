package com.ultikits.ultitools.commands;

import static com.ultikits.ultitools.commands.AdminPages.addPages;
import static com.ultikits.ultitools.commands.AdminPages.small;
import static com.ultikits.ultitools.commands.ModuleMarketViews.clipped;
import static com.ultikits.ultitools.commands.ModuleMarketViews.joined;
import static com.ultikits.ultitools.commands.ModuleMarketViews.replies;
import static com.ultikits.ultitools.commands.PluginInstallCommands.arg;
import static com.ultikits.ultitools.commands.PluginInstallCommands.describe;

import com.ultikits.ultitools.commands.ModuleChangesPage.Action;
import com.ultikits.ultitools.commands.ModuleChangesPage.Apply;
import com.ultikits.ultitools.commands.ModuleChangesPage.Message;
import com.ultikits.ultitools.commands.ModuleChangesPage.OpenPending;
import com.ultikits.ultitools.commands.ModuleChangesPage.OpenUpdates;
import com.ultikits.ultitools.commands.ModuleChangesPage.Pending;
import com.ultikits.ultitools.commands.ModuleChangesPage.Remove;
import com.ultikits.ultitools.commands.ModuleChangesPage.Result;
import com.ultikits.ultitools.commands.ModuleChangesPage.Revoke;
import com.ultikits.ultitools.commands.ModuleChangesPage.Show;
import com.ultikits.ultitools.commands.ModuleChangesPage.ToMarket;
import com.ultikits.ultitools.commands.ModuleChangesPage.Uninstall;
import com.ultikits.ultitools.commands.ModuleChangesPage.Update;
import com.ultikits.ultitools.commands.ModuleChangesPage.UpdateAll;
import com.ultikits.ultitools.commands.ModuleChangesPage.Updates;
import com.ultikits.ultitools.commands.ModuleChangesPage.View;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Choice;
import com.ultikits.ultitools.ui.ChoiceOption;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.Tone;
import com.ultikits.ultitools.ui.UiIcon;
import com.ultikits.ultitools.ui.UiIntent;
import com.ultikits.ultitools.ui.layout.Controls;
import com.ultikits.ultitools.ui.layout.EmptyState;
import com.ultikits.ultitools.ui.layout.FontSize;
import com.ultikits.ultitools.ui.layout.Node;
import com.ultikits.ultitools.ui.layout.Style;
import com.ultikits.ultitools.ui.layout.Theme;
import com.ultikits.ultitools.ui.layout.UiComponent;
import com.ultikits.ultitools.utils.PendingChanges.PendingChange;
import com.ultikits.ultitools.utils.PluginInstallUtils.PendingReply;
import com.ultikits.ultitools.utils.UpmKeys;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;

/** Draws the screens of {@link ModuleChangesPage}. */
final class ModuleChangesViews {
    /** With everything else a page can hold, three entries fill the height of a panel. */
    private static final int PAGE_SIZE = 3;
    /** How many modules the question about all updates names. */
    private static final int NAMED = 10;
    private static final int LONGEST = 100;
    /** The heaviest consequences come first, and the question before an uninstall names them all. */
    private static final int WARNINGS = 3;

    private ModuleChangesViews() {
    }

    static UiIntent<Action> draw(View view) {
        return switch (view) {
            case Updates updates -> updates(updates);
            case UpdateAll all -> updateAll(all);
            case Pending pending -> pending(pending);
            case Uninstall uninstall -> uninstall(uninstall);
            case Result result -> result(result);
            case Message message -> message(message);
        };
    }

    static Text updatesLabel(int count) {
        return count == 0 ? Text.of(ChangesKeys.UPDATES_TITLE) : Text.of(ChangesKeys.UPDATES_BUTTON, Arg.number("count", count));
    }

    static Text pendingLabel(int count) {
        return count == 0 ? Text.of(ChangesKeys.PENDING_TITLE) : Text.of(ChangesKeys.PENDING_BUTTON, Arg.number("count", count));
    }

    /** Both looks of a list: the panel, and the plain dialog with one button for each thing to do. */
    private static final class Lists {
        final Text title;
        final List<Node<Action>> heading = new ArrayList<>();
        final List<Node<Action>> rows = new ArrayList<>();
        final List<ChoiceOption<Action>> actions = new ArrayList<>();
        final Choice.Builder<Action> plain;
        /** Three full entries below a note of two lines need the space between the rows. */
        final int gap;

        Lists(Text title, PendingReply note) {
            this.title = title;
            gap = note == null ? 2 : 1;
            plain = Choice.<Action>builder(title).columns(2);
            heading.add(Node.fill(Node.<Action>text(title).size(FontSize.TITLE).bold(true)));
            if (note != null) {
                line(text(note));
            }
        }

        void line(Text value) {
            rows.add(clipped(value, FontSize.SMALL, 2));
            plain.addBody(value);
        }

        /** Adds a button to both looks. */
        Node<Action> button(Text label, Action click, Tone tone) {
            actions.add(ChoiceOption.of(click, label));
            return Controls.button(label, click, tone);
        }

        Layout<Action> build(int page, int total, IntFunction<Action> turn, Text otherLabel, Action other) {
            int pages = Math.max(1, Math.ceilDiv(total, PAGE_SIZE));
            var footer = new ArrayList<Node<Action>>();
            footer.add(button(Text.of(MarketKeys.TITLE), new ToMarket(), Tone.DEFAULT));
            footer.add(button(otherLabel, other, Tone.DEFAULT));
            if (pages > 1) {
                footer.add(Node.fill(Controls.pages(page, pages, turn)));
                plain.addBody(Text.of(MarketKeys.PAGE, Arg.number("page", page), Arg.number("pages", pages)));
            }
            addPages(plain, page, pages, turn);
            actions.forEach(plain::option);
            rows.addFirst(Node.row(4, heading));
            return AdminPages.frame(title, Node.column(gap, rows), Node.row(4, footer), plain.build()).toBuilder().noTitle().build();
        }
    }

    /** A page can have become shorter since its number was drawn. */
    private static int page(int wanted, int total) {
        return Math.clamp(wanted, 1, Math.max(1, Math.ceilDiv(total, PAGE_SIZE)));
    }

    private static Layout<Action> updates(Updates view) {
        var lists = new Lists(Text.of(ChangesKeys.UPDATES_TITLE), view.note());
        int total = view.modules().size();
        int page = page(view.page(), total);
        if (view.framework() != null) {
            Text step = Text.of(ChangesKeys.FRAMEWORK, arg("current", view.framework().getCurrentVersion()),
                    arg("latest", view.framework().getLatestVersion()));
            Text how = Text.of(ChangesKeys.FRAMEWORK_HOW,
                    Arg.string("url", "https://github.com/UltiKits/UltiTools-Reborn/releases/latest"));
            lists.rows.add(card(List.of(bold(step), clipped(how, FontSize.SMALL, 2))));
            lists.plain.addBody(step).addBody(how);
        }
        for (Update update : view.modules().subList((page - 1) * PAGE_SIZE, Math.min(total, page * PAGE_SIZE))) {
            Text name = Text.plain(update.module());
            Text step = Text.of(ChangesKeys.STEP, arg("from", update.current()), arg("to", update.latest()));
            Node<Action> end;
            if (update.open()) {
                var click = new Apply(List.of(update));
                end = Controls.button(Text.of(ChangesKeys.UPDATE), click);
                lists.actions.add(ChoiceOption.<Action>builder(click, Text.of(ChangesKeys.UPDATE_MODULE,
                        Arg.string("module", update.module()), arg("to", update.latest()))).tooltip(step).build());
            } else {
                Text status = new LocalModule(update.current(), null, update.pending()).status();
                end = small(status, Theme::warning);
                lists.plain.addBody(Text.of(ChangesKeys.ENTRY, Arg.text("module", name), Arg.text("change", status)));
            }
            lists.rows.add(card(List.of(Node.row(6, Node.fill(Node.column(1, bold(name), small(step, Theme::text))), end))));
        }
        if (view.framework() == null && total == 0 && view.unconfirmed().isEmpty()) {
            lists.line(Text.of(UpmKeys.CHECK_NONE));
        }
        if (!view.unconfirmed().isEmpty()) {
            lists.line(Text.of(UpmKeys.CHECK_INCOMPLETE, arg("modules", cut(String.join(", ", view.unconfirmed())))));
        }
        if (view.open().size() > 1) {
            lists.heading.add(lists.button(Text.of(ChangesKeys.UPDATE_ALL, Arg.number("count", view.open().size())),
                    new Show(new UpdateAll(view.open(), view)), Tone.PRIMARY));
        }
        return lists.build(page, total, OpenUpdates::new, Text.of(ChangesKeys.PENDING_TITLE), new OpenPending(1));
    }

    private static Layout<Action> pending(Pending view) {
        var lists = new Lists(Text.of(ChangesKeys.PENDING_TITLE), view.note());
        int changes = view.changes().entries().size();
        int total = changes + view.outcomes().size();
        int page = page(view.page() == ModuleChangesPage.LAST_START ? changes / PAGE_SIZE + 1 : view.page(), total);
        int first = (page - 1) * PAGE_SIZE;
        if (changes == 0) {
            lists.line(Text.of(ChangesKeys.EMPTY_TITLE));
            lists.line(Text.of(ChangesKeys.EMPTY_DETAIL));
        }
        for (int i = first; i < Math.min(total, first + PAGE_SIZE); i++) {
            if (i == first || i == changes) {
                lists.line(Text.of(i < changes ? UpmKeys.PENDING_HEADER : UpmKeys.PENDING_LAST_START_HEADER));
            }
            if (i < changes) {
                entry(lists, view.changes().entries().get(i), page);
            } else {
                lists.line(describe(view.outcomes().get(i - changes)));
            }
        }
        if (view.changes().truncated() > 0) {
            Text more = Text.of(UpmKeys.PENDING_TRUNCATED, Arg.number("count", view.changes().truncated()));
            lists.heading.add(small(more, Theme::muted));
            lists.plain.addBody(more);
        }
        return lists.build(page, total, OpenPending::new, Text.of(ChangesKeys.UPDATES_TITLE), new OpenUpdates(1));
    }

    /** The button carries the record it was drawn for, so that two modules with one name cannot be confused. */
    private static void entry(Lists lists, PendingChange item, int page) {
        Text name = Text.plain(item.module());
        Text change = switch (item.kind()) {
            case INSTALL -> Text.of(ChangesKeys.INSTALL, arg("to", item.toVersion()));
            case UPDATE -> Text.of(ChangesKeys.UPDATE_TO, arg("from", item.fromVersion()), arg("to", item.toVersion()));
            case UNINSTALL -> Text.of(ChangesKeys.REMOVE, arg("from", item.fromVersion()));
        };
        Arg files = arg("files", cut(item.files().isEmpty() ? item.module() : String.join(", ", item.files())));
        Text origin = item.requestedAt() == null ? Text.of(ChangesKeys.FILES, files) : Text.of(ChangesKeys.REQUESTED, files,
                Arg.text("who", PluginInstallCommands.requesterText(item.requestedBy())), PluginInstallCommands.requestTime(item));
        Text entry = Text.of(ChangesKeys.ENTRY, Arg.text("module", name), Arg.text("change", change));
        var top = new ArrayList<Node<Action>>();
        top.add(Node.fill(Node.column(1, bold(entry), small(origin, Theme::muted))));
        lists.plain.addBody(entry);
        if (item.revocable()) {
            var undo = new Revoke(item, page);
            top.add(Controls.button(Text.of(ChangesKeys.UNDO), undo));
            lists.actions.add(ChoiceOption.<Action>builder(undo, Text.of(ChangesKeys.UNDO_MODULE, Arg.text("module", name)))
                    .tooltip(origin).build());
        }
        var lines = new ArrayList<Node<Action>>(List.of(Node.row(6, top)));
        var remarks = new ArrayList<Text>();
        switch (item.state()) {
            case DOWNLOADING -> remarks.add(Text.of(ChangesKeys.DOWNLOADING));
            case FAILED -> remarks.add(Text.of(ChangesKeys.FAILED, arg("failure", cut(item.failure()))));
            case NEEDS_OPERATOR -> remarks.add(Text.of(ChangesKeys.NEEDS_OPERATOR, arg("failure", cut(item.failure())),
                    PluginInstallCommands.recordFile(item)));
            case IN_PROGRESS -> remarks.add(Text.of(ChangesKeys.IN_PROGRESS));
            case PENDING -> { /* The heading says what the change waits for. */ }
        }
        PluginInstallCommands.warnings(cut(item.module()), item.content()).stream().limit(WARNINGS)
                .forEach(warning -> remarks.add(text(warning)));
        remarks.forEach(lists.plain::addBody);
        if (!remarks.isEmpty()) {
            lines.add(joined(remarks, Component.space(), FontSize.SMALL, 2));
        }
        lists.rows.add(card(lines));
    }

    // ------------------------------------------------------------------ questions and results

    private static Layout<Action> updateAll(UpdateAll view) {
        var count = Arg.number("count", view.updates().size());
        var lines = new ArrayList<PendingReply>();
        lines.add(PluginInstallCommands.line(ChangesKeys.UPDATE_ALL_DETAIL));
        view.updates().stream().limit(NAMED).forEach(update -> lines.add(PluginInstallCommands.line(ChangesKeys.UPDATE_ALL_ENTRY,
                Arg.string("module", update.module()), arg("from", update.current()), arg("to", update.latest()))));
        if (view.updates().size() > NAMED) {
            lines.add(PluginInstallCommands.line(UpmKeys.PENDING_TRUNCATED, Arg.number("count", view.updates().size() - NAMED)));
        }
        return ask(Text.of(ChangesKeys.UPDATE_ALL_TITLE, count), lines, new Show(view.from()),
                Controls.button(Text.of(ChangesKeys.UPDATE_ALL, count), new Apply(view.updates()), Tone.PRIMARY));
    }

    private static Layout<Action> uninstall(Uninstall view) {
        Arg module = Arg.string("module", view.module());
        var lines = new ArrayList<PendingReply>();
        lines.add(PluginInstallCommands.line(ChangesKeys.UNINSTALL_DETAIL, module, arg("version", view.version())));
        lines.addAll(PluginInstallCommands.warnings(view.module(), view.content()));
        return ask(Text.of(ChangesKeys.UNINSTALL_TITLE, module), lines, new ToMarket(),
                Controls.button(Text.of(ChangesKeys.UNINSTALL), new Remove(view), Tone.DANGER));
    }

    private static Layout<Action> ask(Text title, List<PendingReply> lines, Action back, Node<Action> confirm) {
        return AdminPages.frame(title, replies(lines, 0), AdminPages.buttons(List.of(
                Node.fill(Controls.button(Text.of(MarketKeys.BACK), back)), Node.fill(confirm))), null);
    }

    private static Layout<Action> result(Result view) {
        int total = view.outcomes().size();
        int pages = Math.ceilDiv(total, PAGE_SIZE);
        int first = (view.page() - 1) * PAGE_SIZE;
        var body = new ArrayList<Node<Action>>();
        if (total > 1) {
            body.add(small(text(ModuleChangesPage.summary(view)), Theme::text));
        }
        view.outcomes().subList(first, Math.min(total, first + PAGE_SIZE)).forEach(outcome ->
                body.add(replies(outcome.lines(), total > 1 ? 3 : 0)));
        var footer = new ArrayList<Node<Action>>();
        footer.add(Node.fill(Controls.button(Text.of(MarketKeys.TITLE), new ToMarket())));
        if (pages > 1) {
            footer.add(Controls.pages(view.page(), pages, page -> new Show(new Result(view.outcomes(), page))));
        }
        footer.add(Node.fill(Controls.button(Text.of(ChangesKeys.PENDING_TITLE), new OpenPending(1), Tone.PRIMARY)));
        boolean queued = view.outcomes().stream().anyMatch(ModuleChangesPage.Outcome::queued);
        return AdminPages.frame(Text.of(queued ? MarketKeys.RESULT_QUEUED : MarketKeys.RESULT_UNCHANGED),
                Node.column(4, body), AdminPages.buttons(footer), null);
    }

    private static Layout<Action> message(Message view) {
        var body = EmptyState.<Action>builder(view.detail()).icon(Node.icon16(UiIcon.item(Material.CLOCK)));
        if (view.retry() != null) {
            body.action(Text.of(MarketKeys.RETRY), view.retry());
        }
        return AdminPages.frame(view.title(), body.build(), Controls.button(Text.of(MarketKeys.TITLE), new ToMarket()), null);
    }

    // ------------------------------------------------------------------ pieces

    private static Node<Action> card(List<Node<Action>> lines) {
        UiComponent<Action> card = scope -> Node.box(Style.builder().width(scope.width()).padding(2).paddingLeft(5)
                .paddingRight(5).radius(3).fill(scope.theme().surface()).build(), Node.column(1, lines));
        return card;
    }

    private static Node<Action> bold(Text value) {
        return Node.<Action>text(value).bold(true).overflow(Node.Overflow.ELLIPSIS);
    }

    /** A panel repeats its hover text for every few pixels of the line below it, so what has no length limit is cut. */
    private static String cut(String value) {
        return value == null || value.length() <= LONGEST ? value : value.substring(0, LONGEST) + '…';
    }

    private static Text text(PendingReply line) {
        return Text.of(line.key(), line.args());
    }
}
