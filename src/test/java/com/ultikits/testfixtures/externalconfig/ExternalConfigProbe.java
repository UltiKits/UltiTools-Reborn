package com.ultikits.testfixtures.externalconfig;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.Component;
import com.ultikits.ultitools.annotations.ConditionalOnConfig;
import com.ultikits.ultitools.annotations.PostConstruct;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import org.bukkit.plugin.java.JavaPlugin;

public class ExternalConfigProbe extends JavaPlugin {
    @Component
    public static class ResourceReader {
        public final String value;

        public ResourceReader(JavaPlugin plugin) throws IOException {
            value = Files.readString(plugin.getDataFolder().toPath().resolve("config/unbound.yml"));
        }
    }

    @Component
    public static class ConfigConsumer {
        @Autowired public ProbeSettings settings;
    }

    @Component
    @ConditionalOnConfig(value = "settings.yml", path = "enabled")
    public static class ConditionalBean {
    }

    @Component
    public static class LateSettingsFile {
        public static final String CONTENTS = "# operator edit\r\nenabled: false\r\n";

        @Autowired private JavaPlugin plugin;

        @PostConstruct
        public void write() throws IOException {
            var directory = Files.createDirectories(plugin.getDataFolder().toPath());
            Files.writeString(directory.resolve("settings.yml"), CONTENTS, StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE);
        }
    }
}
