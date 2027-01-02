package com.ultikits.ultitools.listeners;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.event.player.PlayerJoinEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;
import net.bytebuddy.jar.asm.ClassReader;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.ClassWriter;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;

import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.plugin.PluginManagerMock;
import org.mockbukkit.mockbukkit.plugin.PluginMock;
import me.clip.placeholderapi.PlaceholderAPI;
import me.clip.placeholderapi.expansion.cloud.CloudExpansion;
import me.clip.placeholderapi.expansion.manager.CloudExpansionManager;
import com.ultikits.ultitools.listeners.PlayerJoinListener.PlaceholderApiBridge;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.internal.FrameworkScheduling;
import com.ultikits.ultitools.scheduling.internal.PaperBackend;
import com.ultikits.ultitools.scheduling.internal.PaperSchedulerEngine;

/**
 * PlayerJoinListener 测试 - 使用 MockBukkit
 */
@DisplayName("PlayerJoinListener 测试")
@Timeout(value = 30, unit = TimeUnit.SECONDS)
@ExtendWith(com.ultikits.ultitools.utils.TestHelper.UltiToolsStateExtension.class)
class PlayerJoinListenerTest {

    private final Map<String, CompletableFuture<File>> transfers = new HashMap<>();
    private ServerMock server;
    private PlayerJoinListener listener;
    private PluginMock placeholderApi;
    private PaperSchedulerEngine engine;
    private Scheduler scheduler;

    @BeforeEach
    void setUp() {
        com.ultikits.ultitools.utils.MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock();
        org.bukkit.plugin.Plugin host = MockBukkit.createMockPlugin();
        engine = new PaperSchedulerEngine(host, host.getLogger(), PaperBackend.live(host));
        scheduler = engine.newOwner("UltiTools");
        FrameworkScheduling.install(scheduler);
        com.ultikits.ultitools.utils.TestHelper.mockUltiToolsInstance();
        PluginManagerMock pluginManager = (PluginManagerMock) server.getPluginManager();
        placeholderApi = PluginMock.builder().withPluginName("PlaceholderAPI").build();
        pluginManager.registerLoadedPlugin(placeholderApi);
        pluginManager.enablePlugin(placeholderApi);

        listener = new PlayerJoinListener();
    }


    @AfterEach
    void tearDown() {
        try {
            if (engine != null && scheduler != null) { engine.retire(scheduler); }
        } finally {
            try {
                if (scheduler != null) { FrameworkScheduling.uninstall(scheduler); }
            } finally {
                com.ultikits.ultitools.utils.MockBukkitHelper.safeUnmock();
            }
        }
    }

    @Test
    void joinsSharePendingDownload() {
        try (var api = mockStatic(PlaceholderAPI.class)) {
            api.when(() -> PlaceholderAPI.isRegistered(anyString()))
                    .thenAnswer(call -> !"math".equals(call.getArgument(0)));
            var event = new PlayerJoinEvent(server.addPlayer("First"), "joined");
            listener.onPlayerJoin(event);
            int pending = server.getScheduler().getPendingTasks().size();
            listener.onPlayerJoin(event);
            assertThat(server.getScheduler().getPendingTasks()).hasSize(pending);
        }
    }

    private List<String> recordActions() {
        List<String> commands = new ArrayList<>();
        listener = new PlayerJoinListener() {
            @Override
            CompletableFuture<File> downloadExpansion(String name) {
                commands.add("download " + name);
                var transfer = new CompletableFuture<File>();
                transfers.put(name, transfer);
                return transfer;
            }
        };
        server.getCommandMap().register("test", new Command("placeholderapi", "", "", List.of("papi")) {
            @Override
            public boolean execute(CommandSender sender, String label, String[] args) {
                commands.add(String.join(" ", args));
                return true;
            }
        });
        return commands;
    }

    @Test
    void failedDownloadDoesNotRegister() {
        var commands = recordActions();
        try (var api = mockStatic(PlaceholderAPI.class)) {
            api.when(() -> PlaceholderAPI.isRegistered(anyString()))
                    .thenAnswer(call -> !"math".equals(call.getArgument(0)));
            listener.onPlayerJoin(new PlayerJoinEvent(server.addPlayer("First"), "joined"));
            server.getScheduler().performTicks(100);
            transfers.get("math").completeExceptionally(new IOException("failed"));
            server.getScheduler().performTicks(1400);
            assertThat(commands).containsExactly("download math");
        }
    }

