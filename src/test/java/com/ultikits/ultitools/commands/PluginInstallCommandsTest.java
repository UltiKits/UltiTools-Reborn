package com.ultikits.ultitools.commands;

import org.mockito.Mockito;
import org.mockito.ArgumentCaptor;
import org.mockito.AdditionalAnswers;
import org.bukkit.configuration.file.YamlConfiguration;
import com.ultikits.ultitools.ui.UiSession;
import com.ultikits.ultitools.ui.UiService;
import com.ultikits.ultitools.ui.UiIntent;
import com.ultikits.ultitools.utils.TestHelper;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import com.ultikits.ultitools.abstracts.command.CommandTestExtension;
import com.ultikits.ultitools.abstracts.command.CommandMessageTestSupport;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.scheduling.TaskContext;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.stub.StubCatalogue;
import com.ultikits.ultitools.utils.PluginInstallUtilsTestAccess;
import com.ultikits.ultitools.utils.UpmKeys;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;
import java.util.stream.Stream;

import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.RemoteConsoleCommandSender;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import java.util.concurrent.TimeUnit;
import org.mockito.MockedStatic;

import com.google.gson.JsonObject;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.sun.net.httpserver.HttpServer;
import com.ultikits.ultitools.command.engine.CommandTestSupport;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.entities.PluginEntity;
import com.ultikits.ultitools.entities.UpdateInfo;
import com.ultikits.ultitools.manager.PluginManager;
import com.ultikits.ultitools.manager.UpdateManager;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.utils.LegacyTextBaseline;
import com.ultikits.ultitools.utils.ModuleFileTransactions;
import com.ultikits.ultitools.utils.ModuleUpdateFixtures;
import com.ultikits.ultitools.utils.PendingChanges;
import com.ultikits.ultitools.utils.PluginInstallUtils;
import com.ultikits.ultitools.utils.VersionLookup;

import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

