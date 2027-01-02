package com.ultikits.ultitools.ui.dialog.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.*;
import com.ultikits.ultitools.ui.layout.*;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PagePartsTest {
    private final Text title = Text.plain("Page");
    private final TextInput note = TextInput.builder("note",title).build();
    private final Form form = Form.builder(title).input(note).input(ToggleInput.of("toggle",title,false)).build();

    private com.ultikits.ultitools.ui.dialog.panel.PanelLayout.Page compile(Layout<String> layout) {
        var fonts = LayoutFonts.INSTANCE;
        var scope = BuildScope.of(layout.theme(),288,Locale.ENGLISH,fonts,t -> Component.text("Page"));
        var drawing = Drawing.layout(layout,scope.locale(),fonts,scope.resolve());
        int rows = Math.ceilDiv(drawing.height(),9);
        var page = new LayoutRenderer(fonts,LayoutSprites.INSTANCE).compile(layout,drawing,
                LayoutHits.of(drawing,rows,null),scope,Component.text("Leave"),m -> assertTrue(m.startsWith("Icon alignment"),m));
        return page;
    }

    private String render(Layout<String> layout) {
        var page = compile(layout);
        var json = GsonComponentSerializer.gson();
        return json.serialize(page.title()) + json.serialize(page.body())
                + json.serialize(page.actions().getFirst().label())
                + (page.exit()==null ? "" : json.serialize(page.exit().label()));
    }

    @Test void sharedButtonRenderersRunBeforeSpecificPageOverrides() {
        var seen = new java.util.ArrayList<String>();
        var theme = Theme.LIGHT.toBuilder().style(ButtonPart.BODY,(s,ignored) -> s.width(200).height(24))
                .render(ButtonPart.BODY,c -> { seen.add("shared"); return c.content(); }).build();
        var page = FormPage.of(form,r -> "save").theme(theme)
                .render(LayoutPart.LEAVE,c -> { seen.add("leave"); return c.content(); })
                .render(FormPart.SUBMIT,c -> { seen.add("submit"); return c.content(); }).build();
        assertFalse(render(page).isEmpty());
        assertEquals(4,seen.size());
        assertEquals("shared",seen.get(seen.indexOf("submit")-1));
        assertEquals("shared",seen.get(seen.indexOf("leave")-1));
    }

    @Test void formIconsDoNotMoveNativeFields() {
        var icon = UiIcon.head(new java.util.UUID(0,1));
        assertFalse(render(FormPage.of(form,r -> "save").header(Node.icon(icon,8),12).build()).isEmpty());
        assertFalse(render(FormPage.of(form,r -> "save").render(LayoutPart.TITLE,
                c -> Node.row(4,Node.icon(icon,8),c.content())).build()).isEmpty());
    }

    @Test void unchangedStylesPreserveWireOutput() {
        var expected = render(FormPage.of(form,r -> "save").build());
        for (var part : LayoutPart.values()) {
            var page = FormPage.of(form,r -> "save").style(part,(s,ignored) -> s).build();
            assertEquals(expected.length(),render(page).length(),part.name());
            assertEquals(expected,render(page));
        }
        for (var part : java.util.List.of(FormPart.SUBMIT,FormPart.INPUT,FormPart.TOGGLE,FormPart.LABEL))
            assertEquals(expected,render(FormPage.of(form,r -> "save").style(part,(s,ignored) -> s).build()),part.name());
    }

    @Test void plateFillUsesTheSameTilesAsThemeBackground() {
        var a = FormPage.of(form,r -> "save").theme(Theme.LIGHT.toBuilder().background(123).build()).build();
        var b = FormPage.of(form,r -> "save").style(LayoutPart.PLATE,(s,ignored) -> s.fill(123)).build();
        assertEquals(render(a).length(),render(b).length());
        assertEquals(render(a),render(b));
    }

    @Test void blankPlateBudget() {
        var builder = Layout.<String>builder(title).root(Node.space(0,0));
        int base = LayoutRenderer.bytes(compile(builder.build()).body());
        assertEquals(base,LayoutRenderer.bytes(compile(builder.style(LayoutPart.PLATE,(s,ignored) -> s).build()).body()));
        int shadow = LayoutRenderer.bytes(compile(builder.style(LayoutPart.PLATE,(s,ignored) -> s.shadow(true)).build()).body());
        System.out.printf("Blank plate bytes %d, shadow %d%n",base,shadow);
        assertTrue(shadow < 132034);
        assertEquals(0x243651,ControlSkin.valueBackground(Theme.DARK));
        assertEquals(123,ControlSkin.valueBackground(Theme.LIGHT.toBuilder().text(123).build()));
    }

    @Test void everyFormStyleLeavesUnrelatedSlotsAlone() {
        var fields = Form.builder(title).input(note).input(SliderInput.builder("qty",title,1,5).build())
                .input(ToggleInput.of("gift",title,false)).input(ChoiceInput.of("size",title,
                        java.util.List.of(new ChoiceOption<>(1,title,null),new ChoiceOption<>(2,title,null)))).build();
        var original = FormPage.of(fields,r -> "save").build();
        var base = compile(original);
        for (var part : FormPart.values()) {
            assertEquals(render(original),render(FormPage.of(fields,r -> "save").style(part,(s,ignored) -> s).build()),part.name());
            var changed = compile(FormPage.of(fields,r -> "save").style(part,(s,ignored) ->
                    part == FormPart.LABEL ? s.textColor(123) : s.fill(123)).build());
            assertEquals(base.exit(),changed.exit(),part.name());
            assertEquals(base.title(),changed.title(),part.name());
            if (part != FormPart.SUBMIT) assertEquals(base.actions(),changed.actions(),part.name());
            if (part != FormPart.INPUT && part != FormPart.TRACK) assertEquals(base.body(),changed.body(),part.name());
        }
    }

    @Test void panelOutput() throws Exception {
        for (var layout : java.util.List.of(Layout.<String>builder(title).root(Node.text(title)).build(),
                FormPage.of(form,r -> "save").build())) {
            String output = render(layout);
            String expected = layout.root() instanceof FormPage<?>
                    ? "7be4eed64d9573175c662f80a62fdd096f23a5461515be40fca47b4a13d94a31"
                    : "c3654e5a6ebaad62ac4261b63a43fb70d904e293930c4562025b98512dfdc950";
            var digest = java.security.MessageDigest.getInstance("SHA-256");
            assertEquals(expected,java.util.HexFormat.of().formatHex(digest.digest(output.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        }
    }

    @Test void bothAppearancesAllowMultilineAndButtons() {
        var fields = Form.builder(title).input(TextInput.builder("t",title).maxLines(3).build()).build();
        for (var mode : Layout.Appearance.values()) {
            var page = FormPage.of(fields,r -> "save").appearance(mode).below("next",Controls.button(title,"next")).build();
            assertFalse(render(page).isEmpty());
        }
    }

    @Test void slotsChangeBothKindsOfPage() {
        for (var mode : Layout.Appearance.values()) {
            var ordinary = Layout.<String>builder(title).appearance(mode).root(Node.text(title));
            var builder = FormPage.of(form,r -> "save").appearance(mode);
            String before = render(ordinary.build());
            String formBefore = render(builder.build());
            for (var part : LayoutPart.values()) {
                var theme = Theme.LIGHT.toBuilder().style(part,(s,ignored) -> part == LayoutPart.PLATE
                        ? s.fill(0x345678).radius(5).border(0x123456).borderWidth(2).shadow(true)
                        : s.textColor(0x345678)).build();
                assertNotEquals(before,render(ordinary.theme(theme).build()),part.name());
                assertNotEquals(formBefore,render(builder.theme(theme).build()),part.name());
            }
            assertNotEquals(formBefore,render(builder.theme(Theme.LIGHT)
                    .style(FormPart.SUBMIT,(s,ignored) -> s.fill(0x112233)).build()));
            assertNotEquals(before,render(ordinary.theme(Theme.LIGHT).noTitle().build()));
        }
    }

    @Test void aTallStyledFormKeepsItsTwoBodyRows() {
        var memo = TextInput.builder("memo",title).maxLines(2).build();
        var post = TextInput.builder("post",title).maxLines(4).build();
        var fields = Form.builder(title).input(memo).input(post).build();
        var layout = FormPage.of(fields,r -> "save")
                .style(LayoutPart.PLATE,(s,ignored) -> s.radius(5).borderWidth(2).shadow(true)).build();
        assertFalse(render(layout).isBlank());
    }

    @Test void invalidNativeStylesFailAtConstruction() {
        var slider = SliderInput.builder("qty",title,1,10).build();
        var fields = Form.builder(title).input(slider).build();
        for (var mode : Layout.Appearance.values()) {
            var builder = FormPage.of(fields,r -> "save").appearance(mode);
            assertThrows(IllegalArgumentException.class,() -> builder.style(slider,FormPart.THUMB,(s,ignored) -> s.fill(3)));
            assertThrows(IllegalArgumentException.class,() -> builder.render(FormPart.THUMB,c -> c.content()));
            assertThrows(IllegalArgumentException.class,() -> builder.style(FormPart.TRACK,(s,ignored) -> s.radius(2)).build());
            assertThrows(IllegalArgumentException.class,() -> FormPage.of(fields,r -> "save").appearance(mode)
                    .style(FormPart.THUMB,(s,ignored) -> s.border(4)).build());
        }
    }

    @Test void copyingRetainsPartsAndRecomputesNativeSizes() {
        var page = FormPage.of(form,r -> "save").style(LayoutPart.TITLE,(s,ignored) -> s.textAlign(Node.Alignment.CENTER))
                .render(LayoutPart.LEAVE,c -> c.content()).build();
        assertEquals(render(page),render(page.toBuilder().build()));
        var theme = Theme.LIGHT.toBuilder().style(FormPart.INPUT,(s,ignored) -> s.width(282)).build();
        var copy = page.toBuilder().theme(theme).build();
        assertEquals(282,((FormPage<?>)copy.root()).width(0));
        var drawing = Drawing.layout(copy,Locale.ENGLISH,LayoutFonts.INSTANCE,ignored -> Component.text("Page"));
        var line = (DrawCommand.Line)drawing.commands().getFirst();
        assertEquals(144,line.x()+LayoutFonts.INSTANCE.width(line.runs(),line.size())/2,1);
        var ordinary = Layout.<String>builder(title).root(Node.text(title)).appearance(Layout.Appearance.FULL);
        assertFalse(ordinary.build().veil(18));
        assertTrue(ordinary.fadeIn(java.time.Duration.ofMillis(200)).build().veil(18));
    }

    @Test void slotBoundsReachCallbacksAndRejectOversizeContent() {
        var layout = FormPage.of(form,r -> "save")
                .render(LayoutPart.LEAVE,c -> {
                    assertEquals(108,c.scope().width());
                    assertEquals(20,c.scope().height());
                    return c.content();
                }).render(FormPart.SUBMIT,c -> {
                    assertEquals(15,c.scope().height());
                    return c.content();
                }).build();
        assertFalse(render(layout).isEmpty());
        for (var part : java.util.List.of(LayoutPart.TITLE,LayoutPart.LEAVE))
            assertThrows(IllegalArgumentException.class,() -> layout.toBuilder()
                    .style(part,(s,ignored) -> s.height(21)).build());
        assertThrows(IllegalArgumentException.class,() -> FormPage.of(form,r -> "save")
                .style(FormPart.SUBMIT,(s,ignored) -> s.height(16)).build());
    }

    @Test void fixedSlotsRejectInapplicableSettings() {
        for (int radius : java.util.List.of(8,12,20))
            assertThrows(IllegalArgumentException.class,() -> FormPage.of(form,r -> 1)
                    .style(LayoutPart.PLATE,(s,ignored) -> s.radius(radius)).build());
        assertThrows(IllegalArgumentException.class,() -> FormPage.of(form,r -> 1).footer(Node.text(title)).build());
        assertThrows(IllegalArgumentException.class,() -> FormPage.of(form,r -> 1).fadeIn(java.time.Duration.ofMillis(1)).build());
        assertThrows(IllegalArgumentException.class,() -> Layout.builder(title).root(Node.text(title))
                .fadeIn(java.time.Duration.ofMillis(200)).contentFill(false).build());
        assertThrows(IllegalArgumentException.class,() -> FormPage.of(form,r -> 1)
                .style(LayoutPart.PLATE,(s,ignored) -> s.width(100)).build());
        assertThrows(IllegalArgumentException.class,() -> FormPage.of(form,r -> 1)
                .style(note,FormPart.TRACK,(s,ignored) -> s.fill(3)));
        assertThrows(IllegalArgumentException.class,() -> FormPage.of(form,r -> 1)
                .style(note,FormPart.INPUT,(s,ignored) -> s.padding(3)).build());
    }

    @Test void changingOnePropertyPreservesSlotDefaults() {
        var layout = FormPage.of(form,r -> "save")
                .style(LayoutPart.PLATE,(s,state) -> s.fill(123))
                .style(LayoutPart.LEAVE,(s,state) -> s.bold(false))
                .style(FormPart.SUBMIT,(s,state) -> s.bold(false))
                .render(LayoutPart.LEAVE,c -> {
                    assertEquals(title,c.state().title());
                    checkFace(c.content(),20,c.scope().theme());
                    return c.content();
                }).render(FormPart.SUBMIT,c -> {
                    checkFace(c.content(),15,c.scope().theme());
                    return c.content();
                }).build();
        var plate = layout.parts().style(layout.theme(),LayoutPart.PLATE,layout.partState());
        assertEquals(7,plate.topLeftRadius());
        assertEquals(layout.theme().border(),plate.border());
        assertFalse(render(layout).isEmpty());
    }

    private void checkFace(Node<?> face,int height,Theme theme) {
        var s = assertInstanceOf(Node.Box.class,face).style();
        assertEquals(108,s.width());
        assertEquals(height,s.height());
        assertEquals(theme.accent(),s.fill());
        assertEquals(theme.surface(),s.textColor());
        assertEquals(4,s.topLeftRadius());
        assertEquals(false,s.bold());
    }
}