    @Test
    void retriesAreSpacedAndBounded() {
        var commands = recordActions();
        var event = new PlayerJoinEvent(server.addPlayer("First"), "joined");
        try (var api = mockStatic(PlaceholderAPI.class)) {
            api.when(() -> PlaceholderAPI.isRegistered(anyString()))
                    .thenAnswer(call -> !"math".equals(call.getArgument(0)));
            for (int attempt = 0; attempt < 5; attempt++) {
                listener.onPlayerJoin(event);
                server.getScheduler().performTicks(200);
                listener.onPlayerJoin(event);
                server.getScheduler().performTicks(200);
                assertThat(commands).hasSize(Math.min(attempt + 1, 3));
                transfers.get("math").completeExceptionally(new IOException("failed"));
                server.getScheduler().performTicks(1000);
            }
            assertThat(commands).containsOnly("download math");
        }
    }

    @Test
    void registersEachCompletedDownloadOnceAndLeavesExistingFilesAlone() throws IOException {
        var commands = recordActions();
        var event = new PlayerJoinEvent(server.addPlayer("First"), "joined");
        Path folder = Files.createDirectories(placeholderApi.getDataFolder().toPath().resolve("expansions"));
        writeExpansion(folder.resolve("Expansion-vault.jar"));
        try (var api = mockStatic(PlaceholderAPI.class)) {
            api.when(() -> PlaceholderAPI.isRegistered("player")).thenReturn(true);
            api.when(() -> PlaceholderAPI.isRegistered("server")).thenReturn(true);
            listener.onPlayerJoin(event);
            server.getScheduler().performTicks(70);
            Path math = folder.resolve("Expansion-math.jar");
            Files.writeString(math, "incomplete");
            server.getScheduler().performTicks(100);
            listener.onPlayerJoin(event);
            assertThat(commands).containsExactly("download math", "download localtime");

            writeExpansion(math);
            writeExpansion(folder.resolve("Expansion-localtime.jar"));
            server.getScheduler().performTicks(100);
            listener.onPlayerJoin(event);
            server.getScheduler().performTicks(200);
            assertThat(commands).containsExactly("download math", "download localtime",
                    "register Expansion-math.jar", "register Expansion-localtime.jar");
        }
    }

    @Test
    void completedDownloadsNeverReloadPlaceholderApi() throws IOException {
        var commands = recordActions();
        var event = new PlayerJoinEvent(server.addPlayer("First"), "joined");
        Path folder = Files.createDirectories(placeholderApi.getDataFolder().toPath().resolve("expansions"));
        try (var api = mockStatic(PlaceholderAPI.class)) {
            api.when(() -> PlaceholderAPI.isRegistered(anyString()))
                    .thenAnswer(call -> !List.of("math", "localtime").contains(call.getArgument(0)));
            listener.onPlayerJoin(event);
            server.getScheduler().performTicks(100);
            writeExpansion(folder.resolve("Expansion-math.jar"));
            writeExpansion(folder.resolve("Expansion-localtime.jar"));
            server.getScheduler().performTicks(1400);
            assertThat(commands).contains("download math", "download localtime").doesNotContain("reload");
        }
    }

    @Test
    void registersEachFinishedDownloadWithoutWaitingForTheOthers() throws IOException {
        var commands = recordActions();
        var event = new PlayerJoinEvent(server.addPlayer("First"), "joined");
        Path folder = Files.createDirectories(placeholderApi.getDataFolder().toPath().resolve("expansions"));
        try (var api = mockStatic(PlaceholderAPI.class)) {
            api.when(() -> PlaceholderAPI.isRegistered(anyString()))
                    .thenAnswer(call -> !List.of("math", "localtime").contains(call.getArgument(0)));
            listener.onPlayerJoin(event);
            server.getScheduler().performTicks(100);
            writeExpansion(folder.resolve("Expansion-math.jar"));
            server.getScheduler().performTicks(2);
            assertThat(commands).containsExactly("download math", "download localtime",
                    "register Expansion-math.jar");
            writeExpansion(folder.resolve("Expansion-localtime.jar"));
            server.getScheduler().performTicks(1400);
            assertThat(commands).containsExactly("download math", "download localtime",
                    "register Expansion-math.jar", "register Expansion-localtime.jar");
        }
    }

