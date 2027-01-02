package com.ultikits.ultitools.ui.dialog.layout;

import com.ultikits.ultitools.compat.NeedsSprites;
import com.ultikits.ultitools.stub.ObjectTexts;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.dialog.panel.PanelLayout;
import com.ultikits.ultitools.ui.layout.*;
import java.util.*;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.*;
import net.kyori.adventure.text.event.ClickEvent;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.*;

class LayoutProjectionTest {
    private static final Text NAME = Text.plain("label");
    private final LayoutSprites sprites = LayoutSprites.INSTANCE;
    private final Layout<Integer> layout = Layout.<Integer>builder(NAME).root(Node.text(NAME)).build();
    private final BuildScope scope = BuildScope.of(Theme.LIGHT,288,Locale.ENGLISH,LayoutFonts.INSTANCE,t -> Component.text("hidden"));

    private PanelLayout.Page compile(Drawing<Integer> drawing, LayoutHits hits) {
        return new LayoutRenderer(LayoutFonts.INSTANCE,sprites)
                .compile(layout,drawing,hits,scope,Component.text("Leave"),s -> fail(s));
    }

    @Test void plateSpansThePanelForEveryHeightIncludingEmptyPages() {
        for (int n=0; n<=18; n++) {
            var drawing = new Drawing<Integer>(List.of(), List.of(), n*9);
            var hits = LayoutHits.of(drawing,n,null);
            int rows = Math.max(2,n);
            var body = compile(drawing,hits).body();
            assertThat(body.children()).hasSize(2*rows-1);
            var first = body.children().getFirst().children();
            var tile = sprites.tile("plate/"+rows,0);
            assertThat(tile.height()).isEqualTo(rows*9+8);
            int cursor=0;
            var coverage = new BitSet();
            for (var child : first) {
                var key = ((TranslatableComponent)child).key();
                if (key.equals(tile.translationKey())) {
                    int left = cursor/4-136+154;
                    coverage.set(left,left+tile.width());
                    cursor += tile.advance4();
                } else cursor += frame(key,rows) ? tile.advance4() : delta(key);
            }
            assertThat(cursor).isEqualTo(272*4);
            assertThat(covered(coverage)).isTrue();
            coverage.clear(307);
            assertThat(covered(coverage)).isFalse();
        }
    }

    @Test void bothHalvesOfThePlatePrecedeTheFirstLineOfText() {
        var line = new DrawCommand.Line(List.of(new DrawCommand.Run("heading",0xffffff,false)),0,0,FontSize.BODY);
        var drawing = new Drawing<Integer>(List.of(line),List.of(),162);
        var body = compile(drawing,LayoutHits.of(drawing,18,null)).body();
        var plate = sprites.tile("plate/18",0).translationKey();
        var order = new ArrayList<String>();
        for (var row : body.children()) for (var child : row.children()) {
            if (child instanceof TranslatableComponent t && t.key().equals(plate)) order.add("plate");
            if (child instanceof TextComponent t && !t.content().isEmpty()) order.add(t.content());
        }
        assertThat(order).containsExactly("plate","plate","heading");
    }

    private boolean covered(BitSet bits) { return bits.nextClearBit(0)==308; }
    private boolean frame(String key,int rows) {
        return key.equals(sprites.tile("left/"+rows,0).translationKey())
                || key.equals(sprites.tile("right/"+rows,0).translationKey());
    }
    private int delta(String key) { return Integer.parseInt(key.substring(key.lastIndexOf('.')+1)); }

    @Test void replayEncodedClickGlyphsAtEveryPixelIncludingOnePixelRemainders() {
        var drawing = new Drawing<Integer>(List.of(
                LayoutHitsTest.hit(0,0,1,162,0,"a"), LayoutHitsTest.hit(1,0,45,162,1,"b"),
                LayoutHitsTest.hit(46,0,242,162,2,"c")),List.of(0,1,2),162);
        var hits = LayoutHits.of(drawing,18,null);
        var body = compile(drawing,hits).body();
        String[][] pixels = new String[162][288];
        var plate = sprites.tile("plate/18",0);
        var click = clicks();
        for (int row=0; row<18; row++) {
            int center = row == 0 ? 136 : 146;
            int cursor=0;
            for (Component c : body.children().get(2*row).children()) {
                String key = ((TranslatableComponent)c).key();
                if (key.equals(plate.translationKey()) || frame(key,18)) {
                    assertThat(c.clickEvent()).isNull();
                    cursor += plate.advance4();
                } else if (click.containsKey(key)) {
                    var tile = click.get(key);
                    var event = (ClickEvent.Payload.Custom)c.clickEvent().payload();
                    assertThat(event.key()).isEqualTo(LayoutHits.KEY);
                    int x = cursor/4-center+144;
                    int y = row*9+Math.max(0,7-tile.height())+Integer.parseInt(c.font().value().split("/g")[1]);
                    for (int dy=0; dy<tile.height(); dy++) for (int dx=0; dx<tile.advance4()/4; dx++) {
                        if (pixels[y+dy][x+dx] != null) fail("overlap");
                        pixels[y+dy][x+dx] = event.nbt().string();
                    }
                    cursor += tile.advance4();
                } else cursor += delta(key);
                assertThat(cursor).isLessThanOrEqualTo(292*4);
            }
            assertThat(cursor).isEqualTo(center*8);
        }
        for (var row : pixels) for (int x=0; x<288; x++)
            assertThat(row[x]).isEqualTo("{u:\"" + hits.tokens().get(x==0 ? 0 : x<46 ? 1 : 2) + "\"}");
    }

