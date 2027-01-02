package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.stub.OlderMockBukkit;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Layout;
import java.util.List;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assertions.*;

class ControlsTest {
    private static final Text NAME = Text.plain("数量 Count");
    private static final List<Text> ITEMS = List.of(Text.plain("Home"), Text.plain("中文".repeat(100)));
    private static final BuildScope SCOPE = BuildScope.of(Theme.LIGHT, Layout.contentWidth(), Locale.ENGLISH,
            (runs, size) -> runs.stream().mapToInt(run -> run.text().length() * 6).sum(),
            text -> text instanceof Text.Translated t ? Component.text(t.key().path().substring(3))
                    : ((Text.Literal) text).component());

    private static String content(DrawCommand.Line line) {
        return line.runs().stream().map(DrawCommand.Run::text).collect(java.util.stream.Collectors.joining());
    }

    private static final Text COLORED = Text.literal(Component.text("A", TextColor.color(0x123456))
            .append(Component.text("B", TextColor.color(0x654321)).decorate(TextDecoration.BOLD)));

    private static void assertColors(Node<?> node) {
        var runs = commands(draw(node), DrawCommand.Line.class).stream().flatMap(line -> line.runs().stream()).toList();
        assertTrue(runs.contains(new DrawCommand.Run("A", 0x123456, false)), runs::toString);
        assertTrue(runs.contains(new DrawCommand.Run("B", 0x654321, true)), runs::toString);
    }

    @Test
    void decoratedControlsKeepColorsAndWeight() {
        assertColors(Controls.radio(List.of(COLORED), 0, null));
        assertColors(Controls.tabs(List.of(COLORED), 0, null));
        assertColors(Controls.checkbox(COLORED, true, null));
    }

    @Test
    void plainControlsKeepColorsAndWeight() {
        assertColors(Controls.toggle(COLORED, false, null).buildPlain(SCOPE));
        assertColors(Controls.tabs(List.of(COLORED), 0, null).buildPlain(SCOPE));
        assertColors(Controls.radio(List.of(COLORED), -1, null).buildPlain(SCOPE));
    }

    @Test
    void pageKeysIgnoreTheTranslatedTitle() {
        var chinese = BuildScope.of(Theme.LIGHT, Layout.contentWidth(), Locale.CHINESE, SCOPE.measure(),
                t -> t instanceof Text.Translated ? Component.text("翻页") : SCOPE.resolve().apply(t));
        var pages = Controls.pages(2, 3, i -> i);
        for (var scope : List.of(SCOPE, chinese)) {
            assertEquals(List.of("pages.page.PREVIOUS", "pages.page.NEXT"), commands(draw(pages, scope),
                    DrawCommand.Hit.class).stream().map(DrawCommand.Hit::key).toList());
        }
    }

    @Test
    void boundariesNeverOfferInvalidActions() {
        assertEquals(List.of("page2"), draw(Controls.pages(1, 2, n -> "page" + n)).actions());
        assertEquals(List.of(1), draw(Controls.pages(2, 2, n -> n)).actions());
        assertEquals(List.of(0), draw(Controls.stepper(NAME, -1, -1, 1, n -> n)).actions());
        assertEquals(List.of(0), draw(Controls.stepper(NAME, 1, -1, 1, n -> n)).actions());
        assertTrue(draw(Controls.pages(1, 1, n -> fail())).actions().isEmpty());
    }

    @Test
    void selectedAndDisabledValuesDoNotCreateActions() {
        for (var c : controls(false)) {
            assertDoesNotThrow(() -> c.build(SCOPE));
            assertDoesNotThrow(() -> c.buildPlain(SCOPE));
        }
        var tabs = Controls.tabs(ITEMS, 0, i -> "tab" + i);
        var row = assertInstanceOf(Node.Flow.class, tabs.build(SCOPE));
        var second = assertInstanceOf(Node.Fill.class, row.children().get(1));
        var target = assertInstanceOf(Node.Target.class, second.child());
        assertEquals("tab1", target.action());
        assertEquals(SCOPE.plain(ITEMS.get(1)), SCOPE.plain(target.name()));
        assertNull(target.hint());
        assertEquals(draw(tabs), draw(tabs.build(SCOPE)));
    }

    private static List<UiComponent<String>> controls(boolean enabled) {
        Text longName = Text.plain("数量 Count".repeat(40));
        return List.of(Controls.tabs(ITEMS, 0, enabled ? n -> "tab" + n : null),
                Controls.radio(ITEMS, 0, enabled ? n -> "radio" + n : null),
                Controls.pages(2, 3, enabled ? n -> "page" + n : null),
                Controls.stepper(longName, 2, 1, 3, enabled ? n -> "step" + n : null),
                Controls.quantityBar(longName, 2, 1, 3, enabled ? n -> "bar" + n : null),
                Controls.toggle(longName, true, enabled ? b -> "toggle" + b : null),
                Controls.checkbox(longName, false, enabled ? b -> "check" + b : null));
    }