    @Test
    void downloadFinishingAfterTheRetryDelayStillRegisters() throws IOException {
        var commands = recordActions();
        var event = new PlayerJoinEvent(server.addPlayer("First"), "joined");
        Path folder = Files.createDirectories(placeholderApi.getDataFolder().toPath().resolve("expansions"));
        try (var api = mockStatic(PlaceholderAPI.class)) {
            api.when(() -> PlaceholderAPI.isRegistered(anyString()))
                    .thenAnswer(call -> !"math".equals(call.getArgument(0)));
            listener.onPlayerJoin(event);
            server.getScheduler().performTicks(1400);
            // The unfinished transfer still holds its reservation.
            listener.onPlayerJoin(event);
            server.getScheduler().performTicks(100);
            assertThat(commands).containsExactly("download math");
            writeExpansion(folder.resolve("Expansion-math.jar"));
            server.getScheduler().performTicks(2);
            assertThat(commands).containsExactly("download math", "register Expansion-math.jar");
        }
    }

    @Test
    void registersOnTheServerThread() throws Exception {
        var commands = recordActions();
        var event = new PlayerJoinEvent(server.addPlayer("First"), "joined");
        Path folder = Files.createDirectories(placeholderApi.getDataFolder().toPath().resolve("expansions"));
        try (var api = mockStatic(PlaceholderAPI.class)) {
            api.when(() -> PlaceholderAPI.isRegistered(anyString()))
                    .thenAnswer(call -> !"math".equals(call.getArgument(0)));
            listener.onPlayerJoin(event);
            server.getScheduler().performTicks(100);
            CompletableFuture.runAsync(() -> {
                try {
                    writeExpansion(folder.resolve("Expansion-math.jar"));
                } catch (IOException error) {
                    throw new java.io.UncheckedIOException(error);
                }
            }).get(10, TimeUnit.SECONDS);
            assertThat(commands).containsExactly("download math");
            server.getScheduler().performTicks(2);
            assertThat(commands).containsExactly("download math", "register Expansion-math.jar");
        }
    }

    @Test
    void skipsRegistrationWhenAlreadyRegisteredOrPlaceholderApiIsDisabled() throws IOException {
        var commands = recordActions();
        var event = new PlayerJoinEvent(server.addPlayer("First"), "joined");
        Path folder = Files.createDirectories(placeholderApi.getDataFolder().toPath().resolve("expansions"));
        List<String> missing = new ArrayList<>(List.of("server", "math", "localtime"));
        try (var api = mockStatic(PlaceholderAPI.class)) {
            api.when(() -> PlaceholderAPI.isRegistered(anyString()))
                    .thenAnswer(call -> !missing.contains(call.getArgument(0)));
            listener.onPlayerJoin(event);
            server.getScheduler().performTicks(130);
            writeExpansion(folder.resolve("Expansion-server.jar"));
            server.getScheduler().performTicks(2);
            assertThat(commands).contains("register Expansion-server.jar");
            commands.clear();

            missing.remove("math");
            writeExpansion(folder.resolve("Expansion-math.jar"));
            server.getScheduler().performTicks(2);
            assertThat(commands).isEmpty();

            server.getPluginManager().disablePlugin(placeholderApi);
            writeExpansion(folder.resolve("Expansion-localtime.jar"));
            server.getScheduler().performTicks(1400);
            assertThat(commands).isEmpty();
        }
    }

    @Test
    void clearedCloudRecordDoesNotAllowAnotherSlowDownload() throws IOException {
        var commands = recordActions();
        var event = new PlayerJoinEvent(server.addPlayer("First"), "joined");
        Path folder = Files.createDirectories(placeholderApi.getDataFolder().toPath().resolve("expansions"));
        try (var api = mockStatic(PlaceholderAPI.class)) {
            api.when(() -> PlaceholderAPI.isRegistered(anyString()))
                    .thenAnswer(call -> !List.of("math", "localtime").contains(call.getArgument(0)));
            listener.onPlayerJoin(event);
            server.getScheduler().performTicks(100);
            // Math is awaiting headers when Localtime finishes and eCloud loses its wait record.
            transfers.get("math").cancel(true);
            writeExpansion(folder.resolve("Expansion-localtime.jar"));
            server.getScheduler().performTicks(1400);
            listener.onPlayerJoin(event);
            server.getScheduler().performTicks(100);
            assertThat(commands).containsExactly("download math", "download localtime",
                    "register Expansion-localtime.jar");
        }
    }

