package com.ultikits.ultitools.ui.dialog.layout;

import java.util.List;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class LayoutRowTest {
    static LayoutSprites moves() {
        var sprites = mock(LayoutSprites.class);
        when(sprites.move4(anyInt())).thenAnswer(i -> {
            int dx = i.getArgument(0);
            return List.of(tile(dx));
        });
        return sprites;
    }

    static LayoutSprites.Tile tile(int dx) {
        return new LayoutSprites.Tile(Key.key("test:space"), "move." + dx, dx, 0,0);
    }

    @Test void rejectsAPrefixThatWrapsEvenIfTheFinalWidthIsCorrect() {
        var row = new LayoutRow(moves(),146,false);
        assertThatThrownBy(() -> row.put(0, Component.text("*"), 151*4)).isInstanceOf(IllegalStateException.class);
        var safe = new LayoutRow(moves(),136,false);
        safe.put(0,Component.text("*"),151*4);
        safe.finish();
    }

    @Test void checksTheMeasuredWidthOfTheEntireWidgetIncludingSingleLinePages() {
        var row = new LayoutRow(moves(),144,false);
        row.put(0,Component.text("*"),145*4);
        row.finish();
        assertThatThrownBy(() -> LayoutRow.verify(row)).isInstanceOf(IllegalStateException.class);
        var wide = new LayoutRow(moves(),146,false);
        wide.finish();
        LayoutRow.verify(wide);
        LayoutRow.verify(wide,row);
    }

    @Test void refusesQuarterPixelDriftAndOverflowInsideAMultiGlyphMove() {
        var sprites = moves();
        doReturn(List.of(tile(-40))).when(sprites).move4(-41);
        var row = new LayoutRow(sprites,146,false);
        assertThatThrownBy(() -> row.put(0,Component.text("*"),41)).isInstanceOf(IllegalStateException.class);
        doReturn(List.of(tile(600),tile(-599))).when(sprites).move4(1);
        var next = new LayoutRow(sprites,146,false);
        assertThatThrownBy(() -> next.put(1,Component.text("*"),41)).isInstanceOf(IllegalStateException.class);
    }
}
