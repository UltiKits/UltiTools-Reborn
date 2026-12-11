package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.manager.ConfigManager;
import com.ultikits.ultitools.manager.ErrorReportCollector;
import com.ultikits.ultitools.manager.FileOperationManager;
import com.ultikits.ultitools.manager.LogStreamManager;
import com.ultikits.ultitools.manager.RemoteActionLog;
import com.ultikits.ultitools.manager.RemoteRequestHandlers;
import com.ultikits.ultitools.websocket.CloudChannel;
import com.ultikits.ultitools.websocket.CloudRequest;
import com.ultikits.ultitools.websocket.CloudRequestHandler;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.mockito.ArgumentCaptor;

@Isolated("Uses the JVM working-directory property and the framework's cloud feature singleton")
class ServerRootWiringTest {
    @TempDir
    Path tempDir;

    private File cwd;
    private File dataFolder;
    private String previousWorkingDirectory;

    @BeforeEach
    void setUp() throws IOException {
        cwd = Files.createDirectory(tempDir.resolve("working-directory")).toFile();
        dataFolder = Files.createDirectories(tempDir.resolve("data-root/plugins/UltiTools")).toFile();
        previousWorkingDirectory = System.setProperty("user.dir", cwd.getPath());
    }

    @AfterEach
    void restoreWorkingDirectory() {
        if (previousWorkingDirectory != null) {
            System.setProperty("user.dir", previousWorkingDirectory);
        }
    }

    @Test
    void credentialsAndServerUuidUseTheDataFolderGrandparent() throws IOException {
        Path expectedFile = credentialsAt(dataFolder.getParentFile().getParentFile());
        UltiTools plugin = mock(UltiTools.class);
        when(plugin.getDataFolder()).thenReturn(dataFolder);
        try (var singleton = mockStatic(UltiTools.class)) {
            singleton.when(UltiTools::getInstance).thenReturn(plugin);
            CredentialStore.write(Map.of("test-key", "test-value"));
            String uuid = CommonUtils.getUltiToolsUUID();

            assertThat(CredentialStore.stateDirectory().toString()).isEqualTo(expectedFile.getParent().toString());
            assertThat(expectedFile).content().contains("test-value", uuid);
            assertThat(credentialsAt(cwd)).doesNotExist();
        }
    }

    @Test
    void credentialsStillRequireAnInstanceRatherThanFallingBackToTheWorkingDirectory() {
        try (var singleton = mockStatic(UltiTools.class)) {
            singleton.when(UltiTools::getInstance).thenReturn(null);
            assertThatThrownBy(CredentialStore::stateDirectory)
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("no live UltiTools instance");
            assertThat(credentialsAt(cwd)).doesNotExist();
        }
    }

    @Test
    void transactionJournalUsesTheAbsoluteDataFolderGrandparent() {
        for (File folder : List.of(dataFolder, new File("relative-server/plugins/UltiTools"))) {
            File expected = new File(folder.getAbsoluteFile().getParentFile().getParentFile(),
                    ".ultikits/upm-transactions");
            assertThat(ModuleFileTransactions.transactionsFolder(folder).getPath()).isEqualTo(expected.getPath());
        }
    }

    @Test
    void fileManagerRootsEditableDirectoriesInTheWorkingDirectory() {
        try (var singleton = mockStatic(UltiTools.class)) {
            singleton.when(UltiTools::getInstance).thenReturn(null);
            assertThat(new FileOperationManager().getEditableRoots()).containsExactly(
                    new File(cwd, "plugins"), new File(cwd, "logs"));
        }
    }

