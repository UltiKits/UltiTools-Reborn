package com.ultikits.ultitools.commands;

import static com.ultikits.ultitools.commands.ModuleMarketPage.version;

import com.ultikits.ultitools.commands.ModuleMarketPage.Action;
import com.ultikits.ultitools.commands.ModuleMarketPage.Details;
import com.ultikits.ultitools.commands.ModuleMarketPage.Failure;
import com.ultikits.ultitools.commands.ModuleMarketPage.Install;
import com.ultikits.ultitools.commands.ModuleMarketPage.Leave;
import com.ultikits.ultitools.commands.ModuleMarketPage.Listing;
import com.ultikits.ultitools.commands.ModuleMarketPage.Load;
import com.ultikits.ultitools.commands.ModuleMarketPage.Open;
import com.ultikits.ultitools.commands.ModuleMarketPage.Result;
import com.ultikits.ultitools.commands.ModuleMarketPage.Search;
import com.ultikits.ultitools.commands.ModuleMarketPage.Show;
import com.ultikits.ultitools.commands.ModuleMarketPage.Versions;
import com.ultikits.ultitools.commands.ModuleMarketPage.View;
import com.ultikits.ultitools.manager.ModuleApiLevels;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Choice;
import com.ultikits.ultitools.ui.ChoiceOption;
import com.ultikits.ultitools.ui.Form;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.TextInput;
import com.ultikits.ultitools.ui.Tone;
import com.ultikits.ultitools.ui.UiIcon;
import com.ultikits.ultitools.ui.UiIntent;
import com.ultikits.ultitools.ui.layout.BuildScope;
import com.ultikits.ultitools.ui.layout.Controls;
import com.ultikits.ultitools.ui.layout.EmptyState;
import com.ultikits.ultitools.ui.layout.FontSize;
import com.ultikits.ultitools.ui.layout.FormPage;
import com.ultikits.ultitools.ui.layout.Node;
import com.ultikits.ultitools.ui.layout.PagedBody;
import com.ultikits.ultitools.ui.layout.PopupMenu;
import com.ultikits.ultitools.ui.layout.SelectCard;
import com.ultikits.ultitools.ui.layout.Style;
import com.ultikits.ultitools.ui.layout.Theme;
import com.ultikits.ultitools.ui.layout.UiComponent;
import com.ultikits.ultitools.utils.ModuleListings;
import com.ultikits.ultitools.utils.ModuleListings.Sort;
import com.ultikits.ultitools.utils.PluginInstallUtils.PendingReply;
import com.ultikits.ultitools.utils.UpmKeys;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.IntFunction;
import java.util.function.ToIntFunction;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.TextReplacementConfig;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;

/** Draws the screens of {@link ModuleMarketPage}. */
final class ModuleMarketViews {
    private static final Text TITLE = Text.of(MarketKeys.TITLE);
    private static final Text BACK = Text.of(MarketKeys.BACK);
    private static final int ROW = 22;
    private static final int GAP = 2;
    private static final int VERSIONS_PER_PAGE = 12;
    private static final char NO_BREAK_SPACE = '\u00a0';
    /** Keeps a command that the player has to type on one line. */
    private static final TextReplacementConfig WHOLE_COMMAND = TextReplacementConfig.builder().match("/upm [a-z]+ ")
            .replacement(found -> found.content(found.content().replace(' ', NO_BREAK_SPACE))).build();
    /** By catalogue category. A category without a picture of its own takes one of these. */
    private static final List<Material> ICONS = List.of(Material.COMPARATOR, Material.GOLD_INGOT, Material.MAP,
            Material.WRITABLE_BOOK, Material.IRON_DOOR, Material.FIREWORK_ROCKET);

    private ModuleMarketViews() {
    }

    static UiIntent<Action> draw(View view) {
        return switch (view) {
            case Listing listing -> listing(listing);
            case Search search -> search(search.from());
            case Details details -> details(details);
            case Versions versions -> versions(versions);
            case Result result -> result(result);
            case Failure failure -> failure(failure);
        };
    }

    // ------------------------------------------------------------------ the list

