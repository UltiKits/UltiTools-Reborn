package fixture.timing;

import org.bukkit.plugin.java.JavaPlugin;

import com.ultikits.ultitools.annotations.Scheduled;
import com.ultikits.ultitools.annotations.Service;

@Service
public class ExternalScheduledService {
    private final ExternalSchedulePlugin plugin;

    public ExternalScheduledService(JavaPlugin plugin) {
        this.plugin = (ExternalSchedulePlugin) plugin;
    }

    @Scheduled(delay = 2, period = 3)
    public void sample() {
        plugin.recordRun();
    }
}
