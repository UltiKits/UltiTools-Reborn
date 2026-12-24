package fixture.helpers;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import com.ultikits.ultitools.scheduling.BatchRun;
import com.ultikits.ultitools.scheduling.Countdown;
import com.ultikits.ultitools.scheduling.RetryingTask;
import com.ultikits.ultitools.scheduling.Scheduler;

/** Author code that is the same in a module and in an ordinary plugin: both only need their Scheduler. */
public class Cleaner {
    private final Scheduler scheduler;
    public final Countdown countdown;
    public final List<String> events = new CopyOnWriteArrayList<>();
    public volatile BatchRun<Integer> removal;

    public Cleaner(Scheduler scheduler) {
        this.scheduler = scheduler;
        this.countdown = Countdown.start(scheduler.global(), Duration.ofSeconds(15),
                List.of(Duration.ofSeconds(60), Duration.ofSeconds(10)),
                left -> events.add("cleaning in " + left.toSeconds()), this::clean);
    }

    public void clean() {
        if (removal != null && removal.isRunning()) {
            return;
        }
        removal = BatchRun.start(scheduler.global(), List.of(1, 2, 3, 4, 5), 2, id -> events.add("removed " + id));
        removal.completion().thenRun(() -> events.add("removed all " + removal.processed()));
    }

    public RetryingTask save(Runnable storage) {
        return RetryingTask.untilSuccess(scheduler, "Cleaner save", Duration.ofMillis(50), Duration.ofMillis(200),
                storage);
    }
}
