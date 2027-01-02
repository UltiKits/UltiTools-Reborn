package example.inplugins.module;

import com.ultikits.ultitools.annotations.Scheduled;
import com.ultikits.ultitools.annotations.Service;
import org.bukkit.Bukkit;

/** Shows in the console log for how long the module's tasks run. */
@Service
public class InPluginsFixtureClock {
    @Scheduled(period = 5)
    public void tick() {
        Bukkit.getLogger().info("in-plugins fixture tick");
    }
}
