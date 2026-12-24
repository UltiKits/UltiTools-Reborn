package fixture.doubles;

import java.time.Duration;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.bukkit.entity.Player;

import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.TaskHandle;

/** A service as an author writes it, using only public API. Nothing in it knows about the test kit. */
public final class Reminder {
    private final Scheduler scheduler;

    public Reminder(Scheduler scheduler) {
        this.scheduler = scheduler;
    }

    public TaskHandle remind(Player player, Duration delay, Runnable reminder) {
        return scheduler.entity(player).runLater(delay, reminder);
    }

    public TaskHandle every(Duration period, Runnable reminder) {
        return scheduler.global().runRepeating(period, period, ignored -> reminder.run());
    }

    public void load(Supplier<String> slowRead, Consumer<String> onTick) {
        scheduler.async().supply(slowRead).thenAcceptAsync(onTick, scheduler.global());
    }
}