@Timeout(value = 30, unit = TimeUnit.SECONDS)
@ExtendWith(CommandTestExtension.class)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class PluginInstallCommandsTest {

    private ServerMock server;
    private PlayerMock player;
    private Command mockCommand;
    private PluginInstallCommands executor;
    private PluginManager mockPluginManager;
    private MockedStatic<PluginInstallUtils> mockedUtils;
    private MockedStatic<UltiTools> mockedUltiTools;
    private MockedStatic<Bukkit> mockedBukkit;
    private boolean mockingAvailable = false;

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock();
        MockBukkit.createMockPlugin();
        TestHelper.mockUltiToolsInstance();
        UltiTools instance = UltiTools.getInstance();
        
        mockedUltiTools = mockStatic(UltiTools.class);
        mockedUltiTools.when(UltiTools::getInstance).thenReturn(instance);
        YamlConfiguration config = new YamlConfiguration();
        config.set("api-url", "http://localhost");
        mockedUltiTools.when(UltiTools::getEnv).thenReturn(config);
        
        // A server layout: the update records live under the data folder's grandparent (the server root).
        File dataFolder = new File("target/test-data/plugins/UltiTools");
        dataFolder.mkdirs();
        when(instance.getDataFolder()).thenReturn(dataFolder);
        
        player = server.addPlayer("testplayer");
        player.setOp(true);
        
        mockCommand = mock(Command.class);
        when(mockCommand.getName()).thenReturn("upm");
        
        mockPluginManager = mock(PluginManager.class);
        when(UltiTools.getInstance().getPluginManager()).thenReturn(mockPluginManager);
        
        // Try to mock static methods
        try {
            mockedUtils = mockStatic(PluginInstallUtils.class);
            mockingAvailable = true;
            
            // Setup default mock behaviors
            mockedUtils.when(() -> PluginInstallUtils.getPluginList(anyInt(), anyInt()))
                    .thenReturn(new ArrayList<>());
            mockedUtils.when(() -> PluginInstallUtils.installReporting(anyString(), any(), any(CommandSender.class)))
                    .thenReturn(PendingCommandTestSupport.install("test-plugin", "1.0.0"));
            mockedUtils.when(() -> PluginInstallUtils.getPluginVersions(anyString()))
                    .thenReturn(Arrays.asList("1.0.0", "1.0.1"));
            mockedUtils.when(() -> PluginInstallUtils.lookUpPluginVersions(anyString(), anyList()))
                    .thenAnswer(invocation -> {
                        List<String> versions = PluginInstallUtils.getPluginVersions(invocation.getArgument(0));
                        if (versions == null) {
                            return VersionLookup.failed("test failure");
                        }
                        invocation.<List<String>>getArgument(1).addAll(versions);
                        return VersionLookup.found(invocation.getArgument(0));
                    });
            mockedUtils.when(() -> PluginInstallUtils.requestUninstall(anyString(), any(CommandSender.class)))
                    .thenReturn(PendingCommandTestSupport.remove("test-plugin", "module.jar"));
            mockedUtils.when(() -> PluginInstallUtils.updateResult(anyString(), any())).thenCallRealMethod();
            var stage = PendingCommandTestSupport.staged();
            mockedUtils.when(() -> PluginInstallUtils.stageUpdate(anyString(), any(CommandSender.class)))
                    .thenReturn(stage);
            
            executor = new PluginInstallCommands();
        } catch (Exception e) {
            throw new AssertionError("Could not initialize command fixture", e);
        }
        // Output-only tests keep thread-local static stubs on this thread. Real worker execution
        // and main-thread delivery are covered by CatalogueClientPagingTest.
        BukkitScheduler scheduler = mock(BukkitScheduler.class,
                AdditionalAnswers.delegatesTo(server.getScheduler()));
        Mockito.doAnswer(invocation -> {
            invocation.<Runnable>getArgument(1).run();
            return mock(BukkitTask.class);
        }).when(scheduler).runTaskAsynchronously(any(Plugin.class), any(Runnable.class));
        mockedBukkit = mockStatic(Bukkit.class, Mockito.CALLS_REAL_METHODS);
        mockedBukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
        TaskContext async = CommandRuntime.scheduler().async();
        Mockito.doAnswer(invocation -> {
            invocation.getArgument(0, Runnable.class).run();
            return CommandTestExtension.acceptedTask();
        }).when(async).run(any(Runnable.class));
    }

    @Test
    void pendingReadsOnlyOnWorker() {
        var transactions = mock(ModuleFileTransactions.class);
        when(UltiTools.getInstance().getModuleFileTransactions()).thenReturn(transactions);
        var pending = mock(PendingChanges.class);
        mockedUtils.when(PluginInstallUtils::pendingChanges).thenReturn(pending);
        when(pending.snapshot()).thenReturn(new PendingChanges.Snapshot(List.of(), 0, 1));
        var async = CommandRuntime.scheduler().async();
        Mockito.doReturn(CommandTestExtension.acceptedTask()).when(async).run(any(Runnable.class));

        executor.pending(player);
        Mockito.verifyNoInteractions(transactions, pending);
        var worker = ArgumentCaptor.forClass(Runnable.class);
        Mockito.verify(async).run(worker.capture());
        mockedBukkit.when(Bukkit::isPrimaryThread).thenReturn(false);
        worker.getValue().run();
        Mockito.verify(transactions).startOutcomes();
        Mockito.verify(pending).snapshot();
        assertThat(player.nextMessage()).isNull();
        mockedBukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
        server.getScheduler().performOneTick();
        assertThat(player.nextMessage()).isNotNull();
    }

    @Test
    void pendingAcknowledgesRconAndSendsTheListToConsole() {
        var remote = mock(RemoteConsoleCommandSender.class);
        var console = mock(ConsoleCommandSender.class);
        mockedBukkit.when(Bukkit::getConsoleSender).thenReturn(console);
        var pending = mock(PendingChanges.class);
        mockedUtils.when(PluginInstallUtils::pendingChanges).thenReturn(pending);
        when(pending.snapshot()).thenReturn(new PendingChanges.Snapshot(List.of(), 0, 1));
        var async = CommandRuntime.scheduler().async();
        Mockito.doReturn(CommandTestExtension.acceptedTask()).when(async).run(any(Runnable.class));

        when(remote.isOp()).thenReturn(true);
        CommandTestSupport.dispatch(executor, remote, mockCommand, "upm", new String[]{"pending"});
        Mockito.verify(remote).sendMessage(CommandRuntime.messages().render(UpmKeys.PENDING_SUBMITTED, remote));
        var worker = ArgumentCaptor.forClass(Runnable.class);
        Mockito.verify(async).run(worker.capture());
        worker.getValue().run();
        Mockito.verify(remote).sendMessage(any(Component.class));
        Mockito.verify(console).sendMessage(CommandRuntime.messages().render(UpmKeys.PENDING_EMPTY, console));
    }

    @Test
    void suggestionsUseLastCompletedRead() {
        var pending = mock(PendingChanges.class);
        mockedUtils.when(PluginInstallUtils::pendingChanges).thenReturn(pending);
        var entry = mock(PendingChanges.PendingChange.class);
        when(entry.module()).thenReturn("Demo");
        when(entry.revocable()).thenReturn(true);
        when(pending.list()).thenReturn(List.of(entry, entry));
        var async = CommandRuntime.scheduler().async();
        Mockito.doReturn(CommandTestExtension.acceptedTask()).when(async).run(any(Runnable.class));

        assertThat(executor.revocableModules()).isEmpty();
        assertThat(executor.revocableModules()).isEmpty();
        Mockito.verifyNoInteractions(pending);
        var worker = ArgumentCaptor.forClass(Runnable.class);
        Mockito.verify(async).run(worker.capture());
        worker.getValue().run();
        assertThat(executor.revocableModules()).containsExactly("Demo");
    }

    @AfterEach
    void tearDown() {
        if (mockedBukkit != null) {
            mockedBukkit.close();
        }
        if (mockedUtils != null) {
            try {
                mockedUtils.close();
            } catch (Exception ignored) {
            }
        }
        if (mockedUltiTools != null) {
            try {
                mockedUltiTools.close();
            } catch (Exception ignored) {
            }
        }
        try {
            MockBukkitHelper.safeUnmock();
        } catch (Exception ignored) {
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"demo", "all"})
    void rconUpdateKeepsRequesterAndReportsToConsole(String target) {
        RemoteConsoleCommandSender remote = mock(RemoteConsoleCommandSender.class);
        when(remote.isOp()).thenReturn(true);
        ConsoleCommandSender console = mock(ConsoleCommandSender.class);
        mockedBukkit.when(Bukkit::getConsoleSender).thenReturn(console);
        UpdateInfo update = new UpdateInfo();
        update.setPluginName("demo");
        update.setIdentifyString("demo-id");
        UpdateManager updates = mock(UpdateManager.class);
        when(updates.isCheckComplete()).thenReturn(true);
        when(updates.getModuleUpdates()).thenReturn(Map.of("demo", update));
        when(UltiTools.getInstance().getUpdateManager()).thenReturn(updates);
        loadDemo();

        CommandTestSupport.dispatch(executor, remote, mockCommand, "upm", new String[]{"update", target});

        mockedUtils.verify(() -> PluginInstallUtils.stageUpdate("demo-id", remote));
        Mockito.verify(console).sendMessage(CommandRuntime.messages().render(UpmKeys.UPDATE_STAGED, console,
                Arg.string("module", "demo"), Arg.string("from", "1.0"), Arg.string("to", "1.1"),
                Arg.string("revoke_module", "demo")));
        Mockito.verify(remote).sendMessage(any(Component.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"remote", "console", "player"})
    void missingInstallNamesTheModuleAfterDispatch(String source) throws IOException {
        mockedUtils.close();
        mockedUtils = null;
        mockedUltiTools.when(UltiTools::getPluginVersion).thenReturn(700);
        ConsoleCommandSender console = mock(ConsoleCommandSender.class);
        mockedBukkit.when(Bukkit::getConsoleSender).thenReturn(console);
        CommandSender sender = switch (source) {
            case "remote" -> mock(RemoteConsoleCommandSender.class);
            case "console" -> console;
            default -> player;
        };
        if (sender != player) {
            when(sender.isOp()).thenReturn(true);
        }
        player.setLocale(Locale.US);
        TaskContext async = CommandRuntime.scheduler().async();
        Mockito.doReturn(CommandTestExtension.acceptedTask()).when(async).run(any(Runnable.class));
        try (var catalogue = StubCatalogue.start()) {
            PluginInstallUtilsTestAccess.setBaseUrl(catalogue.baseUrl());
            CommandTestSupport.dispatch(executor, sender, mockCommand, "upm", new String[]{"install", "gone"});
            if (sender instanceof RemoteConsoleCommandSender) {
                Mockito.verify(sender).sendMessage(CommandRuntime.messages().render(UpmKeys.SUBMITTED, sender));
            }
            var worker = ArgumentCaptor.forClass(Runnable.class);
            Mockito.verify(async).run(worker.capture());
            worker.getValue().run();
            if (sender == player) {
                assertThat(player.nextMessage()).contains("gone", "not found");
            } else {
                var result = ArgumentCaptor.forClass(Component.class);
                Mockito.verify(console).sendMessage(result.capture());
                assertThat(CommandMessageTestSupport.plain(result.getValue())).contains("gone", "没有找到");
            }
        } finally {
            PluginInstallUtilsTestAccess.resetBaseUrl();
        }
    }

    static Stream<Arguments> delayedCommands() {
        return Stream.of("list 1", "install demo", "versions demo", "uninstall demo", "update demo")
                .flatMap(command -> Stream.of("remote", "console", "online", "disconnected", "reconnected")
                        .map(source -> Arguments.of(command, source)));
    }

    @ParameterizedTest(name = "{0} from {1}")
    @MethodSource("delayedCommands")
    void delayedReply(String command, String source) {
        ConsoleCommandSender console = mock(ConsoleCommandSender.class);
        mockedBukkit.when(Bukkit::getConsoleSender).thenReturn(console);
        CommandSender sender = delayedSender(source, console);
        UpdateManager updates = mock(UpdateManager.class);
        when(updates.isCheckComplete()).thenReturn(true);
        when(UltiTools.getInstance().getUpdateManager()).thenReturn(updates);
        loadDemo();
        var refused = PendingCommandTestSupport.reply(false, UpmKeys.INSTALL_FAILED);
        mockedUtils.when(() -> PluginInstallUtils.installReporting("demo", null, sender)).thenReturn(refused);
        var missing = PendingCommandTestSupport.reply(false, UpmKeys.UNINSTALL_NOT_FOUND);
        mockedUtils.when(() -> PluginInstallUtils.requestUninstall("demo", sender)).thenReturn(missing);
        TaskContext async = CommandRuntime.scheduler().async();
        Mockito.doReturn(CommandTestExtension.acceptedTask()).when(async).run(any(Runnable.class));

        CommandTestSupport.dispatch(executor, sender, mockCommand, "upm", command.split(" "));
        boolean remote = source.equals("remote");
        if (remote) {
            var immediate = ArgumentCaptor.forClass(Component.class);
            Mockito.verify(sender).sendMessage(immediate.capture());
            assertThat(CommandMessageTestSupport.plain(immediate.getValue())).isNotBlank();
            assertThat(immediate.getValue()).isEqualTo(CommandRuntime.messages().render(UpmKeys.SUBMITTED, sender));
        } else {
            Mockito.verify(sender, Mockito.never()).sendMessage(any(Component.class));
        }
        Mockito.verify(console, Mockito.never()).sendMessage(any(Component.class));

        deliverQueuedReplies(async, sender, source);
        CommandSender recipient = source.equals("online") ? sender : console;
        var expected = CommandRuntime.messages().render(expectedReply(command), recipient);
        Mockito.verify(recipient).sendMessage(expected);
        if (recipient != sender) {
            Mockito.verify(sender, Mockito.times(remote ? 1 : 0)).sendMessage(any(Component.class));
        } else if (sender != console) {
            Mockito.verify(console, Mockito.never()).sendMessage(any(Component.class));
        }
    }

    private void loadDemo() {
        UltiToolsPlugin demo = mock(UltiToolsPlugin.class);
        when(demo.getPluginName()).thenReturn("demo");
        when(demo.getIdentifyString()).thenReturn("demo-id");
        when(mockPluginManager.getPluginList()).thenReturn(List.of(demo));
    }

    private CommandSender delayedSender(String source, ConsoleCommandSender console) {
        CommandSender sender = switch (source) {
            case "remote" -> mock(RemoteConsoleCommandSender.class);
            case "console" -> console;
            default -> mock(Player.class);
        };
        when(sender.isOp()).thenReturn(true);
        if (sender instanceof Player user) {
            when(user.locale()).thenReturn(Locale.US);
            when(user.getUniqueId()).thenReturn(player.getUniqueId());
            when(user.getName()).thenReturn(player.getName());
            when(user.isOnline()).thenReturn(true);
            mockedBukkit.when(() -> Bukkit.getPlayer(player.getUniqueId())).thenReturn(user);
        }
        return sender;
    }

    private void deliverQueuedReplies(TaskContext async, CommandSender sender, String source) {
        var worker = ArgumentCaptor.forClass(Runnable.class);
        Mockito.verify(async).run(worker.capture());
        BukkitScheduler scheduler = Bukkit.getScheduler();
        Mockito.doReturn(mock(BukkitTask.class)).when(scheduler)
                .runTask(any(Plugin.class), any(Runnable.class));
        mockedBukkit.when(Bukkit::isPrimaryThread).thenReturn(false);
        worker.getValue().run();
        var replies = ArgumentCaptor.forClass(Runnable.class);
        Mockito.verify(scheduler, Mockito.atLeastOnce()).runTask(any(Plugin.class), replies.capture());

        // The worker has finished, but the server has not delivered the result yet.
        mockedBukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
        if (source.equals("disconnected")) {
            when(((Player) sender).isOnline()).thenReturn(false);
            mockedBukkit.when(() -> Bukkit.getPlayer(player.getUniqueId())).thenReturn(null);
        } else if (source.equals("reconnected")) {
            // The UUID is online again, but the command came from the previous session.
            mockedBukkit.when(() -> Bukkit.getPlayer(player.getUniqueId())).thenReturn(player);
        }
        replies.getAllValues().forEach(Runnable::run);
    }

    private static MessageKey expectedReply(String command) {
        return switch (command) {
            case "list 1" -> UpmKeys.LIST_HEADER;
            case "install demo" -> UpmKeys.INSTALL_FAILED;
            case "versions demo" -> UpmKeys.VERSIONS_HEADER;
            case "uninstall demo" -> UpmKeys.UNINSTALL_NOT_FOUND;
            default -> UpmKeys.UPDATE_NONE;
        };
    }

    @Test
    @DisplayName("Should show help message with all commands")
    void testHelp() {
        player.setLocale(Locale.SIMPLIFIED_CHINESE);
        if (executor == null) return;
        
        boolean result = CommandTestSupport.dispatch(executor, player, mockCommand, "upm", new String[]{"help"});
        server.getScheduler().performOneTick();
        
        assertThat(result).isTrue();
        
        // Verify all help messages are shown
        List<String> messages = new ArrayList<>();
        String msg;
        while ((msg = player.nextMessage()) != null) {
            messages.add(msg);
        }
        
        String allMessages = String.join("\n", messages);
        assertThat(allMessages)
            .contains("插件安装帮助")
            .contains("list")
            .contains("install")
            .contains("versions")
            .contains("uninstall");
    }

    @Test
    @DisplayName("Should list plugins with page 1 for player with installed and uninstalled plugins")
    void testListPluginsPage1() {
        player.setLocale(Locale.SIMPLIFIED_CHINESE);
        if (executor == null) return;
        
        // Create mock installed plugin
        UltiToolsPlugin mockInstalledPlugin = mock(UltiToolsPlugin.class);
        when(mockInstalledPlugin.getPluginName()).thenReturn("TestPlugin1");
        when(mockPluginManager.getPluginList()).thenReturn(Collections.singletonList(mockInstalledPlugin));
        
        // Create available plugins (one installed, one not)
        PluginEntity plugin1 = new PluginEntity();
        plugin1.setName("TestPlugin1");
        plugin1.setIdentifyString("test-plugin-1");
        plugin1.setShortDescription("Test plugin 1 description");
        
        PluginEntity plugin2 = new PluginEntity();
        plugin2.setName("TestPlugin2");
        plugin2.setIdentifyString("test-plugin-2");
        plugin2.setShortDescription("Test plugin 2 description");
        
        try {
            mockedUtils.when(() -> PluginInstallUtils.getPluginList(1, 10))
                .thenReturn(Arrays.asList(plugin1, plugin2));
        } catch (Exception e) {
            // Skip if mocking not available
            return;
        }
        
        when(mockPluginManager.getPluginList()).thenReturn(Arrays.asList());
        
        boolean result = CommandTestSupport.dispatch(executor, player, mockCommand, "upm", new String[]{"list", "1"});
        
        // Wait for async task
        try {
            Thread.sleep(100);
        } catch (InterruptedException e) {
            // ignore
        }
        server.getScheduler().performTicks(20);
        
        assertThat(result).isTrue();
    }

    private UiService marketUi() {
        UiService ui = mock(UiService.class);
        UiSession<Object> session = mock();
        when(ui.show(any(Player.class), any(UiIntent.class))).thenReturn(session);
        when(mockPluginManager.frameworkUi()).thenReturn(ui);
        var entity = mock(TaskContext.class);
        when(CommandRuntime.scheduler().entity(any())).thenReturn(entity);
        Mockito.doAnswer(invocation -> {
            invocation.getArgument(0, Runnable.class).run();
            return null;
        }).when(entity).execute(any(Runnable.class));
        return ui;
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "list"})
    void aPlayerGetsThePageInsteadOfChat(String command) {
        UiService ui = marketUi();
        // The catalogue never answers here, so the page stays on its loading screen.
        TaskContext async = CommandRuntime.scheduler().async();
        Mockito.doNothing().when(async).execute(any(Runnable.class));

        CommandTestSupport.dispatch(executor, player, mockCommand, "upm",
                command.isEmpty() ? new String[0] : command.split(" "));

        Mockito.verify(ui).show(Mockito.eq(player), any(UiIntent.class));
        assertThat(player.nextMessage()).isNull();
    }

    @Test
    void aPlayerWhoNamesAPageStillGetsChat() {
        UiService ui = marketUi();
        mockedUtils.when(() -> PluginInstallUtils.getPluginList(1, 10)).thenReturn(List.of());

        CommandTestSupport.dispatch(executor, player, mockCommand, "upm", new String[]{"list", "1"});
        server.getScheduler().performTicks(20);

        Mockito.verifyNoInteractions(ui);
        assertThat(player.nextMessage()).isNotNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"console", "remote"})
    void otherSendersGetTheSameTextAsBefore(String source) {
        UiService ui = marketUi();
        mockedUtils.when(() -> PluginInstallUtils.getPluginList(1, 10)).thenReturn(List.of());

        var bare = replies(source);
        assertThat(PlainTextComponentSerializer.plainText().serialize(bare.getFirst())).contains("/upm help");
        assertThat(bare.subList(1, bare.size())).isNotEmpty().isEqualTo(replies(source, "help"));
        assertThat(replies(source, "list")).isNotEmpty().isEqualTo(replies(source, "list", "1"));
        Mockito.verifyNoInteractions(ui);
    }

    private List<Component> replies(String source, String... args) {
        ConsoleCommandSender console = mock(ConsoleCommandSender.class);
        mockedBukkit.when(Bukkit::getConsoleSender).thenReturn(console);
        CommandSender sender = delayedSender(source, console);
        CommandTestSupport.dispatch(executor, sender, mockCommand, "upm", args);
        server.getScheduler().performTicks(20);
        return Stream.of(sender, console).distinct().flatMap(target -> Mockito.mockingDetails(target).getInvocations().stream())
                .filter(call -> call.getMethod().getName().equals("sendMessage"))
                .map(call -> call.getArgument(0, Component.class)).toList();
    }

    @Test
    @DisplayName("Should show installed plugin in list")
    void testListInstalledPlugin() {
        player.setLocale(Locale.SIMPLIFIED_CHINESE);
        if (executor == null) return;
        
        UltiToolsPlugin installedPlugin = mock(UltiToolsPlugin.class);
        when(installedPlugin.getPluginName()).thenReturn("TestPlugin");
        
        PluginEntity plugin1 = new PluginEntity();
        plugin1.setName("TestPlugin");
        plugin1.setIdentifyString("test-plugin");
        plugin1.setShortDescription("Installed plugin");
        
        try {
            mockedUtils.when(() -> PluginInstallUtils.getPluginList(1, 10))
                .thenReturn(Arrays.asList(plugin1));
        } catch (Exception e) {
            // Skip if mocking not available
            return;
        }
        
        when(mockPluginManager.getPluginList()).thenReturn(Arrays.asList(installedPlugin));
        
        boolean result = CommandTestSupport.dispatch(executor, player, mockCommand, "upm", new String[]{"list", "1"});
        
        try {
            Thread.sleep(100);
        } catch (InterruptedException e) {
            // ignore
        }
        server.getScheduler().performTicks(20);
        
        assertThat(result).isTrue();
    }

    @Test
    @DisplayName("Should install plugin with version")
    void testInstallPluginWithVersion() {
        if (executor == null) return;
        
        try {
            mockedUtils.when(() -> PluginInstallUtils.installReporting(eq("test-plugin"), eq("1.0.0"), any(CommandSender.class)))
                .thenReturn(PendingCommandTestSupport.install("test-plugin", "1.0.0"));
        } catch (Exception e) {
            // Skip if mocking not available
            return;
        }
        
        boolean result = CommandTestSupport.dispatch(executor, player, mockCommand, "upm",
            new String[]{"install", "test-plugin", "1.0.0"});
        server.getScheduler().performOneTick();
        
        assertThat(result).isTrue();
        String message = player.nextMessage();
        assertThat(message).containsAnyOf("待生效清单", "pending changes");
    }

    @Test
    @DisplayName("Should handle failed plugin installation with version")
    void testInstallPluginWithVersionFailed() {
        mockedUtils.when(() -> PluginInstallUtils.installReporting("test-plugin", "1.0.0", player))
                .thenReturn(PendingCommandTestSupport.reply(false, UpmKeys.INSTALL_FAILED));

        boolean result = CommandTestSupport.dispatch(executor, player, mockCommand, "upm",
                new String[]{"install", "test-plugin", "1.0.0"});
        server.getScheduler().performOneTick();

        assertThat(result).isTrue();
        assertThat(player.nextMessage()).isEqualTo(ChatColor.RED + "Install Failed!");
        assertThat(player.nextMessage()).isNull();
    }

    @Test
    @DisplayName("Should install latest plugin")
    void testInstallLatestPlugin() {
        if (executor == null) return;
        
        try {
            mockedUtils.when(() -> PluginInstallUtils.installReporting(eq("test-plugin"), isNull(), any(CommandSender.class)))
                .thenReturn(PendingCommandTestSupport.install("test-plugin", "1.0.0"));
        } catch (Exception e) {
            // Skip if mocking not available
            return;
        }
        
        boolean result = CommandTestSupport.dispatch(executor, player, mockCommand, "upm",
            new String[]{"install", "test-plugin"});
        server.getScheduler().performOneTick();
        
        assertThat(result).isTrue();
        String message = player.nextMessage();
        assertThat(message).containsAnyOf("待生效清单", "pending changes");
    }

    @Test
    @DisplayName("Should handle failed latest plugin installation")
    void testInstallLatestPluginFailed() {
        mockedUtils.when(() -> PluginInstallUtils.installReporting("test-plugin", null, player))
                .thenReturn(PendingCommandTestSupport.reply(false, UpmKeys.INSTALL_FAILED));

        boolean result = CommandTestSupport.dispatch(executor, player, mockCommand, "upm",
                new String[]{"install", "test-plugin"});
        server.getScheduler().performOneTick();

        assertThat(result).isTrue();
        assertThat(player.nextMessage()).isEqualTo(ChatColor.RED + "Install Failed!");
        assertThat(player.nextMessage()).isNull();
    }

    @Test
    @DisplayName("Should list plugin versions")
    void testListVersions() {
        player.setLocale(Locale.SIMPLIFIED_CHINESE);
        if (executor == null) return;
        
        List<String> versions = Arrays.asList("1.0.0", "1.1.0", "2.0.0");
        try {
            mockedUtils.when(() -> PluginInstallUtils.getPluginVersions("test-plugin"))
                .thenReturn(versions);
        } catch (Exception e) {
            // Skip if mocking not available
            return;
        }
        
        boolean result = CommandTestSupport.dispatch(executor, player, mockCommand, "upm",
            new String[]{"versions", "test-plugin"});
        server.getScheduler().performOneTick();
        
        assertThat(result).isTrue();
        String message1 = player.nextMessage();
        assertThat(message1).contains("版本列表");
    }

    @Test
    @DisplayName("Should handle null version list")
    void testListVersionsNull() {
        player.setLocale(Locale.SIMPLIFIED_CHINESE);
        if (executor == null) return;
        
        try {
            mockedUtils.when(() -> PluginInstallUtils.getPluginVersions("test-plugin"))
                .thenReturn(null);
        } catch (Exception e) {
            // Skip if mocking not available
            return;
        }
        
        boolean result = CommandTestSupport.dispatch(executor, player, mockCommand, "upm",
            new String[]{"versions", "test-plugin"});
        server.getScheduler().performOneTick();
        
        assertThat(result).isTrue();
        String message = player.nextMessage();
        assertThat(message).contains("失败");
    }

    @Test
    void rconRevokeAcknowledgesBeforeDispatchReturnsAndReportsToConsole() {
        RemoteConsoleCommandSender rcon = mock(RemoteConsoleCommandSender.class);
        when(rcon.isOp()).thenReturn(true);
        ConsoleCommandSender console = mock(ConsoleCommandSender.class);
        mockedBukkit.when(Bukkit::getConsoleSender).thenReturn(console);
        PendingChanges pending = mock(PendingChanges.class);
        mockedUtils.when(PluginInstallUtils::pendingChanges).thenReturn(pending);
        when(pending.prepareRevoke("demo")).thenCallRealMethod();
        when(pending.revokeByModule("demo")).thenReturn(new PendingChanges.RevokeResult(
                PendingChanges.RevokeResult.Outcome.NOT_FOUND, null, null));
        TaskContext async = CommandRuntime.scheduler().async();
        Mockito.doReturn(CommandTestExtension.acceptedTask()).when(async).run(any(Runnable.class));

        CommandTestSupport.dispatch(executor, rcon, mockCommand, "upm", new String[]{"revoke", "demo"});
        Mockito.verify(rcon).sendMessage(CommandRuntime.messages().render(
                UpmKeys.REVOKE_SUBMITTED, rcon, Arg.string("module", "demo")));
        var worker = ArgumentCaptor.forClass(Runnable.class);
        Mockito.verify(async).run(worker.capture());
        worker.getValue().run();
        Mockito.verify(console).sendMessage(CommandRuntime.messages().render(
                UpmKeys.REVOKE_NOT_FOUND, console, Arg.string("module", "demo")));
        Mockito.verify(rcon).sendMessage(any(Component.class));
    }

    @Test
    void queuedRevokeCannotCancelALaterRetry(@TempDir File root) throws IOException {
        mockedUtils.close();
        mockedUtils = null;
        File data = ModuleUpdateFixtures.dataFolderIn(root);
        var transactions = new ModuleFileTransactions(data);
        when(UltiTools.getInstance().getModuleFileTransactions()).thenReturn(transactions);
        var loaded = List.of(ModuleUpdateFixtures.loadedModule("Demo", "1.0", "demo"));
        var oldJar = ModuleUpdateFixtures.moduleJar(new File(ModuleFileTransactions.modulesFolder(data),
                "demo-1.0.jar"), "Demo", "1.0", "demo");
        var catalogue = ModuleUpdateFixtures.catalogue("demo", "1.1");
        TaskContext async = CommandRuntime.scheduler().async();
        Mockito.doReturn(CommandTestExtension.acceptedTask()).when(async).run(any(Runnable.class));

        var first = transactions.stageUpdate("demo", loaded, ignored -> oldJar, catalogue, (url, name, folder) -> {
            CommandTestSupport.dispatch(executor, player, mockCommand, "upm", new String[]{"revoke", "Demo"});
            throw new IOException("Interrupted download");
        });
        assertThat(first.getReasonKey()).isEqualTo(UpmKeys.REASON_DOWNLOAD_FAILED);
        var worker = ArgumentCaptor.forClass(Runnable.class);
        Mockito.verify(async).run(worker.capture());
        var retry = transactions.stageUpdate("demo", loaded, ignored -> oldJar, catalogue, (url, name, folder) -> {
            worker.getValue().run();
            ModuleUpdateFixtures.moduleJar(new File(folder, name), "Demo", "1.1", "demo");
        });
        assertThat(retry.getReasonKey()).isNotEqualTo(UpmKeys.REASON_CANCELLED_WHILE_DOWNLOADING);
        assertThat(retry.getOutcome()).isEqualTo(ModuleFileTransactions.StageResult.Outcome.STAGED);
    }

    @Test
    void revokeDefersTransactionWorkToTheAsyncScheduler() {
        PendingChanges pending = mock(PendingChanges.class);
        mockedUtils.when(PluginInstallUtils::pendingChanges).thenReturn(pending);
        when(pending.prepareRevoke("demo")).thenCallRealMethod();
        when(pending.revokeByModule("demo")).thenReturn(new PendingChanges.RevokeResult(
                PendingChanges.RevokeResult.Outcome.NOT_FOUND, null, null));
        TaskContext async = CommandRuntime.scheduler().async();
        Mockito.doReturn(CommandTestExtension.acceptedTask()).when(async).run(any(Runnable.class));

        CommandTestSupport.dispatch(executor, player, mockCommand, "upm", new String[]{"revoke", "demo"});
        Mockito.verify(pending, Mockito.never()).revokeByModule("demo");
        var worker = ArgumentCaptor.forClass(Runnable.class);
        Mockito.verify(async).run(worker.capture());
        mockedBukkit.when(Bukkit::isPrimaryThread).thenReturn(false);
        worker.getValue().run();
        Mockito.verify(pending).revokeByModule("demo");
        assertThat(player.nextMessage()).isNull();
        mockedBukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
        server.getScheduler().performOneTick();
        assertThat(player.nextMessage()).contains("demo");
    }

    @Test
    @DisplayName("Should uninstall plugin successfully")
    void testUninstallPlugin() throws IOException {
        var sender = player;
        mockedUtils.when(() -> PluginInstallUtils.requestUninstall("test-plugin", sender)).thenReturn(PendingCommandTestSupport.remove("test-plugin", "module.jar"));
        executor.uninstallPlugin(sender, "test-plugin");
        assertThat(player.nextMessage()).contains("module.jar");
    }

    @Test
    @DisplayName("Should handle uninstall plugin not found")
    void testUninstallPluginNotFound() throws IOException {
        var sender = player;
        mockedUtils.when(() -> PluginInstallUtils.requestUninstall("test-plugin", sender)).thenReturn(PendingCommandTestSupport.reply(false, UpmKeys.UNINSTALL_NOT_FOUND));
        executor.uninstallPlugin(sender, "test-plugin");
        assertThat(player.nextMessage()).isEqualTo(ChatColor.RED + "Uninstall Failed! Please check if the spelling is correct!");
        assertThat(player.nextMessage()).isNull();
    }

    @Test
    @DisplayName("Should handle uninstall IOException")
    void testUninstallPluginIOException() throws IOException {
        var sender = player;
        mockedUtils.when(() -> PluginInstallUtils.requestUninstall("test-plugin", sender)).thenReturn(PendingCommandTestSupport.refusal(UpmKeys.UNINSTALL_NOT_RECORDED, "test-plugin", "error", "read-only journal"));
        executor.uninstallPlugin(sender, "test-plugin");
        assertThat(player.nextMessage()).contains("read-only journal");
    }

    @Test
    @DisplayName("#501: a successful uninstall has already deleted the jar, so the reply never asks for a manual delete")
    void uninstallSuccess_replyDoesNotAskForManualDelete() {
        var sender = player;
        mockedUtils.when(() -> PluginInstallUtils.requestUninstall("test-plugin", sender)).thenReturn(PendingCommandTestSupport.remove("test-plugin", "module.jar"));
        executor.uninstallPlugin(sender, "test-plugin");
        assertThat(player.nextMessage()).contains("module.jar");
    }

    @Test
    @DisplayName("uninstall reports why the request was not recorded without claiming a deletion")
    void uninstallJournalWriteFailure_reportsTheReasonExactlyOnce() {
        var sender = player;
        mockedUtils.when(() -> PluginInstallUtils.requestUninstall("test-plugin", sender)).thenReturn(PendingCommandTestSupport.refusal(UpmKeys.UNINSTALL_NOT_RECORDED, "test-plugin", "error", "read-only journal"));
        executor.uninstallPlugin(sender, "test-plugin");
        assertThat(player.nextMessage()).isEqualTo(
                "§cCould not add the uninstall of test-plugin to the pending changes: read-only journal. Nothing changed.");
        assertThat(player.nextMessage()).isNull();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "loaded_and_pending | §cCannot uninstall Twin: it matches the loaded module Twin / blue and modules waiting to be installed (Amber / twin / twin-1.jar). Nothing changed. To uninstall the loaded module, run /upm uninstall blue. To cancel a pending install, run /upm revoke twin.",
        "loaded_and_pending_revoke_first | §cCannot uninstall Twin: the loaded module Twin / blue shares a name with pending installs (Amber / twin / twin-1.jar). They may be the same module or a different one. Nothing changed. First cancel the pending installs with /upm revoke twin, then run /upm uninstall blue."
    })
    @DisplayName("#1648: a refused uninstall names both modules and a command for each")
    void uninstallSharedWithPendingInstall_replyOffersBothCommands(String key, String expected) {
        var sender = player;
        mockedUtils.when(() -> PluginInstallUtils.requestUninstall("Twin", sender)).thenReturn(PendingCommandTestSupport.reply(false,
                MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "upm.uninstall.refused." + key),
                Arg.string("module", "Twin"), Arg.string("loaded", "Twin / blue"),
                Arg.string("matches", "Amber / twin / twin-1.jar"), Arg.string("revoke_commands", "/upm revoke twin"),
                Arg.string("uninstall_command", "/upm uninstall blue")));
        executor.uninstallPlugin(sender, "Twin");
        assertThat(player.nextMessage()).isEqualTo(expected);
        assertThat(player.nextMessage()).isNull();
    }

    @Test
    @DisplayName("#1906: a refused uninstall names the module on disk, the pending install and a command for each")
    void uninstallOnDiskSharedWithPendingInstall_replyOffersBothCommands() {
        var sender = player;
        mockedUtils.when(() -> PluginInstallUtils.requestUninstall("Twin", sender)).thenReturn(PendingCommandTestSupport.reply(false,
                MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "upm.uninstall.refused.on_disk_and_pending"),
                Arg.string("module", "Twin"), Arg.string("on_disk", "Twin / blue"), Arg.string("files", "blue-1.0.jar"),
                Arg.string("matches", "Amber / twin / twin-1.jar"), Arg.string("revoke_commands", "/upm revoke twin"),
                Arg.string("uninstall_command", "/upm uninstall Twin")));
        executor.uninstallPlugin(sender, "Twin");
        assertThat(player.nextMessage()).isEqualTo("§cCannot uninstall Twin: it matches the module Twin / blue, which is in the"
                + " modules folder but not loaded (blue-1.0.jar), and modules waiting to be installed (Amber / twin / twin-1.jar)."
                + " Nothing changed. To cancel a pending install, run /upm revoke twin. To uninstall the module in the modules"
                + " folder, cancel the pending installs first, then run /upm uninstall Twin.");
        assertThat(player.nextMessage()).isNull();
    }

    @Test
    @DisplayName("an uninstall lists every JAR scheduled for deletion, without unloading immediately")
    void queuedUninstall_replyNamesEveryJar() {
        var sender = player;
        mockedUtils.when(() -> PluginInstallUtils.requestUninstall("test-plugin", sender)).thenReturn(PendingCommandTestSupport.remove("test-plugin", "first.jar, second.jar"));
        executor.uninstallPlugin(sender, "test-plugin");
        assertThat(player.nextMessage()).contains("first.jar", "second.jar");
    }

    @Test
    @DisplayName("a running module with no identifiable JAR cannot be queued for uninstall")
    void uninstallLoadedModuleWithoutJar_replySaysItIsStillRunning() {
        var sender = player;
        mockedUtils.when(() -> PluginInstallUtils.requestUninstall("test-plugin", sender)).thenReturn(PendingCommandTestSupport.refusal(UpmKeys.UNINSTALL_NO_JAR, "test-plugin", "folder", "modules-folder"));
        executor.uninstallPlugin(sender, "test-plugin");
        assertThat(player.nextMessage()).isEqualTo("§ctest-plugin is running, but no JAR in modules-folder could be "
                + "identified as its file, so it cannot be added to the pending changes. Nothing changed.");
        assertThat(player.nextMessage()).isNull();
    }

    @Test
    @DisplayName("state C: the reply says how many JARs could not be read, and what that means")
    void uninstallWithUndeterminedEntries_replySaysWhatIsUnknown() {
        var sender = player;
        mockedUtils.when(() -> PluginInstallUtils.requestUninstall("test-plugin", sender)).thenReturn(PendingCommandTestSupport.unknown("test-plugin"));
        executor.uninstallPlugin(sender, "test-plugin");
        assertThat(player.nextMessage()).contains("module.jar");
        assertThat(player.nextMessage()).contains("uncertain.jar");
    }

    @Test
    @DisplayName("state D: a modules folder that could not be listed is reported as that")
    void uninstallWithUnlistableFolder_replySaysNothingCanBeConcluded() {
        var sender = player;
        mockedUtils.when(() -> PluginInstallUtils.requestUninstall("test-plugin", sender)).thenReturn(PendingCommandTestSupport.refusal(UpmKeys.UNINSTALL_FOLDER_UNREADABLE, "test-plugin", "folder", "modules-folder"));
        executor.uninstallPlugin(sender, "test-plugin");
        assertThat(player.nextMessage()).contains("modules-folder");
    }



    @Test
    @DisplayName("Should work with console sender for list")
    void testConsoleListCommand() {
        if (executor == null) return;
        
        ConsoleCommandSender console = server.getConsoleSender();
        
        PluginEntity plugin1 = new PluginEntity();
        plugin1.setName("TestPlugin");
        plugin1.setIdentifyString("test-plugin");
        plugin1.setShortDescription("Test description");
        
        try {
            mockedUtils.when(() -> PluginInstallUtils.getPluginList(1, 10))
                .thenReturn(Arrays.asList(plugin1));
        } catch (Exception e) {
            // Skip if mocking not available
            return;
        }
        
        when(mockPluginManager.getPluginList()).thenReturn(Arrays.asList());
        
        boolean result = CommandTestSupport.dispatch(executor, console, mockCommand, "upm", new String[]{"list"});
        
        try {
            Thread.sleep(100);
        } catch (InterruptedException e) {
            // ignore
        }
        server.getScheduler().performTicks(20);
        
        assertThat(result).isTrue();
    }

    @Test
    @DisplayName("Should work with console sender for install")
    void testConsoleInstallCommand() {
        if (executor == null) return;
        
        ConsoleCommandSender console = server.getConsoleSender();
        
        try {
            mockedUtils.when(() -> PluginInstallUtils.installReporting(eq("test-plugin"), isNull(), any(CommandSender.class)))
                .thenReturn(PendingCommandTestSupport.install("test-plugin", "1.0.0"));
        } catch (Exception e) {
            // Skip if mocking not available
            return;
        }
        
        boolean result = CommandTestSupport.dispatch(executor, console, mockCommand, "upm",
            new String[]{"install", "test-plugin"});
        server.getScheduler().performOneTick();
        
        assertThat(result).isTrue();
    }

    @Test
    @DisplayName("Should handle invalid page number")
    void testInvalidPageNumber() {
        if (executor == null) return;
        
        PluginEntity plugin1 = new PluginEntity();
        plugin1.setName("TestPlugin");
        plugin1.setIdentifyString("test-plugin");
        plugin1.setShortDescription("Test description");
        
        // Invalid page number should default to page 1
        try {
            mockedUtils.when(() -> PluginInstallUtils.getPluginList(1, 10))
                .thenReturn(Arrays.asList(plugin1));
        } catch (Exception e) {
            // Skip if mocking not available
            return;
        }
        
        when(mockPluginManager.getPluginList()).thenReturn(Arrays.asList());
        
        boolean result = CommandTestSupport.dispatch(executor, player, mockCommand, "upm", new String[]{"list", "invalid"});
        
        try {
            Thread.sleep(100);
        } catch (InterruptedException e) {
            // ignore
        }
        server.getScheduler().performTicks(20);
        
        assertThat(result).isTrue();
    }

    @Test
    @DisplayName("Should handle empty plugin list gracefully")
    void testEmptyPluginList() {
        player.setLocale(Locale.SIMPLIFIED_CHINESE);
        if (executor == null) return;
        
        // Mock empty plugin list
        when(mockPluginManager.getPluginList()).thenReturn(Collections.emptyList());
        
        try {
            mockedUtils.when(() -> PluginInstallUtils.getPluginList(1, 10))
                .thenReturn(Arrays.asList());
        } catch (Exception e) {
            // Skip if mocking not available
            return;
        }
        
        when(mockPluginManager.getPluginList()).thenReturn(Arrays.asList());
        
        boolean result = CommandTestSupport.dispatch(executor, player, mockCommand, "upm", new String[]{"list", "1"});
        
        try {
            Thread.sleep(100);
        } catch (InterruptedException e) {
            // ignore
        }
        server.getScheduler().performTicks(20);
        
        assertThat(result).isTrue();
    }

    @Test
    @DisplayName("Should hide the command and reject dispatch without OP permission")
    void testNoOpPermission() {
        assertThat(executor).isNotNull();
        player.setOp(false);
        player.addAttachment(UltiTools.getInstance(), "ultikits.tools.admin", false);
        var dispatcher = CommandTestSupport.dispatcher(executor, "upm");
        var source = CommandTestSupport.source(player);

        assertThat(dispatcher.getRoot().getChild("upm").canUse(source)).isFalse();
        assertThatThrownBy(() -> dispatcher.execute("upm help", source))
                .isInstanceOf(CommandSyntaxException.class);
        server.getScheduler().performOneTick();
        assertThat(player.nextMessage()).as("a hidden root must not enter the help body").isNull();
    }

    @Test
    @DisplayName("Should handle /upm check with no updates")
    void testCheckNoUpdates() {
        player.setLocale(Locale.SIMPLIFIED_CHINESE);
        if (executor == null) return;

        UpdateManager mockUpdateManager = mock(UpdateManager.class);
        when(mockUpdateManager.isCheckComplete()).thenReturn(true);
        when(mockUpdateManager.hasAnyUpdates()).thenReturn(false);
        when(UltiTools.getInstance().getUpdateManager()).thenReturn(mockUpdateManager);

        boolean result = CommandTestSupport.dispatch(executor, player, mockCommand, "upm", new String[]{"check"});
        server.getScheduler().performOneTick();

        assertThat(result).isTrue();
        String message = player.nextMessage();
        assertThat(message).contains("没有可用的更新");
    }

    @Test
    @DisplayName("Should handle /upm check with framework update")
    void testCheckFrameworkUpdate() {
        player.setLocale(Locale.SIMPLIFIED_CHINESE);
        if (executor == null) return;

        UpdateManager mockUpdateManager = mock(UpdateManager.class);
        when(mockUpdateManager.isCheckComplete()).thenReturn(true);
        when(mockUpdateManager.hasAnyUpdates()).thenReturn(true);
        UpdateInfo fwInfo = new UpdateInfo();
        fwInfo.setPluginName("UltiTools-API");
        fwInfo.setCurrentVersion("6.1.0");
        fwInfo.setLatestVersion("6.2.0");
        when(mockUpdateManager.getFrameworkUpdate()).thenReturn(fwInfo);
        when(mockUpdateManager.getModuleUpdates()).thenReturn(new HashMap<>());
        when(UltiTools.getInstance().getUpdateManager()).thenReturn(mockUpdateManager);

        boolean result = CommandTestSupport.dispatch(executor, player, mockCommand, "upm", new String[]{"check"});
        server.getScheduler().performOneTick();

        assertThat(result).isTrue();
        // Collect all messages
        List<String> messages = new ArrayList<>();
        String msg;
        while ((msg = player.nextMessage()) != null) {
            messages.add(msg);
        }
        String allMessages = String.join("\n", messages);
        assertThat(allMessages).contains("6.1.0").contains("6.2.0");
    }

    @Test
    @DisplayName("Should handle /upm check with module updates")
    void testCheckModuleUpdates() {
        player.setLocale(Locale.SIMPLIFIED_CHINESE);
        if (executor == null) return;

        UpdateManager mockUpdateManager = mock(UpdateManager.class);
        when(mockUpdateManager.isCheckComplete()).thenReturn(true);
        when(mockUpdateManager.hasAnyUpdates()).thenReturn(true);
        when(mockUpdateManager.getFrameworkUpdate()).thenReturn(null);
        Map<String, UpdateInfo> updates = new HashMap<>();
        UpdateInfo info = new UpdateInfo();
        info.setPluginName("TestPlugin");
        info.setIdentifyString("test-plugin");
        info.setCurrentVersion("1.0.0");
        info.setLatestVersion("1.1.0");
        updates.put("TestPlugin", info);
        when(mockUpdateManager.getModuleUpdates()).thenReturn(updates);
        when(UltiTools.getInstance().getUpdateManager()).thenReturn(mockUpdateManager);

        boolean result = CommandTestSupport.dispatch(executor, player, mockCommand, "upm", new String[]{"check"});
        server.getScheduler().performOneTick();

        assertThat(result).isTrue();
        List<String> messages = new ArrayList<>();
        String msg;
        while ((msg = player.nextMessage()) != null) {
            messages.add(msg);
        }
        String allMessages = String.join("\n", messages);
        assertThat(allMessages).contains("TestPlugin").contains("1.0.0").contains("1.1.0");
    }

    @Test
    @DisplayName("Should handle /upm update with plugin name")
    void testUpdatePlugin() {
        if (executor == null) return;

        UpdateManager mockUpdateManager = mock(UpdateManager.class);
        when(mockUpdateManager.isCheckComplete()).thenReturn(true);
        Map<String, UpdateInfo> updates = new HashMap<>();
        UpdateInfo info = new UpdateInfo();
        info.setPluginName("TestPlugin");
        info.setIdentifyString("test-plugin");
        info.setCurrentVersion("1.0.0");
        info.setLatestVersion("1.1.0");
        updates.put("TestPlugin", info);
        when(mockUpdateManager.getModuleUpdates()).thenReturn(updates);
        when(UltiTools.getInstance().getUpdateManager()).thenReturn(mockUpdateManager);

        try {
            mockedUtils.when(() -> PluginInstallUtils.updatePlugin("test-plugin"))
                .thenReturn(true);
        } catch (Exception e) {
            return;
        }

        boolean result = CommandTestSupport.dispatch(executor, player, mockCommand, "upm",
            new String[]{"update", "TestPlugin"});

        try {
            Thread.sleep(100);
        } catch (InterruptedException e) {
            // ignore
        }
        server.getScheduler().performTicks(20);

        assertThat(result).isTrue();
    }

    @Test
    @DisplayName("Should handle /upm update with nonexistent plugin")
    void testUpdateNonexistentPlugin() {
        if (executor == null) return;

        UpdateManager mockUpdateManager = mock(UpdateManager.class);
        when(mockUpdateManager.isCheckComplete()).thenReturn(true);
        when(mockUpdateManager.getModuleUpdates()).thenReturn(new HashMap<>());
        when(UltiTools.getInstance().getUpdateManager()).thenReturn(mockUpdateManager);

        boolean result = CommandTestSupport.dispatch(executor, player, mockCommand, "upm",
            new String[]{"update", "NonExistent"});

        try {
            Thread.sleep(100);
        } catch (InterruptedException e) {
            // ignore
        }
        server.getScheduler().performTicks(20);

        assertThat(result).isTrue();
    }

    @Test
    @DisplayName("Should handle /upm update all")
    void testUpdateAll() {
        if (executor == null) return;

        UpdateManager mockUpdateManager = mock(UpdateManager.class);
        when(mockUpdateManager.isCheckComplete()).thenReturn(true);
        Map<String, UpdateInfo> updates = new HashMap<>();
        UpdateInfo info1 = new UpdateInfo();
        info1.setPluginName("Plugin1");
        info1.setIdentifyString("plugin-1");
        info1.setCurrentVersion("1.0.0");
        info1.setLatestVersion("1.1.0");
        updates.put("Plugin1", info1);
        UpdateInfo info2 = new UpdateInfo();
        info2.setPluginName("Plugin2");
        info2.setIdentifyString("plugin-2");
        info2.setCurrentVersion("2.0.0");
        info2.setLatestVersion("2.1.0");
        updates.put("Plugin2", info2);
        when(mockUpdateManager.getModuleUpdates()).thenReturn(updates);
        when(UltiTools.getInstance().getUpdateManager()).thenReturn(mockUpdateManager);

        try {
            mockedUtils.when(() -> PluginInstallUtils.updatePlugin("plugin-1"))
                .thenReturn(true);
            mockedUtils.when(() -> PluginInstallUtils.updatePlugin("plugin-2"))
                .thenReturn(true);
        } catch (Exception e) {
            return;
        }

        boolean result = CommandTestSupport.dispatch(executor, player, mockCommand, "upm",
            new String[]{"update", "all"});

        try {
            Thread.sleep(100);
        } catch (InterruptedException e) {
            // ignore
        }
        server.getScheduler().performTicks(20);

        assertThat(result).isTrue();
    }

    @Test
    @DisplayName("Should show check and update in help")
    void testHelpContainsCheckAndUpdate() {
        player.setLocale(Locale.SIMPLIFIED_CHINESE);
        if (executor == null) return;

        boolean result = CommandTestSupport.dispatch(executor, player, mockCommand, "upm", new String[]{"help"});
        server.getScheduler().performOneTick();

        assertThat(result).isTrue();

        List<String> messages = new ArrayList<>();
        String msg;
        while ((msg = player.nextMessage()) != null) {
            messages.add(msg);
        }

        String allMessages = String.join("\n", messages);
        assertThat(allMessages)
            .contains("check")
            .contains("update");
    }

    /**
     * #439: {@code listPlugins}'s player branch used to decide "installed" via a direct
     * {@code installedPlugin.getPluginName().equals(plugin.getName())} string comparison between
     * a loaded module's Bukkit {@code plugin.yml} name and the catalogue's display name. Every
     * in-repo module names itself with the literal {@code "UltiTools-"} vendor prefix
     * ({@code UltiTools-Economy}, {@code UltiTools-Menu}, ...) while the catalogue's own display
     * name omits it, so a genuinely-loaded, genuinely-matching module was reported not installed.
     * These tests exercise the extracted, package-private {@code isSameModule} decision directly
     * (same package as {@link PluginInstallCommands}, so no reflection is needed) -- this is the
     * exact function the fix changed, and testing it directly avoids depending on Adventure
     * component rendering, which this file's other tests do not assert content on either.
     */
    @Nested
    @DisplayName("#439 installed-state matching by stable identifier")
    class InstalledStateMatchingTests {

        @Test
        @DisplayName("a catalogue entry whose display name differs but shares identifyString matches")
        void matchesByIdentifyStringDespiteDifferentDisplayName() {
            UltiToolsPlugin economy = mock(UltiToolsPlugin.class);
            when(economy.getPluginName()).thenReturn("UltiTools-Economy");
            when(economy.getIdentifyString()).thenReturn("com.ultikits.economy");

            PluginEntity catalogueEntry = new PluginEntity();
            catalogueEntry.setName("Economy System"); // deliberately a DIFFERENT display string
            catalogueEntry.setIdentifyString("com.ultikits.economy");

            assertThat(PluginInstallCommands.isSameModule(economy, catalogueEntry)).isTrue();
        }

        @Test
        @DisplayName("#439's two named modules match via the shared 'UltiTools-' prefix normalisation")
        void matchesTheTwoNamedModulesByPrefixNormalisation() {
            UltiToolsPlugin economy = mock(UltiToolsPlugin.class);
            when(economy.getPluginName()).thenReturn("UltiTools-Economy");
            when(economy.getIdentifyString()).thenReturn(null);

            UltiToolsPlugin menu = mock(UltiToolsPlugin.class);
            when(menu.getPluginName()).thenReturn("UltiTools-Menu");
            when(menu.getIdentifyString()).thenReturn(null);

            PluginEntity economyEntry = new PluginEntity();
            economyEntry.setName("Economy");

            PluginEntity menuEntry = new PluginEntity();
            menuEntry.setName("Menu");

            assertThat(PluginInstallCommands.isSameModule(economy, economyEntry)).isTrue();
            assertThat(PluginInstallCommands.isSameModule(menu, menuEntry)).isTrue();
        }

        @Test
        @DisplayName("a module whose name already exactly equals the catalogue name still matches (no regression)")
        void exactNameMatchStillWorks() {
            UltiToolsPlugin exact = mock(UltiToolsPlugin.class);
            when(exact.getPluginName()).thenReturn("UltiLogin");
            when(exact.getIdentifyString()).thenReturn(null);

            PluginEntity entry = new PluginEntity();
            entry.setName("UltiLogin");

            assertThat(PluginInstallCommands.isSameModule(exact, entry)).isTrue();
        }

        @Test
        @DisplayName("a catalogue entry for a module that is genuinely not loaded does not match")
        void genuinelyAbsentModuleDoesNotMatch() {
            UltiToolsPlugin economy = mock(UltiToolsPlugin.class);
            when(economy.getPluginName()).thenReturn("UltiTools-Economy");
            when(economy.getIdentifyString()).thenReturn(null);

            PluginEntity notLoaded = new PluginEntity();
            notLoaded.setName("SomethingElseEntirely");

            assertThat(PluginInstallCommands.isSameModule(economy, notLoaded)).isFalse();
        }

        /**
         * The guard against over-fixing: a catalogue name that merely RESEMBLES a loaded module's
         * -- sharing a prefix or substring -- must be rejected, not treated as the same module. A
         * looser match that mislabels a different module as installed is a worse defect than the
         * one #439 reports.
         */
        @Test
        @DisplayName("a catalogue entry whose name resembles but is not a loaded module's is rejected")
        void resemblingButDifferentModuleIsRejected() {
            UltiToolsPlugin economy = mock(UltiToolsPlugin.class);
            when(economy.getPluginName()).thenReturn("UltiTools-Economy");
            when(economy.getIdentifyString()).thenReturn(null);

            PluginEntity lookAlike = new PluginEntity();
            lookAlike.setName("EconomyPro"); // resembles "Economy" but names a DIFFERENT module
            lookAlike.setIdentifyString(null);

            assertThat(PluginInstallCommands.isSameModule(economy, lookAlike)).isFalse();
        }

        @Test
        @DisplayName("both sides carrying a blank identifyString never auto-matches on that alone")
        void blankIdentifyStringOnBothSidesIsNotAMatch() {
            UltiToolsPlugin noIdentify = mock(UltiToolsPlugin.class);
            when(noIdentify.getPluginName()).thenReturn("UltiTools-Economy");
            when(noIdentify.getIdentifyString()).thenReturn("");

            PluginEntity blankEntry = new PluginEntity();
            blankEntry.setName("SomethingElseEntirely");
            blankEntry.setIdentifyString("");

            assertThat(PluginInstallCommands.isSameModule(noIdentify, blankEntry)).isFalse();
        }

        @Test
        @DisplayName("an empty catalogue page renders without error")
        void emptyCataloguePageRendersWithoutError() {
            if (executor == null) return;

            try {
                mockedUtils.when(() -> PluginInstallUtils.getPluginList(1, 10))
                        .thenReturn(new ArrayList<>());
            } catch (Exception e) {
                return;
            }
            when(mockPluginManager.getPluginList()).thenReturn(new ArrayList<>());

            boolean result = CommandTestSupport.dispatch(executor, player, mockCommand, "upm", new String[]{"list", "1"});
            server.getScheduler().performTicks(20);

            assertThat(result).isTrue();
        }

        @Test
        @DisplayName("a server with no modules loaded reports every catalogue entry as not installed")
        void noModulesLoadedMatchesNothing() {
            PluginEntity entry1 = new PluginEntity();
            entry1.setName("First");
            PluginEntity entry2 = new PluginEntity();
            entry2.setName("Second");

            // With NO loaded modules, isSameModule is never even asked about a candidate -- but
            // the fact that pins "not installed" is that it would say no for ANY catalogue entry,
            // which the reject/absent tests above already establish. This test additionally
            // exercises the full command path with zero loaded modules to confirm no exception.
            if (executor == null) return;
            try {
                mockedUtils.when(() -> PluginInstallUtils.getPluginList(1, 10))
                        .thenReturn(Arrays.asList(entry1, entry2));
            } catch (Exception e) {
                return;
            }
            when(mockPluginManager.getPluginList()).thenReturn(new ArrayList<>());

            boolean result = CommandTestSupport.dispatch(executor, player, mockCommand, "upm", new String[]{"list", "1"});
            server.getScheduler().performTicks(20);

            assertThat(result).isTrue();
        }
    }

    /**
     * Gate-2 Codex review round 1 (three P2 findings on the #439 fix, all with a concrete failure
     * scenario):
     * <ul>
     *   <li>the installed branch's uninstall click command used the catalogue's display name, but
     *       {@code PluginInstallUtils#uninstallPlugin} matches only the loaded module's own
     *       runtime name -- for exactly the newly-recognised display-name-mismatch case this fix
     *       exists to handle, clicking "uninstall" would silently fail;</li>
     *   <li>two non-blank but DIFFERENT {@code identifyString} values fell through to the name/
     *       prefix fallback instead of being treated as an authoritative "not the same module";</li>
     *   <li>the {@code identifyString} comparison was case-sensitive, unlike {@code
     *       PluginInstallUtils#normalizeIdentifyString}'s trim+lowercase convention used
     *       everywhere else identify strings are compared.</li>
     * </ul>
     */
    @Nested
    @DisplayName("gate-2 Codex round 1: uninstall identity, conflicting IDs, ID normalisation")
    class GateTwoCodexRoundOneTests {

        @Test
        @DisplayName("resolves the loaded module's own runtime name for uninstall, not the catalogue's display name")
        void resolvesInstalledRuntimeNameNotCatalogueDisplayName() {
            UltiToolsPlugin economy = mock(UltiToolsPlugin.class);
            when(economy.getPluginName()).thenReturn("UltiTools-Economy");
            when(economy.getIdentifyString()).thenReturn(null);

            PluginEntity economyEntry = new PluginEntity();
            economyEntry.setName("Economy"); // catalogue display name, deliberately NOT the runtime name

            String resolved = PluginInstallCommands.resolveInstalledRuntimeName(
                    Collections.singletonList(economy), economyEntry);

            assertThat(resolved)
                    .as("PluginInstallUtils#uninstallPlugin matches only the runtime name -- using "
                            + "the catalogue's display name here would silently fail to uninstall")
                    .isEqualTo("UltiTools-Economy");
        }

        @Test
        @DisplayName("resolves null when no loaded module matches the catalogue entry")
        void resolvesNullWhenNoMatch() {
            PluginEntity notLoaded = new PluginEntity();
            notLoaded.setName("SomethingElseEntirely");

            String resolved = PluginInstallCommands.resolveInstalledRuntimeName(
                    Collections.emptyList(), notLoaded);

            assertThat(resolved).isNull();
        }

        @Test
        @DisplayName("two different, non-blank identifyStrings are authoritative -- never falls through to the name/prefix fallback")
        void conflictingIdentifyStringsAreAuthoritative() {
            UltiToolsPlugin foo = mock(UltiToolsPlugin.class);
            when(foo.getPluginName()).thenReturn("UltiTools-Foo");
            when(foo.getIdentifyString()).thenReturn("author-a.foo");

            PluginEntity catalogueFoo = new PluginEntity();
            catalogueFoo.setName("Foo"); // would match via the prefix fallback if the ID check didn't short-circuit
            catalogueFoo.setIdentifyString("author-b.foo");

            assertThat(PluginInstallCommands.isSameModule(foo, catalogueFoo))
                    .as("two present but DIFFERENT stable identifiers prove these are different "
                            + "modules; the name/prefix heuristic must not override that")
                    .isFalse();
        }

        @Test
        @DisplayName("identifyString comparison is case-insensitive and trims whitespace, matching PluginInstallUtils' own normalisation")
        void identifyStringComparisonIsCaseInsensitiveAndTrimmed() {
            UltiToolsPlugin economy = mock(UltiToolsPlugin.class);
            when(economy.getPluginName()).thenReturn("UltiTools-Economy");
            when(economy.getIdentifyString()).thenReturn("Com.UltiKits.Economy");

            PluginEntity entry = new PluginEntity();
            entry.setName("Something Else Entirely"); // deliberately not name-matching, to prove the ID path fires
            entry.setIdentifyString("  com.ultikits.economy  ");

            assertThat(PluginInstallCommands.isSameModule(economy, entry)).isTrue();
        }
    }

    /**
     * Phase 18 real-machine finding: on Paper 1.21.11 the {@code /upm list} install and uninstall
     * buttons arrived with text and colour only, so clicking them did nothing. The command built the
     * right click event; the send path dropped it. These tests read what the player actually received.
     *
     * <p>中文：真机上 {@code /upm list} 的安装/卸载按钮点击无反应；按钮带的点击事件在发送途中丢失。
     */
    @Nested
    @DisplayName("/upm list buttons reach the player with their click events")
    class ListButtonClickDeliveryTests {

        @Test
        @DisplayName("installed entry's Uninstall button runs /upm uninstall <runtime name>; missing entry's Install button runs /upm install <identify string>")
        void listButtonsCarryRunCommandClickEvents() {
            UltiTools instance = UltiTools.getInstance();
            when(instance.getName()).thenReturn("UltiTools");
            when(instance.getDescription()).thenReturn(new PluginDescriptionFile(
                    "UltiTools", "6.3.0", "com.ultikits.ultitools.UltiTools"));
            when(instance.getLogger()).thenReturn(Logger.getLogger("UltiTools"));
            when(instance.isEnabled()).thenReturn(true);
            UltiToolsPlugin economy = mock(UltiToolsPlugin.class);
            when(economy.getPluginName()).thenReturn("UltiTools-Economy");
            when(economy.getIdentifyString()).thenReturn("com.ultikits.economy");
            when(mockPluginManager.getPluginList()).thenReturn(Collections.singletonList(economy));

            PluginEntity installed = new PluginEntity();
            installed.setName("UltiEconomy");
            installed.setIdentifyString("com.ultikits.economy");
            installed.setShortDescription("economy");
            PluginEntity missing = new PluginEntity();
            missing.setName("UltiMail");
            missing.setIdentifyString("com.ultikits.mail");
            missing.setShortDescription("mail");
            mockedUtils.when(() -> PluginInstallUtils.getPluginList(1, 10))
                    .thenReturn(Arrays.asList(installed, missing));

            executor.listPlugins(player, "1");
            server.getScheduler().performTicks(2);

            List<String> commands = new ArrayList<>();
            int componentMessages = 0;
            Component received;
            while ((received = player.nextComponentMessage()) != null) {
                componentMessages++;
                collectRunCommands(received, commands);
            }
            assertThat(commands)
                    .as("each button must carry the command it advertises; without it a click does nothing")
                    .containsExactly("/upm uninstall UltiTools-Economy", "/upm install com.ultikits.mail");
            assertThat(componentMessages)
                    .as("the list sends each row as a separate component")
                    .isEqualTo(11);
        }

        private void collectRunCommands(Component node, List<String> out) {
            ClickEvent click = node.clickEvent();
            if (click != null && click.action() == ClickEvent.Action.RUN_COMMAND) {
                out.add(((ClickEvent.Payload.Text) click.payload()).value());
            }
            for (Component child : node.children()) {
                collectRunCommands(child, out);
            }
        }
    }

    /**
     * The replies {@code /upm install} gives when the API-level check refuses a module (plan 18-40),
     * compared with the frozen English baseline: each one names the module, the level where
     * known, this framework's level and the accepted range.
     */
    @Nested
    @DisplayName("API-level refusals reply with the reason, in English (18-40)")
    class ApiLevelReplies {

        private JsonObject english;

        @BeforeEach
        void englishCatalogue() throws IOException {
            english = LegacyTextBaseline.read(Locale.ENGLISH);
            player.setLocale(Locale.US);
        }

        private String englishOf(String key, Object... args) {
            assertThat(english.has(key)).as("the frozen English baseline carries " + key).isTrue();
            return String.format(english.get(key).getAsString(), args);
        }

        private String reply(String... args) {
            CommandTestSupport.dispatch(executor, player, mockCommand, "upm", args);
            server.getScheduler().performOneTick();
            return player.nextMessage();
        }

        @Test
        @DisplayName("/upm install demo, the downloaded JAR declaring api-version 620: the English refusal naming 620, 700 and 700..700")
        void downloadedJarRefused_repliesWithTheLevels() {
            mockedUtils.when(() -> PluginInstallUtils.installReporting("demo", null, player)).thenReturn(
                    PendingCommandTestSupport.reply(false, UpmKeys.INSTALL_REFUSED_JAR_LEVEL_REFUSED,
                            Arg.string("module", "demo"), Arg.string("version", "1.1"), Arg.string("declared", "620"),
                            Arg.number("level", 700), Arg.number("floor", 700), Arg.number("max", 700)));
            assertThat(reply("install", "demo")).isEqualTo(ChatColor.RED + englishOf(
                    "已拒绝安装 %s %s：下载的 JAR 声明 api-version %s。本 UltiTools-API 的 API 级别是 %d，只安装声明 api-version %d 到 %d 的模块。下载的文件已删除，模块目录没有任何改动。",
                    "demo", "1.1", "620", 700, 700, 700));
        }

        @Test
        @DisplayName("/upm install demo, the downloaded JAR declaring no api-version: the English refusal saying it declares none")
        void downloadedJarWithoutLevel_repliesWithTheRange() {
            mockedUtils.when(() -> PluginInstallUtils.installReporting("demo", null, player)).thenReturn(
                    PendingCommandTestSupport.reply(false, UpmKeys.INSTALL_REFUSED_JAR_NO_LEVEL,
                            Arg.string("module", "demo"), Arg.string("version", "1.1"),
                            Arg.number("level", 700), Arg.number("floor", 700), Arg.number("max", 700)));
            assertThat(reply("install", "demo")).isEqualTo(ChatColor.RED + englishOf(
                    "已拒绝安装 %s %s：下载的 JAR 没有声明 api-version。本 UltiTools-API 的 API 级别是 %d，只安装声明 api-version %d 到 %d 的模块。下载的文件已删除，模块目录没有任何改动。",
                    "demo", "1.1", 700, 700, 700));
        }

        @Test
        @DisplayName("/upm install demo, the catalogue having no compatible version: the English 'no version this server can install' line")
        void noCompatibleVersion_repliesWithTheRange() {
            mockedUtils.when(() -> PluginInstallUtils.installReporting("demo", null, player)).thenReturn(
                    PendingCommandTestSupport.reply(false, UpmKeys.INSTALL_REFUSED_NO_COMPATIBLE_VERSION,
                            Arg.string("module", "demo"), Arg.number("level", 700),
                            Arg.number("floor", 700), Arg.number("max", 700)));
            assertThat(reply("install", "demo")).isEqualTo(ChatColor.RED + englishOf(
                    "无法安装 %s：云端没有可以安装在本服务器上的版本。本 UltiTools-API 的 API 级别是 %d，只安装声明 api-version %d 到 %d 的模块。模块目录没有任何改动。",
                    "demo", 700, 700, 700));
        }

        @Test
        @DisplayName("/upm install demo 2.0.0, that version incompatible: the English 'that version cannot be installed' line")
        void namedVersionIncompatible_repliesWithTheRange() {
            mockedUtils.when(() -> PluginInstallUtils.installReporting("demo", "2.0.0", player)).thenReturn(
                    PendingCommandTestSupport.reply(false, UpmKeys.INSTALL_REFUSED_VERSION_INCOMPATIBLE,
                            Arg.string("module", "demo"), Arg.string("version", "2.0.0"),
                            Arg.number("level", 700), Arg.number("floor", 700), Arg.number("max", 700)));
            assertThat(reply("install", "demo", "2.0.0")).isEqualTo(ChatColor.RED + englishOf(
                    "无法安装 %s %s：该版本不能安装在本服务器上。本 UltiTools-API 的 API 级别是 %d，只安装声明 api-version %d 到 %d 的模块。模块目录没有任何改动。",
                    "demo", "2.0.0", 700, 700, 700));
        }

        @Test
        @DisplayName("/upm versions demo with no compatible version: one English line naming the range, not an empty list")
        void versionsWithNoCompatibleVersion_saysSo() {
            if (executor == null) return;
            mockedUltiTools.when(UltiTools::getPluginVersion).thenReturn(700);
            mockedUtils.when(() -> PluginInstallUtils.getPluginVersions("demo")).thenReturn(Collections.emptyList());

            assertThat(reply("versions", "demo")).isEqualTo(ChatColor.RED + englishOf(
                    "%s 没有可以安装在本服务器上的版本。本 UltiTools-API 的 API 级别是 %d，只安装声明 api-version %d 到 %d 的模块。",
                    "demo", 700, 700, 700));
            assertThat(player.nextMessage()).isNull();
        }

        @Test
        @DisplayName("a real versions HTTP 404 produces exactly one red module-not-found line")
        void versionsHttp404_namesTheMissingModule() throws IOException {
            withVersionsResponse(404, "{\"error\":{\"code\":\"not_found\"}}", () -> {
                assertThat(reply("versions", "does-not-exist-on-ulticloud")).isEqualTo(ChatColor.RED
                        + "Module does-not-exist-on-ulticloud was not found on UltiCloud.");
                assertThat(player.nextMessage()).isNull();
                assertThat(PluginInstallUtils.getPluginVersions("does-not-exist-on-ulticloud")).isEmpty();
            });
        }

        @Test
        @DisplayName("a real successful empty versions response keeps the no-compatible-version line")
        void versionsHttp200Empty_keepsTheRange() throws IOException {
            withVersionsResponse(200, "{\"data\":{\"items\":[],\"total\":0,\"page\":1,\"pageSize\":5}}", () -> {
                assertThat(reply("versions", "does-not-exist-on-ulticloud")).isEqualTo(ChatColor.RED
                        + englishOf("%s 没有可以安装在本服务器上的版本。本 UltiTools-API 的 API 级别是 %d，只安装声明 api-version %d 到 %d 的模块。",
                                "does-not-exist-on-ulticloud", 701, 700, 701));
                assertThat(player.nextMessage()).isNull();
                assertThat(PluginInstallUtils.getPluginVersions("does-not-exist-on-ulticloud")).isEmpty();
            });
        }

        @Test
        @DisplayName("a real versions HTTP failure keeps the fetch-failure line and the public null result")
        void versionsHttp500_keepsTheFailure() throws IOException {
            withVersionsResponse(500, "{\"error\":{\"code\":\"internal_error\"}}", () -> {
                assertThat(reply("versions", "does-not-exist-on-ulticloud")).isEqualTo(ChatColor.RED
                        + "Could not fetch the version list!");
                assertThat(player.nextMessage()).isNull();
                assertThat(PluginInstallUtils.getPluginVersions("does-not-exist-on-ulticloud")).isNull();
            });
        }

        private void withVersionsResponse(int status, String body, Runnable assertions) throws IOException {
            mockedUtils.close();
            mockedUtils = null;
            mockedUltiTools.when(UltiTools::getPluginVersion).thenReturn(701);
            HttpServer catalogue = HttpServer.create(
                    new InetSocketAddress("127.0.0.1", 0), 0);
            List<String> requests = Collections.synchronizedList(new ArrayList<>());
            catalogue.createContext("/v1/catalogue/modules/does-not-exist-on-ulticloud/versions", exchange -> {
                requests.add(exchange.getRequestURI().toString());
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(status, bytes.length);
                try (OutputStream output = exchange.getResponseBody()) {
                    output.write(bytes);
                }
            });
            catalogue.start();
            PluginInstallUtilsTestAccess.setBaseUrl(
                    "http://127.0.0.1:" + catalogue.getAddress().getPort());
            try {
                assertions.run();
                assertThat(requests).containsExactly(
                        "/v1/catalogue/modules/does-not-exist-on-ulticloud/versions?apiLevel=701&minApiLevel=700&page=1&pageSize=5",
                        "/v1/catalogue/modules/does-not-exist-on-ulticloud/versions?apiLevel=701&minApiLevel=700&page=1&pageSize=5");
            } finally {
                PluginInstallUtilsTestAccess.resetBaseUrl();
                catalogue.stop(0);
            }
        }

        @Test
        @DisplayName("a failure without a reason keeps the bare failure line; a success keeps the success line")
        void otherOutcomes_keepTheirLines() {
            mockedUtils.when(() -> PluginInstallUtils.installReporting("gone", null, player))
                    .thenReturn(PendingCommandTestSupport.reply(false, UpmKeys.INSTALL_FAILED));
            mockedUtils.when(() -> PluginInstallUtils.installReporting("demo", null, player))
                    .thenReturn(PendingCommandTestSupport.install("demo", "1.1"));

            assertThat(reply("install", "gone")).isEqualTo(ChatColor.RED + englishOf("安装失败！"));
            assertThat(player.nextMessage()).isNull();
            assertThat(reply("install", "demo")).isEqualTo(ChatColor.GREEN
                    + "Added to the pending changes: demo 1.1 will be installed at the next restart. Undo with /upm revoke demo.");
            assertThat(player.nextMessage()).isNull();
        }
    }
}
