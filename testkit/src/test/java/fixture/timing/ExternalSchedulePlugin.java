package fixture.timing;

import org.bukkit.plugin.java.JavaPlugin;

import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.text.Messages;

public class ExternalSchedulePlugin extends JavaPlugin {
    private int runs;
    private Messages messages;

    @Override
    public void onEnable() {
        UltiToolsAPI.connect(this);
    }

    @Override
    public void onDisable() {
        UltiToolsAPI.disconnect(this);
    }

    void recordRun() {
        runs++;
    }

    public int runs() {
        return runs;
    }

    void receiveMessages(Messages messages) {
        this.messages = messages;
    }

    public Messages messages() {
        return messages;
    }
}