    private Map<String,LayoutSprites.Tile> clicks() {
        var click = new HashMap<String,LayoutSprites.Tile>();
        for (int h=1; h<=64; h*=2) for(int w=1; w<=128; w*=2) {
            var tile = sprites.tile("click/"+w+"x"+h,Math.max(0,7-h));
            click.put(tile.translationKey(),tile);
        }
        return click;
    }

    @Test void reportsTheActualLargestCategoryWithoutEchoingHintsAndDoesNotTruncate() {
        var warnings = new ArrayList<String>();
        var renderer = new LayoutRenderer(LayoutFonts.INSTANCE,sprites);
        var hit = new DrawCommand.Hit(new Rect(0,9,1,1),0,NAME,NAME,"click");
        var drawing = new Drawing<>(List.of(hit),List.of(1),18);
        var hits = LayoutHits.of(drawing,2,null);
        for (int length : List.of(23000,55000,90000)) {
            var viewer = BuildScope.of(Theme.LIGHT,288,Locale.ENGLISH,LayoutFonts.INSTANCE,t -> Component.text("汐".repeat(length)));
            if (length<90000) {
                var page = renderer.compile(layout,drawing,hits,viewer,Component.text("Leave"),warnings::add);
                int total = LayoutRenderer.bytes(page.title())+LayoutRenderer.bytes(page.body())+LayoutRenderer.bytes(page.actions().getFirst().label());
                if (length==23000) assertThat(warnings).isEmpty();
                else assertThat(warnings).singleElement().asString().contains(Integer.toString(total),"Hit","256 KiB","plain").doesNotContain("汐");
            } else assertThatThrownBy(() -> renderer.compile(layout,drawing,hits,viewer,Component.text("Leave"),warnings::add))
                    .isInstanceOf(LayoutRenderer.Failure.class).hasMessageContaining("Hit").hasMessageNotContaining("汐");
        }
    }

    @Test void popupOccludesTheEarlierRowsIncludingIconsDeferredToTheEnd() {
        var cover = new Rect(0,18,80,48);
        var drawing = new Drawing<Integer>(List.of(
                new DrawCommand.Line(List.of(new DrawCommand.Run("behind",0xffffff,false)),1,36,FontSize.BODY),
                new DrawCommand.Icon(com.ultikits.ultitools.ui.UiIcon.head(UUID.randomUUID()),2,42,16),
                LayoutHitsTest.hit(0,0,288,90,0,null),LayoutHitsTest.hit(0,18,80,48,null,null),
                new DrawCommand.Box(cover,0x0,null,0,false),
                new DrawCommand.Line(List.of(new DrawCommand.Run("front",0xffffff,false)),1,36,FontSize.BODY)),List.of(1),90);
        var body = compile(drawing,LayoutHits.of(drawing,10,null)).body();
        assertThat(body.children().stream().flatMap(c -> c.children().stream()))
                .noneMatch(ObjectTexts::isObject);
        assertThat(net.kyori.adventure.text.serializer.gson.GsonComponentSerializer.gson().serialize(body))
                .contains("front").doesNotContain("behind");
    }

    @NeedsSprites
    @Test void staticAndAnimatedObjectsShareOnePlacement() {
        var catalog = new LayoutSprites(s -> {
            for (String name : List.of("spinner","spinner/static")) s.registerObject("motion/"+name,
                    new LayoutSprites.ObjectTile(Key.key("minecraft:gui"),Key.key("test:"+name),32));
        });
        var drawing = new Drawing<Integer>(List.of(new DrawCommand.Sprite("motion/spinner",new Rect(10,5,8,8),0xABCDEF)),List.of(),18);
        for (boolean enabled : List.of(true,false)) {
            var page = new LayoutRenderer(LayoutFonts.INSTANCE,catalog,enabled).compile(layout,drawing,LayoutHits.of(drawing,2,null),
                    scope,Component.text("Leave"),s -> fail(s));
            var json = net.kyori.adventure.text.serializer.gson.GsonComponentSerializer.gson().serialize(page.body());
            assertThat(json).contains("test:spinner");
            assertThat(json.contains("/static")).isNotEqualTo(enabled);
        }
    }
}
