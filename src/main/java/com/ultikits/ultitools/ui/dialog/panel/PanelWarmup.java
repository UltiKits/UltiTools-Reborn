package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.dialog.layout.LayoutFonts;
import com.ultikits.ultitools.ui.dialog.layout.LayoutHits;
import com.ultikits.ultitools.ui.dialog.layout.LayoutRenderer;
import com.ultikits.ultitools.ui.dialog.layout.LayoutSprites;
import com.ultikits.ultitools.ui.layout.BuildScope;
import com.ultikits.ultitools.ui.layout.Drawing;
import com.ultikits.ultitools.ui.layout.Node;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;

/** Exercise the first layout and serialization without a player, registry or plugin callbacks. */
final class PanelWarmup {
    private PanelWarmup() {}

    static PanelLayout.Page compile() {
        var title = Text.plain("Page");
        var target = new Node.Target<>(title, 1, null, "go", Node.<Integer>text(title));
        var layout = Layout.<Integer>builder(title).root(target).build();
        var scope = new BuildScope(layout.theme(), Layout.CONTENT_WIDTH, Locale.ROOT,
                LayoutFonts.INSTANCE, _ -> Component.text("Page"));
        var drawing = Drawing.layout(layout, scope.locale(), scope.measure(), scope.resolve());
        var hits = LayoutHits.of(drawing, 2, null);
        var renderer = new LayoutRenderer(LayoutFonts.INSTANCE, LayoutSprites.INSTANCE);
        var page = renderer.compile(layout, drawing, hits, scope, Component.text("Close"), _ -> {});
        GsonComponentSerializer.gson().serialize(page.body());
        return page;
    }
}
