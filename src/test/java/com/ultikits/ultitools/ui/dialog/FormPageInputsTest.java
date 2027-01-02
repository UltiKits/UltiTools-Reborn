package com.ultikits.ultitools.ui.dialog;

import com.ultikits.ultitools.ui.dialog.layout.LayoutHits;
import com.ultikits.ultitools.ui.layout.Controls;
import com.ultikits.ultitools.ui.*;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.layout.*;
import com.ultikits.ultitools.ui.layout.Node;
import com.ultikits.ultitools.ui.layout.FormPage;
import com.ultikits.ultitools.ui.dialog.layout.LayoutRenderer;
import com.ultikits.ultitools.ui.dialog.layout.LayoutSprites;
import com.ultikits.ultitools.ui.dialog.layout.LayoutFonts;
import com.ultikits.ultitools.ui.dialog.panel.PanelLayout;
import com.ultikits.ultitools.ui.layout.FontSize;
import com.ultikits.ultitools.ui.layout.Theme;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.*;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FormPageInputsTest {
    private final PlainTextComponentSerializer plain = PlainTextComponentSerializer.plainText();

    @Test void toggleUsesSharedThemePartsForBothOptions() {
        var seen = new java.util.HashSet<Boolean>();
        var theme = Theme.DARK.toBuilder().style(TogglePart.TRACK,(s,state) -> {
            seen.add(state.on());
            return s.fill(123);
        }).build();
        assertNotNull(packed(Component.text("Name"), theme));
        assertEquals(java.util.Set.of(false,true),seen);
    }

    private DialogModel packed(Component label) { return packed(label,Theme.DARK); }

    private DialogModel packed(Component label, Theme theme) {
        var title = Component.text("Note");
        var submit = new DialogModel.Button(title, null, new ButtonRole.Submit());
        var leave = new DialogModel.Button(title, null, new ButtonRole.Cancel());
        var model = new DialogModel(title, List.of(), List.of(new DialogModel.Toggle("i0", label, true),
                new DialogModel.Text("i1", title, "hello", 20, 1)), List.of(submit), leave, DialogModel.Kind.MULTI_ACTION, true);
        var action = new PanelLayout.Action(title,null,submit.role(),108);
        var page = new PanelLayout.Page(title,title,300,List.of(action),action,1,true,false);
        var form = Form.builder(Text.literal(title)).input(ToggleInput.of("gift",Text.literal(label),true))
                .input(TextInput.builder("note",Text.literal(title)).build()).build();
        var root = (FormPage<Integer>) FormPage.of(form,r -> 1).theme(theme).build().root();
        var scope = BuildScope.of(theme,288,java.util.Locale.ENGLISH,LayoutFonts.INSTANCE,t -> t instanceof Text.Literal lit ? lit.component() : Component.text("On"));
        return FormPageInputs.packed(model,page,leave,theme,root,scope,
                new LayoutRenderer(LayoutFonts.INSTANCE,LayoutSprites.INSTANCE),new java.util.ArrayList<>());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints={1,4,8})
    void panelWidthsFacesAndStyledCaptionReachTheNativeDialog(int lines) {
        var title = Text.plain("Title");
        var note = TextInput.builder("note",title).maxLines(lines).build();
        var qty = SliderInput.builder("qty",Text.plain("Quantity"),1,10).build();
        var form = Form.builder(title).input(qty).input(note).build();
        var label = Component.text("Label",NamedTextColor.RED,TextDecoration.BOLD);
        var submit = new DialogModel.Button(label,null,new ButtonRole.Submit());
        var leave = new DialogModel.Button(label,null,new ButtonRole.Cancel());
        var model = new DialogModel(label,List.of(),List.of(new DialogModel.Range("i0",label,1,10,1,3),
                new DialogModel.Text("i1",label,"",20,lines)),List.of(submit),leave,DialogModel.Kind.MULTI_ACTION,true);
        var renderer = new LayoutRenderer(LayoutFonts.INSTANCE,LayoutSprites.INSTANCE,false);
        var scope = BuildScope.of(Theme.LIGHT,288,java.util.Locale.ENGLISH,LayoutFonts.INSTANCE,
                t -> ((Text.Literal)t).component());
        assertThrows(IllegalArgumentException.class,() -> FormPage.of(form,r -> r).style(note,FormPart.INPUT,(s,ignored) -> s.width(110)).build());
        assertThrows(IllegalArgumentException.class,() -> FormPage.of(form,r -> r).style(qty,FormPart.TRACK,(s,ignored) -> s.width(194)).build());
        for (int w : List.of(106,194,282)) for (int slider : List.of(110,178,266)) {
            var layout = FormPage.of(form,r -> 1).style(note,FormPart.INPUT,(s,ignored) -> s.width(w))
                    .style(qty,FormPart.LABEL,(s,ignored) -> s.bold(true).textColor(0xffce70))
                    .style(qty,FormPart.TRACK,(s,ignored) -> s.width(slider)).render(note,FormPart.LABEL,ignored -> Node.text(Text.literal(label)))
                    .render(FormPart.SUBMIT,ignored -> Node.text(Text.plain("Go"))).render(LayoutPart.LEAVE,ignored -> Node.text(Text.plain("Back"))).build();
            var drawing = com.ultikits.ultitools.ui.layout.Drawing.layout(layout,scope.locale(),LayoutFonts.INSTANCE,scope.resolve());
            var hits = LayoutHits.of(drawing,2,null);
            var page = renderer.compile(layout,drawing,hits,scope,label,s -> fail(s));
            var result = FormPageInputs.packed(model,page,leave,Theme.LIGHT,(FormPage<Integer>)layout.root(),
                    scope,renderer,new java.util.ArrayList<>());
            assertTrue(plain.serialize(result.buttons().getFirst().label()).contains("Go"));
            assertTrue(plain.serialize(result.exit().label()).contains("Back"));
            assertEquals(slider,((DialogModel.Range)result.inputs().getFirst()).panelWidth());
            if (slider > 110) assertEquals("  Quantity",plain.serialize(result.inputs().getFirst().label()));
            var field = (DialogModel.Text)result.inputs().getLast();
            assertEquals(w,field.panelWidth());
            var run = field.label().children().getLast().children().getFirst();
            assertEquals(NamedTextColor.RED,run.color());
            assertEquals(TextDecoration.State.TRUE,run.decoration(TextDecoration.BOLD));
        }
    }

    @Test void pageAndFieldRenderersUseTheSameNativeSlots() {
        var name = Text.plain("Title");
        var note = TextInput.builder("note",name).build();
        var slider = SliderInput.builder("qty",name,1,10).build();
        var form = Form.builder(name).input(note).input(slider).build();
        var label = Component.text("Title");
        var submit = new DialogModel.Button(label,null,new ButtonRole.Submit());
        var leave = new DialogModel.Button(label,null,new ButtonRole.Cancel());
        var model = new DialogModel(label,List.of(),List.of(new DialogModel.Text("i0",label,"abc",64,1),
                new DialogModel.Range("i1",label,1,10,1,3)),List.of(submit),leave,DialogModel.Kind.MULTI_ACTION,true);
        var theme = Theme.LIGHT.toBuilder().render(FormPart.LABEL,ignored -> Node.text(Text.plain("Theme")))
                .style(FormPart.TRACK,(s,ignored) -> s.width(178)).build();
        var scope = BuildScope.of(theme,288,java.util.Locale.ENGLISH,LayoutFonts.INSTANCE,t -> t instanceof Text.Literal literal ? literal.component() : label);
        var renderer = new LayoutRenderer(LayoutFonts.INSTANCE,LayoutSprites.INSTANCE);
        DialogModel first = null;
        for (var mode : Layout.Appearance.values()) {
            var layout = FormPage.of(form,r -> "save").theme(theme).appearance(mode)
                    .render(FormPart.INPUT,c -> c.content())
                    .render(slider,FormPart.TRACK,c -> Node.text(Text.plain(c.state().field().key())))
                    .style(note,FormPart.INPUT,(s,ignored) -> s.width(282)).build();
            var drawing = Drawing.layout(layout,scope.locale(),scope.measure(),scope.resolve());
            var hits = LayoutHits.of(drawing,2,null);
            var page = renderer.compile(layout,drawing,hits,scope,label,s -> fail(s));
            var packed = FormPageInputs.packed(model,page,leave,theme,(FormPage<String>)layout.root(),
                    scope,renderer,new java.util.ArrayList<>());
            assertEquals(282,((DialogModel.Text)packed.inputs().getFirst()).panelWidth());
            assertEquals(178,((DialogModel.Range)packed.inputs().getLast()).panelWidth());
            assertTrue(plain.serialize(packed.inputs().getFirst().label()).contains("Theme"));
            assertTrue(plain.serialize(packed.inputs().getLast().label()).contains("qty"));
            if (first != null) {
                assertEquals(first.inputs(),packed.inputs());
                assertEquals(first.buttons(),packed.buttons());
                assertEquals(first.exit(),packed.exit());
                assertEquals(first.body(),packed.body());
            }
            first = packed;
        }
    }

    @Test void longSliderRunsOnlyReferenceRegisteredMasks() {
        var label = Component.text("X");
        var name = Text.literal(label);
        var scope = BuildScope.of(Theme.LIGHT,288,java.util.Locale.ENGLISH,LayoutFonts.INSTANCE,ignored -> label);
        var files = new java.util.HashMap<String,byte[]>();
        LayoutSprites.INSTANCE.write(files,new java.util.TreeMap<>());
        for (int lines : List.of(1,3,6)) for (int n=1;n<=13;n++) for (boolean text : List.of(false,true)) {
            var form = Form.builder(name).input(TextInput.builder("start",name).maxLength(2).maxLines(lines).build());
            for (int i=0;i<n;i++) form.input(SliderInput.builder("qty"+i,name,1,10).build());
            if (text) form.input(TextInput.builder("end",name).build());
            var original = form.build();
            var panel = FormPage.of(original,ignored -> 1).style(FormPart.TRACK,(s,ignored) -> s.width(text ? 266 : 110)).build();
            var drawing = Drawing.layout(panel,scope.locale(),scope.measure(),scope.resolve());
            var renderer = new LayoutRenderer(LayoutFonts.INSTANCE,LayoutSprites.INSTANCE,false);
            var page = renderer.compile(panel,drawing,LayoutHits.of(drawing,2,null),
                    scope,label,ignored -> {});
            var leave = new DialogModel.Button(label,null,new ButtonRole.Cancel());
            var submit = new DialogModel.Button(label,null,new ButtonRole.Submit());
            var model = new DialogModel(label,List.of(),DialogMapper.inputs(original,null,scope.resolve()),List.of(submit),
                    leave,DialogModel.Kind.MULTI_ACTION,true);
            var result = FormPageInputs.packed(model,page,leave,Theme.LIGHT,(FormPage<Integer>)panel.root(),
                    scope,renderer,new java.util.ArrayList<>());
            var masks = maskFonts(result);
            assertTrue(masks.size()>n);
            for (String font : masks) assertTrue(files.containsKey("assets/ultitools/font/"+font+".json"),font);
        }
    }

    private static List<String> maskFonts(DialogModel model) {
        var labels = new java.util.ArrayList<Component>();
        for (var field : model.inputs()) {
            labels.add(field.label());
            if (field instanceof DialogModel.Single choice)
                for (var option : choice.options()) labels.add(option.display());
        }
        for (var button : model.buttons()) labels.add(button.label());
        if (model.exit()!=null) labels.add(model.exit().label());
        var masks = new java.util.ArrayList<String>();
        for (var label : labels) for (var part : label.iterable(net.kyori.adventure.text.ComponentIteratorType.DEPTH_FIRST)) {
            var font = part.font();
            if (font != null && font.namespace().equals("ultitools") && font.value().contains("/fc")) masks.add(font.value());
        }
        return masks;
    }

    @Test void anchorFormatKeepsTheSecondNumberBeyondTheScrollClip() {
        var label = Component.text("X");
        var name = Text.literal(label);
        var scope = BuildScope.of(Theme.LIGHT,288,java.util.Locale.ENGLISH,LayoutFonts.INSTANCE,ignored -> label);
        var submit = new DialogModel.Button(label,null,new ButtonRole.Submit());
        var action = new PanelLayout.Action(label,null,submit.role(),108);
        var page = new PanelLayout.Page(label,label,300,List.of(action),action,1,true,false);
        assertEquals(15,Float.toString(-1.14411314E-10f).length());
        for (int width : List.of(110,178,266)) for (int count=1;count<=16;count++) {
            var builder = Form.builder(name);
            for (int i=0;i<count;i++) builder.input(SliderInput.builder("s"+i,name,-100,100).step(.5).build());
            var form = builder.build();
            var panel = FormPage.of(form,ignored -> 1).style(FormPart.TRACK,(s,ignored) -> s.width(width)).build();
            var model = new DialogModel(label,List.of(),DialogMapper.inputs(form,null,scope.resolve()),List.of(submit),
                    submit,DialogModel.Kind.MULTI_ACTION,true);
            var packed = FormPageInputs.packed(model,page,submit,Theme.LIGHT,(FormPage<Integer>)panel.root(),scope,
                    new LayoutRenderer(LayoutFonts.INSTANCE,LayoutSprites.INSTANCE,false),new java.util.ArrayList<>());
            for (int i=0;i<count;i++) {
                var range = (DialogModel.Range)packed.inputs().get(i);
                // Four tracks reach Submit (36,66,96,126). Repeat only at the next unreachable track.
                if (i==0 || (count-i)%4!=0) assertEquals("%2$s%1$s",range.labelFormat());
                else verifyAnchor(range);
            }
        }
    }

    private static void verifyAnchor(DialogModel.Range range) {
        String format = range.labelFormat();
        assertEquals("%2$s%1$s%2$s",format.stripTrailing());
        int padding = (format.length()-format.stripTrailing().length())*4;
        int move = range.label().children().getLast().children().stream()
                .map(c -> ((net.kyori.adventure.text.TranslatableComponent)c).key())
                .mapToInt(key -> Integer.parseInt(key.substring(key.lastIndexOf('.')+1))).sum()/4;
        int width = range.panelWidth();
        // The outer scissor follows the centered column. Window width cancels and scroll only translates Y.
        for (int digits=1;digits<=90;digits++) {
            int total = 2*digits+move+padding;
            assertTrue(total<=width-4,"must not start horizontal scrolling");
            int first = -total/2;
            assertTrue(first >= (width==110 ? 55 : 2-width/2),"first value fits");
            int secondEnd = first+digits+move+digits+1; // include shadow
            for (int scale=1;scale<=4;scale++) assertTrue(secondEnd*scale < -160*scale);
        }
    }

    /** Values at which the handle touches the number in a long form. All positions count from the middle of the track. */
    private static List<Integer> coveredNumbers(int min, int max) {
        var label = Component.text("Seats");
        var name = Text.literal(label);
        var scope = BuildScope.of(Theme.LIGHT,288,java.util.Locale.ENGLISH,LayoutFonts.INSTANCE,ignored -> label);
        var submit = new DialogModel.Button(label,null,new ButtonRole.Submit());
        var page = new PanelLayout.Page(label,label,300,List.of(new PanelLayout.Action(label,null,submit.role(),108)),
                new PanelLayout.Action(label,null,submit.role(),108),1,true,false);
        var form = Form.builder(name).input(SliderInput.builder("seats",name,min,max).step(1).build()).build();
        var root = ((FormPage<Integer>)FormPage.of(form,ignored -> 1).build().root()).onSheet();
        var model = new DialogModel(label,List.of(),DialogMapper.inputs(form,null,scope.resolve()),List.of(submit),
                submit,DialogModel.Kind.MULTI_ACTION,true);
        var range = (DialogModel.Range)FormPageInputs.packed(model,page,submit,Theme.LIGHT,root,scope,
                new LayoutRenderer(LayoutFonts.INSTANCE,LayoutSprites.INSTANCE,false).onSheet(),new java.util.ArrayList<>()).inputs().getFirst();
        verifyAnchor(range);
        int left = -range.panelWidth()/2;
        int advance = moves(range.label().children().getLast().children());
        int padding = (range.labelFormat().length()-range.labelFormat().stripTrailing().length())*4;
        var row = range.label().children();
        int caption = 0;
        while (!row.get(caption).equals(row.stream().filter(c -> plainText(c).contains("Seats")).findFirst().orElseThrow())) caption++;
        var covered = new java.util.ArrayList<Integer>();
        for (int value=min;value<=max;value++) {
            // A digit takes six pixels with its shadow.
            int width = 6*Integer.toString(value).length();
            int number = -(2*width+advance+padding)/2;
            // AbstractSliderButton: x + (int)(value * (width - 8)), and the handle is eight pixels wide.
            int handle = left+(int)((value-min)/(double)(max-min)*(range.panelWidth()-8));
            if (handle<number+width && handle+8>number) covered.add(value);
            // The caption starts beside the handle at the lowest value and the number ends beside it at the highest.
            assertEquals(left+10,number+width+moves(row.subList(0,caption)));
            assertEquals(-left-10,number+width);
        }
        return covered;
    }

    private static String plainText(Component text) { return PlainTextComponentSerializer.plainText().serialize(text); }

    private static int moves(List<Component> glyphs) {
        return glyphs.stream().map(c -> ((net.kyori.adventure.text.TranslatableComponent)c).key())
                .mapToInt(key -> Integer.parseInt(key.substring(key.lastIndexOf('.')+1))).sum()/4;
    }

    @Test void theHandleOfALongFormStaysClearOfTheNumberOnACoarseSlider() {
        assertEquals(List.of(),coveredNumbers(1,4));
        assertEquals(List.of(),coveredNumbers(0,10));
        // compatibility/7.19.md names 92 to 99 percent for two digits and 89 percent for three.
        assertEquals(List.of(37,38,39),coveredNumbers(1,40));
        var percent = coveredNumbers(0,100);
        assertEquals(List.of(92,99),List.of(percent.getFirst(),percent.getLast()));
        var thousand = coveredNumbers(0,999);
        assertEquals(List.of(894,991),List.of(thousand.getFirst(),thousand.getLast()));
    }

    @Test void mixedFieldsUseTheNextFixedLabelForEachMask() {
        var title = Text.plain("Title");
        var line = TextInput.builder("line",title).build();
        var memo = TextInput.builder("memo",title).maxLines(3).build();
        var post = TextInput.builder("post",title).maxLines(12).build();
        var qty = SliderInput.builder("qty",title,1,10).build();
        var qty2 = SliderInput.builder("qty2",title,1,10).build();
        var gift = ToggleInput.of("gift",title,false);
        var choice = ChoiceInput.of("size",title,List.of(ChoiceOption.of(1,title),ChoiceOption.of(2,title)));
        var messages = org.mockito.Mockito.mock(com.ultikits.ultitools.text.Messages.class);
        var viewer = org.mockito.Mockito.mock(org.bukkit.entity.Player.class);
        var label = Component.text("Title");
        org.mockito.Mockito.when(messages.render(org.mockito.ArgumentMatchers.any(Text.class),
                org.mockito.ArgumentMatchers.eq(viewer))).thenReturn(label);
        var renderer = new LayoutRenderer(LayoutFonts.INSTANCE,LayoutSprites.INSTANCE,false);
        var scope = BuildScope.of(Theme.LIGHT,288,java.util.Locale.ENGLISH,LayoutFonts.INSTANCE,
                ignored -> label);
        for (var mode : Layout.Appearance.values()) {
            var form = Form.builder(title).input(line).input(qty).input(gift).input(choice).build();
            var pageLayout = FormPage.of(form,r -> 1).appearance(mode)
                    .style(LayoutPart.PLATE,(s,ignored) -> s.radius(4).borderWidth(2).shadow(true))
                    .below("add",Controls.button(title,2)).below("more",Controls.button(title,3)).build();
            var drawing = Drawing.layout(pageLayout,scope.locale(),LayoutFonts.INSTANCE,scope.resolve());
            var page = renderer.compile(pageLayout,drawing,
                    LayoutHits.of(drawing,17,null),scope,label,ignored -> {});
            var result = FormPageInputs.packed(new DialogMapper(messages).map(form,viewer,true),page,
                    new DialogModel.Button(label,null,new ButtonRole.Cancel()),Theme.LIGHT,
                    (FormPage<Integer>)pageLayout.root(),scope,renderer,new java.util.ArrayList<>());
            assertEquals(3,result.buttons().size());
        }
        record Case(String font, FormInput<?>... fields) {}
        for (var test : List.of(new Case("38_48",memo,post), new Case("56_66",post,memo),
                new Case("38_78",memo,qty,line),new Case("38_54",line,memo,gift),
                new Case("38_84",memo,qty,choice),new Case("38_114",memo,qty,qty2),
                new Case("56_72",gift,post),new Case("56_102",post,qty),
                new Case("56_132",post,qty,qty2))) {
            var builder = Form.builder(title);
            for (var field : test.fields()) builder.input(field);
            var form = builder.build();
            var layout = FormPage.of(form,r -> 1).theme(Theme.LIGHT)
                    .below("more",Controls.button(title,2)).build();
            var drawing = com.ultikits.ultitools.ui.layout.Drawing.layout(layout,scope.locale(),LayoutFonts.INSTANCE,scope.resolve());
            var hits = LayoutHits.of(drawing,2,null);
            var page = renderer.compile(layout,drawing,hits,scope,label,s -> fail(s));
            var model = new DialogMapper(messages).map(form,viewer,true);
            var leave = new DialogModel.Button(label,null,new ButtonRole.Cancel());
            var result = FormPageInputs.packed(model,page,leave,Theme.LIGHT,(FormPage<Integer>)layout.root(),
                    scope,renderer,new java.util.ArrayList<>());
            assertEquals(2,result.buttons().size());
            assertTrue(maskFonts(result).stream().anyMatch(path -> path.endsWith("/fc"+test.font())),test.font());
        }
    }

    @Test void customFacesKeepWireValuesAndLongCaptionsMoveToLeave() {
        var name = Text.plain("Name");
        var gift = ToggleInput.of("gift",name,false);
        var size = ChoiceInput.of("size",name,List.of(new ChoiceOption<>(1,name,null),new ChoiceOption<>(2,name,null)));
        var form = Form.builder(name).input(gift).input(size).build();
        var title = Component.text("Title");
        var submit = new DialogModel.Button(title,null,new ButtonRole.Submit());
        var leave = new DialogModel.Button(title,null,new ButtonRole.Cancel());
        var model = new DialogModel(title,List.of(), List.of(new DialogModel.Toggle("i0",title,false),
                new DialogModel.Single("i1",title,List.of(new DialogModel.Option("0",title,false,Component.text("5g")),
                        new DialogModel.Option("1",title,true)))),List.of(submit),leave,DialogModel.Kind.MULTI_ACTION,true);
        var action = new PanelLayout.Action(title,null,submit.role(),108);
        var exit = new PanelLayout.Action(title,null,leave.role(),108);
        var page = new PanelLayout.Page(title,title,300,List.of(action),exit,1,true,false);
        var scope = BuildScope.of(Theme.LIGHT,288,java.util.Locale.ENGLISH,LayoutFonts.INSTANCE,
                t -> ((Text.Literal)t).component());
        var renderer = new LayoutRenderer(LayoutFonts.INSTANCE, LayoutSprites.INSTANCE,false);
        for (var part : List.of(FormPart.TOGGLE,FormPart.CHOICE,FormPart.LABEL)) {
            assertThrows(IllegalArgumentException.class,() -> FormPage.of(form,r -> r.get(size))
                    .style(part,(s,ignored) -> s.width(279)).build(),part.name());
        }
        for (String text : List.of("配送通知".repeat(30),"Delivery ".repeat(30))) {
            var root = (FormPage<Integer>) FormPage.of(form,r -> r.get(size))
                    .render(gift,FormPart.LABEL,ignored -> Node.text(Text.plain(text)))
                    .render(gift,FormPart.TOGGLE,c -> Node.text(Text.plain("gift"+c.state().on())))
                    .render(size,FormPart.CHOICE,c -> c.state().value().equals(1) ? c.content()
                            : Node.text(Text.plain("size"+c.state().value()))).build().root();
            var result = FormPageInputs.packed(model,page,leave,Theme.LIGHT,root,scope,renderer,new java.util.ArrayList<>());
            assertNull(result.buttons().getFirst().tooltip());
            assertEquals(text,plain.serialize(result.exit().tooltip()));
            var toggle = (DialogModel.Single) result.inputs().getFirst();
            assertEquals("false",toggle.options().getFirst().id());
            assertTrue(plain.serialize(toggle.options().getLast().display()).contains("gifttrue"));
            var choice = (DialogModel.Single) result.inputs().getLast();
            assertTrue(plain.serialize(choice.options().getFirst().display()).contains("5g"));
            assertEquals("1",choice.options().getLast().id());
            assertTrue(choice.options().getLast().initial());
            assertTrue(plain.serialize(choice.options().getLast().display()).contains("size2"));
        }
    }

    @Test void optionStylingKeepsTheSwitchAndCaptionBaseline() {
        var label = Component.text("Name");
        var base = packed(label);
        var theme = Theme.DARK.toBuilder().style(FormPart.TOGGLE,(s,ignored) -> s).build();
        assertEquals(base,packed(label,theme));
        var color = Theme.DARK.toBuilder().style(FormPart.LABEL,(s,ignored) -> s.textColor(123))
                .style(FormPart.TOGGLE,(s,ignored) -> s.border(456)).build();
        var result = (DialogModel.Single)packed(label,color).inputs().getFirst();
        var json = net.kyori.adventure.text.serializer.gson.GsonComponentSerializer.gson();
        assertTrue(json.serialize(result.options().getFirst().display()).contains("u2c60"));
        assertFalse(json.serialize(result.label()).contains("t5_-4"));
    }

    @Test void captionsContrastWithTheirBackgroundAndRespectExplicitColors() {
        var title = Component.text("Note");
        var label = title.append(Component.text("!", NamedTextColor.RED));
        for (var theme : List.of(Theme.LIGHT, Theme.DARK)) {
            var caption = packed(label,theme).inputs().getFirst().label();
            assertEquals(TextColor.color(theme.text()),caption.children().getFirst().color());
            assertEquals(NamedTextColor.RED,caption.children().getLast().color());
        }
    }

    @Test void longTooltipCountsAgainstPageBudget() {
        var huge = Component.text("A".repeat(524288));
        assertThrows(IllegalArgumentException.class, () -> packed(huge));
    }

    @Test void styledLongLabelsKeepFullHint() {
        var theme = Theme.LIGHT.toBuilder().style(FormPart.LABEL,(s,ignored) -> s.textColor(123))
                .style(FormPart.TOGGLE,(s,ignored) -> s.fill(456)).build();
        for (String name : List.of("配送通知".repeat(40),"Delivery ".repeat(40)))
            assertEquals(name,plain.serialize(packed(Component.text(name),theme).exit().tooltip()));
    }

    @Test void onlyShortenedLabelsAppearInLeaveHint() {
        for (String name : List.of("配送通知".repeat(40), "Delivery notifications ".repeat(40))) {
            var model = packed(Component.text(name));
            var field = (DialogModel.Single) model.inputs().getFirst();
            assertTrue(field.options().getLast().initial());
            assertEquals("i0", field.key());
            var shortened = plain.serialize(field.label());
            assertTrue(shortened.endsWith("…"));
            assertTrue(LayoutFonts.INSTANCE.width(shortened, FontSize.BODY, false) <= 257);
            assertEquals(name, plain.serialize(model.exit().tooltip()));
        }
    }

    @Test void inheritsColorsAndKeepsBoldWeightWithoutAddingAHint() {
        var model = packed(Component.text("Gift", NamedTextColor.RED).decorate(TextDecoration.BOLD)
                .append(Component.text(" Box", NamedTextColor.BLUE)));
        var label = model.inputs().getFirst().label();
        assertEquals(TextDecoration.State.TRUE, label.children().getFirst().decoration(TextDecoration.BOLD));
        assertEquals(NamedTextColor.RED, label.children().getFirst().color());
        assertEquals(NamedTextColor.BLUE, label.children().getLast().color());
        assertEquals("ultitools", label.children().getFirst().font().namespace());
        assertNull(model.exit().tooltip());
    }
}
