package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.abstracts.ConfigFileStubs;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.ConditionalOnConfig;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.annotations.config.Range;
import com.ultikits.ultitools.config.ConfigOwner;
import com.ultikits.ultitools.config.convert.ConverterRegistry;
import com.ultikits.ultitools.context.ConditionalRegistrationEvaluator;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.exceptions.ConfigurationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

class ConfigOwnerTest {
    @TempDir Path directory;

    @Test
    void ownerCanInitializeSaveAndReloadWithoutModule() throws Exception {
        Settings settings = new Settings();
        ConfigOwner owner = plugin(new Object(), directory);

        settings.initForOwner(owner, false);
        assertThat(settings.getUltiToolsPlugin()).isNull();
        assertThat(Files.readString(directory.resolve("settings.yml"))).contains("seconds: 5");

        settings.seconds = 7;
        settings.save();
        assertThat(Files.readString(directory.resolve("settings.yml"))).contains("seconds: 7");

        Files.writeString(directory.resolve("settings.yml"), "seconds: 9\n");
        settings.reload();
        assertThat(settings.seconds).isEqualTo(9);
    }

    @Test
    void invalidConfigNamesPluginAndKeepsOriginalFile() throws Exception {
        Path file = directory.resolve("settings.yml");
        String invalid = "seconds: 0\n";
        Files.writeString(file, invalid);
        ConfigManager configs = new ConfigManager();
        ConfigOwner owner = plugin(new Object(), directory);

        assertThatThrownBy(() -> configs.registerForOwner(owner, new Settings()))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageStartingWith("Plugin 'Shared' refused to load");
        assertThat(Files.readString(file)).isEqualTo(invalid);
        assertThat(configs.getAllConfigEntitiesForOwner(owner)).isNull();
    }

    @Test
    void sameNameAndEqualTokensDoNotShareRegistrationsOrPanelEntries() throws Exception {
        UltiToolsPlugin module = mock(UltiToolsPlugin.class);
        Path moduleDirectory = Files.createDirectory(directory.resolve("module"));
        ConfigFileStubs.stubConfigFolder(module, moduleDirectory.toFile());
        when(module.getResourceFolderPath()).thenReturn(moduleDirectory.toString());
        when(module.getPluginName()).thenReturn("Shared");
        Object token = new Token("Shared");
        ConfigOwner first = plugin(token, Files.createDirectory(directory.resolve("first")));
        ConfigOwner second = plugin(new Token("Shared"), Files.createDirectory(directory.resolve("second")));
        ConfigManager configs = new ConfigManager();
        Settings moduleSettings = new Settings();
        Settings firstSettings = new Settings();
        Settings secondSettings = new Settings();
        moduleSettings.seconds = 2;
        firstSettings.seconds = 3;
        secondSettings.seconds = 4;

        configs.register(module, moduleSettings);
        configs.registerForOwner(first, firstSettings);
        configs.registerForOwner(second, secondSettings);

        assertThat(configs.getConfigEntity(module, Settings.class)).isSameAs(moduleSettings);
        assertThat(configs.getAllConfigEntitiesForOwner(plugin(token, first.configFolder().toPath())))
                .containsEntry("settings.yml", firstSettings);
        assertThat(configs.getAllConfigEntitiesForOwner(second)).containsEntry("settings.yml", secondSettings);
        assertThat(configs.toJson()).isEqualTo("{\"Shared\":{\"settings.yml\":{\"seconds\":2}}}");
        configs.loadFromJson("{\"Shared\":{\"settings.yml\":{\"seconds\":6}}}");
        assertThat(moduleSettings.seconds).isEqualTo(6);
        configs.loadFromJson("settings.yml", "{\"seconds\":7}");
        assertThat(moduleSettings.seconds).isEqualTo(7);
        assertThat(firstSettings.seconds).isEqualTo(3);
        assertThat(secondSettings.seconds).isEqualTo(4);

        configs.unregisterAllForOwner(first);
        assertThat(configs.getAllConfigEntitiesForOwner(first)).isNull();
        assertThat(configs.getAllConfigEntitiesForOwner(second)).containsEntry("settings.yml", secondSettings);
    }

    @Test
    void converterCacheUsesTokenIdentityAcrossOwnerViews() {
        Object token = new Token("Shared");
        ConfigOwner first = plugin(token, directory);
        ConfigOwner second = plugin(new Token("Shared"), directory);

        ConverterRegistry firstRegistry = ConverterRegistry.prepareForOwner(first, new String[0], first.classLoader());
        ConverterRegistry secondRegistry = ConverterRegistry.prepareForOwner(second, new String[0], second.classLoader());

        assertThat(ConverterRegistry.forOwner(plugin(token, directory))).isSameAs(firstRegistry);
        assertThat(ConverterRegistry.forOwner(second)).isSameAs(secondRegistry).isNotSameAs(firstRegistry);
    }

    @Test
    void bindingReadsTheOwnersRegisteredInstanceAfterReload() throws Exception {
        ConfigManager configs = new ConfigManager();
        ConfigOwner owner = plugin(new Object(), directory);
        configs.registerForOwner(owner, new Settings());
        UltiTools framework = mock(UltiTools.class);
        when(framework.getConfigManager()).thenReturn(configs);
        try (MockedStatic<UltiTools> tools = mockStatic(UltiTools.class)) {
            tools.when(UltiTools::getInstance).thenReturn(framework);
            ConfigBindings.Source binding = ConfigBindings.resolve(owner, "fixture", Settings.class, "seconds");
            assertThat(binding.readSeconds()).isEqualTo(5L);
            Files.writeString(directory.resolve("settings.yml"), "seconds: 8\n");
            configs.reloadConfigsForOwner(owner);
            assertThat(binding.readSeconds()).isEqualTo(8L);
        }
    }

    @Test
    void conditionalRegistrationUsesNonModuleOwnersDirectory() throws Exception {
        SimpleContainer container = new SimpleContainer();
        try {
            ConfigOwner owner = plugin(new Object(), directory);
            container.registerType(ConfigOwner.class, owner);
            Path file = directory.resolve("settings.yml");
            Files.writeString(file, "enabled: false\n");
            assertThat(ConditionalRegistrationEvaluator.shouldRegister(Feature.class, container)).isFalse();
            Files.writeString(file, "enabled: true\n");
            assertThat(ConditionalRegistrationEvaluator.shouldRegister(Feature.class, container)).isTrue();
        } finally {
            container.close();
        }
    }

    private ConfigOwner plugin(Object token, Path folder) {
        return ConfigOwner.forPlugin(token, "Shared", folder.toFile(), Optional::empty, getClass().getClassLoader(), null);
    }

    private record Token(String name) {
    }

    @ConditionalOnConfig(value = "settings.yml", path = "enabled")
    private static class Feature {
    }

    @ConfigEntity("settings.yml")
    public static class Settings extends AbstractConfigEntity {
        @ConfigEntry @Range(min = 1, max = 10) private int seconds = 5;

        public Settings() {
            super("settings.yml");
        }
    }
}
