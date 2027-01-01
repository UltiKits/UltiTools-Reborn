package com.ultikits.ultitools.commands;

import static com.ultikits.ultitools.commands.AdminPages.small;

import com.ultikits.ultitools.commands.ServerStatusPage.Action;
import com.ultikits.ultitools.commands.ServerStatusPage.Cloud;
import com.ultikits.ultitools.commands.ServerStatusPage.ConfirmAll;
import com.ultikits.ultitools.commands.ServerStatusPage.Details;
import com.ultikits.ultitools.commands.ServerStatusPage.Entry;
import com.ultikits.ultitools.commands.ServerStatusPage.Kind;
import com.ultikits.ultitools.commands.ServerStatusPage.Listing;
import com.ultikits.ultitools.commands.ServerStatusPage.Load;
import com.ultikits.ultitools.commands.ServerStatusPage.OpenCloud;
import com.ultikits.ultitools.commands.ServerStatusPage.OpenMarket;
import com.ultikits.ultitools.commands.ServerStatusPage.OpenPending;
import com.ultikits.ultitools.commands.ServerStatusPage.Problem;
import com.ultikits.ultitools.commands.ServerStatusPage.Reconnect;
import com.ultikits.ultitools.commands.ServerStatusPage.Reload;
import com.ultikits.ultitools.commands.ServerStatusPage.ReloadAll;
import com.ultikits.ultitools.commands.ServerStatusPage.Result;
import com.ultikits.ultitools.commands.ServerStatusPage.Show;
import com.ultikits.ultitools.commands.ServerStatusPage.View;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Choice;
import com.ultikits.ultitools.ui.ChoiceOption;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.Tone;
import com.ultikits.ultitools.ui.UiIcon;
import com.ultikits.ultitools.ui.layout.BuildScope;
import com.ultikits.ultitools.ui.layout.Controls;
import com.ultikits.ultitools.ui.layout.EmptyState;
import com.ultikits.ultitools.ui.layout.FontSize;
import com.ultikits.ultitools.ui.layout.Node;
import com.ultikits.ultitools.ui.layout.Style;
import com.ultikits.ultitools.ui.layout.Theme;
import com.ultikits.ultitools.ui.layout.UiComponent;
import com.ultikits.ultitools.utils.CloudAuthManager.CloudStatus;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;

/** Draws the screens of {@link ServerStatusPage}. */
final class ServerStatusViews {
    private static final Text TITLE = Text.of(StatusKeys.TITLE);
    private static final Text BACK = Text.of(MarketKeys.BACK);
    private static final Text MARKET = Text.of(MarketKeys.TITLE);
    private static final Text RELOAD_ALL = Text.of(StatusKeys.RELOAD_ALL);
    /** The height of the text on a page that holds nothing else. */
    private static final int TEXT = 108;

    private ServerStatusViews() {
    }

    static Layout<Action> draw(View view) {
        return switch (view) {
            case Listing listing -> listing(listing);
            case Details details -> details(details);
            case ConfirmAll confirm -> confirm(confirm.from());
            case Result result -> result(result);
            case Cloud cloud -> cloud(cloud);
            case Problem problem -> problem(problem);
        };
    }

    // ------------------------------------------------------------------ the list

    private static Layout<Action> listing(Listing view) {
        Node<Action> header = Node.row(4, List.of(Node.<Action>text(TITLE).size(FontSize.TITLE).bold(true),
                Node.fill(small(summary(view), Theme::muted)), Controls.button(MARKET, new OpenMarket())));
        Node<Action> body = view.entries().isEmpty()
                ? EmptyState.<Action>builder(Text.of(StatusKeys.EMPTY_TITLE)).icon(Node.icon16(UiIcon.item(Material.SPYGLASS)))
                        .description(Text.of(StatusKeys.EMPTY_DETAIL)).build()
                : Node.column(AdminPages.GAP, view.shown().stream().map(entry -> row(entry, view.page())).toList());
        var footer = new ArrayList<Node<Action>>();
        if (view.pages() > 1) {
            // Every page keeps one height, so that the page buttons stay under the pointer.
            body = Node.box(Style.builder().height(Listing.SIZE * (AdminPages.ROW + AdminPages.GAP) - AdminPages.GAP).build(), body);
            footer.add(Controls.pages(view.page(), view.pages(), page -> new Show(view.page(page))));
        }
        footer.add(Node.row(4, Node.fill(Controls.button(cloudButton(view.cloud()), new OpenCloud(view.page()))),
                Node.fill(Controls.button(RELOAD_ALL, new Show(new ConfirmAll(view))))));
        return AdminPages.frame(TITLE, Node.column(3, header, body), Node.column(3, footer), plainListing(view))
                .toBuilder().noTitle().build();
    }

