package com.ultikits.testfixtures.externalconfig;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.ConditionalOnConfig;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.annotations.PostConstruct;
import com.ultikits.ultitools.annotations.Scheduled;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import java.io.IOException;
import java.util.List;

@UltiToolsModule(scanBasePackages = "com.ultikits.testfixtures.externalconfig", config = false)
public class ModuleConfigAdmissionProbe extends UltiToolsPlugin {
    @Override public boolean registerSelf() { return true; }

    @Override public List<AbstractConfigEntity> getAllConfigs() {
        return List.of(new Settings(), new Bundled(), new DefaultOnly());
    }

    @ConfigEntity("config/settings.yml")
    public static class Settings extends AbstractConfigEntity {
        @ConfigEntry public int supplied = 1;
        @ConfigEntry public int defaulted = 7;
        @ConfigEntry(path = "features.chat") public boolean chat = true;

        public Settings() { super("config/settings.yml"); }
    }

    @ConfigEntity("config/bundled.yml")
    public static class Bundled extends AbstractConfigEntity {
        @ConfigEntry(previousPaths = "interval") public int period = 5;
        @ConfigEntry public boolean enabled = true;

        public Bundled() { super("config/bundled.yml"); }
    }

    @ConfigEntity("config/default-only.yml")
    public static class DefaultOnly extends AbstractConfigEntity {
        @ConfigEntry public boolean retained = true;

        public DefaultOnly() { super("config/default-only.yml"); }
    }

    @Service
    public static class ResourceReader {
        public static String edit;
        public final String value;

        public ResourceReader(UltiToolsPlugin plugin) throws IOException {
            var module = (ModuleConfigAdmissionProbe) plugin;
            var path = module.getConfigFile("config/unbound.yml").toPath();
            value = java.nio.file.Files.readString(path);
            if (edit != null) { java.nio.file.Files.writeString(path, edit); }
            if (!value.contains("unused:")) { throw new IOException("Missing required setting"); }
        }
    }

    @Service
    public static class Schedule {
        @Scheduled(config = Bundled.class, periodKey = "period")
        public void tick() {
            // The test observes registration, not execution of the scheduled method.
        }
    }

    @Service
    public static class InvalidSchedule {
        @Scheduled(config = Bundled.class, periodKey = "unknown")
        public void tick() {
            // This declaration must be rejected before the scheduled method can run.
        }
    }

    @Service
    @ConditionalOnConfig(value = "config/bundled.yml", path = "enabled")
    public static class ConditionalService { }

    @Service
    public static class SaveDuringStartup {
        @Autowired private Settings settings;

        @PostConstruct
        public void saveSettings() throws IOException {
            settings.supplied = 3;
            settings.defaulted = 8;
            settings.save();
            settings.defaulted = 9;
            settings.save();
        }
    }
}