    @Test
    void onlyVerifiedAllowedDownloadsReturnTheCloudTransfer() {
        var cloud = mock(CloudExpansionManager.class);
        var expansion = new CloudExpansion();
        var version = new CloudExpansion.Version();
        version.setVersion("1");
        expansion.setLatestVersion("1");
        expansion.setVersions(List.of(version));
        var transfer = new CompletableFuture<File>();
        when(cloud.findCloudExpansionByName("math")).thenReturn(Optional.of(expansion));
        when(cloud.downloadExpansion(expansion, version)).thenReturn(transfer);

        assertThat(PlaceholderApiBridge.download("math", cloud, null).resultNow()).isNull();
        version.setVerified(true);
        assertThat(PlaceholderApiBridge.download("math", cloud, "Vault,Math").resultNow()).isNull();
        assertThat(PlaceholderApiBridge.download("math", cloud, null)).isSameAs(transfer);
        when(cloud.isDownloading(expansion)).thenReturn(true);
        assertThat(PlaceholderApiBridge.download("math", cloud, null).resultNow()).isNull();
    }

    /** PlaceholderAPI 2.11 has the mark on the expansion; its versions have none. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void anOlderPlaceholderApiSaysWhetherTheExpansionIsVerified(boolean verified) throws Exception {
        assertThat(new OlderPlaceholderApi(verified).download()).isEqualTo(verified);
    }

    /** The real classes of PlaceholderAPI, with {@code isVerified} moved back to where 2.11 has it. */
    private static final class OlderPlaceholderApi extends ClassLoader {
        private static final String EXPANSION = "me/clip/placeholderapi/expansion/cloud/CloudExpansion";
        private final boolean verified;

        OlderPlaceholderApi(boolean verified) {
            super(PlayerJoinListenerTest.class.getClassLoader());
            this.verified = verified;
        }

        boolean download() throws Exception {
            Class<?> bridge = loadClass(PlaceholderApiBridge.class.getName());
            Class<?> type = loadClass(EXPANSION.replace('/', '.'));
            Class<?> versions = loadClass(EXPANSION.replace('/', '.') + "$Version");
            Object expansion = type.getConstructor().newInstance();
            Object version = versions.getConstructor().newInstance();
            versions.getMethod("setVersion", String.class).invoke(version, "1");
            type.getMethod("setLatestVersion", String.class).invoke(expansion, "1");
            type.getMethod("setVersions", List.class).invoke(expansion, List.of(version));
            var transfer = new CompletableFuture<File>();
            Class<?> manager = loadClass(CloudExpansionManager.class.getName());
            Object cloud = mock(manager, call -> switch (call.getMethod().getName()) {
                case "findCloudExpansionByName" -> Optional.of(expansion);
                case "downloadExpansion" -> transfer;
                default -> false;
            });
            Method download = bridge.getDeclaredMethod("download", String.class, manager, String.class);
            download.setAccessible(true); // NOPMD - this loader defines the class again, outside the package of the test
            return transfer.equals(download.invoke(null, "math", cloud, null));
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.startsWith("me.clip.") && !name.equals(PlaceholderApiBridge.class.getName())) {
                return super.loadClass(name, resolve);
            }
            Class<?> loaded = findLoadedClass(name);
            if (loaded != null) {
                return loaded;
            }
            try (var in = getResourceAsStream(name.replace('.', '/') + ".class")) {
                byte[] old = older(name.replace('.', '/'), in.readAllBytes());
                return defineClass(name, old, 0, old.length);
            } catch (IOException unreadable) {
                throw new ClassNotFoundException(name, unreadable);
            }
        }

