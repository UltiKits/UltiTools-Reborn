package com.ultikits.ultitools.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;

import com.ultikits.ultitools.utils.ModuleFileTransactions;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.StreamHandler;

import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import com.ultikits.testfixtures.unreadableconfig.ReloadedModule;
import com.ultikits.testfixtures.unreadableconfig.ReloadedPlugin;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.commands.UltiToolsCommands;
import com.ultikits.ultitools.manager.PluginManager;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.ModuleContentLedgers;
import com.ultikits.ultitools.utils.PanelReceiverStateExtension;
import com.ultikits.ultitools.utils.TestHelper;

/** The production startup and full reload when {@code config.yml} can or cannot be read (#2008). */
@ExtendWith({MockBukkitHelper.ServerStateExtension.class, PanelReceiverStateExtension.class,
        TestHelper.UltiToolsStateExtension.class})
@SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // the assertions are in the callbacks passed to boot
class UnreadableConfigStartupTest {
    private static final String SECRET = "specimen-secret";
    private static final String NOT_SETTINGS = "it does not contain valid 'key: value' settings saved as UTF-8 text";
    private static final String NOT_SETTINGS_ZH = "内容不是以 UTF-8 保存的有效“键: 值”设置";

    @TempDir
    Path root;
    private final List<LogRecord> log = new CopyOnWriteArrayList<>();
    private Path file;

    @BeforeEach
    void cleanState() {
        MockBukkitHelper.ensureCleanState();
    }

    @AfterEach
    void releaseServer() {
        MockBukkitHelper.safeUnmock();
    }

    /** The parser quotes the line it stopped at, which here holds the database password. */
    @ParameterizedTest
    @CsvSource({
            "'  password: \"" + SECRET + "\" x\n', 5, 31",
            "'  password: [" + SECRET + "\n', 6, 1",
            "'\tpassword: " + SECRET + "\n', 5, 1",
            "'  password: !" + SECRET + "\n', 5, 13"})
    void invalidYamlStopsStartupAndNamesThePosition(String line, int row, int column) throws Exception {
        refuses(("datasource:\n  type: mysql\nmysql:\n  enable: true\n" + line).getBytes(StandardCharsets.UTF_8),
                "invalid YAML at line " + row + ", column " + column + "; the mistake is there or above it",
                "第 " + row + " 行第 " + column + " 列不是有效的 YAML，写错的地方在这里或更前面");
    }

    @ParameterizedTest
    @ValueSource(strings = {"- " + SECRET + "\n", SECRET, "'': " + SECRET + "\n", "a: &self {b: *self, c: " + SECRET + "}\n",
            "a: !!int " + SECRET + "\n"})
    void contentWithoutSettingsStopsStartup(String content) throws Exception {
        refuses(content.getBytes(StandardCharsets.UTF_8), NOT_SETTINGS, NOT_SETTINGS_ZH);
    }

    @Test
    void utf16FileStopsStartup() throws Exception {
        refuses(("mysql:\n  password: " + SECRET + "\n").getBytes(StandardCharsets.UTF_16), NOT_SETTINGS, NOT_SETTINGS_ZH);
    }

    /** What a full disk or a power loss leaves behind; before 7.10.1 a start filled in the panel keys at once. */
    @Test
    void emptyFileStopsStartup() throws Exception {
        refuses(new byte[0], "it is empty (0 bytes)", "文件是空的（0 字节）");
    }

    @Test
    void fileOfNulBytesStopsStartup() throws Exception {
        refuses(new byte[4096], NOT_SETTINGS, NOT_SETTINGS_ZH);
        assertThat(messages(Level.SEVERE)).noneMatch(line -> line.indexOf('\0') >= 0);
    }

    /** For example a data disk that is not mounted. The server cannot create the default file there either. */
    @Test
    void linkToAMissingFolderStopsStartup() throws Exception {
        Path target = root.resolve("unmounted/config.yml");
        boot(link -> Files.createSymbolicLink(link, target), framework -> {
            // Bukkit, which tried to write the bundled file through the link.
            assertThat(messages(Level.SEVERE)).first().asString().startsWith("Could not save config.yml to ");
            log.removeIf(line -> line.getMessage().contains("Could not save config.yml to "));
            assertRefused(framework, "it cannot be opened (java.nio.file.NoSuchFileException: " + file + ")",
                    "文件打不开（java.nio.file.NoSuchFileException: " + file + "）");
            assertThat(target.getParent()).doesNotExist();
        });
    }

