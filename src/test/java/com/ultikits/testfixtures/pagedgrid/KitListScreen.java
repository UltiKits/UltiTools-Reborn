package com.ultikits.testfixtures.pagedgrid;

import com.ultikits.ultitools.item.ItemSpec;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Grid;
import com.ultikits.ultitools.ui.GridItem;
import com.ultikits.ultitools.ui.GridSession;
import com.ultikits.ultitools.ui.GridSlot;
import com.ultikits.ultitools.ui.PagedGrid;
import com.ultikits.ultitools.ui.UiService;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/**
 * A list screen written the way a module or a connected external plugin writes one: public API only, and an
 * injected or connected {@link UiService}. Clicking a kit deletes it and redraws the same page.
 */
public final class KitListScreen {
    public static final int PREVIOUS = 45;
    public static final int INDICATOR = 49;
    public static final int NEXT = 53;
    private final UiService ui;
    private final List<String> kits;

    public KitListScreen(UiService ui, List<String> kits) {
        this.ui = ui;
        this.kits = new ArrayList<>(kits);
    }

    public GridSession open(Player player) { return ui.show(player, menu().page(1)); }

    /** Removes a kit and shows the page the viewer is on again. */
    public void delete(String kit, GridSession session) {
        kits.remove(kit);
        session.update(menu().page(PagedGrid.pageOf(session.current())));
    }

    private PagedGrid<String> menu() {
        Grid frame = Grid.builder(Text.plain("Kits"), 6)
                .set(0, 4, icon(Material.BOOK, "Help"), null)
                .build();
        return PagedGrid.builder(frame, kits)
                .area(1, 1, 4, 7)
                .item(kit -> GridItem.of(icon(Material.CHEST, kit), click -> delete(kit, click.session())))
                .previous(GridSlot.ofIndex(PREVIOUS), icon(Material.ARROW, "Previous"))
                .next(GridSlot.ofIndex(NEXT), icon(Material.ARROW, "Next"))
                .indicator(GridSlot.ofIndex(INDICATOR), (page, pages) -> icon(Material.PAPER, page + "/" + pages))
                .build();
    }

    private static ItemSpec icon(Material material, String name) {
        return ItemSpec.builder(material).name(Text.plain(name)).build();
    }
}