    private static Text summary(Listing view) {
        int running = view.running().size();
        return Text.of(StatusKeys.SUMMARY, Arg.number("problems", view.entries().size() - running), Arg.number("running", running));
    }

    private static Text cloudButton(CloudStatus status) {
        return Text.of(StatusKeys.CLOUD_BUTTON, Arg.text("state", Text.of(!status.isLinked() ? StatusKeys.CLOUD_UNLINKED
                : status.isConnected() ? StatusKeys.CLOUD_CONNECTED : StatusKeys.CLOUD_DISCONNECTED)));
    }

    private static Node<Action> row(Entry entry, int page) {
        Text name = Text.plain(entry.name());
        UiComponent<Action> note = scope -> small(Text.literal(resolved(scope, entry.note())), entry.runs() ? Theme::muted : Theme::text);
        var second = new ArrayList<Node<Action>>();
        second.add(Node.fill(note));
        if (entry.version() != null) {
            second.add(small(Text.plain(entry.version()), Theme::muted));
        }
        Node<Action> lines = Node.column(1, Node.row(6, Node.fill(Node.<Action>text(name).bold(true)
                .overflow(Node.Overflow.ELLIPSIS)), status(entry)), Node.row(6, second));
        return AdminPages.card(name, ServerStatusPage.details(entry, page), Node.row(5, Node.icon16(icon(entry)), Node.fill(lines)));
    }

    /** The plain dialog starts with the entries. What is known about one is in the hover text and on its page. */
    private static Choice<Action> plainListing(Listing view) {
        var choice = Choice.<Action>builder(TITLE).columns(2).summary(summary(view));
        if (view.pages() > 1) {
            choice.addBody(Text.of(MarketKeys.PAGE, Arg.number("page", view.page()), Arg.number("pages", view.pages())));
        }
        if (view.entries().isEmpty()) {
            choice.addBody(Text.of(StatusKeys.EMPTY_TITLE)).addBody(Text.of(StatusKeys.EMPTY_DETAIL));
        }
        for (var entry : view.shown()) {
            Text name = Text.plain(entry.name());
            choice.option(ChoiceOption.<Action>builder(ServerStatusPage.details(entry, view.page()), entry.runs() ? name
                    : Text.of(MarketKeys.OPTION_STATUS, Arg.text("name", name), Arg.text("status", entry.kind().state)))
                    .tooltip(entry.version() == null ? entry.note() : Text.of(StatusKeys.HOVER, Arg.text("note", entry.note()),
                            Arg.string("version", entry.version()))).build());
        }
        AdminPages.addPages(choice, view.page(), view.pages(), page -> new Show(view.page(page)));
        return choice.option(new OpenCloud(view.page()), cloudButton(view.cloud()))
                .option(new Show(new ConfirmAll(view)), RELOAD_ALL).option(new OpenMarket(), MARKET).build();
    }

    // ------------------------------------------------------------------ the other pages

    private static Layout<Action> details(Details view) {
        var entry = view.entry();
        var facts = new ArrayList<Node<Action>>();
        facts.add(small(entry.kind().what, Theme::muted));
        if (entry.version() != null) {
            facts.add(small(Text.of(StatusKeys.VERSION, Arg.string("version", entry.version())), Theme::text));
        }
        Node<Action> body = Node.column(4, Node.row(5, Node.icon16(icon(entry)), Node.fill(Node.column(2, facts)), status(entry)),
                reader(entry.lines(), view.starts(), 88, starts -> new Details(entry, view.page(), starts)));
        Node<Action> back = Controls.button(BACK, new Load(view.page()));
        Node<Action> next = switch (entry.kind()) {
            case MODULE, PLUGIN -> Controls.button(Text.of(StatusKeys.RELOAD), new Reload(entry, view.page()), Tone.PRIMARY);
            case CHANGE -> Controls.button(Text.of(ChangesKeys.PENDING_TITLE), new OpenPending());
            case FAILED, UNCONNECTED -> null;
        };
        return AdminPages.frame(Text.plain(entry.name()), body, next == null ? back
                : Node.row(4, Node.fill(back), Node.fill(next)), null);
    }

