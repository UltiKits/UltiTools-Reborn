package example.alsoinstall.plugin;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.PrintWriter;
import java.io.StringWriter;

public final class PlainFixturePlugin extends JavaPlugin {
    @Override
    public void onEnable() {
        getLogger().info("also-install: plain plugin enabled");
        // Loaded without copying a default: only a file that existed before startup supplies a value.
        getLogger().info("also-install: found data saved by version " + getConfig().getInt("saved-by-version"));
        new IllegalStateException("also-install: redirected stderr fixture").printStackTrace(System.err);
        var trace = new StringWriter();
        try (var writer = new PrintWriter(trace)) {
            new IllegalStateException("also-install: plugin-tagged stderr fixture").printStackTrace(writer);
        }
        trace.toString().lines().forEach(getLogger()::warning);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        sender.sendPlainMessage("also-install: settings of the plain plugin");
        return true;
    }
}
