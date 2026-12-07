package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.ultikits.testfixtures.kotlin.config.KotlinObjectConfig;
import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.abstracts.ConfigFileStubs;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.utils.TestHelper;

@DisplayName("Kotlin object configuration entity")
class KotlinObjectConfigTest {

    private static final String FIXTURE_PACKAGE = "com.ultikits.testfixtures.kotlin.config";
    private static final String CONFIG_PATH = "kotlin/object-config.yml";

    @TempDir
    Path tempDir;

    private ConfigManager configManager;
    private UltiToolsPlugin plugin;

    @BeforeEach
    void setUp() throws IOException {
        TestHelper.mockUltiToolsInstance();
        configManager = new ConfigManager();

        Path resourceFolder = tempDir.resolve("KotlinObjectModule");
        Files.createDirectories(resourceFolder.resolve("kotlin"));
        Files.write(resourceFolder.resolve(CONFIG_PATH),
                "greeting: 'hello from yaml'\nretries: 7\n".getBytes(StandardCharsets.UTF_8));

        plugin = mock(ConfigScanTestModule.class);
        lenient().when(plugin.getPluginName()).thenReturn("KotlinObjectModule");
        lenient().when(plugin.getResourceFolderPath()).thenReturn(resourceFolder.toString());
        ConfigFileStubs.stubConfigFolder(plugin, resourceFolder.toFile());
    }

    @AfterEach
    void tearDown() {
        KotlinObjectConfig.INSTANCE.setGreeting("hello");
        KotlinObjectConfig.INSTANCE.setRetries(3);
    }

    @Test
    @DisplayName("a scanned @ConfigEntity object registers its INSTANCE and binds its var properties")
    void scannedObjectConfigRegistersAndBinds() {
        configManager.registerAll(plugin, FIXTURE_PACKAGE, getClass().getClassLoader());

        Map<String, AbstractConfigEntity> registered = configManager.getAllConfigEntities(plugin);

        assertThat(registered).containsKey(CONFIG_PATH);
        assertThat(registered.get(CONFIG_PATH))
                .as("the registered entity is the object declaration itself")
                .isSameAs(KotlinObjectConfig.INSTANCE);
        assertThat(KotlinObjectConfig.INSTANCE.getGreeting()).isEqualTo("hello from yaml");
        assertThat(KotlinObjectConfig.INSTANCE.getRetries()).isEqualTo(7);
    }
}
