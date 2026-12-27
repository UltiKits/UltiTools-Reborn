package example.holds.module;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import com.ultikits.ultitools.services.PlayerHolds;
import java.util.logging.Logger;
import org.bukkit.Bukkit;

/** A module with a game whose teardown clears what its players carry. */
@UltiToolsModule
public final class HoldsFixtureModule extends UltiToolsPlugin {
    @Override
    protected void onUnregister() {
        PlayerHolds holds = getContext().getBean(PlayerHolds.class);
        Bukkit.getOnlinePlayers().stream().filter(holds::isHeld).forEach(player -> {
            player.getInventory().clear();
            Logger.getLogger("TestKitHoldsModule").info("holds fixture: cleared " + player.getName());
        });
    }
}
