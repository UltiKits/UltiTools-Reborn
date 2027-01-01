package com.ultikits.ultitools.commands;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;

import com.ultikits.ultitools.manager.PluginManager;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.command.CommandMessageTestSupport;
import com.ultikits.ultitools.abstracts.command.CommandTestExtension;
import com.ultikits.ultitools.utils.UpmKeys;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.junit.jupiter.api.extension.ExtendWith;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.entities.UpdateInfo;
import com.ultikits.ultitools.manager.UpdateManager;
import com.ultikits.ultitools.utils.ModuleContent;
import com.ultikits.ultitools.utils.ModuleFileTransactions.StageResult;
import com.ultikits.ultitools.utils.PluginInstallUtils;

/**
 * {@code /upm check} and {@code /upm update} read the start-up check's result. When a lookup in
 * that check failed, "No updates available." is not known to be true, so they say the check is
 * incomplete instead, naming what could not be confirmed (Phase 19, D19-032: the same signal as
 * the start-up terminal line, handled at every place that reads it).
 * <br>
 * {@code /upm check} 与 {@code /upm update} 在启动检查有查询失败时不再说"没有可用的更新"。
 */
@DisplayName("D19-032: /upm check and /upm update say the update check is incomplete instead of 'No updates available.'")
@Timeout(value = 30, unit = TimeUnit.SECONDS)
@ExtendWith(CommandTestExtension.class)
class UpmIncompleteCheckTest {

    private static final String NONE = "没有可用的更新。";
    private static final String INCOMPLETE = "更新检查未完成：无法确认 %s 的最新版本。";
    private static final String PENDING = "更新检查仍在进行，请稍后重试。";
    private static final String FAILED = "更新检查失败，详情见控制台；重启服务器后会再次检查。";

    private MockedStatic<UltiTools> ultiMock;
    private MockedStatic<Bukkit> bukkitMock;
    private UpdateManager updateManager;
    private CommandSender sender;
    private final List<String> said = new ArrayList<>();

    @BeforeEach
    void setUp() {
        bukkitMock = mockStatic(Bukkit.class);
        bukkitMock.when(Bukkit::isPrimaryThread).thenReturn(true);
        ultiMock = mockStatic(UltiTools.class);
        UltiTools instance = mock(UltiTools.class);
        when(instance.isEnabled()).thenReturn(true);
        ultiMock.when(UltiTools::getInstance).thenReturn(instance);
        updateManager = mock(UpdateManager.class);
        when(updateManager.isCheckComplete()).thenReturn(true);
        when(instance.getUpdateManager()).thenReturn(updateManager);
        when(updateManager.getModuleUpdates()).thenReturn(new HashMap<>());
        UltiToolsPlugin demo = mock(UltiToolsPlugin.class);
        when(demo.getPluginName()).thenReturn("Demo");
        when(demo.getIdentifyString()).thenReturn("demo-id");
        PluginManager pluginManager = mock(PluginManager.class);
        when(pluginManager.getPluginList()).thenReturn(List.of(demo));
        when(instance.getPluginManager()).thenReturn(pluginManager);
        sender = mock(CommandSender.class);
        doAnswer(inv -> said.add(LegacyComponentSerializer.legacySection().serialize(inv.getArgument(0))))
                .when(sender).sendMessage(any(Component.class));
    }

    @AfterEach
    void tearDown() {
        ultiMock.close();
        bukkitMock.close();
    }

    private String all() {
        return String.join("\n", said);
    }

    private void runCommand(String target) {
        PluginInstallCommands commands = new PluginInstallCommands();
        if ("check".equals(target)) {
            commands.checkUpdates(sender);
        } else {
            commands.updatePlugin(sender, target);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"check", "Demo", "all"})
    @DisplayName("#663: every result-reading command waits before the update manager exists")
    void commandBeforeManagerExists(String target) {
        when(UltiTools.getInstance().getUpdateManager()).thenReturn(null);

        runCommand(target);

        assertThat(said).containsExactly(ChatColor.YELLOW + PENDING);
    }

