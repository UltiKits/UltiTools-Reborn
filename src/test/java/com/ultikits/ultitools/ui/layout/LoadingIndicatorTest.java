package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class LoadingIndicatorTest {
    @Test
    void plainIndicatorsWrapInsideTheirOwnRowsWithoutAddingTargets() {
        var spinner = Text.plain("加载中");
        var skeleton = Text.plain("Wait");
        var scope = new BuildScope(Theme.LIGHT, 8, Locale.CHINESE, (s, size, bold) -> s.length() * 4,
                t -> t == spinner ? "加载中" : "Wait");
        var root = Node.column(2, new Spinner<>(spinner).buildPlain(scope), new Skeleton<>(skeleton).buildPlain(scope));
        var drawing = Drawing.record(root, scope, 34);
        assertThat(drawing.height()).isEqualTo(34);
        assertThat(drawing.actions()).isEmpty();
        var lines = drawing.commands().stream().map(DrawCommand.Line.class::cast).toList();
        assertThat(lines).extracting(DrawCommand.Line::text).containsExactly("加载", "中", "Wa", "it");
        assertThat(lines).extracting(DrawCommand.Line::y).containsExactly(0, 8, 18, 26);
        for (var line : lines) {
            assertThat(line.x()).isZero();
            assertThat(line.text().length() * 4).isLessThanOrEqualTo(scope.width());
            assertThat(line.y() + line.size().pixels()).isLessThanOrEqualTo(drawing.height());
        }
        assertThatIllegalArgumentException().isThrownBy(() -> Drawing.record(root, scope, 33));
    }

    @Test
    void plainIndicatorsPreserveTheAuthorsWrappingLabelEvenAtNarrowWidths() {
        for (String value : new String[]{"Loading", "加载中", "Long text ".repeat(40)}) {
            var text = Text.plain(value);
            var scope = new BuildScope(Theme.LIGHT, 9, Locale.ENGLISH, (s, size, bold) -> s.length() * 6, t -> value);
            assertThat(new Spinner<>(text).buildPlain(scope)).isEqualTo(Node.text(text));
            assertThat(new Skeleton<>(text).buildPlain(scope)).isEqualTo(Node.text(text));
        }
        assertThatNullPointerException().isThrownBy(() -> new Spinner<>(null));
        assertThatNullPointerException().isThrownBy(() -> new Skeleton<>(null));
    }
}