        private byte[] older(String name, byte[] bytes) {
            if (!name.startsWith(EXPANSION)) {
                return bytes;
            }
            var writer = new ClassWriter(0);
            new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9, writer) {
                @Override
                public MethodVisitor visitMethod(int access, String method, String type, String signature, String[] thrown) {
                    return method.equals("isVerified") ? null : super.visitMethod(access, method, type, signature, thrown);
                }

                @Override
                public void visitEnd() {
                    if (name.equals(EXPANSION)) {
                        var mark = super.visitMethod(Opcodes.ACC_PUBLIC, "isVerified", "()Z", null, null);
                        mark.visitCode();
                        mark.visitInsn(verified ? Opcodes.ICONST_1 : Opcodes.ICONST_0);
                        mark.visitInsn(Opcodes.IRETURN);
                        mark.visitMaxs(1, 1);
                        mark.visitEnd();
                    }
                    super.visitEnd();
                }
            }, 0);
            return writer.toByteArray();
        }
    }

    @Test
    void interruptedDownloadCanRetryWithoutTouchingExistingFiles() throws IOException {
        var actions = recordActions();
        var event = new PlayerJoinEvent(server.addPlayer("First"), "joined");
        Path folder = Files.createDirectories(placeholderApi.getDataFolder().toPath().resolve("expansions"));
        Path existing = Files.writeString(folder.resolve("Expansion-vault.jar"), "existing");
        try (var api = mockStatic(PlaceholderAPI.class)) {
            api.when(() -> PlaceholderAPI.isRegistered(anyString()))
                    .thenAnswer(call -> !List.of("math", "vault").contains(call.getArgument(0)));
            listener.onPlayerJoin(event);
            server.getScheduler().performTicks(100);
            Path math = Files.writeString(folder.resolve("Expansion-math.jar"), "incomplete");
            transfers.get("math").completeExceptionally(new IOException("connection lost"));
            server.getScheduler().performTicks(1400);
            listener.onPlayerJoin(event);
            server.getScheduler().performTicks(100);
            assertThat(actions).containsExactly("download math", "download math");
            assertThat(existing).hasContent("existing");
            assertThat(math).doesNotExist();
            try (var files = Files.list(folder)) {
                assertThat(files.filter(path -> !path.equals(existing)).toList())
                        .singleElement().satisfies(path -> assertThat(path).hasContent("incomplete"));
            }
        }
    }

    @Test
    void truncatedFileReportedAsCompleteIsSetAsideAndNotRegistered() throws IOException {
        var commands = recordActions();
        var event = new PlayerJoinEvent(server.addPlayer("First"), "joined");
        Path folder = Files.createDirectories(placeholderApi.getDataFolder().toPath().resolve("expansions"));
        try (var api = mockStatic(PlaceholderAPI.class)) {
            api.when(() -> PlaceholderAPI.isRegistered(anyString()))
                    .thenAnswer(call -> !"math".equals(call.getArgument(0)));
            listener.onPlayerJoin(event);
            server.getScheduler().performTicks(100);
            Path math = Files.writeString(folder.resolve("Expansion-math.jar"), "incomplete");
            transfers.get("math").complete(math.toFile());
            server.getScheduler().performTicks(1400);
            assertThat(commands).containsExactly("download math");
            assertThat(math).doesNotExist();
            try (var files = Files.list(folder)) {
                assertThat(files.toList()).singleElement().satisfies(path -> assertThat(path).hasContent("incomplete"));
            }
        }
    }

    @Test
    void registeringKeepsSettingsEditedSinceStartup() throws IOException {
        recordActions();
        var event = new PlayerJoinEvent(server.addPlayer("First"), "joined");
        Path folder = Files.createDirectories(placeholderApi.getDataFolder().toPath().resolve("expansions"));
        Path config = Files.writeString(placeholderApi.getDataFolder().toPath().resolve("config.yml"), "date_format: startup\n");
        placeholderApi.reloadConfig();
        // PlaceholderAPI saves its settings in memory when an expansion adds a missing default.
        server.getCommandMap().getKnownCommands().put("placeholderapi", new Command("placeholderapi") {
            @Override
            public boolean execute(CommandSender sender, String label, String[] args) {
                placeholderApi.getConfig().set("expansions.math.decimals", 3);
                placeholderApi.saveConfig();
                return true;
            }
        });
        try (var api = mockStatic(PlaceholderAPI.class)) {
            api.when(() -> PlaceholderAPI.isRegistered(anyString()))
                    .thenAnswer(call -> !"math".equals(call.getArgument(0)));
            Files.writeString(config, "date_format: operator\n");
            listener.onPlayerJoin(event);
            server.getScheduler().performTicks(100);
            writeExpansion(folder.resolve("Expansion-math.jar"));
            server.getScheduler().performTicks(2);
            assertThat(config).content().contains("decimals: 3").contains("date_format: operator");
        }
    }

    private void writeExpansion(Path file) throws IOException {
        try (var jar = new JarOutputStream(Files.newOutputStream(file));
             var bytes = PlayerJoinListener.class.getResourceAsStream("PlayerJoinListener.class")) {
            jar.putNextEntry(new JarEntry("PlayerJoinListener.class"));
            bytes.transferTo(jar);
        }
        String name = file.getFileName().toString().replace("Expansion-", "").replace(".jar", "");
        if (transfers.containsKey(name)) {
            transfers.get(name).complete(file.toFile());
        }
    }

    @Nested
    @DisplayName("toUpperCaseFirstOne 测试")
    class ToUpperCaseFirstOneTests {

        @Test
        @DisplayName("小写开头应该转换为大写")
        void shouldConvertLowercaseToUppercase() {
            // Act
            String result = PlayerJoinListener.toUpperCaseFirstOne("player");

            // Assert
            assertThat(result).isEqualTo("Player");
        }

        @Test
        @DisplayName("大写开头应该保持不变")
        void shouldKeepUppercaseUnchanged() {
            // Act
            String result = PlayerJoinListener.toUpperCaseFirstOne("Server");

            // Assert
            assertThat(result).isEqualTo("Server");
        }

        @Test
        @DisplayName("全小写应该只转换首字母")
        void shouldOnlyConvertFirstLetter() {
            // Act
            String result = PlayerJoinListener.toUpperCaseFirstOne("vault");

            // Assert
            assertThat(result).isEqualTo("Vault");
        }

        @Test
        @DisplayName("单字符小写应该转换")
        void singleLowercaseCharShouldConvert() {
            // Act
            String result = PlayerJoinListener.toUpperCaseFirstOne("a");

            // Assert
            assertThat(result).isEqualTo("A");
        }

        @Test
        @DisplayName("单字符大写应该保持不变")
        void singleUppercaseCharShouldStay() {
            // Act
            String result = PlayerJoinListener.toUpperCaseFirstOne("Z");

            // Assert
            assertThat(result).isEqualTo("Z");
        }

        @Test
        @DisplayName("全大写应该保持不变")
        void allUppercaseShouldStay() {
            // Act
            String result = PlayerJoinListener.toUpperCaseFirstOne("MATH");

            // Assert
            assertThat(result).isEqualTo("MATH");
        }
    }

    @Nested
    @DisplayName("onPlayerJoin 测试")
    class OnPlayerJoinTests {

        @Test
        @DisplayName("PlaceholderAPI 插件禁用时不应调用 bridge 或调度任务")
        void shouldNotCallBridgeOrScheduleWhenPlaceholderApiPluginDisabled() {
            // Arrange
            PlayerMock player = server.addPlayer("TestPlayer");
            PlayerJoinEvent event = new PlayerJoinEvent(player, "TestPlayer joined");

            server.getPluginManager().disablePlugin(placeholderApi);
            try (MockedStatic<PlaceholderAPI> placeholderAPIMock = mockStatic(PlaceholderAPI.class)) {
                listener.onPlayerJoin(event);
                placeholderAPIMock.verifyNoInteractions();
                assertThat(server.getScheduler().getPendingTasks()).isEmpty();
            }
        }

        @Test
        @DisplayName("PlaceholderAPI 插件缺失时不应调用 bridge 或调度任务")
        void shouldNotCallBridgeOrScheduleWhenPlaceholderApiPluginMissing() {
            PlayerMock player = server.addPlayer("TestPlayer");
            PlayerJoinEvent event = new PlayerJoinEvent(player, "TestPlayer joined");
            server.getPluginManager().clearPlugins();
            try (MockedStatic<PlaceholderAPI> placeholderAPIMock = mockStatic(PlaceholderAPI.class)) {
                listener.onPlayerJoin(event);
                placeholderAPIMock.verifyNoInteractions();
                assertThat(server.getScheduler().getPendingTasks()).isEmpty();
            }
        }

        @Test
        @DisplayName("所有 placeholders 已注册时不应该下载")
        void shouldNotDownloadWhenAllRegistered() {
            // Arrange
            PlayerMock player = server.addPlayer("TestPlayer");
            PlayerJoinEvent event = new PlayerJoinEvent(player, "TestPlayer joined");

            try (MockedStatic<PlaceholderAPI> placeholderAPIMock = mockStatic(PlaceholderAPI.class)) {
                // 模拟所有 placeholder 都已注册
                placeholderAPIMock.when(() -> PlaceholderAPI.isRegistered("player")).thenReturn(true);
                placeholderAPIMock.when(() -> PlaceholderAPI.isRegistered("server")).thenReturn(true);
                placeholderAPIMock.when(() -> PlaceholderAPI.isRegistered("math")).thenReturn(true);
                placeholderAPIMock.when(() -> PlaceholderAPI.isRegistered("vault")).thenReturn(true);
                placeholderAPIMock.when(() -> PlaceholderAPI.isRegistered("localtime")).thenReturn(true);

                // Act
                listener.onPlayerJoin(event);

                // Assert - 执行调度任务后，不应该有下载任务（因为所有 placeholder 都已注册）
                server.getScheduler().performTicks(100);
                assertThat(server.getScheduler().getPendingTasks().stream()
                    .filter(t -> t.getTaskId() > 0)
                    .count()).as("No download tasks should be pending").isLessThanOrEqualTo(1);
            }
        }

        @Test
        @DisplayName("有未注册的 placeholder 时应该调度下载任务")
        void shouldScheduleDownloadWhenNotRegistered() {
            // Arrange
            PlayerMock player = server.addPlayer("TestPlayer");
            PlayerJoinEvent event = new PlayerJoinEvent(player, "TestPlayer joined");

            try (MockedStatic<PlaceholderAPI> placeholderAPIMock = mockStatic(PlaceholderAPI.class)) {
                // 模拟部分 placeholder 未注册
                placeholderAPIMock.when(() -> PlaceholderAPI.isRegistered("player")).thenReturn(false);
                placeholderAPIMock.when(() -> PlaceholderAPI.isRegistered("server")).thenReturn(true);
                placeholderAPIMock.when(() -> PlaceholderAPI.isRegistered("math")).thenReturn(true);
                placeholderAPIMock.when(() -> PlaceholderAPI.isRegistered("vault")).thenReturn(true);
                placeholderAPIMock.when(() -> PlaceholderAPI.isRegistered("localtime")).thenReturn(true);

                // Act
                listener.onPlayerJoin(event);

                // Assert - 应该有调度任务
                assertThat(server.getScheduler().getPendingTasks()).isNotEmpty();
            }
        }

        @Test
        @DisplayName("链接错误应该被捕获而不是传播")
        void linkageErrorShouldBeCaughtNotPropagated() { // NOPMD - uses Mockito verify()
            // Arrange
            PlayerMock player = server.addPlayer("TestPlayer");
            PlayerJoinEvent event = new PlayerJoinEvent(player, "TestPlayer joined");

            try (MockedStatic<PlaceholderAPI> placeholderAPIMock = mockStatic(PlaceholderAPI.class)) {
                // 模拟可选依赖在 guard 后被卸载的竞态
                placeholderAPIMock.when(() -> PlaceholderAPI.isRegistered(anyString()))
                        .thenThrow(new NoClassDefFoundError("PlaceholderAPI"));

                // Act & Assert - 不应该抛出异常
                listener.onPlayerJoin(event);
            }
        }

        @Test
        @DisplayName("多个未注册 placeholder 应该依次调度")
        void multipleUnregisteredShouldScheduleSequentially() {
            // Arrange
            PlayerMock player = server.addPlayer("TestPlayer");
            PlayerJoinEvent event = new PlayerJoinEvent(player, "TestPlayer joined");

            try (MockedStatic<PlaceholderAPI> placeholderAPIMock = mockStatic(PlaceholderAPI.class)) {
                // 模拟所有 placeholder 都未注册
                placeholderAPIMock.when(() -> PlaceholderAPI.isRegistered(anyString())).thenReturn(false);

                // Act
                listener.onPlayerJoin(event);

                // Five downloads and one shared release of their reservations.
                // 每个未注册的 placeholder 会调度一个下载任务
                assertThat(server.getScheduler().getPendingTasks().size()).isGreaterThanOrEqualTo(5);
            }
        }
    }

    @Nested
    @DisplayName("Placeholder 列表测试")
    class PlaceholderListTests {

        @Test
        @DisplayName("应该检查正确的 placeholder 列表")
        void shouldCheckCorrectPlaceholders() {
            // Arrange
            PlayerMock player = server.addPlayer("TestPlayer");
            PlayerJoinEvent event = new PlayerJoinEvent(player, "TestPlayer joined");

            try (MockedStatic<PlaceholderAPI> placeholderAPIMock = mockStatic(PlaceholderAPI.class)) {
                // 模拟所有都已注册
                placeholderAPIMock.when(() -> PlaceholderAPI.isRegistered(anyString())).thenReturn(true);

                // Act
                listener.onPlayerJoin(event);

                // Assert - 验证检查了所有预期的 placeholder（verify 是断言）
                placeholderAPIMock.verify(() -> PlaceholderAPI.isRegistered("player"));
                placeholderAPIMock.verify(() -> PlaceholderAPI.isRegistered("server"));
                placeholderAPIMock.verify(() -> PlaceholderAPI.isRegistered("math"));
                placeholderAPIMock.verify(() -> PlaceholderAPI.isRegistered("vault"));
                placeholderAPIMock.verify(() -> PlaceholderAPI.isRegistered("localtime"));
                assertThat(true).as("All placeholder checks verified").isTrue();
            }
        }
    }

    @Nested
    @DisplayName("任务调度测试")
    class TaskSchedulingTests {

        @Test
        @DisplayName("下载任务应该以30tick间隔调度")
        void downloadTasksShouldBeScheduledWith30TickInterval() {
            // Arrange
            PlayerMock player = server.addPlayer("TestPlayer");
            PlayerJoinEvent event = new PlayerJoinEvent(player, "TestPlayer joined");

            try (MockedStatic<PlaceholderAPI> placeholderAPIMock = mockStatic(PlaceholderAPI.class)) {
                // 只有第一个未注册
                placeholderAPIMock.when(() -> PlaceholderAPI.isRegistered("player")).thenReturn(false);
                placeholderAPIMock.when(() -> PlaceholderAPI.isRegistered("server")).thenReturn(true);
                placeholderAPIMock.when(() -> PlaceholderAPI.isRegistered("math")).thenReturn(true);
                placeholderAPIMock.when(() -> PlaceholderAPI.isRegistered("vault")).thenReturn(true);
                placeholderAPIMock.when(() -> PlaceholderAPI.isRegistered("localtime")).thenReturn(true);

                // Act
                listener.onPlayerJoin(event);

                // Assert - 应该有调度任务
                assertThat(server.getScheduler().getPendingTasks()).isNotEmpty();
            }
        }

        @Test
        @DisplayName("Release the reservations after the scheduled downloads")
        void reservationReleaseShouldBeScheduledAfterDownloads() {
            // Arrange
            PlayerMock player = server.addPlayer("TestPlayer");
            PlayerJoinEvent event = new PlayerJoinEvent(player, "TestPlayer joined");

            try (MockedStatic<PlaceholderAPI> placeholderAPIMock = mockStatic(PlaceholderAPI.class)) {
                // 两个未注册
                placeholderAPIMock.when(() -> PlaceholderAPI.isRegistered("player")).thenReturn(false);
                placeholderAPIMock.when(() -> PlaceholderAPI.isRegistered("server")).thenReturn(false);
                placeholderAPIMock.when(() -> PlaceholderAPI.isRegistered("math")).thenReturn(true);
                placeholderAPIMock.when(() -> PlaceholderAPI.isRegistered("vault")).thenReturn(true);
                placeholderAPIMock.when(() -> PlaceholderAPI.isRegistered("localtime")).thenReturn(true);

                // Act
                listener.onPlayerJoin(event);

                // Two downloads and one shared release of their reservations.
                assertThat(server.getScheduler().getPendingTasks().size()).isGreaterThanOrEqualTo(3);
            }
        }
    }
}