    @Test
    void plainBooleanAndRadioStateIsExplicit() {
        var toggle = Controls.toggle(NAME, true, b -> b);
        var target = assertInstanceOf(Node.Target.class, toggle.buildPlain(SCOPE));
        assertEquals(false, target.action());
        assertEquals("switch_on 数量 Count", SCOPE.plain(target.name()));
        var checked = Controls.checkbox(NAME, true, null);
        assertEquals("selected 数量 Count",
                SCOPE.plain(assertInstanceOf(Node.Label.class, checked.buildPlain(SCOPE)).text()));
        var radio = Controls.radio(ITEMS, 0, i -> i);
        var list = assertInstanceOf(Node.Flow.class, radio.buildPlain(SCOPE));
        assertEquals("selected Home",
                SCOPE.plain(assertInstanceOf(Node.Label.class, list.children().getFirst()).text()));
    }

    @Test
    void staleValuesKeepOnlyValidActions() {
        assertEquals(List.of(0, 1), draw(Controls.tabs(ITEMS, -1, n -> n)).actions());
        assertEquals(List.of(0, 1), draw(Controls.radio(ITEMS, 2, n -> n)).actions());
        assertEquals(List.of(9), draw(Controls.stepper(NAME, 11, 0, 10, n -> n)).actions());
        assertEquals(List.of(1, 2), draw(Controls.quantityBar(NAME, -1, 0, 2, n -> n)).actions());
        assertEquals(List.of(-1, 1), draw(Controls.quantityBar(NAME, 0, Integer.MIN_VALUE, Integer.MAX_VALUE, n -> n)).actions());
    }

    @Test
    void crowdedTabsKeepAllTargets() {
        var tabs = Controls.tabs(java.util.Collections.nCopies(13, NAME), 42, n -> n);
        assertEquals(13, ((Node.Flow<?>) tabs.build(SCOPE)).children().size());
        assertEquals(13, ((Node.Flow<?>) tabs.buildPlain(SCOPE)).children().size());
    }

    @Test
    void invalidRangesAndImpossibleWidthsFailBeforeBuildingTargets() {
        assertThrows(IllegalArgumentException.class, () -> Controls.quantityBar(NAME, 0, 2, 1, null));
        assertThrows(IllegalArgumentException.class, () -> Controls.stepper(NAME, 0, 2, 1, null));
        var narrow = BuildScope.of(Theme.DARK, 4, Locale.CHINA, SCOPE.measure(), SCOPE.resolve());
        for (var c : controls(true)) {
            assertThrows(IllegalArgumentException.class, () -> Drawing.record(c, narrow, Layout.contentHeight()));
            assertThrows(IllegalArgumentException.class, () -> c.buildPlain(narrow));
        }
    }

    @Test
    void canvasPreservesActionsNamesAndBoundsWithAndWithoutDecoration() {
        var expected = List.of(List.of("tab1"), List.of("radio1"), List.of("page1", "page3"),
                List.of("step1", "step3"), List.of("bar1", "bar3"), List.of("togglefalse"), List.of("checktrue"));
        for (boolean enabled : List.of(true, false)) {
            int index = 0;
            for (var c : controls(enabled)) {
                var actions = enabled ? expected.get(index) : List.of();
                assertEquals(actions, draw(c).actions());
                assertEquals(actions, draw(c.buildPlain(SCOPE)).actions());
                index++;
            }
        }
    }

    @Test
    void bothLanguagesFitTogetherAndLongNamesSurviveEllipsis() {
        for (var locale : List.of(Locale.CHINA, Locale.ENGLISH)) {
            boolean zh = locale.equals(Locale.CHINA);
            String title = zh ? "数量" : "Quantity";
            BuildScope scope = BuildScope.of(Theme.LIGHT, Layout.contentWidth(), locale, SCOPE.measure(),
                    text -> text instanceof Text.Translated t ? Component.text(translated(t.key().path(), zh))
                            : SCOPE.resolve().apply(text));
            for (var name : List.of(title, title.repeat(120))) {
                Text text = Text.plain(name);
                var names = List.of(Text.plain(zh ? "首页" : "Home"), text);
                List<UiComponent<Integer>> all = List.of(Controls.tabs(names, 0, n -> n),
                        Controls.pages(1, 2, n -> n),
                        Controls.stepper(text, 1, 1, 5, n -> n),
                        Controls.quantityBar(text, 1, 1, 5, n -> n),
                        Controls.toggle(text, true, b -> 6),
                        Controls.checkbox(text, false, b -> 7),
                        Controls.radio(names, 0, n -> 8));
                var packed = draw(Node.column(2, all), scope);
                var plain = draw(Node.column(2, all.stream().map(c -> c.buildPlain(scope)).toList()), scope);
                assertEquals(List.of(1, 2, 2, 2, 3, 4, 5, 6, 7, 8), packed.actions());
                assertEquals(packed.actions(), plain.actions());
                for (var drawing : List.of(packed, plain)) {
                    var lines = drawing.commands().stream().filter(DrawCommand.Line.class::isInstance)
                            .map(DrawCommand.Line.class::cast).map(ControlsTest::content).toList();
                    assertTrue(lines.stream().anyMatch(line -> line.contains(title)));
                    assertEquals(name.length() > 100, lines.stream().anyMatch(line -> line.endsWith("…")));
                    assertTrue(drawing.commands().stream().anyMatch(command ->
                            command instanceof DrawCommand.Hit hit && scope.plain(hit.name()).equals(name)));
                }
            }
        }
    }

