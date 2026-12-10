package example.alsoinstall.plugin;

import org.bukkit.plugin.java.JavaPlugin;

import java.io.PrintWriter;
import java.io.StringWriter;

public final class PlainFixturePlugin extends JavaPlugin {
    @Override
    public void onEnable() {
        getLogger().info("also-install: plain plugin enabled");
        new IllegalStateException("also-install: redirected stderr fixture").printStackTrace(System.err);
        var trace = new StringWriter();
        try (var writer = new PrintWriter(trace)) {
            new IllegalStateException("also-install: plugin-tagged stderr fixture").printStackTrace(writer);
        }
        trace.toString().lines().forEach(getLogger()::warning);
    }
}
