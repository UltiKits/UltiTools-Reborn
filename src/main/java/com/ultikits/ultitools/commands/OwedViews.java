package com.ultikits.ultitools.commands;

import static com.ultikits.ultitools.commands.ModuleMarketViews.small;

import com.ultikits.ultitools.commands.OwedPage.Action;
import com.ultikits.ultitools.commands.OwedPage.Confirm;
import com.ultikits.ultitools.commands.OwedPage.Decide;
import com.ultikits.ultitools.commands.OwedPage.Details;
import com.ultikits.ultitools.commands.OwedPage.Failure;
import com.ultikits.ultitools.commands.OwedPage.Item;
import com.ultikits.ultitools.commands.OwedPage.Listing;
import com.ultikits.ultitools.commands.OwedPage.Load;
import com.ultikits.ultitools.commands.OwedPage.Result;
import com.ultikits.ultitools.commands.OwedPage.Show;
import com.ultikits.ultitools.commands.OwedPage.View;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.Tone;
import com.ultikits.ultitools.ui.UiIntent;
import com.ultikits.ultitools.ui.layout.Controls;
import com.ultikits.ultitools.ui.layout.Node;
import com.ultikits.ultitools.ui.layout.Theme;
import com.ultikits.ultitools.ui.layout.UiComponent;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Material;

/** Draws the screens of {@link OwedPage}. */
final class OwedViews {
    private static final Text TITLE = Text.of(OwedKeys.TITLE);
    private static final Text BACK = Text.of(MarketKeys.BACK);

    private OwedViews() {
    }

    static UiIntent<Action> draw(View view) {
        return switch (view) {
            case Listing listing -> listing(listing);
            case Details details -> details(details);
            case Confirm confirm -> confirm(confirm);
            case Result result -> result(result);
            case Failure failure -> AdminPages.nothing(TITLE, null, Material.BARRIER, Text.of(OwedKeys.PROBLEM_TITLE),
                    Text.of(failure.problem()), new Load(failure.page()));
        };
    }

    private static Layout<Action> listing(Listing view) {
        Text notice = view.changed() == null ? null : Text.of(OwedKeys.CHANGED, Arg.string("player", view.changed().player()));
        if (view.total() == 0) {
            return AdminPages.nothing(TITLE, notice, Material.CHEST, Text.of(OwedKeys.EMPTY_TITLE), Text.of(OwedKeys.EMPTY_DETAIL), null);
        }
        return AdminPages.list(TITLE, Text.of(OwedKeys.TOTAL, Arg.number("total", view.total())), notice,
                view.items().stream().map(item -> row(item, view.page())).toList(), view.page(), view.pages(), Load::new, null);
    }

    private static AdminPages.Row<Action> row(Item item, int page) {
        Text name = Text.plain(item.player());
        Text started = Text.of(OwedKeys.STARTED, Arg.string("time", item.started()));
        Node<Action> title = Node.fill(Node.<Action>text(name).bold(true).overflow(Node.Overflow.ELLIPSIS));
        Node<Action> lines = Node.column(1,
                item.running() ? Node.row(6, title, small(Text.of(OwedKeys.RUNNING), Theme::warning)) : Node.row(6, title),
                Node.row(6, Node.fill(small(Text.plain(item.brief()), Theme::text)), small(started, Theme::muted)));
        return new AdminPages.Row<>(name, new Show(new Details(item, page, List.of(0))), lines,
                item.running() ? Text.of(OwedKeys.OPTION_RUNNING, Arg.text("name", name)) : name,
                Text.of(OwedKeys.PLAIN_ROW, Arg.string("items", item.brief()), Arg.text("started", started)));
    }

    private static Layout<Action> details(Details view) {
        var item = view.item();
        Text record = Text.of(OwedKeys.RECORD, Arg.string("player", item.player().equals(item.uuid()) ? item.uuid()
                : item.player() + " (" + item.uuid() + ")"), Arg.string("items", item.items()), Arg.string("owner", item.owner()),
                Arg.string("reason", item.reason()), Arg.string("started", item.started()), Arg.string("server", item.server()),
                Arg.string("id", item.id()), Arg.text("why", Text.of(item.running() ? OwedKeys.WHY_RUNNING : OwedKeys.WHY_UNKNOWN)));
        var buttons = new ArrayList<Node<Action>>();
        buttons.add(Node.fill(Controls.button(BACK, new Load(view.from()))));
        if (!item.running()) {
            buttons.add(Node.fill(Controls.button(Text.of(OwedKeys.VOID), new Show(new Confirm(view, false)))));
            buttons.add(Node.fill(Controls.button(Text.of(OwedKeys.REDELIVER), new Show(new Confirm(view, true)), Tone.PRIMARY)));
        }
        return AdminPages.frame(Text.plain(item.player()), ModuleMarketViews.reader(record, view.starts(), 112,
                starts -> new Show(new Details(item, view.from(), starts))), Node.row(4, buttons), null);
    }

    private static Layout<Action> confirm(Confirm view) {
        var item = view.from().item();
        boolean redeliver = view.redeliver();
        return AdminPages.confirm(Text.of(redeliver ? OwedKeys.CONFIRM_REDELIVER : OwedKeys.CONFIRM_VOID),
                List.of(subject(item), Text.of(redeliver ? OwedKeys.RISK_REDELIVER : OwedKeys.RISK_VOID),
                        Text.of(OwedKeys.CHECK_FIRST, Arg.string("server", item.server()))),
                new Show(view.from()), Text.of(redeliver ? OwedKeys.REDELIVER : OwedKeys.VOID), new Decide(item, redeliver));
    }

    private static Text subject(Item item) {
        return Text.of(OwedKeys.SUBJECT, Arg.string("player", item.player()), Arg.string("items", item.brief()));
    }

    private static Layout<Action> result(Result view) {
        UiComponent<Action> body = scope -> ModuleMarketViews.panel(scope.width(), 0, scope.theme(),
                Node.column(5, Node.text(subject(view.item())), Node.text(Text.of(view.message()))));
        return AdminPages.frame(Text.of(view.title()), body,
                Controls.button(Text.of(MarketKeys.BACK_TO_LIST), new Load(1), Tone.PRIMARY), null);
    }
}
