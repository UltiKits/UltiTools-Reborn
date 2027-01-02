package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.scheduling.internal.FrameworkScheduling;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.dialog.PaperDialogPresenter;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.dialog.layout.LayoutFonts;
import com.ultikits.ultitools.ui.dialog.layout.LayoutHits;
import com.ultikits.ultitools.ui.dialog.layout.LayoutRenderer;
import com.ultikits.ultitools.ui.dialog.layout.LayoutSprites;
import com.ultikits.ultitools.ui.layout.BuildScope;
import com.ultikits.ultitools.ui.layout.Drawing;
import com.ultikits.ultitools.ui.layout.Node;
import com.ultikits.ultitools.ui.UiIcon;
import com.ultikits.ultitools.ui.layout.Controls;
import com.ultikits.ultitools.ui.layout.SelectCard;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;

/** Exercise the first layout and serialization without a player, registry or plugin callbacks. */
final class PanelWarmup {
    private PanelWarmup() {}

    static void run() {
        var create = PaperDialogPresenter.warmup(compile());
        if (!Thread.currentThread().isInterrupted()) FrameworkScheduling.scheduler().global().run(create);
    }

    static PanelLayout.Page compile() {
        var title = Text.plain("Page");
        var card = SelectCard.of(title, 1).key("first").selected(true)
                .leading(Node.icon(UiIcon.head(new UUID(0, 1)), 8));
        var target = Node.column(4, SelectCard.list(List.of(card, SelectCard.of(title, 3).key("second"))),
                Controls.pages(1, 9, n -> n), Controls.button(title, 2));
        var layout = Layout.<Integer>builder(title).root(target).build();
        var scope = BuildScope.of(layout.theme(), Layout.contentWidth(), Locale.ROOT,
                LayoutFonts.CURVES, ignored -> Component.text("Page"));
        var drawing = Drawing.layout(layout, scope.locale(), scope.measure(), scope.resolve());
        var hits = LayoutHits.of(drawing, 2, null);
        var renderer = new LayoutRenderer(LayoutFonts.INSTANCE, LayoutSprites.INSTANCE);
        var page = renderer.compile(layout, drawing, hits, scope, Component.text("Close"), ignored -> {});
        GsonComponentSerializer.gson().serialize(page.body());
        return page;
    }
}
