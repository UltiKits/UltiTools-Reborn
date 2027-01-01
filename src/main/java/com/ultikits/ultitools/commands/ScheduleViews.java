package com.ultikits.ultitools.commands;

import static com.ultikits.ultitools.commands.ModuleMarketViews.small;

import com.ultikits.ultitools.commands.SchedulePage.Action;
import com.ultikits.ultitools.commands.SchedulePage.Confirm;
import com.ultikits.ultitools.commands.SchedulePage.Details;
import com.ultikits.ultitools.commands.SchedulePage.DisableAll;
import com.ultikits.ultitools.commands.SchedulePage.Listing;
import com.ultikits.ultitools.commands.SchedulePage.Load;
import com.ultikits.ultitools.commands.SchedulePage.Result;
import com.ultikits.ultitools.commands.SchedulePage.Show;
import com.ultikits.ultitools.commands.SchedulePage.Task;
import com.ultikits.ultitools.commands.SchedulePage.Unreadable;
import com.ultikits.ultitools.commands.SchedulePage.View;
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
import com.ultikits.ultitools.ui.layout.Node;
import com.ultikits.ultitools.ui.layout.Style;
import com.ultikits.ultitools.ui.layout.Theme;
import com.ultikits.ultitools.ui.layout.UiComponent;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;

/** Draws the screens of {@link SchedulePage}. */
final class ScheduleViews {
    private static final Text TITLE = Text.of(ScheduleKeys.TITLE);
    private static final Text BACK = Text.of(MarketKeys.BACK);
    private static final int ROW = 22;
    private static final int GAP = 2;

    private ScheduleViews() {
    }

    static UiIntent<Action> draw(View view) {
        return switch (view) {
            case Listing listing -> listing(listing);
            case Details details -> details(details);
            case Confirm confirm -> confirm(confirm.from());
            case Result result -> result(result);
            case Unreadable ignored -> AdminPages.frame(TITLE, EmptyState.<Action>builder(Text.of(ScheduleKeys.UNREADABLE))
                    .icon(Node.icon16(UiIcon.item(Material.BARRIER)))
                    .description(Text.of(CoreCommandKeys.UL_SCHEDULE_UNREADABLE)).build(), null, null);
        };
    }

    private static Layout<Action> listing(Listing view) {
        Text summary = Text.of(ScheduleKeys.TOTAL, Arg.number("total", view.total()), Arg.number("enabled", view.enabled()));
        var plain = Choice.<Action>builder(TITLE).columns(2);
        var body = new ArrayList<Node<Action>>();
        // A notice takes the place of the numbers, so that a full page still fits.
        if (view.changed()) {
            plain.addBody(Text.of(ScheduleKeys.CHANGED));
            body.add(small(Text.of(ScheduleKeys.CHANGED), Theme::warning));
        } else if (view.total() > 0) {
            body.add(small(summary, Theme::muted));
        }
        if (view.total() == 0) {
            body.add(EmptyState.<Action>builder(Text.of(ScheduleKeys.EMPTY_TITLE)).icon(Node.icon16(UiIcon.item(Material.CLOCK)))
                    .description(Text.of(ScheduleKeys.EMPTY_DETAIL)).build());
            return AdminPages.frame(TITLE, Node.column(3, body), null, null);
        }
        plain.summary(summary);
        if (view.pages() > 1) {
            plain.addBody(Text.of(MarketKeys.PAGE, Arg.number("page", view.page()), Arg.number("pages", view.pages())));
        }
        var rows = new ArrayList<Node<Action>>();
        for (Task task : view.tasks()) {
            var open = new Show(new Details(task, view.page(), List.of(0)));
            rows.add(row(task, open));
            Text name = Text.plain(task.name());
            plain.option(ChoiceOption.<Action>builder(open, task.enabled() ? name : Text.of(ScheduleKeys.OPTION_DISABLED, Arg.text("name", name)))
                    .tooltip(Text.of(ScheduleKeys.PLAIN_ROW, Arg.text("next", task.next()), Arg.text("last", task.last()))).build());
        }
        ModuleMarketViews.addPages(plain, view.page(), view.pages(), Load::new);
        // Pages of one list keep one height, so that the page buttons stay under the pointer.
        body.add(view.pages() == 1 ? Node.column(GAP, rows)
                : Node.box(Style.builder().height(SchedulePage.PAGE_SIZE * (ROW + GAP) - GAP).build(), Node.column(GAP, rows)));
        var footer = new ArrayList<Node<Action>>();
        if (view.pages() > 1) {
            footer.add(Node.fill(Controls.pages(view.page(), view.pages(), Load::new)));
        }
        if (view.enabled() > 0) {
            Text label = Text.of(ScheduleKeys.DISABLE_ALL);
            var ask = new Show(new Confirm(view));
            footer.add(Controls.button(label, ask, Tone.DANGER));
            plain.option(ChoiceOption.<Action>builder(ask, label).tone(Tone.DANGER).build());
        }
        return AdminPages.frame(TITLE, Node.column(3, body), footer.isEmpty() ? null : Node.row(4, footer), plain.build());
    }

