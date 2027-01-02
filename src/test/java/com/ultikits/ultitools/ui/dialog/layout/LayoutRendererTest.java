package com.ultikits.ultitools.ui.dialog.layout;

import com.ultikits.ultitools.compat.NeedsSprites;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Form;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.TextInput;
import com.ultikits.ultitools.ui.layout.*;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.*;

class LayoutRendererTest {
    private static final Text TITLE = Text.plain("Friends");
    private final LayoutFonts fonts = LayoutFonts.INSTANCE;
    private final LayoutRenderer renderer = new LayoutRenderer(fonts, LayoutSprites.INSTANCE);
    private final BuildScope scope = BuildScope.of(Theme.LIGHT,288,Locale.ENGLISH,fonts,
            t -> Component.text(t == TITLE ? "Friends" : "汐 Иван John"));

    @Test void contentFillDefaultsToOnAndCanBeRemovedFromForms() {
        var builder = Layout.<Integer>builder(TITLE).root(Node.text(TITLE));
        var original = builder.build();
        assertThat(original.contentFill()).isTrue();
        assertThat(builder.contentFill(false).build().fadeIn()).isZero();
        assertThat(builder.contentFill(true).build()).isEqualTo(original);
        var form = Form.builder(TITLE)
                .input(TextInput.builder("note",TITLE).build()).build();
        for (var mode : Layout.Appearance.values()) {
            var root = FormPage.of(form,r -> 1).appearance(mode).build().root();
            assertThat(builder.root(root).appearance(mode).contentFill(false).build().contentFill()).isFalse();
        }
    }

    @Test void transparentArtKeepsItsClickableAreaWithoutAPlate() {
        for (var mode : Layout.Appearance.values()) {
            var art = new PixelArt<Integer>(new int[][]{{PixelArt.TRANSPARENT}},12,TITLE);
            var button = Node.target(TITLE, 1, art).key("star");
            var builder = Layout.<Integer>builder(TITLE).appearance(mode).root(button);
            int rows = mode == Layout.Appearance.FULL ? 18 : 3;
            var original = Drawing.layout(builder.build(),scope.locale(),fonts,scope.resolve());
            var before = LayoutHits.of(original,rows,null);
            var layout = builder.contentFill(false).build();
            var drawing = Drawing.layout(layout,scope.locale(),fonts,scope.resolve());
            var hits = LayoutHits.of(drawing,rows,before);
            assertThat(hits.stable()).containsExactly(0);
            var page = renderer.compile(layout,drawing,hits,scope,Component.text("Leave"),s -> fail(s));
            assertThat(GsonComponentSerializer.gson().serialize(page.body())).contains(hits.tokens().get(0));
        }
    }

    @Test void fullPageGradientSkipsPixelsHiddenByBorder() {
        for (boolean horizontal : List.of(false,true)) {
            var style = Style.builder().border(0x101010);
            if (horizontal) style.horizontalGradient(0x203040,0xffeedd);
            else style.verticalGradient(0x203040,0xffeedd);
            var layout = Layout.<Integer>builder(TITLE).noTitle().appearance(Layout.Appearance.FULL)
                    .root(Node.box(style.build(),Node.space(288,162))).build();
            var drawing = Drawing.layout(layout,scope.locale(),fonts,scope.resolve());
            var page = renderer.compile(layout,drawing,LayoutHits.of(drawing,18,null),scope,
                    Component.text("Leave"),s -> fail(s));
            int bytes = LayoutRenderer.bytes(page.body()) + LayoutRenderer.bytes(page.title())
                    + LayoutRenderer.bytes(page.actions().getFirst().label());
            assertThat(bytes).isLessThanOrEqualTo(160*1024);
        }
    }

    @Test void realFontsAndSpritesWithLeaveAndOneVisibleToken() {
        for (var mode : Layout.Appearance.values()) {
            var button = Node.target(TITLE, 1, Node.<Integer>text(Text.plain("friend"))).hint(TITLE).key("same");
            var layout = Layout.<Integer>builder(TITLE).appearance(mode).root(button).build();
            var drawing = Drawing.layout(layout,scope.locale(),fonts,scope.resolve());
            var hits = LayoutHits.of(drawing,mode == Layout.Appearance.FULL ? 18 : 3,null);
            var page = renderer.compile(layout,drawing,hits,scope,Component.text("Leave"),s -> fail(s));
            assertThat(page.actions()).singleElement().satisfies(a -> {
                assertThat(a.width()).isEqualTo(108);
                assertThat(GsonComponentSerializer.gson().serialize(a.label())).contains("Leave","ultitools.l");
                assertThat(a.role()).isInstanceOf(com.ultikits.ultitools.ui.dialog.ButtonRole.Cancel.class);
            });
            var json = GsonComponentSerializer.gson().serialize(page.body());
            assertThat(json).contains("汐","Иван John",hits.tokens().get(0),"ultitools:layout");
            assertThat(json).contains("Friends");
            assertThat(GsonComponentSerializer.gson().serialize(page.title())).doesNotContain("Friends");
            assertThat(page.escapeCloses()).isTrue();
        }
    }

