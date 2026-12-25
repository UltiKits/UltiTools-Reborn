package fixture.purchase;

import java.util.ArrayList;
import java.util.List;

import org.bukkit.entity.Player;

import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.utils.EconomyUtils;
import com.ultikits.ultitools.utils.FailedDelivery;
import com.ultikits.ultitools.utils.PurchaseResult;

/** Author code that is the same in a module and in an ordinary plugin: both only need their Scheduler. */
public class Kiosk {
    private final Scheduler scheduler;
    public final List<String> delivered = new ArrayList<>();
    public final List<PurchaseResult> results = new ArrayList<>();

    public Kiosk(Scheduler scheduler) {
        this.scheduler = scheduler;
    }

    public void sell(Player player, double price) {
        EconomyUtils.purchase(scheduler, player, price, FailedDelivery.REFUND, () -> delivered.add(player.getName()))
                .thenAccept(results::add);
    }

    public void sellBroken(Player player, double price, FailedDelivery onFailure) {
        EconomyUtils.purchase(scheduler, player, price, onFailure, () -> {
            throw new IllegalStateException("out of stock");
        }).thenAccept(results::add);
    }
}