    @Test
    void shrinkingListsAndUnselectedRadioOfferOnlyValidActions() {
        assertEquals(List.of(1), draw(Controls.pages(9, 2, n -> n)).actions());
        assertEquals(List.of(2), draw(Controls.pages(0, 3, n -> n)).actions());
        assertTrue(draw(Controls.pages(9, 0, n -> fail())).actions().isEmpty());
        assertEquals(List.of(0, 1), draw(Controls.radio(ITEMS, -1, n -> n)).actions());
    }

    @Test
    void quantityNumbersShareOneBaseline() {
        var rows = draw(Controls.quantityBar(NAME, 2, 1, 3, n -> n)).commands().stream()
                .filter(DrawCommand.Line.class::isInstance).map(DrawCommand.Line.class::cast)
                .filter(line -> content(line).matches("[123]")).map(DrawCommand.Line::y).toList();
        assertEquals(3, rows.size());
        assertEquals(1, rows.stream().distinct().count());
    }

    @Test
    void blankFrameworkTranslationsKeepStateReadable() {
        var blank = BuildScope.of(Theme.LIGHT, SCOPE.width(), Locale.ENGLISH, SCOPE.measure(),
                t -> t instanceof Text.Translated ? Component.text(" ") : SCOPE.resolve().apply(t));
        for (var c : controls(true)) {
            draw(c, blank);
            draw(c.buildPlain(blank), blank);
        }
        var off = Controls.toggle(NAME, false, b -> b).buildPlain(blank);
        assertEquals("Off 数量 Count", SCOPE.plain(assertInstanceOf(Node.Target.class, off).name()));
    }

    private static BuildScope width(int w) {
        return BuildScope.of(Theme.LIGHT, w, Locale.ENGLISH, SCOPE.measure(),
                t -> t instanceof Text.Translated key ? Component.text(key.key().toString()) : SCOPE.resolve().apply(t));
    }

    private static <T> List<T> commands(Drawing<?> drawing, Class<T> type) {
        return drawing.commands().stream().filter(type::isInstance).map(type::cast).toList();
    }

    private static void assertCentered(DrawCommand.Line line, int start, int width) {
        assertEquals(start + (width - content(line).length() * 6) / 2, line.x());
    }

    @Test
    void tabsFillEqualSlotsAndKeepPlainMarker() {
        var tabs = Controls.tabs(List.of(Text.plain("A"), Text.plain("B")), 0, i -> i);
        for (int w : List.of(288, 44)) {
            var drawing = draw(tabs, width(w));
            var boxes = commands(drawing, DrawCommand.Box.class);
            var lines = commands(drawing, DrawCommand.Line.class);
            assertEquals(List.of("A", "B"), lines.stream().map(ControlsTest::content).toList());
            assertEquals(Theme.LIGHT.accent(), boxes.getFirst().fill());
            int slot = (w - 4) / 2;
            for (int i = 0; i < 2; i++) {
                assertEquals(slot, boxes.get(i).rect().width());
                assertCentered(lines.get(i), i * (slot + 4), slot);
            }
            assertEquals(boxes.getLast().rect(), commands(drawing, DrawCommand.Hit.class).getFirst().rect());
        }
        assertEquals("> A", content(commands(draw(tabs.buildPlain(SCOPE)), DrawCommand.Line.class).getFirst()));
    }

    @Test
    void pagesCenterCounterAndUseArrowsInNarrowSlots() {
        var pages = Controls.pages(2, 3, i -> i);
        for (int w : List.of(288, 54, 32)) {
            var drawing = draw(pages, width(w));
            var lines = commands(drawing, DrawCommand.Line.class);
            assertEquals(w == 288 ? List.of("Previous", "2/3", "Next") : List.of("<", "2/3", ">"),
                    lines.stream().map(ControlsTest::content).toList());
            assertCentered(lines.get(1), 0, w);
            assertEquals(commands(drawing, DrawCommand.Box.class).stream().map(DrawCommand.Box::rect).toList(),
                    commands(drawing, DrawCommand.Hit.class).stream().map(DrawCommand.Hit::rect).toList());
            assertEquals(List.of(1, 3), drawing.actions());
        }
    }

