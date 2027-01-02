package com.ultikits.ultitools.commands;

import com.ultikits.ultitools.abstracts.command.CommandMessageTestSupport;
import com.ultikits.ultitools.abstracts.command.CommandTestExtension;
import org.junit.jupiter.api.extension.ExtendWith;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import net.kyori.adventure.text.Component;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.concurrent.TimeUnit;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.ultikits.ultitools.command.engine.CommandTestSupport;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.ReloadReport;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.exceptions.CommandException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.manager.PluginManager;
import com.ultikits.ultitools.manager.StartProblem;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.utils.ModuleFileTransactions;
import com.ultikits.ultitools.utils.PendingChanges;
import com.ultikits.ultitools.utils.TestHelper;

import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.command.MessageTarget;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

@Timeout(value = 30, unit = TimeUnit.SECONDS)
@ExtendWith(CommandTestExtension.class)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class UltiToolsCommandsTest {

    private ServerMock server;
    private PlayerMock player;
    private Command mockCommand;
    private UltiToolsCommands executor;
    private PluginManager mockPluginManager;

    @BeforeEach
    void setUp() {
        com.ultikits.ultitools.utils.MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock();
        MockBukkit.createMockPlugin();
        
        player = server.addPlayer("testplayer");
        player.setLocale(Locale.SIMPLIFIED_CHINESE);
        player.setOp(true);
        
        mockCommand = mock(Command.class);
        when(mockCommand.getName()).thenReturn("ul");
        
        mockPluginManager = mock(PluginManager.class);
        TestHelper.mockUltiToolsInstance(ultiTools -> {
            when(ultiTools.getPluginManager()).thenReturn(mockPluginManager);
        });
        
        executor = new UltiToolsCommands();
    }

    @AfterEach
    void tearDown() {
        com.ultikits.ultitools.utils.MockBukkitHelper.safeUnmock();
    }

    @Test
    @DisplayName("Should show help message")
    void testHelp() {
        boolean result = CommandTestSupport.dispatch(executor, player, mockCommand, "ul", new String[]{"help"});
        server.getScheduler().performOneTick();
        
        assertThat(result).isTrue();
        String message = player.nextMessage();
        assertThat(message).contains("UltiTools");
        assertThat(message).contains("reload");
    }

    @Test
    @DisplayName("A module from the plugins folder keeps its one line, which names the file")
    void listMarksAModuleFromThePluginsFolder() {
        UltiToolsPlugin shop = mock(UltiToolsPlugin.class);
        when(shop.getPluginName()).thenReturn("Shop");
        when(shop.getVersion()).thenReturn("1.0.0");
        when(mockPluginManager.getPluginList()).thenReturn(List.of(shop));
        when(mockPluginManager.pluginsFolderJar(shop)).thenReturn(new java.io.File("plugins/Shop-1.0.0.jar"));

        CommandTestSupport.dispatch(executor, player, mockCommand, "ul", new String[]{"list"});
        server.getScheduler().performOneTick();

        assertThat(player.nextMessage()).startsWith("Shop 1.0.0").contains("Shop-1.0.0.jar");
        assertThat(player.nextMessage()).isNull();
    }

    @Test
    @DisplayName("What a running module misses on this server follows its line, indented")
    void listRepeatsWhatTheServerDoesNotHave() {
        UltiToolsPlugin shop = mock(UltiToolsPlugin.class);
        when(shop.getPluginName()).thenReturn("Shop");
        when(shop.getVersion()).thenReturn("1.0.0");
        when(mockPluginManager.getPluginList()).thenReturn(List.of(shop));
        when(mockPluginManager.missingOnServer(shop)).thenReturn(Text.plain("Module 'Shop' uses Note.isLater"));

        CommandTestSupport.dispatch(executor, player, mockCommand, "ul", new String[]{"list"});
        server.getScheduler().performOneTick();

        assertThat(player.nextMessage()).isEqualTo("Shop 1.0.0");
        assertThat(player.nextMessage()).isEqualTo("    Module 'Shop' uses Note.isLater");
        assertThat(player.nextMessage()).isNull();
    }

    @Test
    @DisplayName("A problem with an advice of its own shows that one")
    void listShowsTheAdviceOfTheProblem() {
        StartProblem problem = problem("Arena", "1.0", "arena.jar", StartProblem.Kind.JAVA, "[ULTI-6012] boom");
        when(problem.getAdvice()).thenReturn(Text.plain("It needs Java 25."));
        when(mockPluginManager.getStartProblems()).thenReturn(List.of(problem));

        CommandTestSupport.dispatch(executor, player, mockCommand, "ul", new String[]{"list"});
        server.getScheduler().performOneTick();

        List<String> lines = new java.util.ArrayList<>();
        for (String line = player.nextMessage(); line != null; line = player.nextMessage()) {
            lines.add(line);
        }
        assertThat(lines).last().isEqualTo("    怎么修：It needs Java 25.");
    }

    @Test
    @DisplayName("Should list all plugins")
    void testListPlugins() {
        UltiToolsPlugin plugin1 = mock(UltiToolsPlugin.class);
        when(plugin1.getPluginName()).thenReturn("TestPlugin1");
        when(plugin1.getVersion()).thenReturn("1.0.0");
        
        UltiToolsPlugin plugin2 = mock(UltiToolsPlugin.class);
        when(plugin2.getPluginName()).thenReturn("TestPlugin2");
        when(plugin2.getVersion()).thenReturn("2.0.0");
        
        List<UltiToolsPlugin> plugins = Arrays.asList(plugin1, plugin2);
        when(mockPluginManager.getPluginList()).thenReturn(plugins);
        
        boolean result = CommandTestSupport.dispatch(executor, player, mockCommand, "ul", new String[]{"list"});
        server.getScheduler().performOneTick();
        
        assertThat(result).isTrue();
        String message1 = player.nextMessage();
        String message2 = player.nextMessage();
        
        assertThat(message1).contains("TestPlugin1").contains("1.0.0");
        assertThat(message2).contains("TestPlugin2").contains("2.0.0");
    }

    @Test
    @DisplayName("Should list empty plugin list")
    void testListEmptyPlugins() {
        when(mockPluginManager.getPluginList()).thenReturn(Arrays.asList());
        
        boolean result = CommandTestSupport.dispatch(executor, player, mockCommand, "ul", new String[]{"list"});
        server.getScheduler().performOneTick();
        
        assertThat(result).isTrue();
        // No exception should be thrown
    }

    @Test
    void listIsUnchangedWhenEverythingStarted() {
        var started = List.of(loaded("Shop", "2.1.0"), loaded("Arena", "1.3.0"));
        when(mockPluginManager.getPluginList()).thenReturn(started);

        assertThat(list(player)).containsExactly("Shop 2.1.0", "Arena 1.3.0");
        assertThat(list(server.getConsoleSender())).containsExactly("Shop 2.1.0", "Arena 1.3.0");
    }

    @Test
    void listShowsWhatDidNotStartWithReasonAndFixInTheReadersLanguage() {
        var external = MockBukkit.createMockPlugin("MyTowns", "4.2");
        var started = List.of(loaded("Shop", "2.1.0"));
        when(mockPluginManager.getPluginList()).thenReturn(started);
        List<StartProblem> problems = List.of(
                problem("HomeWarp", "1.4", "homewarp-1.4.jar", StartProblem.Kind.CONFIG, "[ULTI-5004] 'maxHomes' is <red>99"),
                problem("broken.jar", null, "broken.jar", StartProblem.Kind.FILE, "[ULTI-6005] failed validation"),
                problem("MyMarket", "1.1", null, StartProblem.Kind.ERROR, "[ULTI-6001] boom"));
        when(problems.getLast().isExternal()).thenReturn(true);
        when(mockPluginManager.getStartProblems()).thenReturn(problems);
        var transactions = mock(ModuleFileTransactions.class);
        when(transactions.startOutcomes()).thenReturn(List.of(
                outcome("Shop", ModuleFileTransactions.StartOutcome.Result.APPLIED),
                outcome("Kits", ModuleFileTransactions.StartOutcome.Result.ROLLED_BACK)));
        when(UltiTools.getInstance().getModuleFileTransactions()).thenReturn(transactions);

        try (var api = mockStatic(UltiToolsAPI.class)) {
            api.when(() -> UltiToolsAPI.isConnected(external)).thenReturn(true);

            assertThat(list(player)).containsExactly("Shop 2.1.0", "MyTowns 4.2（已连接的外部插件）",
                    "没有起来的（3）：",
                    "  HomeWarp 1.4（homewarp-1.4.jar）",
                    "    原因：[ULTI-5004] 'maxHomes' is <red>99",
                    "    怎么修：按原因里写的文件和设置改好配置，再重启服务器。",
                    "  broken.jar",
                    "    原因：[ULTI-6005] failed validation",
                    "    怎么修：这个文件坏了或不是模块。重新下载，替换后重启服务器。",
                    "  MyMarket 1.1（外部插件，没连上 UltiTools）",
                    "    原因：[ULTI-6001] boom",
                    "    怎么修：原因里写了怎么做，就照着做。没写的话，多半是模块或插件自己的问题。从启动日志里找到它的报错，先删掉里面的密码、地址，再发给它的作者。",
                    "上次启动时没有生效的 /upm 改动（恢复的旧版要再重启一次才会加载）：",
                    "  Kits 2.0 没能加载，已恢复为 1.0");
            player.setLocale(Locale.ENGLISH);
            assertThat(list(player)).startsWith("Shop 2.1.0", "MyTowns 4.2 (connected external plugin)",
                    "Did not start (3):", "  HomeWarp 1.4 (homewarp-1.4.jar)",
                    "    Reason: [ULTI-5004] 'maxHomes' is <red>99",
                    "    How to fix: correct the setting in the file the reason names, then restart the server.")
                    .contains("  MyMarket 1.1 (external plugin, not connected to UltiTools)",
                            "    How to fix: if the reason says what to do, do that. Otherwise this is most likely a problem in the "
                                    + "module or plugin itself. Copy its error from the start-up log, delete any passwords and "
                                    + "addresses in it, then send it to its author.");
        }
    }

    @ParameterizedTest
    @EnumSource(StartProblem.Kind.class)
    void listTellsHowToFixEveryKind(StartProblem.Kind kind) {
        List<StartProblem> problems = List.of(problem("Arena", "1.0", "arena.jar", kind, "[ULTI-6001] boom"));
        when(mockPluginManager.getStartProblems()).thenReturn(problems);

        assertThat(list(player)).hasSize(4).last().asString().startsWith("    怎么修：").endsWith("。");
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"ul", "ulti", "ultitools"})
    void onlyAPlayerGetsThePageForTheBareCommand(String label) {
        var console = server.getConsoleSender();
        var remote = mock(org.bukkit.command.RemoteConsoleCommandSender.class);
        when(remote.isOp()).thenReturn(true);
        when(mockCommand.getName()).thenReturn(label);
        for (CommandSender sender : List.of(console, remote)) {
            CommandTestSupport.dispatch(executor, sender, mockCommand, label, new String[0]);
        }
        CommandTestSupport.dispatch(executor, console, mockCommand, label, new String[]{"help"});

        var lines = new ArrayList<String>();
        for (Component line; (line = console.nextComponentMessage()) != null; ) {
            lines.add(CommandMessageTestSupport.plain(line));
        }
        assertThat(lines).hasSize(3);
        assertThat(lines.getFirst()).contains("/" + label + " help");
        assertThat(lines.get(1)).contains("/ul reload").isEqualTo(lines.get(2));
        assertThat(org.mockito.Mockito.mockingDetails(remote).getInvocations().stream()
                .filter(call -> call.getMethod().getName().equals("sendMessage"))
                .map(call -> CommandMessageTestSupport.plain(call.getArgument(0, Component.class))))
                .containsExactlyElementsOf(lines.subList(0, 2));

        try (var probe = new PageProbe(player)) {
            CommandTestSupport.dispatch(executor, player, mockCommand, label, new String[0]);
            probe.ticks(2);
            assertThat(probe.open()).isTrue();
            assertThat(probe.chat()).isNull();
        }
    }

    private List<String> list(CommandSender reader) {
        assertThat(CommandTestSupport.dispatch(executor, reader, mockCommand, "ul", new String[]{"list"})).isTrue();
        server.getScheduler().performOneTick();
        List<String> lines = new ArrayList<>();
        for (Component line; (line = ((MessageTarget) reader).nextComponentMessage()) != null; ) {
            lines.add(CommandMessageTestSupport.plain(line));
        }
        return lines;
    }

    private static UltiToolsPlugin loaded(String name, String version) {
        UltiToolsPlugin plugin = mock(UltiToolsPlugin.class);
        when(plugin.getPluginName()).thenReturn(name);
        when(plugin.getVersion()).thenReturn(version);
        return plugin;
    }

    private static StartProblem problem(String name, String version, String file, StartProblem.Kind kind, String reason) {
        StartProblem problem = mock(StartProblem.class);
        when(problem.getName()).thenReturn(name);
        when(problem.getVersion()).thenReturn(version);
        when(problem.getFile()).thenReturn(file);
        when(problem.getKind()).thenReturn(kind);
        when(problem.getReason()).thenReturn(reason);
        return problem;
    }

    private static ModuleFileTransactions.StartOutcome outcome(String module, ModuleFileTransactions.StartOutcome.Result result) {
        return new ModuleFileTransactions.StartOutcome(PendingChanges.Kind.UPDATE, module, "1.0", "2.0", result);
    }

    @Test
    @DisplayName("Should reload plugins")
    void testReloadPlugins() throws IOException {
        // Mock the reload method to not throw exception
        UltiTools mockInstance = UltiTools.getInstance();
        
        boolean result = CommandTestSupport.dispatch(executor, player, mockCommand, "ul", new String[]{"reload"});
        server.getScheduler().performOneTick();
        
        assertThat(result).isTrue();
        // Should complete without exception
    }

    @Test
    @DisplayName("GATE-05 group two (08-21): should wrap a reloadPlugins() IOException as CommandException")
    void testReloadPluginsWrapsIOExceptionAsCommandException() throws IOException {
        // Given - reload plugins() failing is exercised directly, not through the full
        // onCommand dispatch (which defers to a scheduled task and swallows the exception into
        // an async runnable), so the assertion below reaches reloadPlugins() synchronously.
        IOException cause = new IOException("disk error");
        TestHelper.mockUltiToolsInstance(ultiTools -> {
            when(ultiTools.getPluginManager()).thenReturn(mockPluginManager);
            try {
                doThrow(cause).when(ultiTools).reloadPlugins();
            } catch (IOException ignored) {
                // reloadPlugins() declares IOException; doThrow(...).when(...) never actually
                // invokes the real method, so this branch is unreachable at runtime and exists
                // only to satisfy the checked-exception signature on the stubbed call.
            }
        });
        UltiToolsCommands freshExecutor = new UltiToolsCommands();

        // When / Then
        assertThatThrownBy(freshExecutor::reloadPlugins)
                .isInstanceOf(CommandException.class)
                .hasCause(cause)
                .extracting(t -> ((CommandException) t).getErrorCode())
                .isEqualTo(ErrorCode.COMMAND_EXECUTION_FAILED);
    }

    @Test
    @DisplayName("#509: /ul reload <name> replies failure, not success, when the module's reload throws")
    void reloadNamedModuleWhoseReloadThrowsRepliesFailure() {
        UltiToolsPlugin broken = mock(UltiToolsPlugin.class);
        when(broken.getPluginName()).thenReturn("BrokenModule");
        doThrow(new IllegalStateException("hook boom")).when(broken).reloadWithReport();
        when(mockPluginManager.getPluginList()).thenReturn(Arrays.asList(broken));

        boolean result = CommandTestSupport.dispatch(executor, player, mockCommand, "ul", new String[]{"reload", "BrokenModule"});
        server.getScheduler().performOneTick();

        assertThat(result).isTrue();
        String reply = player.nextMessage();
        assertThat(reply).as("the sender is told the reload failed, naming the module")
                .contains("BrokenModule").contains("重载失败").contains("hook boom")
                .doesNotContain("%s");
        assertThat(player.nextMessage()).as("no success reply follows a failure").isNull();
    }

    @Test
    @DisplayName("#529: /ul reload <name> names the parts that did not reload instead of the plain success reply")
    void reloadNamedModuleWithPartialReportRepliesTheReasons() {
        UltiToolsPlugin partial = mock(UltiToolsPlugin.class);
        when(partial.getPluginName()).thenReturn("PartialModule");
        ReloadReport report = new ReloadReport();
        report.partial("scoreboard service did not restart");
        when(partial.reloadWithReport()).thenReturn(report);
        when(mockPluginManager.getPluginList()).thenReturn(Arrays.asList(partial));

        boolean result = CommandTestSupport.dispatch(executor, player, mockCommand, "ul", new String[]{"reload", "PartialModule"});
        server.getScheduler().performOneTick();

        assertThat(result).isTrue();
        String reply = player.nextMessage();
        assertThat(reply).contains("PartialModule").contains("scoreboard service did not restart")
                .doesNotContain("%s").isNotEqualTo("模块 PartialModule 已重载");
        assertThat(player.nextMessage()).as("no plain success reply follows").isNull();
    }

    @Test
    @DisplayName("/ul reload <name> replies success for a complete reload")
    void reloadNamedModuleRepliesSuccess() {
        UltiToolsPlugin good = mock(UltiToolsPlugin.class);
        when(good.getPluginName()).thenReturn("GoodModule");
        when(good.reloadWithReport()).thenReturn(new ReloadReport());
        when(mockPluginManager.getPluginList()).thenReturn(Arrays.asList(good));

        CommandTestSupport.dispatch(executor, player, mockCommand, "ul", new String[]{"reload", "GoodModule"});
        server.getScheduler().performOneTick();

        assertThat(CommandMessageTestSupport.plain(player.nextComponentMessage()))
                .isEqualTo("模块 GoodModule 已重载");
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> void sneakyThrow(Throwable failure) throws T {
        throw (T) failure;
    }

    @Test
    @DisplayName("#509: /ul reload <name> replies failure for an Error or an undeclared checked exception too")
    void reloadNamedModuleRepliesFailureForErrorsAndSneakyCheckedExceptions() {
        // Gate-1 review (reviewer A P3, reviewer B IN-01/IN-02): the command caught only
        // RuntimeException | Error and rethrew VirtualMachineError, so these reached the generic
        // command-error line instead of the reload's own failure reply.
        UltiToolsPlugin recursive = mock(UltiToolsPlugin.class);
        when(recursive.getPluginName()).thenReturn("RecursiveModule");
        doThrow(new StackOverflowError("recursive onReload")).when(recursive).reloadWithReport();
        UltiToolsPlugin sneaky = mock(UltiToolsPlugin.class);
        when(sneaky.getPluginName()).thenReturn("SneakyModule");
        when(sneaky.reloadWithReport()).thenAnswer(invocation -> {
            sneakyThrow(new IOException("disk gone"));
            return null;
        });
        when(mockPluginManager.getPluginList()).thenReturn(Arrays.asList(recursive, sneaky));

        CommandTestSupport.dispatch(executor, player, mockCommand, "ul", new String[]{"reload", "RecursiveModule"});
        server.getScheduler().performOneTick();
        CommandTestSupport.dispatch(executor, player, mockCommand, "ul", new String[]{"reload", "SneakyModule"});
        server.getScheduler().performOneTick();

        assertThat(player.nextMessage()).contains("RecursiveModule").contains("重载失败")
                .contains("recursive onReload");
        assertThat(player.nextMessage()).contains("SneakyModule").contains("重载失败").contains("disk gone");
    }

    @Test
    @DisplayName("#509: a bare /ul reload replies the reload summary to the sender")
    void bareReloadRepliesTheSummary() throws IOException {
        TestHelper.mockUltiToolsInstance(ultiTools -> {
            when(ultiTools.getPluginManager()).thenReturn(mockPluginManager);
            try {
                when(ultiTools.reloadPluginsAndReport())
                        .thenReturn(Arrays.asList("Failed to reload 1 of 2 modules: BrokenModule."));
            } catch (IOException ignored) {
                // stubbing never invokes the real method; the checked exception cannot occur here
            }
        });
        UltiToolsCommands freshExecutor = new UltiToolsCommands();

        boolean result = CommandTestSupport.dispatch(freshExecutor, player, mockCommand, "ul", new String[]{"reload"});
        server.getScheduler().performOneTick();

        assertThat(result).isTrue();
        assertThat(player.nextMessage()).isEqualTo("Failed to reload 1 of 2 modules: BrokenModule.");
    }

    @Test
    @DisplayName("Should work with console sender")
    void testConsoleCommands() {
        ConsoleCommandSender console = server.getConsoleSender();
        
        when(mockPluginManager.getPluginList()).thenReturn(Arrays.asList());
        
        boolean result = CommandTestSupport.dispatch(executor, console, mockCommand, "ul", new String[]{"list"});
        server.getScheduler().performOneTick();
        
        assertThat(result).isTrue();
    }

    @Test
    @DisplayName("Should handle unknown command")
    void testUnknownCommand() {
        boolean result = CommandTestSupport.dispatch(executor, player, mockCommand, "ul", new String[]{"unknown"});
        server.getScheduler().performOneTick();
        
        assertThat(result).isTrue();
        String message = player.nextMessage();
        assertThat(message).contains("未知");
    }

    @Test
    @DisplayName("Should hide the command and reject dispatch without OP permission")
    void testNoOpPermission() {
        player.setOp(false);
        var dispatcher = CommandTestSupport.dispatcher(executor, "ul");
        var source = CommandTestSupport.source(player);

        assertThat(dispatcher.getRoot().getChild("ul").canUse(source)).isFalse();
        for (String command : List.of("ul reload", "ul list")) {
            assertThatThrownBy(() -> dispatcher.execute(command, source)).isInstanceOf(CommandSyntaxException.class);
        }
        server.getScheduler().performOneTick();
        verifyNoInteractions(mockPluginManager);
        assertThat(player.nextMessage()).as("a hidden root must not enter the command body").isNull();
    }

    @Test
    @DisplayName("Should provide tab completion")
    void testTabCompletion() {
        player.setOp(true);
        
        List<String> completions = CommandTestSupport.suggest(executor, player, mockCommand, "ul", new String[]{""});
        
        assertThat(completions).contains("reload", "help", "list");
    }

    @Test
    @DisplayName("Should handle help command directly")
    void testHandleHelpDirect() {
        executor.handleHelp(player);
        
        String message = player.nextMessage();
        assertThat(message).contains("UltiTools");
        assertThat(message).contains("命令列表");
    }

    /** The answers of 7.17.0. Only a player can open the pages, so nobody else is told about them. */
    @ParameterizedTest
    @ValueSource(strings = {"console", "remote"})
    void otherSendersGetTheSameTextAsBefore(String source) {
        String[] owed = {"正确用法: /ul owed redeliver <id>", "正确用法: /ul owed redeliver <id> <code>",
            "正确用法: /ul owed void <id>", "正确用法: /ul owed void <id> <code>", "正确用法: /ul owed list"};
        String[] schedule = {"正确用法: /ul schedule disable all", "正确用法: /ul schedule list"};

        assertThat(usages(source, "owed")).containsExactly(owed);
        assertThat(usages(source, "owed", "nonsense")).containsExactly(owed);
        assertThat(usages(source, "schedule")).containsExactly(schedule);
        assertThat(usages(source, "schedule", "nonsense")).containsExactly(schedule);
    }

    private List<String> usages(String source, String... arguments) {
        CommandSender sender = "console".equals(source) ? mock(ConsoleCommandSender.class)
                : mock(org.bukkit.command.RemoteConsoleCommandSender.class);
        when(sender.isOp()).thenReturn(true);
        CommandTestSupport.dispatch(executor, sender, mockCommand, "ul", arguments);
        return org.mockito.Mockito.mockingDetails(sender).getInvocations().stream()
                .filter(call -> call.getMethod().getName().equals("sendMessage"))
                .map(call -> CommandMessageTestSupport.plain(call.getArgument(0, Component.class))).toList();
    }
}
