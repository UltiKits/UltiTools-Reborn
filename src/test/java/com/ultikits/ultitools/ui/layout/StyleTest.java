package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.List;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StyleTest {
    private final BuildScope scope = BuildScope.of(Theme.LIGHT, 60, Locale.ENGLISH,
            (runs, size) -> 4, t -> Component.text("Label"));

    @Test void buildersCopyValuesWithoutSharingState() {
        assertEquals(0, Style.class.getConstructors().length);
        assertEquals(0, Theme.class.getConstructors().length);
        assertEquals(Theme.LIGHT, Theme.builder().build());
        var theme = Theme.DARK.toBuilder().accent(1).build();
        assertEquals(1, theme.accent());
        assertNotEquals(Theme.DARK, theme);
        assertEquals(Theme.DARK, theme.toBuilder().accent(Theme.DARK.accent()).build());
        assertEquals(Theme.DARK.hashCode(), Theme.DARK.toBuilder().build().hashCode());
        var b = Style.builder().margin(3).marginLeft(1).padding(4).paddingRight(2)
                .minWidth(9).maxWidth(30).minHeight(10).maxHeight(40)
                .radius(5).topRightRadius(4).bottomLeftRadius(1).bottomRightRadius(3)
                .border(8).borderWidth(2).shadowColor(1).shadowOffsetX(-2).shadowOffsetY(3)
                .verticalGradient(1, 3);
        var style = b.build();
        assertNotEquals(style, b.radius(0).build());
        assertEquals(style, style.toBuilder().build());
        assertEquals(style.hashCode(), style.toBuilder().build().hashCode());
        assertEquals(5, style.topLeftRadius());
        assertEquals(0, b.build().bottomLeftRadius());
        assertEquals(2, style.paddingRight());
        assertNull(style.toBuilder().fill(42).build().gradientEnd());
        assertFalse(style.toBuilder().shadow(false).build().shadow());
    }

    @Test void minAndMaxConstrainThePaddedBoxAndMarginsMoveSiblings() {
        var s = Style.builder().minWidth(25).minHeight(20).maxWidth(30).maxHeight(25)
                .paddingTop(1).paddingRight(2).paddingBottom(3).paddingLeft(4)
                .marginTop(2).marginRight(3).marginBottom(4).marginLeft(5)
                .horizontalGradient(0, 255).border(12).borderWidth(2).topLeftRadius(4)
                .shadowColor(3).shadowOffsetX(-1).shadowOffsetY(2).build();
        UiComponent<Integer> child = local -> {
            assertEquals(24, local.width());
            return Node.image("pic", 5, 5, Text.plain("pic"));
        };
        var drawing = Drawing.record(Node.row(0, Node.box(s, child), Node.image("next", 3, 26, Text.plain("next"))), scope, 26);
        assertEquals(26, drawing.height());
        assertEquals(new DrawCommand.Box(new Rect(5, 2, 25, 20), s), drawing.commands().getFirst());
        assertEquals(new DrawCommand.Image("pic", new Rect(9, 3, 5, 5)), drawing.commands().get(1));
        assertEquals(new DrawCommand.Image("next", new Rect(33, 0, 3, 26)), drawing.commands().getLast());
        var full = Drawing.record(Node.box(s, Node.space(24, 21)), scope, 40);
        assertEquals(31, full.height());
        assertEquals(new Rect(5, 2, 30, 25), ((DrawCommand.Box)full.commands().getFirst()).rect());
        for (var childSize : List.of(Node.space(25, 1), Node.space(1, 22))) {
            assertThrows(IllegalArgumentException.class, () -> Drawing.record(Node.box(s, childSize), scope, 40));
        }
    }

    @Test void badValuesNameThePropertyAndRange() throws Exception {
        for (var name : List.of("minWidth", "minHeight", "maxWidth", "maxHeight", "borderWidth",
                "marginTop", "marginRight", "marginBottom", "marginLeft",
                "paddingTop", "paddingRight", "paddingBottom", "paddingLeft",
                "topLeftRadius", "topRightRadius", "bottomRightRadius", "bottomLeftRadius")) {
            var builder = Style.builder();
            Style.Builder.class.getMethod(name, int.class).invoke(builder, -1);
            invalid(builder, name, "0");
        }
        invalid(Style.builder().minWidth(9).maxWidth(8), "maxWidth", "9");
        invalid(Style.builder().minHeight(3).maxHeight(2), "maxHeight", "3");
        invalid(Style.builder().shadowOffsetX(-289), "shadowOffsetX", "288");
        invalid(Style.builder().shadowOffsetY(163), "shadowOffsetY", "162");
        invalid(Style.builder().shadowColor(-1), "shadowColor", "0xRRGGBB");
        invalid(Style.builder().horizontalGradient(-1, 0), "gradientStart", "0xRRGGBB");
        invalid(Style.builder().verticalGradient(0, -1), "gradientEnd", "0xRRGGBB");
        for (var s : List.of(Style.builder().minWidth(61), Style.builder().minHeight(41),
                Style.builder().margin(Integer.MAX_VALUE), Style.builder().paddingLeft(61))) {
            assertThrows(IllegalArgumentException.class,
                    () -> Drawing.record(Node.box(s.build(), Node.space(0, 0)), scope, 40));
        }
    }

    private void invalid(Style.Builder builder, String field, String range) {
        var message = assertThrows(IllegalArgumentException.class, builder::build).getMessage();
        assertTrue(message.contains(field) && message.contains(range), message);
    }
}