    private static Layout<Action> listing(Listing view) {
        var query = view.query();
        var header = new ArrayList<Node<Action>>();
        if (query.text().isEmpty()) {
            header.add(Node.<Action>text(TITLE).size(FontSize.TITLE).bold(true));
            header.add(Node.fill(small(summary(view), Theme::muted)));
        } else {
            header.add(Node.fill(Node.<Action>text(summary(view)).bold(true).overflow(Node.Overflow.ELLIPSIS)));
        }
        if (!query.text().isEmpty()) {
            header.add(Controls.button(Text.of(MarketKeys.CLEAR), new Load(query.search(""))));
        }
        header.add(Controls.button(Text.of(MarketKeys.SEARCH), new Show(new Search(view))));
        header.add(sortMenu(view));
        Node<Action> body;
        if (view.page().modules().isEmpty()) {
            body = EmptyState.<Action>builder(Text.of(MarketKeys.EMPTY_TITLE))
                    .icon(Node.icon16(UiIcon.item(Material.SPYGLASS))).description(Text.of(MarketKeys.EMPTY_DETAIL)).build();
        } else {
            body = Node.column(GAP, view.page().modules().stream().map(module -> row(view, module)).toList());
        }
        // Pages of one search keep one height, so that the page buttons stay under the pointer.
        if (view.pages() > 1) {
            body = Node.box(Style.builder().height(ModuleMarketPage.PAGE_SIZE * (ROW + GAP) - GAP).build(), body);
        }
        var footer = new ArrayList<Node<Action>>();
        footer.add(Controls.button(ModuleChangesViews.updatesLabel(view.updates()), toUpdates(view)));
        footer.add(Controls.button(ModuleChangesViews.pendingLabel(view.pending()), toPending(view)));
        if (view.pages() > 1) {
            footer.add(Node.fill(Controls.pages(query.page(), view.pages(), page -> new Load(query.page(page)))));
        }
        return AdminPages.frame(TITLE, Node.column(3, Node.row(4, header), body), Node.row(4, footer), plainListing(view)).toBuilder().noTitle().build();
    }

    private static Action toUpdates(Listing view) {
        return new Leave(new ModuleChangesPage.OpenUpdates(1), new Load(view.query()));
    }

    private static Action toPending(Listing view) {
        return new Leave(new ModuleChangesPage.OpenPending(1), new Load(view.query()));
    }

    private static Text summary(Listing view) {
        var total = Arg.number("total", view.page().total());
        return view.query().text().isEmpty() ? Text.of(MarketKeys.TOTAL, total)
                : Text.of(MarketKeys.MATCHES, total, Arg.string("query", view.query().text()));
    }

    private static Text sortName(Sort sort) {
        return Text.of(switch (sort) {
            case POPULAR -> MarketKeys.SORT_POPULAR;
            case NEWEST -> MarketKeys.SORT_NEWEST;
            case UPDATED -> MarketKeys.SORT_UPDATED;
            case NAME -> MarketKeys.SORT_NAME;
        });
    }

    private static Node<Action> sortMenu(Listing view) {
        var current = view.query().sort();
        var options = Arrays.stream(Sort.values()).map(sort -> SelectCard.<Action>of(sortName(sort),
                new Load(view.query().sort(sort))).selected(sort == current)).toList();
        return PopupMenu.<Action>builder(sortName(current), options).open(view.sorting())
                .openAction(new Show(view.sorting(true)))
                .dismiss(Text.of(MarketKeys.CLOSE_MENU), new Show(view.sorting(false))).build();
    }

    private static Node<Action> row(Listing view, ModuleListings.Module module) {
        var local = view.local().get(module.identifier());
        Text name = Text.plain(module.name());
        var top = new ArrayList<Node<Action>>();
        top.add(Node.fill(Node.<Action>text(name).bold(true).overflow(Node.Overflow.ELLIPSIS)));
        if (local.status() != null) {
            top.add(status(local));
        }
        Node<Action> lines = Node.column(1, Node.row(6, top),
                Node.row(6, Node.fill(small(introduction(module), module.summary().isBlank() ? Theme::muted : Theme::text)), small(downloads(module), Theme::muted)));
        UiComponent<Action> card = scope -> Node.box(Style.builder().width(scope.width()).height(ROW).padding(3)
                .paddingLeft(4).paddingRight(5).radius(3).fill(scope.theme().surface()).build(),
                Node.row(5, Node.icon16(icon(module)), Node.fill(lines)));
        return Node.target(name, new Open(view.query(), module.identifier(), module.name()), card);
    }