    @Test void missingStillNamesTheRequiredAsset() {
        var page = Layout.builder(TITLE).root(TestNodes.sprite("motion/missing",8,8,0xffffff)).build();
        var drawing = Drawing.layout(page,scope.locale(),fonts,scope.resolve());
        var off = new LayoutRenderer(fonts, LayoutSprites.INSTANCE, false);
        assertThatThrownBy(() -> off.compile(page,drawing,LayoutHits.of(drawing,2,null),scope,
                Component.text("Leave"),s -> fail(s))).isInstanceOf(LayoutRenderer.Failure.class).hasMessageContaining("motion/missing/static");
    }

    @Test void boldIsOverprintedOnceWithoutChangingGlyphAdvances() {
        var line = new DrawCommand.Line(List.of(new DrawCommand.Run("我的好友",0xffffff,true)),0,0,FontSize.BODY);
        var drawing = new Drawing<Integer>(List.of(line),List.of(),8);
        var layout = Layout.<Integer>builder(TITLE).root(Node.text(TITLE)).build();
        var page = renderer.compile(layout,drawing,LayoutHits.of(drawing,2,null),scope,Component.text("Leave"),s -> fail(s));
        var json = GsonComponentSerializer.gson().serialize(page.body());
        assertThat(json).doesNotContain("\"bold\":true");
        assertThat(json.split("我的好友",-1)).hasSize(3);
        assertThat(fonts.width("我的好友",FontSize.BODY,true)).isEqualTo(fonts.width("我的好友",FontSize.BODY,false)+1);
    }

    @NeedsSprites
    @ParameterizedTest
    @CsvSource({"CLOCK,clock_00,item/clock_00", "CHEST,chest,item/chest_minecart",
            "PLAYER_HEAD,player_head,item/leather_helmet"})
    void fullGlyphsKeepTheSameHitsAsCenteredSmallIcons(Material material, String name, String smallSprite) {
        var item = org.mockito.Mockito.mock(com.ultikits.ultitools.ui.UiIcon.Item.class);
        org.mockito.Mockito.when(item.material()).thenReturn(material);
        var hit = LayoutHitsTest.hit(10,4,16,16,0,name);
        var layout = Layout.<Integer>builder(TITLE).root(Node.text(TITLE)).build();
        var drawing = new Drawing<>(List.of(new DrawCommand.Icon(item,10,4,16),hit),List.of(1),27);
        var hits = LayoutHits.of(drawing,3,null);
        assertThat(hits.shift()).isZero();
        assertThat(hits.regions().get(hit)).containsExactly(new Rect(10,4,16,16));
        var page = renderer.compile(layout,drawing,hits,scope,Component.text("Leave"),s -> fail(s));
        var small = new Drawing<>(List.of(new DrawCommand.Icon(item,14,8,8),hit),List.of(1),27);
        var centered = new LayoutRenderer(fonts,LayoutSprites.INSTANCE).compile(layout,small,hits,scope,
                Component.text("Leave"),s -> fail(s));
        var glyph = LayoutSprites.INSTANCE.item16(name,4).orElseThrow();
        assertThat(GsonComponentSerializer.gson().serialize(page.body()))
                .contains(glyph.translationKey()).doesNotContain(smallSprite);
        assertThat(GsonComponentSerializer.gson().serialize(centered.body())).contains(smallSprite);
    }

    @Test void alignsHeadsToTheMeasuredClientGridAndReportsUnavoidableDisplacements() {
        var head = com.ultikits.ultitools.ui.UiIcon.head(UUID.randomUUID());
        var drawing = new Drawing<Integer>(List.of(new DrawCommand.Icon(head,3,32,8),
                new DrawCommand.Icon(head,3,59,8)),List.of(),67);
        assertThat(LayoutHits.of(drawing,8,null).shift()).isEqualTo(3);
        var shortHit = new Drawing<Integer>(List.of(LayoutHitsTest.hit(0,0,30,1,0,"key")),List.of(1),9);
        assertThat(LayoutHits.of(shortHit,1,null).shift()).isEqualTo(9);
        var full = new Drawing<Integer>(drawing.commands(),List.of(),162);
        var hits = LayoutHits.of(full,18,null);
        assertThat(hits.shift()).isZero();
        var warnings = new ArrayList<String>();
        renderer.compile(Layout.<Integer>builder(TITLE).root(Node.text(TITLE)).build(),full,hits,scope,
                Component.text("Leave"),warnings::add);
        assertThat(warnings).singleElement().asString().contains("(3,32)","(3,59)","dy=3",
                "heads and 8-pixel icons", "multiples of 9", "16-pixel item sprites", "within 1 pixel");
    }