    /** The bootstrap has recorded the removal already, so a later start would not report it again. */
    @Test
    void refusedStartStillReportsRemovedContentAndModuleChanges() throws Exception {
        boot(target -> {
            Files.write(target, new byte[0]);
            Path changes = ModuleFileTransactions.transactionsFolder(target.getParent().toFile()).toPath();
            Files.writeString(Files.createDirectories(changes).resolve("demo.json"), "not a record");
        }, prepared -> {
            // The test bootstrap keeps no content record; this is what the production one passes on.
            var frost = List.of(new ContentEntry("enchantment", "runes:frost"));
            update(new ContributionLedger.Start(Map.of("Runes", frost), Set.of("Runes"), Set.of()));
            var removal = update(new ContributionLedger.Start(Map.of(), Set.of(), Set.of()));
            assertThat(update(new ContributionLedger.Start(Map.of(), Set.of(), Set.of())).removed()).isEmpty();
            var result = spy(prepared);
            doReturn(removal).when(result).ledger();
            return result;
        }, framework -> {
            assertThat(framework.isEnabled()).isFalse();
            assertThat(messages(Level.WARNING)).anyMatch(line -> line.contains("Module 'Runes' is no longer installed")
                    || line.contains("模块 'Runes'"));
            assertThat(log).extracting(LogRecord::getMessage)
                    .anyMatch(line -> line.contains("demo.json could not be read and was skipped: ")
                            || line.contains("demo.json 无法读取，已跳过："))
                    .noneMatch(line -> line.contains("ultitools:"));
        });
    }

    private ContributionLedger update(ContributionLedger.Start start) {
        return ContributionLedger.update(file.getParent(), start, Instant.EPOCH, Logger.getAnonymousLogger(),
                ContributionLedger::writeBytes);
    }

    @Test
    void directoryStopsStartup() throws Exception {
        boot(Files::createDirectory, framework -> {
            assertRefused(framework, "it cannot be opened (java.io.IOException: Is a directory)",
                    "文件打不开（java.io.IOException: Is a directory）");
            assertThat(file).isEmptyDirectory();
        });
    }

    @Test
    void fileWithoutReadPermissionStopsStartup() throws Exception {
        byte[] content = ("mysql:\n  password: " + SECRET + "\n").getBytes(StandardCharsets.UTF_8);
        boot(target -> {
            Files.write(target, content);
            Files.setPosixFilePermissions(target, PosixFilePermissions.fromString("-w-------"));
            assumeFalse(Files.isReadable(target), "this user reads every file");
        }, framework -> {
            assertRefused(framework, "it cannot be opened (java.nio.file.AccessDeniedException: " + file + ")",
                    "文件打不开（java.nio.file.AccessDeniedException: " + file + "）");
            assertThat(file.toFile().setReadable(true)).isTrue();
            assertThat(file).hasBinaryContent(content);
        });
    }

    /** Such a file sets nothing, so the defaults apply; it is still the operator's file and stays as it is. */
    @ParameterizedTest
    @ValueSource(strings = {"\n", "# only a comment\n"})
    void fileWithoutAnySettingStartsOnTheDefaultsAndIsNotFilled(String content) throws Exception {
        boot(target -> Files.writeString(target, content), framework -> {
            assertThat(framework.isEnabled()).isTrue();
            assertThat(framework.getDataStore().getStoreType()).isEqualTo("sqlite");
            assertThat(file).hasBinaryContent(content.getBytes(StandardCharsets.UTF_8));
        });
        assertThat(messages(Level.SEVERE)).isEmpty();
    }

    /** Bukkit replaces the bytes it cannot decode; in a comment that changes no setting. */
    @Test
    void commentInAnotherEncodingDoesNotStopStartup() throws Exception {
        byte[] content = "# 数据存储方式\ndatasource:\n  type: json\n".getBytes(Charset.forName("GBK"));
        boot(target -> Files.write(target, content), framework -> {
            assertThat(framework.isEnabled()).isTrue();
            assertThat(framework.getDataStore().getStoreType()).isEqualTo("json");
            assertThat(file).hasBinaryContent(content);
        });
    }

    @Test
    void missingFileIsStillCreated() throws Exception {
        boot(target -> { }, framework -> {
            assertThat(framework.isEnabled()).isTrue();
            assertThat(file).content(StandardCharsets.UTF_8).contains("datasource:", "allow-json-fallback: false");
        });
        assertThat(messages(Level.WARNING)).noneMatch(line -> line.contains(file.toString()));
    }