    /** The plain dialog starts with the module buttons. What a module does is in the hover text and on its page. */
    private static Choice<Action> plainListing(Listing view) {
        var query = view.query();
        var choice = Choice.<Action>builder(TITLE).columns(2).summary(summary(view));
        if (view.pages() > 1) {
            choice.addBody(Text.of(MarketKeys.PAGE, Arg.number("page", query.page()), Arg.number("pages", view.pages())));
        }
        if (view.page().modules().isEmpty()) {
            choice.addBody(Text.of(MarketKeys.EMPTY_TITLE)).addBody(Text.of(MarketKeys.EMPTY_DETAIL));
        }
        for (var module : view.page().modules()) {
            var local = view.local().get(module.identifier());
            Text name = Text.plain(module.name());
            Arg[] facts = {Arg.text("summary", introduction(module)), Arg.text("downloads", downloads(module)),
                Arg.text("status", local.status() == null ? Text.plain("") : local.status())};
            choice.option(ChoiceOption.<Action>builder(new Open(query, module.identifier(), module.name()), local.brief() == null ? name
                    : Text.of(MarketKeys.OPTION_STATUS, Arg.text("name", name), Arg.text("status", local.brief())))
                    .tooltip(Text.of(local.status() == null ? MarketKeys.PLAIN_ROW : MarketKeys.PLAIN_ROW_STATUS, facts)).build());
        }
        addPages(choice, query.page(), view.pages(), page -> new Load(query.page(page)));
        choice.option(new Show(new Search(view)), Text.of(MarketKeys.SEARCH));
        if (!query.text().isEmpty()) {
            choice.option(new Load(query.search("")), Text.of(MarketKeys.CLEAR));
        }
        var next = Sort.values()[(query.sort().ordinal() + 1) % Sort.values().length];
        return choice.option(new Load(query.sort(next)), Text.of(MarketKeys.SORT_BY, Arg.text("sort", sortName(query.sort()))))
                .option(toUpdates(view), ModuleChangesViews.updatesLabel(view.updates()))
                .option(toPending(view), ModuleChangesViews.pendingLabel(view.pending())).build();
    }

    private static Text introduction(ModuleListings.Module module) {
        return module.summary().isBlank() ? Text.of(MarketKeys.NO_DESCRIPTION)
                : Text.plain(module.summary());
    }

    private static Layout<Action> search(Listing from) {
        var field = TextInput.builder("query", Text.of(MarketKeys.SEARCH_LABEL)).initial(from.query().text())
                .maxLength(ModuleListings.MAX_SEARCH).build();
        var form = Form.builder(Text.of(MarketKeys.SEARCH_TITLE)).input(field).submit(Text.of(MarketKeys.SEARCH)).build();
        return FormPage.<Action>of(form, answer -> new Load(from.query().search(answer.get(field))))
                .theme(Theme.serverOr(Theme.DARK)).fadeIn(Duration.ZERO)
                .belowDiscarding("back", Controls.button(BACK, new Show(from))).build();
    }

    // ------------------------------------------------------------------ one module

    private static Layout<Action> details(Details view) {
        var module = view.module().module();
        var heading = new ArrayList<Node<Action>>();
        heading.add(Node.icon16(icon(module)));
        var facts = new ArrayList<Node<Action>>();
        facts.add(small(Text.plain(module.identifier()), Theme::muted));
        facts.add(small(Text.of(MarketKeys.LATEST, version(module.latestVersion() == null ? "-" : module.latestVersion()),
                Arg.text("downloads", downloads(module))), Theme::text));
        boolean other = view.version() != null && !view.version().equals(module.latestVersion());
        if (other) {
            facts.add(small(Text.of(MarketKeys.CHOSEN, version(view.version())), Theme::accent));
        }
        heading.add(Node.fill(Node.column(2, facts)));
        if (view.local().status() != null) {
            heading.add(status(view.local()));
        }
        var body = new ArrayList<Node<Action>>();
        body.add(Node.row(5, heading));
        if (view.version() == null) {
            int level = ModuleApiLevels.frameworkLevel();
            body.add(Node.<Action>text(Text.of(UpmKeys.VERSIONS_NONE_INSTALLABLE, Arg.string("module", module.name()),
                    Arg.number("level", level), Arg.number("floor", ModuleApiLevels.MIN_INSTALLABLE_API_LEVEL),
                    Arg.number("max", level))).size(FontSize.SMALL));
        }
        body.add(reader(view, view.version() == null ? 64 : other ? 78 : 88));
        var buttons = new ArrayList<Node<Action>>();
        buttons.add(Node.fill(Controls.button(BACK, new Load(view.from()))));
        if (view.local().removable()) {
            buttons.add(Node.fill(Controls.button(Text.of(ChangesKeys.UNINSTALL),
                    new Leave(new ModuleChangesPage.OpenUninstall(view.local().argument()),
                            new Open(view.from(), module.identifier(), module.name())))));
        }
        if (view.module().versions().size() > 1) {
            buttons.add(Node.fill(Controls.button(Text.of(MarketKeys.OTHER_VERSIONS), new Show(new Versions(view, 1)))));
        }
        if (view.version() != null && !view.local().settled(view.version())) {
            buttons.add(Node.fill(Controls.button(Text.of(MarketKeys.INSTALL, version(view.version())),
                    new Install(view), Tone.PRIMARY)));
        }
        return AdminPages.frame(Text.plain(module.name()), Node.column(4, body), AdminPages.buttons(buttons), null);
    }