    @Test void everyCharacterOfAnEntirePageCanHaveItsOwnColor() {
        List<DrawCommand> lines = new ArrayList<>();
        for (int y=0; y<18; y++) {
            var runs = new ArrayList<DrawCommand.Run>();
            for (int x=0; x<36; x++) runs.add(new DrawCommand.Run("中",0x102030+x*0x040302+y,false));
            lines.add(new DrawCommand.Line(runs,0,y*9,FontSize.BODY));
        }
        var drawing = new Drawing<Integer>(lines,List.of(),162);
        var warnings = new ArrayList<String>();
        var page = renderer.compile(Layout.<Integer>builder(TITLE).root(Node.text(TITLE)).build(),drawing,
                LayoutHits.of(drawing,18,null),scope,Component.text("Leave"),warnings::add);
        int bytes = LayoutRenderer.bytes(page.body()) + LayoutRenderer.bytes(page.title())
                + LayoutRenderer.bytes(page.actions().getFirst().label());
        System.out.println("Gradient 18 x 36, total UTF-8 bytes = "+bytes);
        assertThat(bytes).isLessThan(65536);
        assertThat(warnings).isEmpty();
        String json = GsonComponentSerializer.gson().serialize(page.body());
        assertThat(json.split("中",-1)).hasSize(649);
        assertThat(json.toLowerCase(Locale.ROOT)).contains("#102030","#142332");
    }