    private static Node<Action> row(Task task, Action open) {
        Text name = Text.plain(task.name());
        Node<Action> lines = Node.column(1, Node.row(6, Node.fill(Node.<Action>text(name).bold(true).overflow(Node.Overflow.ELLIPSIS)),
                task.enabled() ? small(task.next(), Theme::text) : small(Text.of(ScheduleKeys.DISABLED), Theme::warning)),
                small(task.last(), Theme::muted));
        UiComponent<Action> card = scope -> Node.box(Style.builder().width(scope.width()).height(ROW).padding(3)
                .paddingLeft(4).paddingRight(5).radius(3).fill(scope.theme().surface()).build(), lines);
        return Node.target(name, open, card);
    }

    private static Layout<Action> details(Details view) {
        var task = view.task();
        UiComponent<Action> body = scope -> {
            var words = Component.text().append(scope.resolve().apply(task.next())).append(Component.newline())
                    .append(scope.resolve().apply(task.last()));
            if (task.message() != null) {
                words.append(Component.newline()).append(Component.text(task.message()));
            }
            words.append(Component.text("\n\n")).append(scope.resolve().apply(Text.of(ScheduleKeys.EDIT_HINT)));
            return ModuleMarketViews.reader(Text.literal(words.build()), view.starts(), 100,
                    starts -> new Show(new Details(task, view.from(), starts)));
        };
        return AdminPages.frame(Text.plain(task.name()), body, Controls.button(BACK, new Load(view.from())), null);
    }

    private static Layout<Action> confirm(Listing from) {
        return AdminPages.confirm(Text.of(ScheduleKeys.CONFIRM_TITLE), List.of(
                Text.of(ScheduleKeys.CONFIRM_EFFECT, Arg.number("count", from.enabled())), Text.of(ScheduleKeys.CONFIRM_UNDO)),
                new Load(from.page()), Text.of(ScheduleKeys.DISABLE_ALL), new DisableAll(from.revision()));
    }

    private static Layout<Action> result(Result view) {
        UiComponent<Action> body = scope -> ModuleMarketViews.panel(scope.width(), 0, scope.theme(), Node.text(view.message()));
        Node<Action> back = Controls.button(Text.of(MarketKeys.BACK_TO_LIST), new Load(1), view.done() ? Tone.PRIMARY : Tone.DEFAULT);
        return AdminPages.frame(Text.of(view.done() ? ScheduleKeys.DONE : ScheduleKeys.NOT_DONE), body, view.done() ? back
                : Node.row(4, Node.fill(back), Node.fill(Controls.button(Text.of(MarketKeys.RETRY),
                        new DisableAll(view.revision()), Tone.PRIMARY))), null);
    }
}