    /** The description, divided into pages only if it does not fit. */
    private static Node<Action> reader(Details view, int height) {
        Text source = view.introduction();
        int start = view.starts().getLast();
        UiComponent<Action> body = scope -> {
            int width = scope.width() - 10;
            var whole = PagedBody.<Action>of(scope.withSize(width, height), source, start);
            if (view.starts().size() == 1 && whole.nextStart().isEmpty()) {
                return panel(scope.width(), 0, scope.theme(), whole);
            }
            var part = PagedBody.<Action>of(scope.withSize(width, height - 18), source, start);
            var next = part.nextStart();
            return panel(scope.width(), height + 8, scope.theme(), Node.column(4,
                    Node.box(Style.builder().height(height - 18).build(), part), Node.row(4,
                            Node.fill(view.starts().size() == 1 ? Node.space(0, 0)
                                    : Controls.button(Text.of(MarketKeys.EARLIER), new Show(view.earlier()))),
                            Node.fill(next.isEmpty() ? Node.space(0, 0)
                                    : Controls.button(Text.of(MarketKeys.MORE), new Show(view.more(next.getAsInt())))))));
        };
        return body;
    }

    private static <A> Node<A> panel(int width, int height, Theme theme, Node<A> content) {
        return Node.box(Style.builder().width(width).height(height).padding(4).paddingLeft(5).paddingRight(5)
                .radius(3).fill(theme.surface()).build(), content);
    }

    private static Layout<Action> versions(Versions view) {
        var all = view.of().module().versions();
        int pages = Math.ceilDiv(all.size(), VERSIONS_PER_PAGE);
        int from = (view.page() - 1) * VERSIONS_PER_PAGE;
        Text title = Text.of(MarketKeys.CHOOSE_VERSION, Arg.string("module", view.of().module().module().name()));
        var plain = Choice.<Action>builder(title).columns(3).addBody(Text.of(MarketKeys.CHOSEN, version(view.of().version())));
        var cells = new ArrayList<Node<Action>>();
        for (String value : all.subList(from, Math.min(all.size(), from + VERSIONS_PER_PAGE))) {
            var pick = new Show(view.of().version(value));
            cells.add(Controls.button(Text.plain(value), pick, value.equals(view.of().version()) ? Tone.PRIMARY : Tone.DEFAULT));
            if (!value.equals(view.of().version())) {
                plain.option(pick, Text.plain(value));
            }
        }
        var footer = new ArrayList<Node<Action>>();
        footer.add(Controls.button(BACK, new Show(view.of())));
        if (pages > 1) {
            footer.add(Node.fill(Controls.pages(view.page(), pages, page -> new Show(new Versions(view.of(), page)))));
        }
        addPages(plain, view.page(), pages, page -> new Show(new Versions(view.of(), page)));
        return AdminPages.frame(title, Node.grid(3, 4, cells), Node.row(4, footer),
                plain.option(new Show(view.of()), BACK).build());
    }

