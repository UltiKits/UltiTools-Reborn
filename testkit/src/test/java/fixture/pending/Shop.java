package fixture.pending;

import java.util.ArrayList;
import java.util.List;

import org.bukkit.entity.Player;

import com.ultikits.ultitools.scheduling.NotRunReason;
import com.ultikits.ultitools.scheduling.PendingTasks;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.TaskHandle;
import com.ultikits.ultitools.scheduling.Ticks;
import com.ultikits.ultitools.scheduling.WhenUnavailable;

/** Author code that is the same in a module and in an ordinary plugin: both only need their Scheduler. */
public class Shop {
    private final Scheduler scheduler;
    private final PendingTasks greetings;
    public final List<String> greeted = new ArrayList<>();
    public final List<String> delivered = new ArrayList<>();
    public final List<NotRunReason> refunds = new ArrayList<>();

    public Shop(Scheduler scheduler) {
        this.scheduler = scheduler;
        this.greetings = new PendingTasks(scheduler);
    }

    public void greetSoon(Player player) {
        greetings.runLaterIfAbsent(player, Ticks.of(10), WhenUnavailable.DEFER, () -> greeted.add(player.getName()));
    }

    public boolean isGreetingPending(Player player) {
        return greetings.isPending(player);
    }

    public TaskHandle deliver(Player player) {
        return scheduler.entity(player).runOrElse(() -> delivered.add(player.getName()), refunds::add);
    }
}
