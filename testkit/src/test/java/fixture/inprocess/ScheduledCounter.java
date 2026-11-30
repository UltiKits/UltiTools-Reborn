package fixture.inprocess;

import com.ultikits.ultitools.annotations.Scheduled;
import com.ultikits.ultitools.annotations.Service;

@Service
public class ScheduledCounter {
    private int once;
    private int repeated;

    @Scheduled(delay = 2)
    public void runOnce() {
        once++;
    }

    @Scheduled(delay = 3, period = 4)
    public void repeat() {
        repeated++;
    }

    public int once() {
        return once;
    }

    public int repeated() {
        return repeated;
    }
}