    @Test
    void buttonsFillAndCenterEvenWhenTruncated() {
        for (int w : List.of(288, 24)) {
            for (var button : List.of(Controls.button(NAME, "go"), Controls.button(NAME, "go", com.ultikits.ultitools.ui.Tone.PRIMARY))) {
                var drawing = draw(button, width(w));
                var box = commands(drawing, DrawCommand.Box.class).getFirst();
                assertEquals(w, box.rect().width());
                assertEquals(box.rect(), commands(drawing, DrawCommand.Hit.class).getFirst().rect());
                assertCentered(commands(drawing, DrawCommand.Line.class).getFirst(), 0, w);
                assertEquals(List.of("go"), draw(button.buildPlain(width(w)), width(w)).actions());
            }
            assertTrue(draw(Controls.button(NAME, null), width(w)).actions().isEmpty());
            assertEquals(Theme.LIGHT.accent(), commands(draw(Controls.button(NAME, "go", com.ultikits.ultitools.ui.Tone.PRIMARY), width(w)),
                    DrawCommand.Box.class).getFirst().fill());
        }
    }

    private static String translated(String path, boolean zh) {
        return switch (path) {
            case "ui.previous_page" -> zh ? "上一页" : "Previous";
            case "ui.next_page" -> zh ? "下一页" : "Next";
            case "ui.page" -> zh ? "页" : "Page";
            case "ui.switch_on" -> zh ? "开" : "On";
            case "ui.selected" -> zh ? "已选" : "Selected";
            case "ui.unselected" -> zh ? "未选" : "Unselected";
            default -> throw new AssertionError(path);
        };
    }

    private static <A> Drawing<A> draw(Node<A> control) {
        return draw(control, SCOPE);
    }

    private static <A> Drawing<A> draw(Node<A> control, BuildScope scope) {
        Drawing<A> drawing = Drawing.record(control, scope, Layout.contentHeight());
        assertTrue(drawing.height() <= Layout.contentHeight());
        assertFalse(drawing.commands().isEmpty());
        int hits = 0;
        for (var command : drawing.commands()) {
            Rect rect = switch (command) {
                case DrawCommand.Box b -> b.rect();
                case DrawCommand.Line l -> new Rect(l.x(), l.y(),
                        scope.measure().width(l.runs(), l.size()), l.size().pixels());
                case DrawCommand.Hit h -> {
                    assertFalse(scope.plain(h.name()).isBlank());
                    if (h.actionId() == null) { assertNotNull(h.hint()); }
                    else { assertEquals(hits++, h.actionId()); }
                    yield h.rect();
                }
                default -> throw new AssertionError(command);
            };
            assertTrue(rect.x() >= 0 && rect.y() >= 0 && rect.width() > 0 && rect.height() > 0
                    && rect.x() + rect.width() <= scope.width() && rect.y() + rect.height() <= drawing.height(), rect::toString);
        }
        assertEquals(drawing.actions().size(), hits);
        return drawing;
    }

    @Test void blankNamesKeepActionsAndVisibleLabels() {
        for (var blank : List.of(Text.plain(""), Text.plain(" "), Text.plain("\u3000"))) {
            for (var view : List.of(Controls.button(blank, "go"), SelectCard.of(blank, "go"),
                    PopupMenu.builder(blank, List.of(SelectCard.of(NAME,"pick"))).openAction("go").dismiss(NAME,"exit").build())) {
                for (var node : List.of(view.build(SCOPE), view.buildPlain(SCOPE))) {
                    var drawing = draw(node);
                    assertEquals(List.of("go"), drawing.actions());
                    assertEquals("—", content(commands(drawing, DrawCommand.Line.class).getFirst()));
                }
            }
        }
    }

    @Test void everyPartAcceptsStyleAndReplacement() {
        exercise(Controls.button(NAME, "go"), ButtonPart.values());
        exercise(Controls.button(NAME, "go", com.ultikits.ultitools.ui.Tone.PRIMARY), ButtonPart.values());
        exercise(Controls.checkbox(NAME, true, b -> b), CheckboxPart.values());
        exercise(Controls.tabs(ITEMS, 1, i -> i), new TabPart[]{TabPart.BODY, TabPart.LABEL});
        exercise(Controls.tabs(List.of(), -1, i -> i), new TabPart[]{TabPart.EMPTY});
        exercise(Controls.radio(ITEMS, 1, i -> i), new RadioPart[]{RadioPart.BODY, RadioPart.MARK, RadioPart.LABEL});
        exercise(Controls.radio(List.of(), -1, i -> i), new RadioPart[]{RadioPart.EMPTY});
        exercise(Controls.pages(2, 3, i -> i), PagePart.values());
        exercise(Controls.stepper(NAME, 2, 1, 3, i -> i), StepperPart.values());
        exercise(Controls.quantityBar(NAME, 2, 1, 3, i -> i), QuantityPart.values());
    }