    /** The defaults can select another data store than the missing file did, so the owner has to be told (#2020). */
    @Test
    void missingFileThatCannotBeCreatedStartsOnTheDefaultsWithOneWarning() throws Exception {
        try {
            boot(target -> {
                Path folder = target.getParent();
                // What an earlier start left behind; only the folder that would hold config.yml is read-only.
                Files.createDirectories(ModuleFileTransactions.modulesFolder(folder.toFile()).toPath());
                Files.createDirectory(folder.resolve("sqliteDB"));
                Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("r-x------"));
                assumeFalse(Files.isWritable(folder), "this user, such as root, writes to every folder");
            }, framework -> {
                assertThat(framework.isEnabled()).isTrue();
                assertThat(framework.getDataStore().getStoreType()).isEqualTo("sqlite");
                assertThat(file).doesNotExist();
            });
            assertThat(messages(Level.WARNING)).filteredOn(line -> line.contains(file.toString())).singleElement().asString()
                    .contains("java.nio.file.AccessDeniedException: " + file, "sqlite").doesNotContain("ultitools:");
        } finally {
            Files.setPosixFilePermissions(file.getParent(), PosixFilePermissions.fromString("rwx------"));
        }
    }

    @Test
    void reloadKeepsTheRunningValuesUntilTheFileIsFixed() throws Exception {
        String good = "language: en\ndatasource:\n  type: json\nlogging:\n  redact-sensitive-commands: false\n";
        String broken = "language: zh\nmysql:\n  password: \"" + SECRET + "\" x\n";
        String problem = " was not reloaded: invalid YAML at line 3, column 31; the mistake is there or above it."
                + " UltiTools keeps the settings it is running with. Fix the file, then run /ul reload again.";
        boot(target -> Files.writeString(target, good), framework -> {
            assertThat(reload(framework, broken)).hasSize(2).last().isEqualTo(file + problem);
            assertThat(file).hasBinaryContent(broken.getBytes(StandardCharsets.UTF_8));
            assertThat(framework.isEnabled()).isTrue();
            assertThat(framework.getConfig().getString("language")).isEqualTo("en");
            assertThat(framework.getConfig().getString("datasource.type")).isEqualTo("json");
            assertThat(framework.getConfig().getBoolean("logging.redact-sensitive-commands")).isFalse();
            assertThat(messages(Level.SEVERE)).containsExactly(file + problem);
            assertNoSecret();

            assertThat(reload(framework, "")).last().asString().startsWith(file + " was not reloaded: it is empty (0 bytes). ");
            assertThat(file).isEmptyFile();
            assertThat(framework.getConfig().getString("datasource.type")).isEqualTo("json");

            assertThat(reload(framework, "language: zh\n")).hasSize(1);
            assertThat(framework.getConfig().getString("language")).isEqualTo("zh");
        });
    }

    @Test
    void reloadReadsThePlayerSettingsAgainUnlessTheFileIsBroken() throws Exception {
        String settings = "player-settings:\n  command: options\n  fixed:\n    module:Nobody/nothing: off\n";
        boot(target -> Files.writeString(target, "language: en\n"), framework -> {
            assertThat(reload(framework, "language: en\n")).hasSize(1);
            assertThat(reload(framework, "language: en\nplayer-settings:\n  fixed:\n")).hasSize(1);
            assertThat(reload(framework, "language: en\n" + settings)).hasSize(3).satisfies(lines -> {
                assertThat(lines.get(1)).contains(file.toString(), "module:Nobody/nothing does not match any registered toggle");
                assertThat(lines.get(2)).contains(file.toString(), "takes effect after a restart");
            });
            assertThat(reload(framework, settings + "language: \"en\" x\n")).hasSize(2).last().asString().contains("was not reloaded");
        });
    }

    /** Every module and external plugin reload looks at the file again, for a changed language. */
    @ParameterizedTest
    @ValueSource(strings = {"language: zh\nmysql:\n  password: !" + SECRET + "\n", "'': " + SECRET + "\n",
            "a: &self {b: *self, c: " + SECRET + "}\n", "a: !!int " + SECRET + "\n", ""})
    void reloadStillReloadsModulesAndExternalPlugins(String broken) throws Exception {
        boot(target -> Files.writeString(target, "language: en\n"), framework -> {
            var module = new ReloadedModule(root.resolve("reloaded-module").toString());
            assertThat(framework.getPluginManager().register(module)).isTrue();
            var plugin = MockBukkit.loadSimple(ReloadedPlugin.class);
            UltiToolsAPI.connect(plugin);
            try {
                Files.writeString(file, broken);
                PlayerMock operator = MockBukkit.getMock().addPlayer();
                operator.setOp(true);
                new UltiToolsCommands().reloadAll(operator);
                new UltiToolsCommands().reloadPlugin(operator, "ReloadedModule");
                new UltiToolsCommands().reloadPlugin(operator, "ReloadedPlugin");
                var replies = new ArrayList<String>();
                for (String reply = operator.nextMessage(); reply != null; reply = operator.nextMessage()) {
                    replies.add(reply);
                }
                assertThat(replies).hasSize(5).noneMatch(reply -> reply.contains(SECRET));
                assertThat(replies.subList(0, 2)).containsExactly("All 1 modules reloaded.", "All 1 external plugins reloaded.");
                assertThat(replies.get(2)).startsWith(file + " was not reloaded: ");
                assertThat(replies.subList(3, 5)).allMatch(reply -> !reply.contains("ailed"));
                assertThat(module.reloads).isEqualTo(2);
                assertThat(messages(Level.SEVERE)).containsExactly(replies.get(2));
                assertNoSecret();
            } catch (IOException impossible) {
                throw new UncheckedIOException(impossible);
            } finally {
                UltiToolsAPI.disconnect(plugin);
            }
        });
    }

    private List<String> reload(UltiTools framework, String content) {
        try {
            Files.writeString(file, content);
            return framework.reloadPluginsAndReport();
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
    }

    private void refuses(byte[] content, String reason, String reasonZh) throws Exception {
        boot(target -> Files.write(target, content), framework -> {
            assertRefused(framework, reason, reasonZh);
            assertThat(file).hasBinaryContent(content);
        });
    }

    private void assertRefused(UltiTools framework, String reason, String reasonZh) {
        assertThat(messages(Level.SEVERE)).containsExactly(
                "UltiTools did not start, because it cannot read its settings from " + file + ". Reason: " + reason + ".",
                "The server keeps running, but the modules and plugins that depend on UltiTools are not active. The"
                        + " protection they provide, such as login protection, is not in effect. Errors they report next"
                        + " about missing com.ultikits.ultitools classes have the same cause.",
                "Fix the file or restore it from a backup, then restart the server. UltiTools did not change it and did not"
                        + " fall back to its default settings, because they can select a different data store. If you want"
                        + " the default settings, delete the file and restart.",
                "UltiTools 没有启动，因为读不出 " + file + " 里的设置。原因：" + reasonZh + "。",
                "服务器会继续运行，但依赖 UltiTools 的模块和插件没有启用，它们提供的保护（例如登录保护）现在不生效。"
                        + "它们随后报出的找不到 com.ultikits.ultitools 类的错误，也是这个原因。",
                "请修好这个文件或从备份恢复，然后重启服务器。UltiTools 没有改动它，也没有改用默认设置启动，因为默认设置可能选中"
                        + "另一个数据存储。想要默认设置，就删掉这个文件再重启。");
        assertNoSecret();

        assertThat(framework.isEnabled()).isFalse();
        assertThat(UltiTools.getInstance()).isNull();
        // Nothing that reads a setting ran: services, the data store, modules, commands.
        assertThat(framework.getDependenceManagers()).isNull();
        assertThat(framework.getDataStore()).isNull();
        assertThat(framework.getPluginManager()).isNull();
        assertThat(framework.getLogStreamManager()).isNull();
        assertThat(Bukkit.getServicesManager().isProvidedFor(PluginManager.class)).isFalse();
        assertThat(file.resolveSibling("sqliteDB")).doesNotExist();
        assertThat(file.resolveSibling("data")).doesNotExist();

        // Paper still enables a plugin that depends on UltiTools.
        var external = mock(JavaPlugin.class);
        assertThatThrownBy(() -> UltiToolsAPI.connect(external)).isExactlyInstanceOf(IllegalStateException.class)
                .hasMessageContaining("it was disabled or did not start; the server log above says why");
    }

    private void boot(RealFrameworkTestBootTest.ConfigFile config, Consumer<UltiTools> check) throws Exception {
        boot(config, UnaryOperator.identity(), check);
    }

    private void boot(RealFrameworkTestBootTest.ConfigFile config, UnaryOperator<BootstrapResult> bootstrap,
                      Consumer<UltiTools> check) throws Exception {
        var previousLedger = ModuleContentLedgers.current();
        Logger rootLogger = Logger.getLogger("");
        var recorder = new StreamHandler() {
            @Override
            public synchronized void publish(LogRecord line) {
                log.add(line);
            }
        };
        try {
            RealFrameworkTestBootTest.boot(root, target -> {
                file = target;
                config.create(target);
            }, server -> rootLogger.addHandler(recorder), bootstrap, check);
        } finally {
            rootLogger.removeHandler(recorder);
            ModuleContentLedgers.install(previousLedger);
        }
        assertThat(messages(Level.WARNING)).as("failed shutdown steps").noneMatch(line -> line.contains("during shutdown"));
    }

    private void assertNoSecret() {
        var text = new StringWriter();
        for (LogRecord line : log) {
            text.append(line.getMessage()).append('\n');
            if (line.getThrown() != null) {
                line.getThrown().printStackTrace(new PrintWriter(text));
            }
        }
        assertThat(text.toString()).doesNotContain(SECRET);
    }

    private List<String> messages(Level level) {
        return log.stream().filter(line -> level.equals(line.getLevel())).map(LogRecord::getMessage)
                .map(line -> line.replaceFirst("^\\[UltiTools\\] ", "")).toList();
    }
}
