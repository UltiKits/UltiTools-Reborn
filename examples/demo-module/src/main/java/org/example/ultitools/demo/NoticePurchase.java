package org.example.ultitools.demo;

import com.ultikits.ultitools.utils.EconomyUtils;
import org.bukkit.entity.Player;

final class NoticePurchase {
    enum Result { UNAVAILABLE, BOUGHT, DECLINED }

    private NoticePurchase() { }

    static Result buy(Player player) {
        if (!EconomyUtils.isAvailable()) {
            return Result.UNAVAILABLE;
        }
        return EconomyUtils.withdraw(player, 10.0) ? Result.BOUGHT : Result.DECLINED;
    }
}