    private static Layout<Action> confirm(Listing from) {
        long modules = from.running().stream().filter(entry -> entry.kind() == Kind.MODULE).count();
        var lines = List.of(Text.of(StatusKeys.CONFIRM_ALL, Arg.number("modules", modules),
                Arg.number("plugins", from.running().size() - modules)), Text.of(StatusKeys.CONFIRM_PAUSE), Text.of(StatusKeys.RELOAD_HINT));
        // Short enough for one page, so there are no buttons to turn it.
        return AdminPages.frame(RELOAD_ALL, reader(lines, List.of(0), TEXT, starts -> new ConfirmAll(from)),
                Node.row(4, Node.fill(Controls.button(BACK, new Show(from))),
                        Node.fill(Controls.button(RELOAD_ALL, new ReloadAll(from), Tone.DANGER))), null);
    }

    private static Layout<Action> result(Result view) {
        Node<Action> back = Controls.button(Text.of(MarketKeys.BACK_TO_LIST), new Load(view.page()),
                view.again() == null ? Tone.PRIMARY : Tone.DEFAULT);
        return AdminPages.frame(view.title(), reader(view.lines(), view.starts(), TEXT,
                starts -> new Result(view.title(), view.lines(), view.again(), view.page(), starts)),
                view.again() == null ? back : Node.row(4, Node.fill(back), Node.fill(
                        Controls.button(Text.of(StatusKeys.RELOAD_AGAIN), view.again(), Tone.PRIMARY))), null);
    }

    private static Layout<Action> cloud(Cloud view) {
        var status = view.status();
        var lines = new ArrayList<Text>();
        if (view.notice() != null) {
            lines.add(view.notice());
        }
        lines.addAll(CloudLoginCommand.describe(status));
        lines.add(Text.of(status.isLinked() ? StatusKeys.CLOUD_UNLINK_HINT : StatusKeys.CLOUD_LINK_HINT));
        var buttons = new ArrayList<Node<Action>>();
        buttons.add(Node.fill(Controls.button(BACK, new Load(view.page()))));
        buttons.add(Node.fill(Controls.button(Text.of(StatusKeys.REFRESH), new OpenCloud(view.page()))));
        if (status.isLinked()) {
            buttons.add(Node.fill(Controls.button(Text.of(StatusKeys.CLOUD_RECONNECT), new Reconnect(view),
                    status.isConnected() ? Tone.DEFAULT : Tone.PRIMARY)));
        }
        return AdminPages.frame(Text.of(StatusKeys.CLOUD_TITLE), reader(lines, view.starts(), TEXT,
                starts -> new Cloud(status, view.notice(), view.page(), starts)), Node.row(4, buttons), null);
    }

    private static Layout<Action> problem(Problem view) {
        return AdminPages.frame(TITLE, EmptyState.<Action>builder(Text.of(view.title()))
                .icon(Node.icon16(UiIcon.item(Material.BARRIER))).description(view.detail())
                .action(Text.of(view.button()), view.next()).build(), null, null);
    }

    // ------------------------------------------------------------------ pieces

    private static Node<Action> reader(List<Text> lines, List<Integer> starts, int height, Function<List<Integer>, View> turn) {
        return AdminPages.reader(scope -> {
            var text = Component.text();
            for (int i = 0; i < lines.size(); i++) {
                text.append(Component.text(i == 0 ? "" : "\n\n"), resolved(scope, lines.get(i)));
            }
            return Text.literal(text.build());
        }, starts, height, next -> new Show(turn.apply(next)));
    }

    /** Some lines are written for chat, where spaces at the start set them off from the line above. */
    private static Component resolved(BuildScope scope, Text line) {
        Component text = scope.resolve().apply(line);
        return !scope.plain(line).startsWith(" ") ? text
                : text.replaceText(spaces -> spaces.match("^ +").once().replacement(""));
    }

    private static Node<Action> status(Entry entry) {
        return small(entry.kind().state, switch (entry.kind()) {
            case FAILED, UNCONNECTED -> Theme::danger;
            case CHANGE -> Theme::warning;
            case MODULE, PLUGIN -> Theme::success;
        });
    }

    private static UiIcon icon(Entry entry) {
        return UiIcon.item(switch (entry.kind()) {
            case FAILED, UNCONNECTED -> Material.BARRIER;
            case CHANGE -> Material.CLOCK;
            case MODULE -> Material.BOOK;
            case PLUGIN -> Material.COMPARATOR;
        });
    }
}