    private static <A, P extends Enum<P> & Part<ControlState>> void exercise(
            PartComponent<A, P, ControlState> control, P[] keys) {
        var base = draw(control);
        for (P key : keys) {
            var styled = draw(control.style(key, (s, st) -> s.fill(42)));
            assertTrue(commands(styled, DrawCommand.Box.class).stream().anyMatch(b -> Integer.valueOf(42).equals(b.fill())),
                    key::name);
            var custom = control.render(key, ctx -> Node.box(Style.builder().fill(43).build(), Node.space(2, 2)));
            var replaced = draw(custom);
            assertTrue(commands(replaced, DrawCommand.Box.class).stream().anyMatch(b -> Integer.valueOf(43).equals(b.fill())),
                    key::name);
            assertEquals(base.actions(), replaced.actions());
            assertEquals(draw(control.buildPlain(SCOPE)), draw(custom.buildPlain(SCOPE)));
        }
    }

    @Test void arrangedPagesKeepActions() {
        var pages = Controls.pages(2, 3, i -> i).layout(p ->
                Node.column(1, p.get(PagePart.NEXT), p.get(PagePart.PREVIOUS)));
        assertEquals(List.of(3, 1), draw(pages).actions());
    }

    @Test void partsKeepBoxBoundsAndMinimumHeight() {
        var button = Controls.button(NAME, "go").style(ButtonPart.BODY,
                (s, st) -> s.margin(4).width(100).minHeight(40));
        assertEquals(new Rect(4, 4, 100, 40), commands(draw(button), DrawCommand.Hit.class).getFirst().rect());

        var custom = button.layout(parts -> parts.get(ButtonPart.LABEL))
                .render(ButtonPart.LABEL, ctx -> Node.align(Node.Alignment.START,
                        Node.Alignment.CENTER, Node.space(8, 10)));
        var frame = Node.box(Style.builder().minHeight(60).padding(5).build(), custom);
        assertEquals(new Rect(5, 5, SCOPE.width() - 10, 50),
                commands(draw(frame), DrawCommand.Hit.class).getFirst().rect());
    }

    private static final List<Text> SHORT = List.of(Text.plain("A"), Text.plain("B"), Text.plain("C"));

    @Test void verticalTabsKeepTheirActions() {
        var tabs = Controls.tabs(SHORT, 1, i -> i).items((scope, items) -> Node.column(7, items));
        var result = draw(tabs);
        var boxes = commands(result, DrawCommand.Box.class);
        var hits = commands(result, DrawCommand.Hit.class);
        assertEquals(List.of(0, 2), result.actions());
        assertEquals(boxes.getFirst().rect(), hits.getFirst().rect());
        assertEquals(boxes.getLast().rect(), hits.getLast().rect());
        assertEquals(2 * (boxes.getFirst().rect().height() + 7), hits.getLast().rect().y());
        assertTrue(draw(Controls.tabs(SHORT, 1, null).items((s, items) -> Node.column(7, items))).actions().isEmpty());
    }

    @Test void horizontalRadioKeepsItsActions() {
        var result = draw(Controls.radio(SHORT, 1, i -> i).items((scope, items) ->
                Node.row(6, items.stream().map(Node::fill).toList())));
        var hits = commands(result, DrawCommand.Hit.class);
        assertEquals(List.of(0, 2), result.actions());
        assertEquals(0, hits.getFirst().rect().x());
        assertEquals(2 * ((SCOPE.width() - 12) / 3 + 6), hits.getLast().rect().x());
        assertTrue(commands(result, DrawCommand.Box.class).stream().anyMatch(b -> b.rect().equals(hits.getLast().rect())));
        assertTrue(draw(Controls.radio(SHORT, 1, null).items((s, items) -> Node.grid(3, 6, items))).actions().isEmpty());
    }

    @Test void quantitySegmentsUseTheActualCellWidth() {
        var result = draw(Controls.quantityBar(NAME, 2, 1, 3, i -> i).items((s, items) -> Node.grid(3, 7, items)));
        var tracks = commands(result, DrawCommand.Box.class).stream().map(DrawCommand.Box::rect)
                .filter(r -> r.height() <= 4).toList();
        var hits = commands(result, DrawCommand.Hit.class);
        assertEquals(List.of(1, 3), result.actions());
        assertEquals(3, tracks.size());
        assertEquals(tracks.get(0).width() + 7, tracks.get(1).x());
        assertEquals(SCOPE.width(), tracks.getLast().x() + tracks.getLast().width());
        assertEquals(tracks.getLast().x(), hits.getLast().rect().x());
        assertEquals(tracks.getLast().width(), hits.getLast().rect().width());
        assertTrue(draw(Controls.quantityBar(NAME, 2, 1, 3, null)
                .items((s, items) -> Node.grid(3, 7, items))).actions().isEmpty());
    }

