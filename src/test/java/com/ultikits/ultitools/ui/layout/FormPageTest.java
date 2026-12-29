package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FormPageTest {
    private final Text title = Text.plain("Order");
    private final TextInput note = TextInput.builder("note", Text.plain("留言")).build();
    private final SliderInput qty = SliderInput.builder("qty", title, 1, 40).step(1).build();
    private final Form form = Form.builder(title).input(note).input(qty).required(note, title).build();
    private final BuildScope scope = new BuildScope(Theme.DARK, 288, Locale.CHINESE,
            (s, f, b) -> s.length() * 6, t -> "留言");

    @Test void plainFormRetainsRulesFieldsAndMapping() {
        var count = new AtomicInteger();
        var page = (FormPage<String>) FormPage.of(form, r -> {
            count.incrementAndGet();
            return r.get(note) + r.get(qty);
        }).build().root();
        assertSame(form, page.form());
        assertSame(title, page.form().firstError(FormResponse.of(form, Map.of(note, "", qty, 3d))));
        assertEquals(0, count.get());
        var valid = FormResponse.of(form, Map.of(note, "hello", qty, 3d));
        assertNull(page.form().firstError(valid));
        var received = new ArrayList<String>();
        page.plain((original, submit) -> {
            assertSame(form, original);
            submit.accept(valid);
        }, received::add);
        assertEquals(List.of("hello3.0"), received);
        assertEquals(1, count.get());
        assertInstanceOf(Node.Flow.class, page.buildPlain(scope));
    }

    @Test void rejectsUnstableHeightsAndNamesOverflowingField() {
        var multi = TextInput.builder("multi", title).maxLines(2).build();
        var bad = Form.builder(title).input(multi).build();
        assertTrue(assertThrows(IllegalArgumentException.class,
                () -> FormPage.of(bad, r -> r).build()).getMessage().contains(multi.key()));
        var fields = Form.builder(title);
        for (int i = 1; i <= 4; i++) fields.input(TextInput.builder("f" + i, title).build());
        var panel = draw(FormPage.of(fields.build(), r -> r).build());
        assertEquals(138, panel.height());
        assertEquals(4, controls(panel).size());
        fields.input(TextInput.builder("f5", title).build());
        var five = FormPage.of(fields.build(), r -> r);
        assertThrows(IllegalArgumentException.class, five::build);
        var full = draw(five.appearance(Layout.Appearance.FULL).build());
        assertEquals(159, full.height());
        assertEquals(5, controls(full).size());
        assertThrows(IllegalArgumentException.class, () -> five.header(Node.text(title), 28).build());
        var six = fields.input(note).build();
        assertTrue(assertThrows(IllegalArgumentException.class, () -> FormPage.of(six, r -> r).appearance(Layout.Appearance.FULL).build())
                .getMessage().contains("note"));
    }

    @Test void alignedRowsAndRetry() {
        var choice = ChoiceInput.of("color", title, List.of(ChoiceOption.of(1, title), ChoiceOption.of(2, title)));
        var mixed = Form.builder(title).input(note).input(qty).input(choice).build();
        var page = FormPage.of(mixed, r -> 1).appearance(Layout.Appearance.FULL)
                .header(Node.text(title), 11).build();
        var rows = controls(draw(page));
        assertEquals(List.of(28, 58, 88), rows.stream().map(c -> c.rect().y()).toList());
        for (var row : rows) {
            assertEquals(20, row.rect().height());
            assertEquals(288, row.rect().x() * 2 + row.rect().width());
        }
        var root = (FormPage<String>) FormPage.of(form, r -> "save").build().root();
        var retry = draw(Layout.<String>builder(title).root(root.withError(title)).build());
        assertTrue(retry.commands().stream().anyMatch(c -> c instanceof DrawCommand.Line l
                && l.color() == Theme.LIGHT.danger() && l.y() == 18));
        assertEquals(37, controls(retry).getFirst().rect().y());
    }

    private static List<DrawCommand.NativeControl> controls(Drawing<?> drawing) {
        return drawing.commands().stream().filter(DrawCommand.NativeControl.class::isInstance)
                .map(DrawCommand.NativeControl.class::cast).toList();
    }

    private Drawing<?> draw(Layout<?> page) {
        var drawing = Drawing.layout(page, scope.locale(), scope.measure(),
                t -> ((net.kyori.adventure.text.TextComponent) ((Text.Literal) t).component()).content());
        ((FormPage<?>) page.root()).checkDrawing(drawing);
        for (var command : drawing.commands()) {
            Rect r = switch (command) {
                case DrawCommand.NativeControl c -> c.rect();
                case DrawCommand.Box b -> b.rect();
                case DrawCommand.Hit hit -> hit.rect();
                case DrawCommand.Line l -> new Rect(l.x(), l.y(), scope.measure().width(l.text(), l.size(), l.bold()),
                        l.size().pixels());
                default -> throw new AssertionError(command);
            };
            assertTrue(r.x() >= 0 && r.y() >= 0 && r.x() + r.width() <= Layout.CONTENT_WIDTH
                    && r.y() + r.height() <= drawing.height() && drawing.height() <= Layout.CONTENT_HEIGHT, r::toString);
        }
        return drawing;
    }

    @Test void navigationRequiresConsent() {
        var builder = FormPage.of(form, r -> "save").header(Node.button(title, "back"), 20);
        assertThrows(IllegalArgumentException.class, builder::build);
        assertDoesNotThrow(() -> builder.allowDiscardOnNavigation().build());
    }

    @Test void expandedHeaderAndNativeFieldIdentity() {
        var root = (FormPage<String>) FormPage.of(form, r -> "save").build().root();
        var first = new DrawCommand.NativeControl(note, new Rect(72, 19, 144, 20));
        var second = new DrawCommand.NativeControl(qty, new Rect(5, 49, 278, 20));
        root.checkDrawing(new Drawing<>(List.of(first, second), List.of(), 69));
        assertThrows(IllegalArgumentException.class,
                () -> root.checkDrawing(new Drawing<>(List.of(first, second), List.of("link"), 69)));
        assertThrows(IllegalArgumentException.class,
                () -> root.checkDrawing(new Drawing<>(List.of(second, first), List.of(), 69)));
        assertThrows(IllegalArgumentException.class,
                () -> root.checkDrawing(new Drawing<>(List.of(first), List.of(), 69)));
        assertThrows(IllegalArgumentException.class, () -> FormPage.of(form, r -> "save")
                .header(Node.column(0, Node.button(title, "link")), 24).build());
    }

    @Test void narrowCanvasAndLongLabel() {
        var longName = TextInput.builder("long_name", Text.plain("Name".repeat(100))).build();
        var page = FormPage.of(Form.builder(title).input(longName).input(note).build(),
                r -> r.get(longName)).build();
        assertCaptionHint(draw(page), longName);
        var root = (FormPage<String>) page.root();
        assertThrows(IllegalArgumentException.class, () -> root.build(new BuildScope(
                Theme.LIGHT, 80, Locale.ENGLISH, scope.measure(), scope.resolve())));
    }

    private static void assertCaptionHint(Drawing<?> drawing, FormInput<?> field) {
        var hits = drawing.commands().stream().filter(DrawCommand.Hit.class::isInstance)
                .map(DrawCommand.Hit.class::cast).toList();
        assertEquals(1, hits.size(), "Only the truncated caption needs a hint");
        var hit = hits.getFirst();
        assertSame(field.label(), hit.hint());
        assertNull(hit.actionId());
        assertTrue(drawing.actions().isEmpty());
        var control = controls(drawing).getFirst().rect();
        assertTrue(hit.rect().x() + hit.rect().width() <= control.x());
        assertTrue(drawing.commands().stream().anyMatch(c -> c instanceof DrawCommand.Line line
                && line.text().endsWith("…") && line.x() == hit.rect().x() && line.y() == hit.rect().y()
                && line.size().pixels() == hit.rect().height()));
    }

    @Test void toggleKeepsThePlainLabelAndMovesFollowingRowsByTwentySevenPixels() {
        for (String name : List.of("配送通知".repeat(32), "Delivery notifications ".repeat(32))) {
            var label = Text.plain(name);
            var toggle = ToggleInput.of("notify", label, name.startsWith("配"));
            var mixed = Form.builder(title).input(toggle).input(note).build();
            var page = FormPage.of(mixed, r -> r.get(toggle)).appearance(Layout.Appearance.FULL).build();
            var root = (FormPage<Boolean>) page.root();
            var drawing = draw(page);
            assertCaptionHint(drawing, toggle);
            var text = drawing.commands().stream().filter(DrawCommand.Line.class::isInstance)
                    .map(DrawCommand.Line.class::cast).findFirst().orElseThrow();
            assertTrue(text.text().endsWith("…"));
            assertTrue(text.text().startsWith(name.substring(0, 3)));
            var rows = controls(drawing);
            assertSame(toggle, rows.getFirst().input());
            assertEquals(new Rect(133, 19, 21, 17), rows.getFirst().rect());
            assertTrue(text.x() + text.text().length() * 6 < 133);
            assertEquals(46, rows.getLast().rect().y());
            assertEquals(66, drawing.height());
            assertSame(label, root.form().inputs().getFirst().label());
            assertEquals(!toggle.initial(), root.submit(FormResponse.of(mixed, Map.of(toggle, !toggle.initial(), note, "x"))));
        }
    }

    @Test void fiveTogglesFitAfterTwoBodyLinesButSixDoNot() {
        var fields = Form.builder(title);
        for (int i = 1; i <= 5; i++) fields.input(ToggleInput.of("t" + i, title, false));
        var page = FormPage.of(fields.build(), r -> r).appearance(Layout.Appearance.FULL)
                .header(Node.text(title), 18).build();
        assertEquals(153, draw(page).height());
        var panel = draw(FormPage.of(fields.build(), r -> r).build());
        assertEquals(List.of(28, 55, 82, 109, 136), controls(panel).stream().map(c -> c.rect().y()).toList());
        var exact = draw(FormPage.of(fields.build(), r -> r).header(Node.text(title), 13).build());
        assertEquals(Layout.CONTENT_HEIGHT, exact.height());
        var six = fields.input(ToggleInput.of("six", title, false)).build();
        assertTrue(assertThrows(IllegalArgumentException.class, () -> FormPage.of(six, r -> r).appearance(Layout.Appearance.FULL).build())
                .getMessage().contains("six"));
    }
}
