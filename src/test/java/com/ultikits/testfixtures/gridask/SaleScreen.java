package com.ultikits.testfixtures.gridask;

import com.ultikits.ultitools.item.ItemSpec;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.BindingMode;
import com.ultikits.ultitools.ui.ContainerSpec;
import com.ultikits.ultitools.ui.Disposition;
import com.ultikits.ultitools.ui.Form;
import com.ultikits.ultitools.ui.FormResponse;
import com.ultikits.ultitools.ui.Grid;
import com.ultikits.ultitools.ui.GridSession;
import com.ultikits.ultitools.ui.SlotContainer;
import com.ultikits.ultitools.ui.TextInput;
import com.ultikits.ultitools.ui.UiResult;
import com.ultikits.ultitools.ui.UiService;
import com.ultikits.ultitools.ui.UiSession;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/**
 * A sale window that holds the seller's real items and asks for a price, written the way a module author or an
 * external plugin developer would: only the public API and an injected {@link UiService}.
 */
public final class SaleScreen {
    private final UiService ui;
    private final TextInput price = TextInput.builder("price", Text.plain("Price")).build();
    /** The items on sale; ends, and returns them, when nobody shows it any more. */
    public final SlotContainer goods;
    /** What could not be returned to its contributor. */
    public final List<ItemStack> undelivered = new ArrayList<>();
    /** The open window. */
    public GridSession session;
    /** The last question. */
    public UiSession<FormResponse> question;

    public SaleScreen(UiService ui) {
        this.ui = ui;
        goods = ui.container(ContainerSpec.storage(1).disposition(Disposition.RETURN_TO_CONTRIBUTORS)
                .undelivered((contributor, items) -> undelivered.addAll(items)).build());
    }

    public GridSession open(Player seller) {
        session = ui.show(seller, grid("no price"));
        return session;
    }

    /** The goods at slot 0 and a button at slot 8 that asks for the price. */
    public Grid grid(String label) {
        return Grid.builder(Text.plain("Sale: " + label), 1)
                .bindRange(0, 0, 1, goods, 0, BindingMode.EDITABLE)
                .set(0, 8, ItemSpec.builder(Material.NAME_TAG).build(), click -> askPrice())
                .build();
    }

    private void askPrice() {
        question = session.ask(Form.builder(Text.plain("Price")).input(price).build());
        question.result().thenAccept(result -> {
            if (result instanceof UiResult.Completed<FormResponse> answer) {
                session.update(grid(answer.value().get(price)));
            }
        });
    }
}
