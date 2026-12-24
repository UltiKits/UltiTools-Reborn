package fixture.inprocess;

import java.time.Clock;
import java.time.Instant;

import com.ultikits.ultitools.annotations.Scheduled;
import com.ultikits.ultitools.annotations.Service;

@Service
public class ScheduledCounter {
    private final Clock clock;
    private int once;
    private int repeated;
    private Instant lastRepeat;

    public ScheduledCounter(Clock clock) {
        this.clock = clock;
    }

    @Scheduled(delay = 2)
    public void runOnce() {
        once++;
    }

    @Scheduled(delay = 3, period = 4)
    public void repeat() {
        repeated++;
        lastRepeat = clock.instant();
    }

    public Clock clock() {
        return clock;
    }

    public Instant lastRepeat() {
        return lastRepeat;
    }

    public int once() {
        return once;
    }

    public int repeated() {
        return repeated;
    }
}
