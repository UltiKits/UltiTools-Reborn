package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class LoadingIndicatorTest {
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