    @Test void fullTitleAndHintsPreserveNestedColorButNeverChildClicks() {
        var styled = Component.text("A",net.kyori.adventure.text.format.TextColor.color(0x6789ab))
                .append(Component.text("B",net.kyori.adventure.text.format.TextColor.color(0x654321))
                        .clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/discard")));
        var build = BuildScope.of(Theme.LIGHT,288,Locale.ENGLISH,fonts,t -> styled);
        var layout = Layout.<Integer>builder(TITLE).appearance(Layout.Appearance.FULL)
                .root(Node.target(TITLE, 1, Node.text(TITLE)).hint(TITLE).key("id")).build();
        var drawing = Drawing.layout(layout,build.locale(),fonts,build.resolve());
        var page = renderer.compile(layout,drawing,LayoutHits.of(drawing,18,null),build,Component.text("Leave"),s -> fail(s));
        for (var value : List.of(page.body())) {
            String json = GsonComponentSerializer.gson().serialize(value).toLowerCase(Locale.ROOT);
            assertThat(json).contains("#6789ab","#654321").doesNotContain("discard","run_command");
        }
        var hover = page.body().children().stream().flatMap(c -> c.children().stream())
                .map(Component::hoverEvent).filter(Objects::nonNull).findFirst().orElseThrow();
        assertThat(GsonComponentSerializer.gson().serialize((Component)hover.value()).toLowerCase(Locale.ROOT))
                .contains("#6789ab","#654321").doesNotContain("discard");
    }

    private Component body(Drawing<Integer> drawing) {
        var page = Layout.<Integer>builder(TITLE).root(Node.text(TITLE)).build();
        return renderer.compile(page,drawing,LayoutHits.of(drawing,18,null),scope,Component.text("Leave"),s -> fail(s)).body();
    }

    @Test void documentedSpritesWorkAtAllOffsetsAndUnsupportedOnesExplainWhy() {
        for (int dy=0; dy<9; dy++) for (int w=1; w<=128; w*=2) for (int h=8; h<=128; h*=2)
            assertThat(LayoutSprites.INSTANCE.paint("solid/"+w+"x"+h,dy)).isNotNull();
        var rect = new Rect(0,1,150,17);
        for (String id : List.of("plate/1","unknown")) {
            var drawing = new Drawing<Integer>(List.of(new DrawCommand.Sprite(id,rect,0)),List.of(),18);
            assertThatThrownBy(() -> body(drawing)).isInstanceOf(LayoutRenderer.Failure.class)
                    .hasMessageContaining(id).hasMessageContaining(id.equals("unknown") ? "Unknown" : "offset 1");
        }
    }

    @Test void adjacentOpaqueFillsCanHideATileButShadowsAndRoundCornersCannot() {
        var under = new DrawCommand.Box(new Rect(1,1,16,16),0x123456,null,0,false);
        for (int radius : List.of(0,4)) {
            var left = new DrawCommand.Box(new Rect(1,1,8,16),0xabcdef,null,radius,false);
            var right = new DrawCommand.Box(new Rect(9,1,8,16),0xabcdef,null,radius,false);
            var actual = body(new Drawing<>(List.of(under,left,right),List.of(),18));
            var alone = body(new Drawing<>(List.of(left,right),List.of(),18));
            assertThat(actual.equals(alone)).isEqualTo(radius==0);
        }
        var shadow = new DrawCommand.Box(new Rect(0,0,16,16),null,null,0,true);
        assertThat(body(new Drawing<>(List.of(under,shadow),List.of(),18)))
                .isNotEqualTo(body(new Drawing<>(List.of(shadow),List.of(),18)));
    }

    @Test void shortTargetsExtendOnlyIntoFreeSpaceOnTallPages() {
        for (int height : List.of(154,162)) for (int h=1; h<=7; h++) {
            var top = LayoutHitsTest.hit(0,0,22,h,0,"back");
            var drawing = new Drawing<>(List.of(top,LayoutHitsTest.hit(0,8,22,12,1,"next")),List.of(1,2),height);
            var hits = LayoutHits.of(drawing,18,null);
            assertThat(hits.positions().get("back")).containsExactly(new Rect(0,0,22,8));
            assertThat(LayoutHits.of(drawing,18,hits).stable()).contains(0);
            body(drawing);
        }
    }

    @Test void topDismissStripNeverStealsClicksFromAnAdjacentPopup() {
        var menu = Node.<Integer>box(Style.builder().fill(0xffffff).width(60).height(90).build(),
                Node.column(0, Node.target(TITLE, 1, Node.space(50,20)).key("first"),
                        Node.target(TITLE, 2, Node.space(50,20)).key("second")));
        var back = Node.at(0,0,Node.target(TITLE, 3, Node.space(50,20)).key("back"));
        for (int height : List.of(154,162)) for (int y=0; y<=9; y++) {
            var popup = Node.at(0,76+y,Node.overlay(Node.text(TITLE),menu,TITLE,9));
            var open = panel(height,List.of(back,popup));
            var hits = LayoutHits.of(open,18,null);
            var sent = wire(open,hits);
            assertThat(hits.positions()).containsOnlyKeys("first","second");
            assertThat(hits.positions().get("first")).containsExactly(new Rect(0,y,50,20));
            assertThat(hits.positions().get("second")).containsExactly(new Rect(0,y+20,50,20));
            assertThat(hits.actions().values()).extracting(open.actions()::get).containsExactlyInAnyOrder(9,1,2);
            for (int id : hits.actions().values()) assertThat(sent).contains(hits.tokens().get(id));
            var outside = hits.regions().entrySet().stream().filter(e -> open.actions().get(e.getKey().actionId())==9)
                    .findFirst().orElseThrow().getValue();
            assertThat(outside).contains(new Rect(60,y,228,90),new Rect(0,y+90,288,height-y-90));
            assertThat(outside).hasSize(y<8 ? 2 : 3);
            if (y>=8) assertThat(outside).contains(new Rect(0,0,288,y));

            var closed = panel(height,List.of(back));
            var restored = LayoutHits.of(closed,18,hits);
            assertThat(restored.positions().get("back")).containsExactly(new Rect(0,14,50,20));
            assertThat(wire(closed,restored)).contains(restored.tokens().get(0));
        }
    }

    private Drawing<Integer> panel(int height, List<Node.At<Integer>> layers) {
        var root = Node.stack(288,height-14,layers);
        var drawing = Drawing.layout(Layout.<Integer>builder(TITLE).root(root).build(),scope.locale(),fonts,scope.resolve());
        assertThat(drawing.height()).isEqualTo(height);
        return drawing;
    }

    private String wire(Drawing<Integer> drawing, LayoutHits hits) {
        var layout = Layout.<Integer>builder(TITLE).root(Node.text(TITLE)).build();
        return GsonComponentSerializer.gson().serialize(renderer.compile(layout,drawing,hits,scope,
                Component.text("Leave"),s -> fail(s)).body());
    }

    @Test void shortAuthoredTargetsStillReportBlockedExtension() {
        for (int height : List.of(154,162)) for (int h=1; h<=7; h++) {
            var drawing = new Drawing<>(List.of(LayoutHitsTest.hit(0,0,22,h,0,"back"),
                    LayoutHitsTest.hit(0,h,22,12,1,"next")),List.of(1,2),height);
            assertThatThrownBy(() -> body(drawing)).isInstanceOf(LayoutRenderer.Failure.class)
                    .hasMessageContaining("top").hasMessageContaining("8");
        }
    }
}
