package com.ultikits.testfixtures.uiqueries;

import com.ultikits.ultitools.ui.UiService;
import java.util.List;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** A shop written only against the public API: charges only for goods that fit. */
public final class Shop {
    private final UiService ui;
    private int balance;

    public Shop(UiService ui, int balance) { this.ui = ui; this.balance = balance; }

    public boolean buy(Player player, int price, List<ItemStack> goods) {
        if (balance < price || !ui.canDeliver(player, goods)) { return false; }
        balance -= price;
        ui.deliver(player, goods);
        return true;
    }

    public int balance() { return balance; }
}
