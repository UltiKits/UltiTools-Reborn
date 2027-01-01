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
import org.bukkit.Material;

/** Draws the screens of {@link OwedPage}. */
final class OwedViews {
    private static final Text TITLE = Text.of(OwedKeys.TITLE);
    private static final Text BACK = Text.of(MarketKeys.BACK);
    private static final int ROW = 22;
    private static final int GAP = 2;

    private OwedViews() {
    }

    static UiIntent<Action> draw(View view) {
        return switch (view) {
            case Listing listing -> listing(listing);
            case Details details -> details(details);
            case Confirm confirm -> confirm(confirm);
            case Result result -> result(result);
            case Failure failure -> AdminPages.frame(TITLE, EmptyState.<Action>builder(Text.of(OwedKeys.PROBLEM_TITLE))
                    .icon(Node.icon16(UiIcon.item(Material.BARRIER))).description(Text.of(failure.problem()))
                    .action(Text.of(MarketKeys.RETRY), new Load(failure.page())).build(), null, null);
        };
    }

    private static Layout<Action> listing(Listing view) {
        Text summary = Text.of(OwedKeys.TOTAL, Arg.number("total", view.total()));
        var plain = Choice.<Action>builder(TITLE).columns(2);
        var body = new ArrayList<Node<Action>>();
        if (view.changed() != null) {
            Text changed = Text.of(OwedKeys.CHANGED, Arg.string("player", view.changed().player()));
            plain.addBody(changed);
            body.add(small(changed, Theme::warning)); // In place of the number, so that a full page still fits.
        } else if (view.total() > 0) {
            body.add(small(summary, Theme::muted));
        }
        if (view.total() == 0) {
            body.add(EmptyState.<Action>builder(Text.of(OwedKeys.EMPTY_TITLE)).icon(Node.icon16(UiIcon.item(Material.CHEST)))
                    .description(Text.of(OwedKeys.EMPTY_DETAIL)).build());
            return AdminPages.frame(TITLE, Node.column(3, body), null, null);
        }
        plain.summary(summary);
        if (view.pages() > 1) {
            plain.addBody(Text.of(MarketKeys.PAGE, Arg.number("page", view.page()), Arg.number("pages", view.pages())));
        }
        var rows = new ArrayList<Node<Action>>();
        for (Item item : view.items()) {
            var open = new Show(new Details(item, view.page(), List.of(0)));
            Text name = Text.plain(item.player());
            Text started = Text.of(OwedKeys.STARTED, Arg.string("time", item.started()));
            rows.add(row(item, name, started, open));
            plain.option(ChoiceOption.<Action>builder(open, item.running() ? Text.of(OwedKeys.OPTION_RUNNING, Arg.text("name", name)) : name)
                    .tooltip(Text.of(OwedKeys.PLAIN_ROW, Arg.string("items", item.brief()), Arg.text("started", started))).build());
        }
        ModuleMarketViews.addPages(plain, view.page(), view.pages(), Load::new);
        // Pages of one list keep one height, so that the page buttons stay under the pointer.
        body.add(view.pages() == 1 ? Node.column(GAP, rows)
                : Node.box(Style.builder().height(OwedPage.PAGE_SIZE * (ROW + GAP) - GAP).build(), Node.column(GAP, rows)));
        return AdminPages.frame(TITLE, Node.column(3, body),
                view.pages() == 1 ? null : Controls.pages(view.page(), view.pages(), Load::new), plain.build());
    }

    private static Node<Action> row(Item item, Text name, Text started, Action open) {
        var top = new ArrayList<Node<Action>>();
        top.add(Node.fill(Node.<Action>text(name).bold(true).overflow(Node.Overflow.ELLIPSIS)));
        if (item.running()) {
            top.add(small(Text.of(OwedKeys.RUNNING), Theme::warning));
        }
        Node<Action> lines = Node.column(1, Node.row(6, top),
                Node.row(6, Node.fill(small(Text.plain(item.brief()), Theme::text)), small(started, Theme::muted)));
        UiComponent<Action> card = scope -> Node.box(Style.builder().width(scope.width()).height(ROW).padding(3)
                .paddingLeft(4).paddingRight(5).radius(3).fill(scope.theme().surface()).build(), lines);
        return Node.target(name, open, card);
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
