package com.ultikits.testfixtures.uisession;

import com.ultikits.ultitools.item.ItemSpec;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.ClickThrottle;
import com.ultikits.ultitools.ui.CloseCause;
import com.ultikits.ultitools.ui.CloseReason;
import com.ultikits.ultitools.ui.Grid;
import com.ultikits.ultitools.ui.GridClick;
import com.ultikits.ultitools.ui.GridSession;
import com.ultikits.ultitools.ui.UiResult;
import com.ultikits.ultitools.ui.UiService;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/**
 * Two menus sharing one click limit, written the way a module author or an external plugin developer would:
 * only the public API and an injected {@link UiService}.
 */
public final class ShopScreens {
    private final UiService ui;
    private final ClickThrottle clicks;
    /** What a player bought, and how each menu ended. */
    public final List<String> log = new ArrayList<>();

    public ShopScreens(UiService ui, Duration clickWindow) {
        this.ui = ui;
        clicks = ClickThrottle.of(clickWindow);
    }

    public GridSession openCategories(Player viewer) {
        return show(viewer, "categories", click -> openGoods(click.viewer()));
    }

    public GridSession openGoods(Player viewer) {
        return show(viewer, "goods", click -> log.add("bought"));
    }

    private GridSession show(Player viewer, String name, Consumer<GridClick> action) {
        GridSession session = ui.show(viewer, Grid.builder(Text.plain(name), 1)
                .set(0, 0, ItemSpec.builder(Material.EMERALD).build(), click -> {
                    if (clicks.tryAcquire(click)) { action.accept(click); }
                }).build());
        session.result().thenAccept(result -> log.add(name + ":" + describe(session, result)));
        return session;
    }

    private static String describe(GridSession session, UiResult<?> result) {
        if (!(result instanceof UiResult.Closed<?> closed) || closed.reason() != CloseReason.INTERRUPTED) {
            return "ended";
        }
        if (!session.wasShown()) { return "never shown"; }
        return session.closeCause().filter(CloseCause.DEATH::equals).isPresent() ? "died" : "interrupted";
    }
}
