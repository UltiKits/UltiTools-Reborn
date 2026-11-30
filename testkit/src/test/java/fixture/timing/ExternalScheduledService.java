package fixture.timing;

import org.bukkit.plugin.java.JavaPlugin;

import com.ultikits.ultitools.annotations.Scheduled;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.text.Messages;

@Service
public class ExternalScheduledService {
    private final ExternalSchedulePlugin plugin;

    public ExternalScheduledService(JavaPlugin plugin, Messages messages) {
        this.plugin = (ExternalSchedulePlugin) plugin;
        this.plugin.receiveMessages(messages);
    }

    @Scheduled(delay = 2, period = 3)
    public void sample() {
        plugin.recordRun();
    }
}
