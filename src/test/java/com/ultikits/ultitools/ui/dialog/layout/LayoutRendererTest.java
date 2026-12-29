package com.ultikits.ultitools.ui.dialog.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.layout.*;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.*;

class LayoutRendererTest {
    private static final Text TITLE = Text.plain("Friends");
    private final LayoutFonts fonts = LayoutFonts.INSTANCE;
    private final LayoutRenderer renderer = new LayoutRenderer(fonts, LayoutSprites.INSTANCE);
    private final BuildScope scope = new BuildScope(Theme.LIGHT,288,Locale.ENGLISH,fonts,
            t -> Component.text(t == TITLE ? "Friends" : "汐 Иван John"));

    @Test void realFontsAndSpritesWithLeaveAndOneVisibleToken() {
        for (var mode : Layout.Appearance.values()) {
            var button = new Node.Target<>(TITLE,1,TITLE,"same",Node.<Integer>text(Text.plain("friend")));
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
            assertThat(GsonComponentSerializer.gson().serialize(page.title()).contains("Friends"))
                    .isEqualTo(mode == Layout.Appearance.FULL);
            assertThat(page.escapeCloses()).isTrue();
        }
    }

    @Test void missingStillNamesTheRequiredAsset() {
        var page = Layout.builder(TITLE).root(new Node.Sprite<>("motion/missing",8,8,0xffffff)).build();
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
        assertThat(warnings).singleElement().asString().contains("(3,32)","(3,59)","dy=3");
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
        var build = new BuildScope(Theme.LIGHT,288,Locale.ENGLISH,fonts,t -> styled);
        var layout = Layout.<Integer>builder(TITLE).appearance(Layout.Appearance.FULL)
                .root(new Node.Target<>(TITLE,1,TITLE,"id",Node.text(TITLE))).build();
        var drawing = Drawing.layout(layout,build.locale(),fonts,build.resolve());
        var page = renderer.compile(layout,drawing,LayoutHits.of(drawing,18,null),build,Component.text("Leave"),s -> fail(s));
        for (var value : List.of(page.body(),page.title())) {
            String json = GsonComponentSerializer.gson().serialize(value).toLowerCase(Locale.ROOT);
            assertThat(json).contains("#6789ab","#654321").doesNotContain("discard","run_command");
        }
        var hover = page.body().children().stream().flatMap(c -> c.children().stream())
                .map(Component::hoverEvent).filter(Objects::nonNull).findFirst().orElseThrow();
        assertThat(GsonComponentSerializer.gson().serialize((Component)hover.value()).toLowerCase(Locale.ROOT))
                .contains("#6789ab","#654321").doesNotContain("discard");
    }
}