    @ParameterizedTest
    @ValueSource(strings = {"check", "Demo", "all"})
    @DisplayName("#663: empty startup results are pending, not no updates")
    void commandBeforeCheckCompletes(String target) {
        when(updateManager.isCheckComplete()).thenReturn(false);

        runCommand(target);

        assertThat(said).containsExactly(ChatColor.YELLOW + PENDING);
    }

    @ParameterizedTest
    @ValueSource(strings = {"check", "Demo", "all"})
    @DisplayName("#663: a partial startup result is neither listed nor staged")
    void commandDoesNotConsumePartialResults(String target) {
        when(updateManager.isCheckComplete()).thenReturn(false);
        UpdateInfo info = new UpdateInfo();
        info.setPluginName("Demo");
        info.setIdentifyString("demo");
        info.setCurrentVersion("1.0");
        info.setLatestVersion("1.1");
        when(updateManager.hasAnyUpdates()).thenReturn(true);
        when(updateManager.getFrameworkUpdate()).thenReturn(info);
        when(updateManager.getModuleUpdates()).thenReturn(Collections.singletonMap("Demo", info));
        try (MockedStatic<PluginInstallUtils> utils = mockStatic(PluginInstallUtils.class)) {
            utils.when(() -> PluginInstallUtils.stageUpdate("demo"))
                    .thenThrow(new AssertionError("An unfinished startup result must not be staged"));

            assertThatCode(() -> runCommand(target)).doesNotThrowAnyException();

            assertThat(said).containsExactly(ChatColor.YELLOW + PENDING);
            utils.verifyNoInteractions();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"check", "Demo", "all"})
    @DisplayName("#663: the same command reads the completed scan after initially waiting")
    void commandReadsResultsAfterCompletion(String target) {
        when(updateManager.isCheckComplete()).thenReturn(false);
        runCommand(target);
        assertThat(said).containsExactly(ChatColor.YELLOW + PENDING);
        said.clear();
        when(updateManager.isCheckComplete()).thenReturn(true);

        runCommand(target);

        assertThat(all()).contains(NONE).doesNotContain(PENDING);
    }

