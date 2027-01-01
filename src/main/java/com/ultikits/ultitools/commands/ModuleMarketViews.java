package com.ultikits.ultitools.commands;

import static com.ultikits.ultitools.commands.AdminPages.text;
import static com.ultikits.ultitools.commands.ModuleMarketPage.version;

import com.ultikits.ultitools.commands.ModuleMarketPage.Action;
import com.ultikits.ultitools.commands.ModuleMarketPage.Details;
import com.ultikits.ultitools.commands.ModuleMarketPage.Failure;
import com.ultikits.ultitools.commands.ModuleMarketPage.Install;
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
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Choice;
import com.ultikits.ultitools.ui.ChoiceOption;
import com.ultikits.ultitools.ui.Form;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.TextInput;
import com.ultikits.ultitools.ui.Tone;
import com.ultikits.ultitools.ui.UiIcon;
import com.ultikits.ultitools.ui.UiIntent;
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
import com.ultikits.ultitools.utils.ModuleListings.Problem;
import com.ultikits.ultitools.utils.ModuleListings.Sort;
import com.ultikits.ultitools.utils.UpmKeys;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.IntFunction;
import java.util.function.ToIntFunction;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;

/** Draws the screens of {@link ModuleMarketPage}. */
final class ModuleMarketViews {
    private static final Text TITLE = text("market.title");
    private static final Text BACK = text("market.back");
    private static final int ROW = 22;
    private static final int GAP = 2;
    private static final int VERSIONS_PER_PAGE = 18;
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
            header.add(Controls.button(text("market.clear_short"), new Load(query.search(""))));
        }
        header.add(Controls.button(text("market.search"), new Show(new Search(view))));
        header.add(sortMenu(view));
        Node<Action> body;
        if (view.page().modules().isEmpty()) {
            body = EmptyState.<Action>builder(text("market.empty.title"))
                    .icon(Node.icon16(UiIcon.item(Material.SPYGLASS))).description(text("market.empty.detail")).build();
        } else {
            body = Node.column(GAP, view.page().modules().stream().map(module -> row(view, module)).toList());
        }
        // Pages of one search keep one height, so that the page buttons stay under the pointer.
        if (view.pages() > 1) {
            body = Node.box(Style.builder().height(ModuleMarketPage.PAGE_SIZE * (ROW + GAP) - GAP).build(), body);
        }
        return AdminPages.frame(TITLE, Node.column(3, Node.row(4, header), body),
                view.pages() == 1 ? null : Controls.pages(query.page(), view.pages(), page -> new Load(query.page(page))),
                plainListing(view)).toBuilder().noTitle().build();
    }

    private static Text summary(Listing view) {
        var total = Arg.number("total", view.page().total());
        return view.query().text().isEmpty() ? text("market.total", total)
                : text("market.matches", total, Arg.string("query", view.query().text()));
    }

    private static Text sortName(Sort sort) {
        return text("market.sort." + sort.id());
    }

    private static Node<Action> sortMenu(Listing view) {
        var current = view.query().sort();
        var options = Arrays.stream(Sort.values()).map(sort -> SelectCard.<Action>of(sortName(sort),
                new Load(view.query().sort(sort))).selected(sort == current)).toList();
        return PopupMenu.<Action>builder(sortName(current), options).open(view.sorting())
                .openAction(new Show(view.sorting(true)))
                .dismiss(text("market.close_menu"), new Show(view.sorting(false))).build();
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
                Node.row(6, Node.fill(small(oneLine(module.summary()), Theme::text)), small(downloads(module), Theme::muted)));
        UiComponent<Action> card = scope -> Node.box(Style.builder().width(scope.width()).height(ROW).padding(3)
                .paddingLeft(4).paddingRight(5).radius(3).fill(scope.theme().surface()).build(),
                Node.row(5, Node.icon16(icon(module)), Node.fill(lines)));
        return Node.target(name, new Open(view.query(), module.identifier()), card);
    }

    /** Native buttons are one line, so the plain dialog lists what each module is above them. */
    private static Choice<Action> plainListing(Listing view) {
        var query = view.query();
        var choice = Choice.<Action>builder(TITLE).columns(2).detailLines().summary(summary(view))
                .addBody(text("market.page", Arg.number("page", query.page()), Arg.number("pages", view.pages())));
        if (view.page().modules().isEmpty()) {
            choice.addBody(text("market.empty.title")).addBody(text("market.empty.detail"));
        }
        for (var module : view.page().modules()) {
            var status = view.local().get(module.identifier()).status();
            Arg[] facts = {Arg.string("summary", oneLineOf(module.summary())), Arg.text("downloads", downloads(module)),
                Arg.text("status", status == null ? Text.plain("") : status)};
            choice.option(ChoiceOption.<Action>builder(new Open(query, module.identifier()), Text.plain(module.name()))
                    .detail(text(status == null ? "market.plain_row" : "market.plain_row_status", facts)).build());
        }
        addPages(choice, query.page(), view.pages(), page -> new Load(query.page(page)));
        choice.option(new Show(new Search(view)), text("market.search"));
        if (!query.text().isEmpty()) {
            choice.option(new Load(query.search("")), text("market.clear"));
        }
        var next = Sort.values()[(query.sort().ordinal() + 1) % Sort.values().length];
        return choice.option(new Load(query.sort(next)), text("market.sort_by", Arg.text("sort", sortName(next)))).build();
    }

    private static Layout<Action> search(Listing from) {
        var field = TextInput.builder("query", text("market.search_label")).initial(from.query().text())
                .maxLength(ModuleListings.MAX_SEARCH).build();
        var form = Form.builder(text("market.search_title")).input(field).submit(text("market.search")).build();
        return FormPage.<Action>of(form, answer -> new Load(from.query().search(answer.get(field))))
                .theme(Theme.serverOr(Theme.DARK)).fadeIn(Duration.ZERO)
                .belowDiscarding("back", Controls.button(BACK, new Show(from))).build();
    }

    // ------------------------------------------------------------------ one module

    private static Layout<Action> details(Details view) {
        var module = view.module().module();
        var heading = new ArrayList<Node<Action>>();
        heading.add(Node.icon16(icon(module)));
        heading.add(Node.fill(Node.column(2, small(Text.plain(module.identifier()), Theme::muted),
                small(text("market.latest", version(module.latestVersion() == null ? "-" : module.latestVersion()),
                        Arg.text("downloads", downloads(module))), Theme::text))));
        if (view.local().status() != null) {
            heading.add(status(view.local()));
        }
        boolean installed = view.local().pending() == null && Objects.equals(view.version(), view.local().installed());
        var body = new ArrayList<Node<Action>>();
        body.add(Node.row(5, heading));
        if (view.version() == null) {
            int level = ModuleApiLevels.frameworkLevel();
            body.add(Node.<Action>text(Text.of(UpmKeys.VERSIONS_NONE_INSTALLABLE, Arg.string("module", module.name()),
                    Arg.number("level", level), Arg.number("floor", ModuleApiLevels.MIN_INSTALLABLE_API_LEVEL),
                    Arg.number("max", level))).size(FontSize.SMALL));
        }
        body.add(reader(view, view.version() == null ? 64 : 88));
        var buttons = new ArrayList<Node<Action>>();
        buttons.add(Node.fill(Controls.button(BACK, new Load(view.from()))));
        if (view.module().versions().size() > 1) {
            buttons.add(Node.fill(Controls.button(text("market.other_versions"), new Show(new Versions(view, 1)))));
        }
        if (view.version() != null && !installed) {
            buttons.add(Node.fill(Controls.button(text("market.install", version(view.version())),
                    new Install(view), Tone.PRIMARY)));
        }
        return AdminPages.frame(Text.plain(module.name()), Node.column(4, body), Node.row(4, buttons), null);
    }

    /** The description, divided into pages only if it does not fit. */
    private static Node<Action> reader(Details view, int height) {
        Text source = readable(view.module().description());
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
                                    : Controls.button(text("market.earlier"), new Show(view.earlier()))),
                            Node.fill(next.isEmpty() ? Node.space(0, 0)
                                    : Controls.button(text("market.more"), new Show(view.more(next.getAsInt())))))));
        };
        return body;
    }

    private static Node<Action> panel(int width, int height, Theme theme, Node<Action> content) {
        return Node.box(Style.builder().width(width).height(height).padding(4).paddingLeft(5).paddingRight(5)
                .radius(3).fill(theme.surface()).build(), content);
    }

    private static Layout<Action> versions(Versions view) {
        var all = view.of().module().versions();
        int pages = Math.ceilDiv(all.size(), VERSIONS_PER_PAGE);
        int from = (view.page() - 1) * VERSIONS_PER_PAGE;
        Text title = text("market.choose_version", Arg.string("module", view.of().module().module().name()));
        var plain = Choice.<Action>builder(title).columns(3).addBody(text("market.chosen", version(view.of().version())));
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

    private static void addPages(Choice.Builder<Action> plain, int page, int pages, IntFunction<Action> action) {
        if (page > 1) {
            plain.option(action.apply(page - 1), text("ui.previous_page"));
        }
        if (page < pages) {
            plain.option(action.apply(page + 1), text("ui.next_page"));
        }
    }

    private static Layout<Action> result(Result view) {
        boolean queued = view.result().queued();
        var lines = new ArrayList<Node<Action>>();
        for (var line : PluginInstallCommands.lines(view.result())) {
            lines.add(Node.text(Text.of(line.key(), line.args())));
        }
        UiComponent<Action> body = scope -> panel(scope.width(), 0, scope.theme(), Node.column(4, lines));
        Node<Action> back = Controls.button(text("market.back_to_list"), new Load(view.of().from()),
                queued ? Tone.PRIMARY : Tone.DEFAULT);
        return AdminPages.frame(text(queued ? "market.result.queued" : "market.result.unchanged"), body,
                queued ? back : Node.row(4, Node.fill(back), Node.fill(
                        Controls.button(text("market.retry"), new Install(view.of()), Tone.PRIMARY))), null);
    }

    private static Layout<Action> failure(Failure view) {
        Text detail = view.problem() == Problem.REFUSED
                ? text("market.problem.refused", Arg.string("status", String.valueOf(view.status())))
                : text("market.problem." + view.problem().name().toLowerCase(Locale.ROOT));
        Node<Action> body = EmptyState.<Action>builder(text("market.problem.title"))
                .icon(Node.icon16(UiIcon.item(Material.BARRIER))).description(detail)
                .action(text("market.retry"), view.retry()).build();
        return AdminPages.frame(TITLE, body, view.back() == null ? null : Controls.button(BACK, new Load(view.back())), null);
    }

    // ------------------------------------------------------------------ pieces

    private static Node<Action> small(Text value, ToIntFunction<Theme> color) {
        UiComponent<Action> label = scope -> Node.<Action>text(value).size(FontSize.SMALL)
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
        return text("market.downloads", Arg.number("count", module.downloads()));
    }

    private static String oneLineOf(String value) {
        return value.replaceAll("\\s+", " ").trim();
    }

    private static Text oneLine(String value) {
        return Text.plain(oneLineOf(value));
    }

    /** Removes the Markdown marks a description is written with. The words stay as the author wrote them. */
    static Text readable(String markdown) {
        var result = Component.text();
        var lines = markdown.strip().replaceAll("\\r\\n?", "\n").replaceAll("(?m)^[ \\t]*\\|?[ :|-]*-{3}[ :|-]*$\\n?", "")
                .replaceAll("\\n{3,}", "\n\n").split("\n");
        for (int i = 0; i < lines.length; i++) {
            boolean heading = lines[i].matches("#{1,6} .*");
            String line = (heading ? lines[i].replaceFirst("^#+ +", "") : lines[i])
                    .replaceFirst("^(\\s*)[-*] ", "$1• ").replaceAll("\\*\\*|`", "");
            result.append(Component.text(i == 0 ? line : "\n" + line).decoration(TextDecoration.BOLD, heading));
        }
        return Text.literal(result.build());
    }
}
