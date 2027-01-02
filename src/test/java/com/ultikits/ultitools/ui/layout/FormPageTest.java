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
    private final BuildScope scope = BuildScope.of(Theme.DARK, 288, Locale.CHINESE,
            (runs, ignored) -> runs.stream().mapToInt(r -> r.text().length() * 6).sum(),
            t -> ((Text.Literal) t).component());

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

    @Test void fourSingleLineFieldsUseTheScrollingCanvas() {
        var multi = TextInput.builder("multi", title).maxLength(1).maxLines(2).build();
        var bad = Form.builder(title).input(multi).build();
        assertEquals(79,draw(FormPage.of(bad,r -> r).appearance(Layout.Appearance.FULL).build()).height());
        var fields = Form.builder(title);
        for (int i = 1; i <= 3; i++) fields.input(TextInput.builder("f" + i, title).build());
        assertEquals(147, draw(FormPage.of(fields.build(), r -> r).build()).height());
        assertEquals(147, draw(FormPage.of(fields.build(), r -> r).appearance(Layout.Appearance.FULL).build()).height());
        fields.input(TextInput.builder("f4", title).build());
        for (var appearance : Layout.Appearance.values()) {
            var four = FormPage.of(fields.build(), r -> r).appearance(appearance);
            assertEquals(190,draw(four.build()).height());
        }
    }

    @Test void panelUsesActualMultilineHeights() {
        var shortBox = TextInput.builder("memo", title).maxLines(3).build();
        var longBox = TextInput.builder("post", title).maxLines(4).build();
        var fields = Form.builder(title).input(shortBox).input(longBox);
        var rows = controls(draw(FormPage.of(fields.build(), r -> r).build()));
        assertEquals(List.of(46, 107), rows.stream().map(c -> c.rect().y()).toList());
        assertEquals(List.of(51, 69), rows.stream().map(c -> c.rect().height()).toList());
        assertEquals(219,draw(FormPage.of(fields.input(note).build(), r -> r).build()).height());
    }

    @Test void sixTallFieldsAndValidationFitButOrdinaryPagesStayShort() {
        var fields = Form.builder(title).status(title).summary(title);
        for (int i=0; i<6; i++) {
            var field = TextInput.builder("post"+i,title).maxLines(6).build();
            fields.input(field);
            if (i==0) fields.required(field,title);
        }
        var page = FormPage.of(fields.build(),r -> 1).build();
        assertEquals(519,draw(page).height());
        var overflow = fields.input(note).build();
        var failure = assertThrows(IllegalArgumentException.class,() -> draw(FormPage.of(overflow,r -> 1).build()));
        assertTrue(failure.getMessage().contains("562 pixels"),failure.getMessage());
        assertTrue(failure.getMessage().contains("540"),failure.getMessage());
        assertThrows(IllegalArgumentException.class,() -> draw(Layout.builder(title).noTitle().root(Node.space(1,163)).build()));
    }

    @Test void centeredHeaderUsesTheFormWidth() {
        var style = Style.builder().textAlign(Node.Alignment.CENTER).build();
        var header = Node.box(style, Node.<String>text(title));
        var page = FormPage.of(form, r -> "save").appearance(Layout.Appearance.FULL).noTitle().header(header, 11).build();
        var line = draw(page).commands().stream().filter(DrawCommand.Line.class::isInstance)
                .map(DrawCommand.Line.class::cast).findFirst().orElseThrow();
        assertEquals(129, line.x());
    }

    @Test void alignedRowsAndRetry() {
        var choice = ChoiceInput.of("color", title, List.of(ChoiceOption.of(1, title), ChoiceOption.of(2, title)));
        var mixed = Form.builder(title).input(note).input(qty).input(choice).build();
        var page = FormPage.of(mixed, r -> 1).appearance(Layout.Appearance.FULL)
                .header(Node.text(title), 11).build();
        var rows = controls(draw(page));
        assertEquals(List.of(37, 80, 110), rows.stream().map(c -> c.rect().y()).toList());
        for (var row : rows) {
            assertEquals(row.input() == note ? 33 : 20, row.rect().height());
            assertEquals(288, row.rect().x() * 2 + row.rect().width());
        }
        var root = (FormPage<String>) FormPage.of(form, r -> "save").build().root();
        var retry = draw(Layout.<String>builder(title).root(root.withError(title)).build());
        assertTrue(retry.commands().stream().anyMatch(c -> c instanceof DrawCommand.Line l
                && l.y() == 14 && !l.runs().isEmpty()
                && l.runs().stream().allMatch(run -> run.color() == Theme.LIGHT.danger())));
        assertEquals(46, controls(retry).getFirst().rect().y());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"status","empty","wrapped","error","icon","header","untitled","overflow"})
    void retryKeepsFieldAndButtonPositions(String variant) {
        var fields = Form.builder(title).summary(Text.plain("Summary")).addBody(Text.plain("Body"))
                .input(note).input(qty).required(note,title);
        if (!variant.equals("empty")) fields.status(Text.plain(variant.equals("wrapped") ? "R".repeat(60) : "Ready"));
        if (variant.equals("icon")) fields.icon(UiIcon.head(new UUID(0,1)));
        var builder = FormPage.of(fields.build(), r -> "save").below("extra", Controls.button(title,"extra"));
        if (variant.equals("header")) builder.header(Node.text(Text.plain("Header")),12);
        if (variant.equals("untitled")) builder.noTitle();
        var page = builder.build();
        var root = (FormPage<String>)page.root();
        var message = switch (variant) {
            case "error" -> "E".repeat(60);
            case "overflow" -> "E".repeat(150);
            default -> "Required";
        };
        var before = draw(page);
        var after = draw(page.toBuilder().root(root.withError(Text.plain(message))).build());
        // Native Submit and the extra row start after the last input at fixed offsets.
        assertEquals(controls(before), controls(after));
        assertEquals(before.height(), after.height());
        var lines = after.commands().stream().filter(DrawCommand.Line.class::isInstance)
                .map(DrawCommand.Line.class::cast).toList();
        var errors = lines.stream().filter(l -> l.runs().getFirst().color() == Theme.LIGHT.danger()).toList();
        assertEquals(message.length() > 48 ? 2 : 1, errors.size());
        var text = lines.stream().map(l -> l.runs().getFirst().text()).toList();
        assertFalse(text.contains("Ready"));
        assertTrue(errors.getLast().y() < lines.get(text.indexOf("Summary")).y());
        assertTrue(text.indexOf("Summary") < text.indexOf("Body"));
        if (variant.equals("header")) assertEquals(List.of("Summary","Header","Body"),text.subList(text.size()-3,text.size()));
        if (variant.equals("overflow")) assertTrue(errors.getLast().runs().getLast().text().endsWith("…"));
    }

    private static List<DrawCommand.NativeControl> controls(Drawing<?> drawing) {
        return drawing.commands().stream().filter(DrawCommand.NativeControl.class::isInstance)
                .map(DrawCommand.NativeControl.class::cast).toList();
    }

    private Drawing<?> draw(Layout<?> page) {
        var drawing = Drawing.layout(page, scope.locale(), scope.measure(), scope.resolve());
        ((FormPage<?>) page.root()).checkDrawing(drawing);
        for (var command : drawing.commands()) {
            Rect r = switch (command) {
                case DrawCommand.NativeControl c -> c.rect();
                case DrawCommand.Icon i -> new Rect(i.x(),i.y(),i.size(),i.size());
                case DrawCommand.Box b -> b.rect();
                case DrawCommand.Hit hit -> hit.rect();
                case DrawCommand.Line l -> new Rect(l.x(), l.y(), scope.measure().width(l.runs(), l.size()),
                        l.size().pixels());
                default -> throw new AssertionError(command);
            };
            assertTrue(r.x() >= 0 && r.y() >= 0 && r.x() + r.width() <= Layout.contentWidth()
                    && r.y() + r.height() <= drawing.height() && drawing.height() <= FormPage.CANVAS_HEIGHT, r::toString);
        }
        return drawing;
    }

    @Test void formMetadataPrecedesTheNativeFields() {
        var info = Form.builder(title).status(title).summary(title).addBody(title).input(note).build();
        var page = FormPage.of(info,r -> 1).header(Node.text(title),10).build();
        assertEquals(5, draw(page).commands().stream().filter(DrawCommand.Line.class::isInstance).count());
    }

    @Test void buttonsInheritThemeBeforePageOverrides() {
        var theme = Theme.LIGHT.toBuilder().style(ButtonPart.BODY,(s,ignored) -> s.fill(123).height(22)).build();
        var page = FormPage.of(form,r -> 1).theme(theme).build();
        assertEquals(123,page.parts().style(theme,LayoutPart.LEAVE,page.partState()).fill());
        var root = (FormPage<Integer>)page.root();
        assertNotNull(root.face(BuildScope.of(theme,108,scope.locale(),scope.measure(),scope.resolve()),-1,FormPart.SUBMIT,-1,Node.text(title)));
    }

    @Test void navigationRequiresConsent() {
        var builder = FormPage.of(form, r -> "save").header(Node.target(title, "back", Node.text(title)), 20);
        assertDoesNotThrow(builder::build);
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
        assertDoesNotThrow(() -> FormPage.of(form, r -> "save")
                .header(Node.column(0, Node.target(title, "link", Node.text(title))), 24).build());
    }

    @Test void narrowCanvasAndLongLabel() {
        var longName = TextInput.builder("long_name", Text.plain("Name".repeat(100))).build();
        var page = FormPage.of(Form.builder(title).input(longName).input(note).build(),
                r -> r.get(longName)).build();
        assertTrue(draw(page).commands().stream().noneMatch(DrawCommand.Hit.class::isInstance));
        var root = (FormPage<String>) page.root();
        assertThrows(IllegalArgumentException.class, () -> root.build(BuildScope.of(
                Theme.LIGHT, 80, Locale.ENGLISH, scope.measure(), scope.resolve())));
    }

    @Test void toggleKeepsThePlainLabelAndMovesFollowingRowsByThirtyPixels() {
        for (String name : List.of("配送通知".repeat(32), "Delivery notifications ".repeat(32))) {
            var label = Text.plain(name);
            var toggle = ToggleInput.of("notify", label, name.startsWith("配"));
            var mixed = Form.builder(title).input(toggle).input(note).build();
            var page = FormPage.of(mixed, r -> r.get(toggle)).appearance(Layout.Appearance.FULL).build();
            var root = (FormPage<Boolean>) page.root();
            var drawing = draw(page);
            assertTrue(drawing.commands().stream().noneMatch(DrawCommand.Hit.class::isInstance));
            var rows = controls(drawing);
            assertSame(toggle, rows.getFirst().input());
            assertEquals(new Rect(5, 28, 278, 20), rows.getFirst().rect());
            assertEquals(58, rows.getLast().rect().y());
            assertEquals(91, drawing.height());
            assertSame(label, root.form().inputs().getFirst().label());
            assertEquals(!toggle.initial(), root.submit(FormResponse.of(mixed, Map.of(toggle, !toggle.initial(), note, "x"))));
        }
    }

    @Test void fourTogglesFitInEitherAppearance() {
        var fields = Form.builder(title);
        for (int i = 1; i <= 5; i++) fields.input(ToggleInput.of("t" + i, title, false));
        for (var mode : Layout.Appearance.values())
            assertDoesNotThrow(() -> FormPage.of(fields.build(),r -> r).appearance(mode).build());
        var four = Form.builder(title);
        for (int i=0; i<4; i++) four.input(ToggleInput.of("b"+i,title,false));
        var panel = draw(FormPage.of(four.build(), r -> r).build());
        assertTrue(controls(panel).stream().allMatch(c -> c.rect().width()==278 && c.rect().height()==20));
        assertEquals(List.of(28, 58, 88, 118), controls(panel).stream().map(c -> c.rect().y()).toList());
    }
    @Test void controlStylesAreFrozenAndSurviveRetries() {
        var builder = FormPage.of(form, r -> r.get(note))
                .style(note,FormPart.INPUT,(s,ignored) -> s.fill(0xddeeff).border(0x112233).radius(6))
                .style(qty,FormPart.TRACK,(s,ignored) -> s.fill(0x334455))
                .style(FormPart.INPUT,(s,ignored) -> s.textColor(0x132238))
                .style(FormPart.THUMB,(s,ignored) -> s.fill(0x004236));
        var page = (FormPage<String>) builder.build().root();
        builder.style(note,FormPart.INPUT,(s,ignored) -> s.radius(1));
        assertEquals(6, page.withError(title).radius(0));
        assertEquals(0x334455, page.track(1, 0));
        assertEquals(1, page.band(Theme.DARK));
        assertThrows(IllegalArgumentException.class, () -> builder.style(note,FormPart.INPUT,(s,ignored) -> s.textColor(0xffffff)).build());
        assertThrows(IllegalArgumentException.class, () -> builder.style(note,FormPart.INPUT,(s,ignored) -> s.radius(-1)).build());
        assertThrows(IllegalArgumentException.class, () -> builder.style(TextInput.builder("x",title).build(),FormPart.INPUT,(s,ignored) -> s));
    }
}
