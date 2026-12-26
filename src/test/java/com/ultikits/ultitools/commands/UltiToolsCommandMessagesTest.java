package com.ultikits.ultitools.commands;

import static com.ultikits.ultitools.commands.CoreCommandMessageTestSupport.assertColour;
import static com.ultikits.ultitools.commands.CoreCommandMessageTestSupport.assertLines;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.ultikits.ultitools.abstracts.ReloadReport;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.manager.PluginManager;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;

class UltiToolsCommandMessagesTest {
    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void helpKeepsOneMessageAndEightLiteralLines(String language) {
        try (var fixture = new CoreCommandMessageTestSupport(language)) {
            CommandSender sender = mock(CommandSender.class);
            new UltiToolsCommands().help(sender);
            String expected = "zh".equals(language)
                    ? "=== UltiTools 命令列表 ===\n/ul reload 重载全部模块和已连接的外部插件\n/ul reload <名称> 重载指定模块或已连接的外部插件\n/ul list 查看已加载的模块列表\n/ul owed list 查看结果不明的欠物品发放\n/ul schedule list 查看本服务器的定时任务\n/ul schedule disable all 停用全部定时任务并取消倒计时中的重启\n================"
                    : "=== UltiTools Commands ===\n/ul reload Reload all modules and connected external plugins\n/ul reload <name> Reload a module or connected external plugin\n/ul list Check loaded module list\n/ul owed list List deliveries of owed items with an unknown result\n/ul schedule list List the scheduled tasks of this server\n/ul schedule disable all Disable every scheduled task and cancel a pending restart\n================";
            assertLines(sender, expected);
            assertThat(expected.split("\n")).hasSize(8);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void namedReloadUsesInputNameAndLiteralArguments(String language) {
        try (var fixture = new CoreCommandMessageTestSupport(language)) {
            var manager = mock(PluginManager.class);
            var module = mock(UltiToolsPlugin.class);
            when(fixture.plugin.getPluginManager()).thenReturn(manager);
            when(manager.getPluginList()).thenReturn(List.of(module));
            when(module.getPluginName()).thenReturn("<red>Module");
            when(module.reloadWithReport()).thenReturn(new ReloadReport());
            CommandSender sender = mock(CommandSender.class);
            new UltiToolsCommands().reloadPlugin(sender, "<RED>mODULE");
            var lines = assertLines(sender, "zh".equals(language) ? "模块 <RED>mODULE 已重载"
                    : "Module <RED>mODULE has been reloaded");
            assertColour(lines.getFirst(), NamedTextColor.GREEN);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void missingModuleHasOneRedReply(String language) {
        try (var fixture = new CoreCommandMessageTestSupport(language); var bukkit = mockStatic(Bukkit.class)) {
            stubEmptyBukkitPlugins(bukkit);
            var manager = mock(PluginManager.class);
            when(fixture.plugin.getPluginManager()).thenReturn(manager);
            when(manager.getPluginList()).thenReturn(List.of());
            CommandSender sender = mock(CommandSender.class);
            new UltiToolsCommands().reloadPlugin(sender, "<red>missing");
            var lines = assertLines(sender, "zh".equals(language)
                    ? "<red>missing 不是已加载的 UltiTools 模块或已连接的外部插件，请使用 /ul list 查看已加载的模块"
                    : "<red>missing is not a loaded UltiTools module or a connected external plugin. Use /ul list to see loaded modules");
            assertColour(lines.getFirst(), NamedTextColor.RED);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void failedAndPartialReloadKeepOneReplyAndTheCanonicalModuleName(String language) {
        try (var fixture = new CoreCommandMessageTestSupport(language)) {
            var manager = mock(PluginManager.class);
            var module = mock(UltiToolsPlugin.class);
            when(fixture.plugin.getPluginManager()).thenReturn(manager);
            when(manager.getPluginList()).thenReturn(List.of(module));
            when(module.getPluginName()).thenReturn("Module");
            when(module.reloadWithReport()).thenThrow(new IllegalStateException("<red>boom"));
            CommandSender sender = mock(CommandSender.class);
            new UltiToolsCommands().reloadPlugin(sender, "module");
            assertColour(assertLines(sender, "zh".equals(language)
                    ? "模块 Module 重载失败：<red>boom。详情见控制台。"
                    : "Module Module failed to reload: <red>boom. See the console for details.").getFirst(), NamedTextColor.RED);
            clearInvocations(sender);
            ReloadReport partial = new ReloadReport();
            partial.partial("one");
            partial.partial("two");
            doReturn(partial).when(module).reloadWithReport();
            new UltiToolsCommands().reloadPlugin(sender, "module");
            assertLines(sender, "zh".equals(language)
                    ? "模块 Module 只重载了一部分；未重载：one; two"
                    : "Module Module reloaded partially; not reloaded: one; two");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void moduleReloadAndReplyUsesTheMessagesOfTheNamedReload(String language) {
        try (var fixture = new CoreCommandMessageTestSupport(language)) {
            var module = mock(UltiToolsPlugin.class);
            when(module.getPluginName()).thenReturn("Module");
            CommandSender sender = mock(CommandSender.class);
            doCallRealMethod().when(module).reloadAndReply(sender);

            when(module.reloadWithReport()).thenReturn(new ReloadReport());
            module.reloadAndReply(sender);
            assertLines(sender, "zh".equals(language) ? "模块 Module 已重载" : "Module Module has been reloaded");

            clearInvocations(sender);
            ReloadReport partial = new ReloadReport();
            partial.partial("one");
            doReturn(partial).when(module).reloadWithReport();
            module.reloadAndReply(sender);
            assertLines(sender, "zh".equals(language) ? "模块 Module 只重载了一部分；未重载：one"
                    : "Module Module reloaded partially; not reloaded: one");

            clearInvocations(sender);
            doThrow(new IllegalStateException("boom")).when(module).reloadWithReport();
            module.reloadAndReply(sender);
            assertLines(sender, "zh".equals(language) ? "模块 Module 重载失败：boom。详情见控制台。"
                    : "Module Module failed to reload: boom. See the console for details.");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void partialReloadDoesNotRepeatNativeConsoleLog(String language) {
        try (var fixture = new CoreCommandMessageTestSupport(language); var bukkit = mockStatic(Bukkit.class)) {
            var manager = mock(PluginManager.class);
            var module = mock(UltiToolsPlugin.class);
            when(fixture.plugin.getPluginManager()).thenReturn(manager);
            when(manager.getPluginList()).thenReturn(List.of(module));
            when(module.getPluginName()).thenReturn("Module");
            ReloadReport partial = new ReloadReport();
            partial.partial("one");
            doReturn(partial).when(module).reloadWithReport();
            ConsoleCommandSender console = mock(ConsoleCommandSender.class);
            bukkit.when(Bukkit::getConsoleSender).thenReturn(console);
            new UltiToolsCommands().reloadPlugin(console, "Module");
            verify(console, never()).sendMessage(any(Component.class));
            verify(console, never()).sendMessage(anyString());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void playerUsesTheirLocaleRatherThanTheServerFallback(String language) {
        try (var fixture = new CoreCommandMessageTestSupport("zh".equals(language) ? "en" : "zh");
                var bukkit = mockStatic(Bukkit.class)) {
            stubEmptyBukkitPlugins(bukkit);
            Player sender = mock(Player.class);
            when(sender.locale()).thenReturn(java.util.Locale.forLanguageTag(language));
            var manager = mock(PluginManager.class);
            when(fixture.plugin.getPluginManager()).thenReturn(manager);
            when(manager.getPluginList()).thenReturn(List.of());
            new UltiToolsCommands().reloadPlugin(sender, "missing");
            assertLines(sender, "zh".equals(language)
                    ? "missing 不是已加载的 UltiTools 模块或已连接的外部插件，请使用 /ul list 查看已加载的模块"
                    : "missing is not a loaded UltiTools module or a connected external plugin. Use /ul list to see loaded modules");
        }
    }

    private static void stubEmptyBukkitPlugins(MockedStatic<Bukkit> bukkit) {
        var plugins = mock(org.bukkit.plugin.PluginManager.class);
        when(plugins.getPlugins()).thenReturn(new Plugin[0]);
        bukkit.when(Bukkit::getPluginManager).thenReturn(plugins);
    }
}