    @ParameterizedTest
    @ValueSource(strings = {"check", "Demo", "all"})
    @DisplayName("#838: a start-up check that failed is reported as failed, not as still running")
    void commandAfterTheCheckFailed(String target) {
        when(updateManager.isCheckComplete()).thenReturn(false);
        when(updateManager.isCheckFailed()).thenReturn(true);

        runCommand(target);

        assertThat(said).containsExactly(ChatColor.YELLOW + FAILED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    @DisplayName("#838: both shipped language catalogues contain the failed message")
    void failedMessageIsLocalized(String language) {
        try (var text = new CommandMessageTestSupport(language)) {
            String expected = "en".equals(language) ? "Update check failed; see the console. It runs again at the next server start." : FAILED;
            assertThat(CommandMessageTestSupport.plain(text.messages().render(UpmKeys.CHECK_FAILED, sender)))
                    .isEqualTo(expected);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    @DisplayName("#663: both shipped language catalogues contain the pending message")
    void pendingMessageIsLocalized(String language) {
        try (var text = new CommandMessageTestSupport(language)) {
            String expected = "en".equals(language) ? "Update check still running; try again in a few seconds." : PENDING;
            assertThat(CommandMessageTestSupport.plain(text.messages().render(UpmKeys.CHECK_RUNNING, sender)))
                    .isEqualTo(expected);
        }
    }

    @Test
    @DisplayName("/upm check, nothing found and the framework lookup failed: incomplete, not No updates available")
    void checkWithFailedLookup() {
        when(updateManager.hasAnyUpdates()).thenReturn(false);
        when(updateManager.getUnconfirmed()).thenReturn(Arrays.asList("UltiTools-API", "Demo"));

        new PluginInstallCommands().checkUpdates(sender);

        assertThat(all()).doesNotContain(NONE);
        assertThat(all()).contains(String.format(INCOMPLETE, "UltiTools-API, Demo"));
    }

    @Test
    @DisplayName("/upm check, an update found and another lookup failed: the update is listed, then incomplete")
    void checkWithUpdateAndFailedLookup() {
        when(updateManager.hasAnyUpdates()).thenReturn(true);
        Map<String, UpdateInfo> updates = new HashMap<>();
        UpdateInfo info = new UpdateInfo();
        info.setPluginName("Demo");
        info.setCurrentVersion("1.0");
        info.setLatestVersion("1.1");
        updates.put("Demo", info);
        when(updateManager.getModuleUpdates()).thenReturn(updates);
        when(updateManager.getUnconfirmed()).thenReturn(Collections.singletonList("UltiTools-API"));

        new PluginInstallCommands().checkUpdates(sender);

        assertThat(all()).contains("Demo 1.0 → 1.1");
        assertThat(said.get(said.size() - 1)).contains(String.format(INCOMPLETE, "UltiTools-API"));
    }

    @Test
    @DisplayName("control: /upm check with every lookup confirmed and nothing found still says No updates available")
    void checkConfirmedNone() {
        when(updateManager.hasAnyUpdates()).thenReturn(false);
        when(updateManager.getUnconfirmed()).thenReturn(Collections.emptyList());

        new PluginInstallCommands().checkUpdates(sender);

        assertThat(all()).contains(NONE);
        assertThat(all()).doesNotContain("更新检查未完成");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Demo", "demo", "demo-id"})
    @DisplayName("/upm update <module> whose lookup failed: incomplete naming that module, not No updates available")
    void updateOneWithFailedLookup(String name) {
        when(updateManager.getUnconfirmed()).thenReturn(Collections.singletonList("Demo"));

        new PluginInstallCommands().updatePlugin(sender, name);

        assertThat(all()).doesNotContain(NONE);
        assertThat(all()).contains(String.format(INCOMPLETE, "Demo"));
    }

    @Test
    @DisplayName("control: /upm update <module> whose lookup succeeded with nothing newer still says No updates available")
    void updateOneConfirmedNone() {
        when(updateManager.getUnconfirmed()).thenReturn(Collections.singletonList("Other"));

        new PluginInstallCommands().updatePlugin(sender, "Demo");

        assertThat(all()).contains(NONE);
    }

    @Test
    @DisplayName("/upm update all with no module update found and a module lookup failed: incomplete, naming modules only")
    void updateAllWithFailedLookup() {
        when(updateManager.getUnconfirmed()).thenReturn(Arrays.asList("UltiTools-API", "Demo"));

        new PluginInstallCommands().updatePlugin(sender, "all");

        assertThat(all()).doesNotContain(NONE);
        assertThat(all()).contains(String.format(INCOMPLETE, "Demo"));
    }

    @Test
    void updateAllAnnouncesEachModuleBeforeStagingIt() {
        Map<String, UpdateInfo> updates = new LinkedHashMap<>();
        for (String name : List.of("Demo", "Other")) {
            UpdateInfo info = new UpdateInfo();
            info.setPluginName(name);
            info.setIdentifyString(name);
            updates.put(name, info);
        }
        when(updateManager.getModuleUpdates()).thenReturn(updates);
        try (MockedStatic<PluginInstallUtils> utils = mockStatic(PluginInstallUtils.class)) {
            for (String name : updates.keySet()) {
                var stage = mock(StageResult.class);
                utils.when(() -> PluginInstallUtils.stageUpdate(name, sender)).thenAnswer(ignored -> {
                    assertThat(said).last().isEqualTo(ChatColor.YELLOW + "正在更新 " + name + "...");
                    return stage;
                });
                utils.when(() -> PluginInstallUtils.updateResult(name, stage))
                        .thenReturn(new PluginInstallUtils.PendingResult(false, List.of(), null, ModuleContent.NONE));
            }

            runCommand("all");

            assertThat(said).filteredOn(line -> line.contains("正在更新 ")).containsExactly(
                    ChatColor.YELLOW + "正在更新 Demo...", ChatColor.YELLOW + "正在更新 Other...");
        }
    }

    @Test
    @DisplayName("control: /upm update all when only the framework lookup failed still says No updates available (it updates modules only)")
    void updateAllOnlyFrameworkFailed() {
        when(updateManager.getUnconfirmed()).thenReturn(Collections.singletonList("UltiTools-API"));

        new PluginInstallCommands().updatePlugin(sender, "all");

        assertThat(all()).contains(NONE);
    }
}