    static <A> void addPages(Choice.Builder<A> plain, int page, int pages, IntFunction<A> action) {
        if (page > 1) {
            plain.option(action.apply(page - 1), Text.of(MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ui.previous_page")));
        }
        if (page < pages) {
            plain.option(action.apply(page + 1), Text.of(MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "ui.next_page")));
        }
    }

    private static Layout<Action> result(Result view) {
        boolean queued = view.result().queued();
        Node<Action> back = Controls.button(Text.of(MarketKeys.BACK_TO_LIST), new Load(view.of().from()),
                queued ? Tone.PRIMARY : Tone.DEFAULT);
        return AdminPages.frame(Text.of(queued ? MarketKeys.RESULT_QUEUED : MarketKeys.RESULT_UNCHANGED),
                replies(PluginInstallCommands.lines(view.result()), 0),
                queued ? back : Node.row(4, Node.fill(back), Node.fill(
                        Controls.button(Text.of(MarketKeys.RETRY), new Install(view.of()), Tone.PRIMARY))), null);
    }

    private static Layout<Action> failure(Failure view) {
        Text detail = switch (view.problem()) {
            case UNREACHABLE -> Text.of(MarketKeys.PROBLEM_UNREACHABLE);
            case BUSY -> Text.of(MarketKeys.PROBLEM_BUSY);
            case REFUSED -> Text.of(MarketKeys.PROBLEM_REFUSED, Arg.string("status", String.valueOf(view.status())));
            case UNREADABLE -> Text.of(MarketKeys.PROBLEM_UNREADABLE);
            case MISSING -> Text.of(MarketKeys.PROBLEM_MISSING);
        };
        Node<Action> body = EmptyState.<Action>builder(Text.of(MarketKeys.PROBLEM_TITLE))
                .icon(Node.icon16(UiIcon.item(Material.BARRIER))).description(detail)
                .action(Text.of(MarketKeys.RETRY), view.retry()).build();
        return AdminPages.frame(ModuleMarketPage.title(view.retry()), body, view.back() == null ? null : Controls.button(BACK, new Load(view.back())), null);
    }

    // ------------------------------------------------------------------ pieces

    /** Shows the lines that a command would answer, in at most so many rows, or in all that fit if this is 0. */
    static <A> Node<A> replies(List<PendingReply> lines, int rows) {
        var texts = lines.stream().map(line -> Text.of(line.key(), line.args())).toList();
        return new UiComponent<>() {
            @Override public Node<A> build(BuildScope scope) {
                return panel(scope.width(), 0, scope.theme(), joined(texts, Component.newline(), FontSize.BODY,
                        rows == 0 ? (scope.height() - 8) / FontSize.BODY.pixels() : rows));
            }
            @Override public Node<A> buildPlain(BuildScope scope) {
                return Node.column(4, texts.stream().map(line -> Node.<A>text(whole(scope, line))).toList());
            }
        };
    }

    private static Text whole(BuildScope scope, Text line) {
        return Text.literal(scope.resolve().apply(line).replaceText(WHOLE_COMMAND));
    }

    static <A> Node<A> joined(List<Text> parts, Component between, FontSize size, int rows) {
        UiComponent<A> label = scope -> clipped(Text.literal(Component.join(JoinConfiguration.separator(between),
                parts.stream().map(part -> scope.resolve().apply(whole(scope, part))).toList())), size, rows);
        return label;
    }

    /** A text of at most so many rows. If it is longer, the whole text is in the hover text. */
    static <A> Node<A> clipped(Text value, FontSize size, int rows) {
        return Node.box(Style.builder().maxLines(rows).build(), Node.<A>text(value).size(size));
    }

    static <A> Node<A> small(Text value, ToIntFunction<Theme> color) {
        UiComponent<A> label = scope -> Node.<A>text(value).size(FontSize.SMALL)
                .color(color.applyAsInt(scope.theme())).overflow(Node.Overflow.ELLIPSIS);
        return label;
    }

    private static Node<Action> status(LocalModule local) {
        return small(local.status(), local.tone() == Tone.SUCCESS ? Theme::success : Theme::warning);
    }

    private static UiIcon icon(ModuleListings.Module module) {
        return UiIcon.item(module.category() < 1 ? Material.BOOK : ICONS.get((module.category() - 1) % ICONS.size()));
    }

    private static Text downloads(ModuleListings.Module module) {
        return Text.of(MarketKeys.DOWNLOADS, Arg.number("count", module.downloads()));
    }

    /**
     * Removes the Markdown marks a description is written with. The words stay as the author wrote them. Each line is
     * looked at a fixed number of times, whatever it holds.
     */
    static Text readable(String markdown) {
        if (markdown.isBlank()) {
            return Text.of(MarketKeys.NO_DESCRIPTION);
        }
        var result = Component.text();
        int empty = 0;
        boolean first = true;
        for (String line : markdown.strip().lines().filter(line -> !isRule(line)).toList()) {
            empty = line.isEmpty() ? empty + 1 : 0;
            if (empty > 1) {
                continue;
            }
            int marks = 0;
            while (marks < line.length() && line.charAt(marks) == '#') {
                marks++;
            }
            boolean heading = marks > 0 && marks <= 6 && marks < line.length() && line.charAt(marks) == ' ';
            String words = (heading ? line.substring(marks).stripLeading() : bullet(line)).replace("**", "").replace("`", "");
            result.append(Component.text(first ? words : "\n" + words).decoration(TextDecoration.BOLD, heading));
            first = false;
        }
        return Text.literal(result.build());
    }

    /** Whether a line only divides the text or the head of a table from its rows. */
    private static boolean isRule(String line) {
        return line.contains("---") && line.chars().allMatch(mark -> " \t|:-".indexOf(mark) >= 0);
    }

    private static String bullet(String line) {
        int start = line.length() - line.stripLeading().length();
        boolean item = line.startsWith("- ", start) || line.startsWith("* ", start);
        return item ? line.substring(0, start) + '•' + NO_BREAK_SPACE + line.substring(start + 2) : line;
    }
}
