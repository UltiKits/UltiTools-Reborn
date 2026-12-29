package com.ultikits.ultitools.ui.dialog.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.layout.*;
import com.ultikits.ultitools.ui.layout.DrawCommand.Sprite;
import java.util.*;
import java.util.stream.IntStream;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TranslatableComponent;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ChartRenderTest {
    private final LayoutSprites sprites = LayoutSprites.INSTANCE;
    private final BuildScope scope = new BuildScope(Theme.LIGHT,288,Locale.ENGLISH,LayoutFonts.INSTANCE,
            t -> ((Text.Literal)t).component());

    @Test void lineMarkersAndSegmentsKeepTheirPositions() {
        check(line(new int[]{7,23,15,46,88,91,90}));
        check(line(IntStream.rangeClosed(1,16).toArray()));
        for (int seed : List.of(2278,2281,7150)) {
            var random = new Random(seed);
            for (int count : List.of(1,2,7,16,30)) {
                var chart = line(random.ints(count,-50,51).toArray());
                for (int dy=0; dy<9; dy++) {
                    int width = List.of(170,212,288).get(dy%3);
                    check(new Node.Stack<>(width,74+dy,List.of(new Node.At<>(0,dy,chart))));
                }
            }
        }
    }

    private Chart<Integer> line(int[] values) {
        return Chart.line(Arrays.stream(values).mapToObj(v -> new Chart.Entry(Text.plain("A"),v,0x127abc)).toList());
    }

    private void check(Node<Integer> root) {
        var layout = Layout.<Integer>builder(Text.plain("Line")).root(root).build();
        var drawing = Drawing.layout(layout,scope.locale(),LayoutFonts.INSTANCE,scope.resolve());
        var hits = LayoutHits.of(drawing,2,null);
        var page = new LayoutRenderer(LayoutFonts.INSTANCE,sprites).compile(layout,drawing,hits,scope,
                Component.text("Leave"),s -> fail(s));
        var expected = new ArrayList<Sprite>();
        for (var c : drawing.commands()) if (c instanceof Sprite sprite) expected.add(sprite);
        assertFalse(expected.isEmpty());
        // Each foreground glyph is positioned relative to the center and followed by a cursor reset.
        for (int row=0; row<hits.rows(); row++) {
            var children = page.body().children().get(row*2).children();
            for (int i=0; i<children.size(); i++) {
                if (!(children.get(i) instanceof TranslatableComponent t) || t.color()==null
                        || (t.color().value()!=0x127abc && t.color().value()!=Theme.LIGHT.accent())) continue;
                int index = -1;
                for (int j=0; j<expected.size(); j++) {
                    var s = expected.get(j);
                    int dy = s.rect().y()+hits.shift()-9*row;
                    int start = Math.max(0,7-s.rect().height());
                    if (dy<start || dy>=start+9 || s.tint()!=t.color().value()) continue;
                    var tile = sprites.tile(s.id(),dy);
                    if (!tile.translationKey().equals(t.key()) || !tile.font().equals(t.font())) continue;
                    var moves = sprites.move4(4*(s.rect().x()-144));
                    if (!moves.isEmpty() && !children.get(i-1).equals(LayoutRow.glyph(moves.getFirst()))) continue;
                    index = j;
                    break;
                }
                assertTrue(index>=0,"Unmatched chart glyph in row "+row+": "+t);
                expected.remove(index);
            }
        }
        assertTrue(expected.isEmpty(),expected::toString);
    }
}