    @Test void smallCustomPartsBypassDefaultPreflight() {
        var narrow = BuildScope.of(Theme.LIGHT, 8, Locale.ENGLISH, SCOPE.measure(), SCOPE.resolve());
        var pages = Controls.pages(2, 3, i -> i);
        assertThrows(IllegalArgumentException.class, () -> pages.build(narrow));
        assertEquals(List.of(3), draw(pages.layout(p -> p.get(PagePart.NEXT))
                .render(PagePart.NEXT, ctx -> Node.box(Style.builder().fill(42).build(), Node.space(6, 6))), narrow).actions());
        assertTrue(assertThrows(IllegalArgumentException.class, () -> pages.items((s, nodes) -> Node.row(1, nodes)))
                .getMessage().contains("pages"));
    }

    @Test void customComponentsCanExposeRepeatedItems() {
        var component = PartComponent.<String, ButtonPart, ControlState>builder("actions").repeated()
                .packed((scope, parts) -> {
                    List<Node<String>> buttons = List.of(Controls.button(NAME, "first"), Controls.button(NAME, "second"));
                    return parts.arrangeItems(scope, true, buttons, () -> Node.column(1, buttons));
                }).plain(scope -> Controls.button(NAME, "plain")).build();
        assertEquals(List.of("first", "second"), draw(component).actions());
        var reordered = component.items((scope, items) -> Node.column(4, items.reversed()));
        assertEquals(List.of("second", "first"), draw(reordered).actions());
        assertEquals(List.of("plain"), draw(reordered.buildPlain(SCOPE)).actions());
    }