    @Test
    void webSocketManagerInitializationReadsServerPropertiesFromTheWorkingDirectory() throws Exception {
        Files.writeString(cwd.toPath().resolve("server.properties"), "motd=From the working directory\n");
        UltiTools plugin = mock(UltiTools.class);
        when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        when(plugin.getDataFolder()).thenReturn(dataFolder);
        doCallRealMethod().when(plugin).getServerPropertiesManager();
        try (var singleton = mockStatic(UltiTools.class);
             var logStream = mockStatic(LogStreamManager.class);
             var errors = mockConstruction(ErrorReportCollector.class);
             var actionLog = mockConstruction(RemoteActionLog.class)) {
            singleton.when(UltiTools::getInstance).thenReturn(plugin);
            logStream.when(LogStreamManager::getInstance).thenReturn(mock(LogStreamManager.class));
            initializeWebSocketManagers(plugin);

            assertThat(plugin.getServerPropertiesManager().getSafeProperties())
                    .containsEntry("motd", "From the working directory");
        }
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // asserts through Mockito's static verify
    void cloudFileBindingPassesTheFileManagersRootAfterTheOverrideChanges() {
        UltiTools plugin = mock(UltiTools.class);
        FileOperationManager files = new FileOperationManager();
        when(plugin.getFileOperationManager()).thenReturn(files);
        try (var handlers = mockStatic(RemoteRequestHandlers.class);
             var scope = ServerRoot.overrideForTestBoot(tempDir.resolve("replacement").toFile())) {
            CloudFeatures.Bindings.forPlugin(plugin).files.get();

            handlers.verify(() -> RemoteRequestHandlers.files(eq(files), eq(cwd), any()));
        }
    }

    @Test
    void defaultConfigHandlerPublishesPathsRelativeToTheWorkingDirectory() {
        UltiToolsPlugin module = configModuleAt(cwd);
        var router = mock(AgentMessageRouter.class);
        new RemoteConfigHandler(() -> List.of(module), configRegistryFor(module), Runnable::run).register(router);

        assertPublishedConfigPath(router);
    }

    @Test
    void cloudConfigRegistrationUsesTheFileManagersRootAfterTheOverrideChanges() {
        var router = mock(AgentMessageRouter.class);
        UltiToolsPlugin module = configModuleAt(cwd);
        ConfigManager configs = configRegistryFor(module);
        var framework = mock(UltiTools.class);
        when(framework.getFileOperationManager()).thenReturn(new FileOperationManager());
        var bindings = CloudFeatures.Bindings.forPlugin(framework);
        bindings.modules = () -> List.of(module);
        bindings.mainThread = Runnable::run;
        bindings.configs = () -> configs;
        CloudFeatures features = CloudFeatures.start(bindings);
        try (var scope = ServerRoot.overrideForTestBoot(tempDir.resolve("replacement").toFile())) {
            features.register(router, mock(CloudChannel.class), mock(AgentProtocol.class),
                    mock(CredentialRotationHandler.CredentialPersister.class), mock(ScheduledExecutorService.class), null);
            assertPublishedConfigPath(router);
        } finally {
            features.shutdown();
        }
    }

    @Test
    void testBootOverridesARelativeProductionDataFolder() {
        File relativeData = new File("paper/plugins/UltiTools");
        assertThat(ServerRoot.forDataFolder(relativeData)).isEqualTo(new File("paper"));
        try (var scope = ServerRoot.overrideForTestBoot(tempDir.toFile())) {
            assertThat(ServerRoot.forDataFolder(relativeData)).isEqualTo(tempDir.toFile());
        }
    }

    @Test
    void testBootWritesCredentialsAndServerUuidOnlyUnderTheOverride() throws IOException {
        File testRoot = Files.createDirectory(tempDir.resolve("test-server")).toFile();
        File dataRoot = dataFolder.getParentFile().getParentFile();
        UltiTools plugin = mock(UltiTools.class);
        when(plugin.getDataFolder()).thenReturn(dataFolder);
        try (var singleton = mockStatic(UltiTools.class);
             var scope = ServerRoot.overrideForTestBoot(testRoot)) {
            singleton.when(UltiTools::getInstance).thenReturn(plugin);
            CredentialStore.write(Map.of("test-key", "isolated"));
            String uuid = CommonUtils.getUltiToolsUUID();

            assertThat(credentialsAt(testRoot)).content().contains("isolated", uuid);
            assertThat(credentialsAt(dataRoot)).doesNotExist();
            assertThat(credentialsAt(cwd)).doesNotExist();
            assertThat(ModuleFileTransactions.transactionsFolder(dataFolder))
                    .isEqualTo(new File(testRoot, ".ultikits/upm-transactions"));
            assertThat(new FileOperationManager().getEditableRoots()).containsExactly(
                    new File(testRoot, "plugins"), new File(testRoot, "logs"));
        }
        assertThat(ServerRoot.workingDirectory()).isEqualTo(cwd);
    }

    @Test
    void testBootRejectsOverlapAndAnOldHandleCannotClearTheNextRoot() {
        File firstRoot = tempDir.resolve("first-server").toFile();
        File secondRoot = tempDir.resolve("second-server").toFile();
        ServerRoot.TestScope previous;
        try (var scope = ServerRoot.overrideForTestBoot(firstRoot)) {
            previous = scope;
            assertThatThrownBy(() -> ServerRoot.overrideForTestBoot(secondRoot))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(ServerRoot.workingDirectory()).isEqualTo(firstRoot);
        }
        try (var scope = ServerRoot.overrideForTestBoot(secondRoot)) {
            previous.close();
            assertThat(ServerRoot.workingDirectory()).isEqualTo(secondRoot);
        }
        assertThat(ServerRoot.workingDirectory()).isEqualTo(cwd);
    }

    private static Path credentialsAt(File root) {
        return new File(new File(root, ".ultikits"), "credentials.json").toPath().toAbsolutePath();
    }

    @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
    private static void initializeWebSocketManagers(UltiTools plugin) throws ReflectiveOperationException {
        var method = UltiTools.class.getDeclaredMethod("initWebSocketManagers");
        method.setAccessible(true);
        method.invoke(plugin);
    }

    private static UltiToolsPlugin configModuleAt(File root) {
        UltiToolsPlugin module = mock(UltiToolsPlugin.class);
        when(module.getPluginName()).thenReturn("Fixture");
        when(module.getResourceFolderPath()).thenReturn(new File(root, "plugins/Fixture").getPath());
        return module;
    }

    private static ConfigManager configRegistryFor(UltiToolsPlugin module) {
        ConfigManager configs = mock(ConfigManager.class);
        when(configs.getAllConfigEntities(module)).thenReturn(Map.of("config.yml", mock(AbstractConfigEntity.class)));
        return configs;
    }

    private static void assertPublishedConfigPath(AgentMessageRouter router) {
        var handler = ArgumentCaptor.forClass(CloudRequestHandler.class);
        verify(router).register(eq("config.tree"), handler.capture());
        CloudRequest request = new CloudRequest("01JB2Z8Y3K4M5N6P7Q8R9S0TV1", "config.tree", 0, null, new JsonObject());
        CloudChannel channel = mock(CloudChannel.class);
        handler.getValue().handle(request, channel);

        var reply = ArgumentCaptor.forClass(JsonElement.class);
        verify(channel).replyOk(eq(request.id()), eq("config.tree.result"), reply.capture());
        var modules = reply.getValue().getAsJsonObject().getAsJsonArray("plugins");
        assertThat(modules).hasSize(1);
        var files = modules.get(0).getAsJsonObject().getAsJsonArray("files");
        assertThat(files).hasSize(1);
        assertThat(files.get(0).getAsJsonObject().get("path").getAsString()).isEqualTo("plugins/Fixture/config.yml");
    }
}
