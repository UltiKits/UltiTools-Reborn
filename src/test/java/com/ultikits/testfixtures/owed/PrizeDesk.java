package com.ultikits.testfixtures.owed;

import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.services.OwedItems;
import com.ultikits.ultitools.ui.ContainerSpec;
import com.ultikits.ultitools.ui.Disposition;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** Written the way a module author or external plugin developer would: public API only. */
@Service
public class PrizeDesk {
    public static PrizeDesk instance;
    private final OwedItems owed;

    public PrizeDesk(OwedItems owed) {
        this.owed = owed;
        instance = this; // NOPMD - the test needs the bean that the container created
    }

    public CompletionStage<OwedItems.Outcome> award(UUID winner, int diamonds) {
        return owed.give(winner, List.of(new ItemStack(Material.DIAMOND, diamonds)), "tournament prize");
    }

    /** What a claim command calls after the player made room. */
    public CompletionStage<OwedItems.Outcome> claim(Player player) {
        return owed.deliver(player);
    }

    public ContainerSpec tradeWindow(UUID contributor, ItemStack offer) {
        return ContainerSpec.storage(1).disposition(Disposition.RETURN_TO_CONTRIBUTORS)
                .initial(contributor, List.of(offer)).undelivered(owed.handler("trade window")).build();
    }
}