    @Test void defaultDrawingsMatchAll36Snapshots() throws Exception {
        assumeFalse(OlderMockBukkit.inUse(), "Its Adventure prints a text in another form");
        try (var input = getClass().getResourceAsStream("/control-drawings.txt")) {
            var expected = new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).lines().toList();
            assertEquals(36, expected.size());
            int index = 0;
            for (boolean enabled : List.of(true, false)) {
                var list = new java.util.ArrayList<>(controls(enabled));
                list.add(Controls.button(NAME, enabled ? "go" : null));
                list.add(Controls.button(NAME, enabled ? "go" : null, com.ultikits.ultitools.ui.Tone.PRIMARY));
                for (var control : list) {
                    assertEquals(expected.get(index++), draw(control).toString());
                    assertEquals(expected.get(index++), draw(control.buildPlain(SCOPE)).toString());
                }
            }
        }
    }

    @Test void identityStylesPreserveDrawings() {
        var theme = Theme.LIGHT.toBuilder()
                .style(ButtonPart.BODY, (s, st) -> s).style(CheckboxPart.MARK, (s, st) -> s)
                .style(TabPart.LABEL, (s, st) -> s).style(RadioPart.MARK, (s, st) -> s)
                .style(TogglePart.TRACK, (s, st) -> s).style(PagePart.NEXT, (s, st) -> s)
                .style(StepperPart.VALUE, (s, st) -> s).style(QuantityPart.TRACK, (s, st) -> s).build();
        var local = BuildScope.of(theme, SCOPE.width(), SCOPE.locale(), SCOPE.measure(), SCOPE.resolve());
        var list = new java.util.ArrayList<>(controls(true));
        list.add(Controls.button(NAME, "go"));
        list.add(Controls.button(NAME, "go", com.ultikits.ultitools.ui.Tone.PRIMARY));
        var style = Style.builder().fontSize(FontSize.TITLE).bold(true).build();
        for (var c : list) {
            assertEquals(draw(c), draw(c, local));
            assertEquals(draw(Node.box(style, c)), draw(Node.box(style, c), local));
        }
    }

    @Test void coloredMarksStayCompact() {
        var check = Controls.checkbox(NAME, false, b -> b);
        var colored = check.style(CheckboxPart.MARK, (s, st) -> s.textColor(1));
        assertEquals(commands(draw(Node.row(4, check, check)), DrawCommand.Hit.class),
                commands(draw(Node.row(4, colored, colored)), DrawCommand.Hit.class));
    }

    @Test void styledChoicesUseNaturalWidth() {
        var check = Controls.checkbox(NAME, false, b -> b);
        var radio = Controls.radio(List.of(NAME), -1, i -> i);
        int width = (4 + SCOPE.plain(NAME).length()) * 6;
        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> draw(check.style(CheckboxPart.MARK, (s, st) -> s.bold(true)))),
                () -> assertPair(check.style(CheckboxPart.LABEL, (s, st) -> s.bold(true)), width),
                () -> assertPair(check.style(CheckboxPart.LABEL, (s, st) -> s.padding(2)), width + 4),
                () -> assertThrows(IllegalArgumentException.class, () -> draw(radio.style(RadioPart.MARK, (s, st) -> s.fontSize(FontSize.SMALL)))),
                () -> assertPair(radio.style(RadioPart.LABEL, (s, st) -> s.bold(true)), width + 6),
                () -> assertPair(radio.style(RadioPart.MARK, (s, st) -> s.padding(2)), width + 10),
                () -> assertPair(check.render(CheckboxPart.MARK, ctx -> Node.space(10, 8)), width - 14),
                () -> assertPair(radio.render(RadioPart.LABEL, ctx -> Node.space(20, 8)), 50));
    }

    private static <A> void assertPair(Node<A> control, int width) {
        var hits = commands(draw(Node.row(4, control, control)), DrawCommand.Hit.class);
        assertEquals(List.of(width, width), hits.stream().map(hit -> hit.rect().width()).toList());
        assertEquals(width + 4, hits.getLast().rect().x());
    }

    @Test void styledChoicesEllipsizeOnlyTheCaptionAndKeepItsHint() {
        var title = ITEMS.getLast();
        for (var control : List.of(Controls.checkbox(title, false, b -> 1)
                        .style(CheckboxPart.MARK, (s, st) -> s.textColor(1)),
                Controls.radio(List.of(title), -1, i -> i).style(RadioPart.LABEL, (s, st) -> s.padding(2)))) {
            var drawing = draw(control);
            var lines = commands(drawing, DrawCommand.Line.class);
            assertEquals(1, lines.size());
            assertTrue(content(lines.getLast()).endsWith("…"));
            assertEquals(SCOPE.plain(title), SCOPE.plain(commands(drawing, DrawCommand.Hit.class).getFirst().hint()));
        }
    }

    @Test void minimumRadioWidthStillFitsAnEllipsis() {
        var drawing = draw(Controls.radio(List.of(NAME), -1, i -> i), width(32));
        assertEquals("…", content(commands(drawing, DrawCommand.Line.class).getLast()));
        assertEquals(SCOPE.plain(NAME), SCOPE.plain(commands(drawing, DrawCommand.Hit.class).getFirst().hint()));
    }

    @Test void disabledItemsAndHints() {
        var button = Controls.<String>button(NAME, null).render(ButtonPart.BODY,
                ctx -> Tooltip.of(NAME, NAME, ctx.content()));
        assertEquals(NAME, commands(draw(button), DrawCommand.Hit.class).getFirst().hint());
        var tabs = Controls.<String>tabs(SHORT, 0, null).items((s, list) -> Controls.button(NAME, "extra"));
        assertTrue(draw(tabs).actions().isEmpty());
    }

    @Test void pathsIdentifyControlsAndParts() {
        var tabs = Controls.tabs(SHORT, 2, i -> i).style(TabPart.BODY, (s, st) -> s.width(SCOPE.width()))
                .items((s, nodes) -> Node.row(6, nodes));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> draw(tabs)).getMessage().contains("tabs.BODY"));
        var toggle = Controls.toggle(NAME, true, b -> b);
        for (var broken : List.of(toggle.style(TogglePart.TRACK, (s, st) -> s.minWidth(30)),
                toggle.style(TogglePart.TRACK, (s, st) -> null), toggle.render(TogglePart.TRACK, ctx -> null))) {
            assertTrue(assertThrows(IllegalArgumentException.class, () -> draw(broken)).getMessage().contains("toggle.TRACK"));
        }
    }

    @Test void stateAndBodySurviveRearrangement() {
        for (boolean enabled : List.of(false, true)) {
            var radio = Controls.<Integer>radio(SHORT, 1, enabled ? i -> i : null)
                    .style(RadioPart.BODY, (s, st) -> s.fill(42))
                    .layout(ctx -> {
                        assertEquals(enabled, ctx.state().enabled());
                        assertEquals(enabled && !ctx.state().selected(), ctx.state().clickable());
                        assertEquals(SCOPE.width(), ctx.scope().width());
                        return ctx.wrapBody(Node.row(2, ctx.get(RadioPart.LABEL), ctx.get(RadioPart.MARK)));
                    });
            var result = draw(radio);
            assertEquals(enabled ? List.of(0, 2) : List.of(), result.actions());
            assertEquals(3, commands(result, DrawCommand.Box.class).stream().filter(b -> Integer.valueOf(42).equals(b.fill())).count());
        }
        var pages = Controls.pages(2, 3, i -> i);
        assertTrue(assertThrows(IllegalArgumentException.class, () -> draw(pages.layout(ctx -> null)))
                .getMessage().contains("pages.layout"));
        var bad = pages.style(PagePart.PREVIOUS, (s, st) -> s.width(SCOPE.width()))
                .layout(ctx -> Node.row(1, ctx.get(PagePart.PREVIOUS), ctx.get(PagePart.NEXT)));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> draw(bad)).getMessage().contains("pages.PREVIOUS"));
    }

    @Test void largeQuantitiesKeepTargetIdentityInBothViews() {
        var price = Text.plain("5 coins each");
        var bar = Controls.quantityBar(NAME, 2, 1, 64, i -> i).key("seat-a").hint(price);
        for (var node : List.of(bar, bar.buildPlain(SCOPE))) {
            var result = draw(node);
            assertEquals(List.of(1,3), result.actions());
            var hits = commands(result, DrawCommand.Hit.class);
            assertEquals(List.of("seat-a.DECREASE","seat-a.INCREASE"), hits.stream().map(DrawCommand.Hit::key).toList());
            assertEquals(List.of(price,price), hits.stream().map(DrawCommand.Hit::hint).toList());
        }
    }

    @Test void largeQuantitiesKeepLabelEdits() {
        var bar = Controls.quantityBar(NAME, 2, 1, 64, i -> i)
                .style(QuantityPart.LABEL, (b,s) -> b.textColor(123));
        assertEquals(123,commands(draw(bar),DrawCommand.Line.class).getFirst().runs().getFirst().color());
        assertEquals("Seats",content(commands(draw(bar.render(QuantityPart.LABEL, c -> Node.text(Text.plain("Seats")))),
                DrawCommand.Line.class).getFirst()));
    }

    @Test void compactPartsFitOversizedWidthsInsideTheirLocalSlots() {
        var steps = StepBar.of(java.util.Collections.nCopies(4, Text.plain("A")), 0)
                .style(StepBarPart.STEP,(b,s) -> b.width(60).padding(1))
                .style(StepBarPart.LABEL,(b,s) -> b.width(60).textColor(123));
        var bars = BarChart.of(List.of(BarChart.Bar.of(Text.plain("A"), 1000)))
                .style(BarChartPart.LABEL,(b,s) -> b.width(60).margin(1).textColor(123))
                .style(BarChartPart.VALUE,(b,s) -> b.width(60));
        var lines = Chart.line(List.of(Chart.Entry.of(Text.plain("A"),1,1)))
                .style(ChartPart.LEGEND,(b,s) -> b.width(60).padding(1))
                .style(ChartPart.LABEL,(b,s) -> b.width(60).textColor(123));
        var quantity = Controls.quantityBar(NAME, 2, 1, 64, i -> i).key("seat")
                .style(QuantityPart.LABEL,(b,s) -> b.width(500).textColor(123));
        assertAll(() -> assertCompactColor(steps), () -> assertCompactColor(bars),
                () -> assertCompactColor(lines), () -> {
                    var result = draw(quantity);
                    assertEquals(123, commands(result,DrawCommand.Line.class).getFirst().runs().getFirst().color());
                    assertEquals(List.of("seat.DECREASE","seat.INCREASE"),
                            commands(result,DrawCommand.Hit.class).stream().map(DrawCommand.Hit::key).toList());
                });
    }

    @Test void narrowStepListKeepsLabelStyle() {
        var steps = StepBar.of(java.util.Collections.nCopies(4, Text.plain("A")), 0)
                .style(StepBarPart.LABEL,(b,s) -> b.textColor(123));
        assertCompactColor(steps);
    }

    @Test void narrowBarListKeepsLabelStyle() {
        var bars = BarChart.of(List.of(BarChart.Bar.of(Text.plain("A"), 1000)))
                .style(BarChartPart.LABEL,(b,s) -> b.textColor(123));
        assertCompactColor(bars);
        var value = bars.render(BarChartPart.VALUE, c -> Node.text(Text.plain("B")));
        var scope = BuildScope.of(Theme.DARK, 30, SCOPE.locale(), SCOPE.measure(), SCOPE.resolve());
        assertEquals(List.of("A","B"),commands(draw(value,scope),DrawCommand.Line.class).stream()
                .map(ControlsTest::content).toList());
    }

    private static void assertCompactColor(Node<?> node) {
        var scope = BuildScope.of(Theme.DARK, 30, SCOPE.locale(), SCOPE.measure(), SCOPE.resolve());
        var result = Drawing.record(node,scope,180);
        assertTrue(commands(result,DrawCommand.Line.class).stream().flatMap(l -> l.runs().stream())
                .anyMatch(r -> r.color() == 123 && r.text().contains("A")));
    }

    @Test void wrappedTabsAndCompactLinesKeepTheirEdits() {
        var hint = Text.plain("Pick");
        var tabs = Controls.tabs(java.util.Collections.nCopies(16,Text.plain("A")), -1, i -> i)
                .key("tab").hint(hint).style(TabPart.LABEL,(b,s) -> b.textColor(123));
        assertTrue(commands(draw(tabs),DrawCommand.Line.class).stream().flatMap(l -> l.runs().stream())
                .anyMatch(r -> r.color() == 123));
        var hits = commands(draw(tabs),DrawCommand.Hit.class);
        assertEquals(16,hits.size());
        for (int i = 0; i < hits.size(); i++) {
            assertEquals("tab." + i,hits.get(i).key());
            assertEquals(hint,hits.get(i).hint());
        }
        assertCompactColor(Chart.line(List.of(Chart.Entry.of(Text.plain("A"),1,1)))
                .style(ChartPart.LABEL,(b,s) -> b.textColor(123)));
    }
}
