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
import com.ultikits.ultitools.ui.ChoiceOption;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.Tone;
import com.ultikits.ultitools.ui.UiIntent;
import com.ultikits.ultitools.ui.layout.Controls;
import com.ultikits.ultitools.ui.layout.Node;
import com.ultikits.ultitools.ui.layout.Theme;
import com.ultikits.ultitools.ui.layout.UiComponent;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;

/** Draws the screens of {@link SchedulePage}. */
final class ScheduleViews {
    private static final Text TITLE = Text.of(ScheduleKeys.TITLE);
    private static final Text BACK = Text.of(MarketKeys.BACK);

    private ScheduleViews() {
    }

    static UiIntent<Action> draw(View view) {
        return switch (view) {
            case Listing listing -> listing(listing);
            case Details details -> details(details);
            case Confirm confirm -> confirm(confirm.from());
            case Result result -> result(result);
            case Unreadable ignored -> AdminPages.nothing(TITLE, null, Material.BARRIER, Text.of(ScheduleKeys.UNREADABLE),
                    Text.of(CoreCommandKeys.UL_SCHEDULE_UNREADABLE), null);
        };
    }

    private static Layout<Action> listing(Listing view) {
        Text notice = view.changed() ? Text.of(ScheduleKeys.CHANGED) : null;
        if (view.total() == 0) {
            return AdminPages.nothing(TITLE, notice, Material.CLOCK, Text.of(ScheduleKeys.EMPTY_TITLE),
                    Text.of(ScheduleKeys.EMPTY_DETAIL), null);
        }
        return AdminPages.list(TITLE, Text.of(ScheduleKeys.TOTAL, Arg.number("total", view.total()), Arg.number("enabled", view.enabled())),
                notice, view.tasks().stream().map(task -> row(task, view.page())).toList(), view.page(), view.pages(), Load::new,
                view.enabled() == 0 ? null : ChoiceOption.<Action>builder(new Show(new Confirm(view)), Text.of(ScheduleKeys.DISABLE_ALL))
                        .tone(Tone.DANGER).build());
    }

    private static AdminPages.Row<Action> row(Task task, int page) {
        Text name = Text.plain(task.name());
        Node<Action> lines = Node.column(1, Node.row(6, Node.fill(Node.<Action>text(name).bold(true).overflow(Node.Overflow.ELLIPSIS)),
                task.enabled() ? small(task.next(), Theme::text) : small(Text.of(ScheduleKeys.DISABLED), Theme::warning)),
                small(task.last(), Theme::muted));
        return new AdminPages.Row<>(name, new Show(new Details(task, page, List.of(0))), lines,
                task.enabled() ? name : Text.of(ScheduleKeys.OPTION_DISABLED, Arg.text("name", name)),
                Text.of(ScheduleKeys.PLAIN_ROW, Arg.text("next", task.next()), Arg.text("last", task.last())));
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
