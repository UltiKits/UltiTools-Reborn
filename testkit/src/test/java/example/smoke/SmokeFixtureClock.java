package example.smoke;

import com.ultikits.ultitools.annotations.Scheduled;
import com.ultikits.ultitools.annotations.Service;

@Service
public class SmokeFixtureClock {
    private int runs;

    @Scheduled(delay = 1, period = 1)
    public void run() {
        runs++;
    }

    public int runs() {
        return runs;
    }
}
