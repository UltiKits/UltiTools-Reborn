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
        for (var field : List.of(TextInput.builder("multi", title).maxLines(2).build(),
                ToggleInput.of("toggle", title, false))) {
            var bad = Form.builder(title).input(field).build();
            assertTrue(assertThrows(IllegalArgumentException.class,
                    () -> FormPage.of(bad, r -> r).build()).getMessage().contains(field.key()));
        }
        var fields = Form.builder(title);
        for (int i = 1; i <= 5; i++) fields.input(TextInput.builder("f" + i, title).build());
        var five = FormPage.of(fields.build(), r -> r);
        assertDoesNotThrow(() -> five.appearance(Layout.Appearance.FULL).build());
        assertThrows(IllegalArgumentException.class, () -> five.header(Node.text(title), 28).build());
        var six = fields.input(note).build();
        assertTrue(assertThrows(IllegalArgumentException.class, () -> FormPage.of(six, r -> r).build())
                .getMessage().contains("note"));
    }

    @Test void alignedRowsAndRetry() {
        var choice = ChoiceInput.of("color", title, List.of(ChoiceOption.of(1, title), ChoiceOption.of(2, title)));
        var mixed = Form.builder(title).input(note).input(qty).input(choice).build();
        var root = (FormPage<Integer>) FormPage.of(mixed, r -> 1).appearance(Layout.Appearance.FULL)
                .header(Node.text(title), 11).build().root();
        var stack = (Node.Stack<Integer>) root.build(scope);
        var rows = stack.layers().stream().filter(a -> a.child() instanceof Node.NativeControl).toList();
        assertEquals(List.of(28, 58, 88), rows.stream().map(Node.At::y).toList());
        for (var row : rows) {
            var field = (Node.NativeControl<?>) row.child();
            assertEquals(20, field.height());
            assertEquals(288, row.x() * 2 + field.width());
        }
        assertTrue(((Node.Stack<?>) root.withError(title).build(scope)).layers().stream()
                .anyMatch(a -> a.child() instanceof Node.Label<?> l && Objects.equals(l.color(), Theme.DARK.danger())));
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
        root.checkDrawing(new Drawing<>(List.of(first, second), List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> root.checkDrawing(new Drawing<>(List.of(first, second), List.of("link"))));
        assertThrows(IllegalArgumentException.class,
                () -> root.checkDrawing(new Drawing<>(List.of(second, first), List.of())));
        assertThrows(IllegalArgumentException.class,
                () -> root.checkDrawing(new Drawing<>(List.of(first), List.of())));
        assertThrows(IllegalArgumentException.class, () -> FormPage.of(form, r -> "save")
                .header(Node.column(0, Node.button(title, "link")), 24).build());
    }

    @Test void narrowCanvasAndLongLabel() {
        var longName = TextInput.builder("long_name", Text.plain("Name".repeat(100))).build();
        var root = (FormPage<String>) FormPage.of(Form.builder(title).input(longName).build(),
                r -> r.get(longName)).build().root();
        var stack = (Node.Stack<String>) root.build(scope);
        var box = (Node.Box<?>) stack.layers().getFirst().child();
        assertEquals(Node.Overflow.ELLIPSIS, ((Node.Label<?>) box.child()).overflow());
        assertThrows(IllegalArgumentException.class, () -> root.build(new BuildScope(
                Theme.LIGHT, 80, Locale.ENGLISH, scope.measure(), scope.resolve())));
    }
}
