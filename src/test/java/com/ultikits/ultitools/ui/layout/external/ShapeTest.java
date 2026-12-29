package com.ultikits.ultitools.ui.layout.external;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.layout.*;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ShapeTest {
    private static final BuildScope SCOPE = new BuildScope(Theme.LIGHT, 288, Locale.US,
            (runs, f) -> runs.size(), t -> ((Text.Literal)t).component());

    private List<DrawCommand> draw(Node<?> node) {
        return Drawing.record(node, SCOPE, 162).commands();
    }

    @Test void externalPlotsMatchBuiltInGraphics() {
        var data = List.of(new Chart.Entry(Text.plain("A"), 1, 123), new Chart.Entry(Text.plain("B"), 3, 42));
        Node<Object> line = new Node.Stack<>(170, 74, List.of(
                new Node.At<>(0, 0, Shape.polyline().width(170).height(74).color(SCOPE.theme().accent())
                        .point(2, 54).point(150, 2).build()),
                new Node.At<>(0, 52, Shape.circle().size(4).color(123).build()),
                new Node.At<>(148, 0, Shape.circle().size(4).color(42).build())));
        assertEquals(draw(line), draw(Chart.line(data)).stream().filter(DrawCommand.Sprite.class::isInstance).toList());
        for (boolean ring : List.of(false, true)) {
            Node<Object> plot = new Node.Stack<>(64, 64, List.of(
                    new Node.At<>(0, 0, (ring ? Shape.ring() : Shape.sector()).start(90).sweep(270).color(42).build()),
                    new Node.At<>(0, 0, (ring ? Shape.ring() : Shape.sector()).sweep(90).color(123).build())));
            var chart = ring ? Chart.ring(data) : Chart.pie(data);
            assertEquals(draw(plot), draw(chart).stream()
                    .filter(c -> c instanceof DrawCommand.Sprite s && s.rect().width() == 64).toList());
        }
    }

    @Test void loading() {
        var name = Text.plain("Loading");
        assertEquals(draw(new Spinner<>(name)), draw(Shape.spinner().color(SCOPE.theme().accent()).build()));
        assertEquals(draw(new Skeleton<>(name)), draw(Shape.shimmer().width(64).color(SCOPE.theme().muted()).build()));
    }

    @Test void shapesAndBounds() {
        var builder = Shape.rectangle().width(16).height(10).color(123);
        Shape<String> square = builder.build();
        var rounded = builder.radius(3).build();
        assertEquals(0, assertInstanceOf(DrawCommand.Box.class, draw(square).getFirst()).topLeftRadius());
        assertEquals(3, assertInstanceOf(DrawCommand.Box.class, draw(rounded).getFirst()).topLeftRadius());
        assertEquals(45, draw(Shape.circle().build()).size());
        assertEquals(45, draw(Shape.ring().build()).size());
        assertEquals(2, draw(Shape.sector().start(359).sweep(2).build()).size());
        for (var shape : List.of(Shape.check(), Shape.arrow().angle(90), Shape.arrow().angle(180),
                Shape.arrow().angle(270), Shape.arrow(), Shape.polyline().width(8).height(8)
                        .point(7,7).point(0,0).point(0,7))) {
            assertFalse(draw(shape.build()).isEmpty());
        }
        for (var bad : List.of(Shape.spinner().size(7), Shape.ring().size(0), Shape.shimmer().width(7),
                Shape.spinner().width(9), Shape.shimmer().height(7), Shape.spinner().size(163),
                Shape.arrow().angle(45), Shape.circle().size(163), Shape.sector().sweep(361),
                Shape.rectangle().width(289), Shape.polyline().point(0,0).point(500,0))) {
            assertThrows(IllegalArgumentException.class, bad::build);
        }
    }
}
