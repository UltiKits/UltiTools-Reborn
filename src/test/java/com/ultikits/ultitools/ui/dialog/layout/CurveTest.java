package com.ultikits.ultitools.ui.dialog.layout;

import com.ultikits.ultitools.compat.NeedsSprites;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.dialog.panel.PanelPack;
import com.ultikits.ultitools.ui.layout.*;
import java.util.*;
import java.util.zip.*;
import java.io.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CurveTest {
    @Test void cornerDoesNotOccludeItsBackingPixel() {
        var cover = new DrawCommand.Box(new Rect(0,0,20,20), 0xffffff, null, 4, false);
        assertFalse(LayoutPaint.covers(cover,new Rect(2,0,1,1)));
        assertTrue(LayoutPaint.covers(cover,new Rect(4,0,1,1)));
    }

    @Test void edgeFontLivesInMainPackWithoutShaders() throws Exception {
        try (var zip = new ZipInputStream(new ByteArrayInputStream(PanelPack.generate().bytes()))) {
            var files = new HashSet<String>();
            for (var e=zip.getNextEntry(); e!=null; e=zip.getNextEntry()) files.add(e.getName());
            assertFalse(files.stream().anyMatch(s -> s.contains("/shaders/")));
            assertTrue(files.contains(LayoutSprites.ROOT+"font/"+LayoutSprites.BASE+"edges.json"));
        }
    }

    private final BuildScope smooth = BuildScope.of(Theme.LIGHT,288,Locale.ENGLISH,
            (TextMeasure.Curves) LayoutFonts.INSTANCE::width, t -> Component.text("X"));
    private final BuildScope original = BuildScope.of(Theme.LIGHT,288,Locale.ENGLISH,
            LayoutFonts.INSTANCE,smooth.resolve());

    private Component body(Node<Integer> node, BuildScope scope) {
        var draw = Drawing.record(node,scope,162);
        var page = Layout.<Integer>builder(Text.plain("Plot")).root(node).build();
        return new LayoutRenderer(LayoutFonts.INSTANCE,LayoutSprites.INSTANCE)
                .compile(page,draw,LayoutHits.of(draw,18,null),scope,Component.text("X"),s -> {}).body();
    }

    @Test void onlyLoadedViewersReplaceExistingSprites() {
        var data = List.of(Chart.Entry.of(Text.plain("A"),2,0xe0e0e0),
                Chart.Entry.of(Text.plain("B"),3,0x383838));
        for (Node<Integer> node : List.<Node<Integer>>of(Chart.line(data),Chart.pie(data),Chart.ring(data),
                Shape.circle().size(4).build(),Shape.check().build(),Shape.arrow().size(13).build(),
                Shape.ring().start(270).sweep(153).build(),Controls.toggle(Text.plain("a"),true,b -> 1))) {
            var plain = Drawing.record(node,original,162);
            var active = Drawing.record(node,smooth,162);
            assertEquals(plain.height(),active.height());
            assertEquals(plain.actions(),active.actions());
            assertFalse(GsonComponentSerializer.gson().serialize(body(node,original)).contains("/edges"));
            assertTrue(GsonComponentSerializer.gson().serialize(body(node,smooth)).contains("/edges"));
        }
    }

    @Test void denseLineStopsBeforePageSerialization() {
        var line = Shape.polyline().width(288).height(60);
        for (int x=0; x<288; x++) line.point(x,x%2==0 ? 5 : 50);
        var shape = line.<Integer>build();
        assertEquals("curve",assertThrows(LayoutRenderer.Failure.class,() -> body(shape,smooth)).kind());
    }

    @Test void fullSizeAndDensePagesStayWithinBudget() {
        var items = new ArrayList<Node.At<Integer>>();
        for (int y=0; y<5; y++) for (int x=0; x<9; x++)
            items.add(Node.at(x*32,y*32,Shape.ring().size(32).fill(0xe0e0e0).build()));
        assertTrue(LayoutRenderer.bytes(body(Node.stack(288,160,items),smooth))<200_000);
        var ring = Shape.ring().size(162).innerDiameter(96).<Integer>build();
        assertTrue(LayoutRenderer.bytes(body(ring,smooth))<LayoutRenderer.bytes(body(ring,original)));
        var style = Style.builder().width(288).height(162).radius(12).horizontalGradient(0,0xfffffe).build();
        assertTrue(LayoutRenderer.bytes(body(Node.box(style,Node.space(0,0)),smooth))<160_000);
    }

    @Test void nativeLabelCoversAllTwentyScanlinesWithoutChangingAdvance() {
        var renderer = new LayoutRenderer(LayoutFonts.INSTANCE,LayoutSprites.INSTANCE);
        var label = renderer.control(Shape.rectangle().width(108).height(20).radius(6).build(),smooth);
        var seen = new BitSet();
        for (var child : label.children()) {
            if (!(child instanceof net.kyori.adventure.text.TranslatableComponent t) || !t.key().endsWith(".edges")) continue;
            assertEquals("",t.fallback());
            var string = ((net.kyori.adventure.text.TextComponent)t.arguments().getFirst().value()).content();
            int cursor = 0;
            for (char ch : string.toCharArray()) {
                if (ch<0xf5e0) {
                    int i = (ch-0xe000)%280;
                    seen.set((ch-0xe000)/280);
                    cursor += (i>=24 ? 3 : Math.max(2,1<<(i/3))+1)*4096;
                } else if (ch<0xf850) cursor += (ch-0xf720)*4096;
                else if (ch<0xf890) cursor += (ch-0xf850)*64;
                else cursor += ch-0xf890;
            }
            assertEquals(0,cursor);
        }
        assertEquals(20,seen.cardinality());
    }

    @Test void thinRingsEncodeBothEdgesInTheSameCell() {
        for (int diameter=2; diameter<=162; diameter++) {
            double r = diameter/2.0;
            int code = CurvePaint.radial(r-0.5,diameter%2==0 ? 0.5 : 0,r,r-0.5);
            assertTrue(code>=0 && code<640000);
            assertEquals(2,code/3%4);
        }
    }

    @NeedsSprites
    @Test void animationBoundsAndFallback() {
        for (int h : new int[]{9,36,37,72,73,108,109,144,145,162}) {
            var spinner = Shape.spinner().size(h).fill(0xe0e0e0).<Integer>build();
            var bar = Shape.shimmer().width(281).height(h).<Integer>build();
            var large = (DrawCommand.Sprite)Drawing.record(spinner,smooth,162).commands().getFirst();
            assertEquals(new Rect(0,0,h,h),large.rect());
            assertEquals("motion/scaled/spinner",large.id());
            var old = (DrawCommand.Sprite)Drawing.record(spinner,original,162).commands().getFirst();
            assertEquals("motion/spinner",old.id());
            assertEquals(new Rect((h-8)/2,(h-8)/2,8,8),old.rect());
            var tiles = Drawing.record(bar,smooth,162).commands();
            assertEquals(36,tiles.size());
            assertEquals(new Rect(280,0,1,h),((DrawCommand.Sprite)tiles.getLast()).rect());
            assertEquals(35,Drawing.record(bar,original,162).commands().size());
            assertTrue(GsonComponentSerializer.gson().serialize(body(bar,smooth)).contains("motion/scaled/"));
            assertFalse(GsonComponentSerializer.gson().serialize(body(bar,original)).contains("motion/scaled/"));
            body(spinner,smooth);
        }
    }
}
