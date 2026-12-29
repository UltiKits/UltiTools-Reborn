package com.ultikits.ultitools.ui.dialog.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.layout.*;
import com.ultikits.ultitools.ui.layout.DrawCommand.Hit;
import java.util.*;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.*;

class LayoutHitsTest {
    static Hit hit(int x, int y, int width, int height, Integer id, String key) {
        return new Hit(new Rect(x,y,width,height), id, Text.plain("label"), null, key);
    }

    @Test void nullActionBlocksTheCoveredArea() {
        var drawing = new Drawing<>(List.of(hit(0,0,20,10,0,"a"),hit(20,0,20,10,1,"b"),
                hit(0,0,30,10,null,null),hit(4,2,8,6,2,"c")), List.of("a","b","c"), 18);
        var hits = LayoutHits.of(drawing, 2, null);
        assertThat(hits.actions().values()).containsExactlyInAnyOrder(1, 2);
        assertThat(hits.regions().values()).containsExactlyInAnyOrder(List.of(new Rect(30,0,10,10)), List.of(new Rect(4,2,8,6)));
    }

    @Test void popupsBlockAllOldActionsAndShareOneDismissId() {
        List<DrawCommand> commands = new ArrayList<>(List.of(hit(0,0,288,162,0,"a"),
                hit(0,0,288,162,1,"dismiss"),hit(80,36,128,80,null,null)));
        for (int i=0; i<4; i++) commands.add(hit(88,44+i*16,112,16,i+2,"item"+i));
        var drawing = new Drawing<>(commands, List.of(0,1,2,3,4,5), 162);
        var hits = LayoutHits.of(drawing,18,null);
        assertThat(hits.actions().values()).containsExactlyInAnyOrder(1,2,3,4,5);
        assertThat(hits.regions().values().stream().flatMap(List::stream)).hasSize(8);
        assertThat(hits.actions().keySet()).allMatch(k -> k.matches("1\\.[A-Za-z0-9_-]{22}\\.[0-9]+"));
        var next = LayoutHits.of(drawing,18,hits);
        assertThat(next.actions().keySet()).doesNotContainAnyElementsOf(hits.actions().keySet());
        assertThat(next.stable()).containsExactlyInAnyOrder(1,2,3,4,5);
    }

    @Test void anOmittedStripCannotExposeTheButtonBehindItOrIssueAnInvisibleToken() {
        var behind = hit(0,0,30,10,0,"back");
        var dismiss = hit(0,0,288,162,1,"dismiss");
        var popup = hit(0,5,288,157,null,null);
        var open = new Drawing<>(List.of(behind,dismiss,popup), List.of("back","close"), 162);
        var hits = LayoutHits.of(open,18,null);
        assertThat(hits.regions()).isEmpty();
        assertThat(hits.tokens()).isEmpty();
        assertThat(hits.actions()).isEmpty();
        var closed = new Drawing<>(List.of(behind), List.of("back"), 162);
        assertThat(LayoutHits.of(closed,18,hits).positions()).containsEntry("back",List.of(behind.rect()));
    }

    @Test void onlyUniqueKeysAtIdenticalVisiblePositionsAreStable() {
        var first = new Drawing<>(List.of(hit(1,2,12,12,0,"plus")), List.of("a"), 18);
        var prev = LayoutHits.of(first,2,null);
        for (String key : Arrays.asList(null,"","buy","plus")) {
            var drawing = new Drawing<>(List.of(hit(1,2,12,12,0,key),hit(0,15,5,2,1,"plus")),List.of(0,1), 18);
            assertThat(LayoutHits.of(drawing,2,prev).stable()).isEmpty();
        }
        assertThat(LayoutHits.of(first,3,prev).stable()).isEmpty();
        var clipped = new Drawing<>(List.of(first.commands().getFirst(),hit(1,2,1,1,null,null)),List.of(1), 18);
        assertThat(LayoutHits.of(clipped,2,prev).stable()).isEmpty();
    }
}
