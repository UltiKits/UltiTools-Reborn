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
            t -> t == TITLE ? "Friends" : "汐 Иван John");

    @Test void realFontsAndSpritesWithLeaveAndOneVisibleToken() {
        for (var mode : Layout.Appearance.values()) {
            var button = new Node.Target<>(TITLE,1,TITLE,"same",Node.<Integer>text(Text.plain("friend")));
            var layout = Layout.<Integer>builder(TITLE).appearance(mode).root(button).build();
            var drawing = Drawing.layout(layout,scope.locale(),fonts,scope.resolve());
            var hits = LayoutHits.of(drawing,mode == Layout.Appearance.FULL ? 18 : 3,null);
            var page = renderer.compile(layout,drawing,hits,scope,Component.text("Leave"),s -> fail(s));
            assertThat(page.actions()).singleElement().satisfies(a -> assertThat(a.label()).isEqualTo(Component.text("Leave")));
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
}
