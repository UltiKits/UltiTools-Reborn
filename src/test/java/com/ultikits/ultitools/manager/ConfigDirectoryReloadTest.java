package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.abstracts.ConfigFileStubs;
import com.ultikits.ultitools.abstracts.ReloadReport;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.ConditionalOnConfig;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.annotations.OnConfigChange;
import com.ultikits.ultitools.annotations.config.Range;
import com.ultikits.ultitools.config.ConfigOwner;
import com.ultikits.ultitools.context.ConditionalRegistrationEvaluator;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.exceptions.ConfigurationException;
import com.ultikits.ultitools.utils.TestHelper;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@ExtendWith({TestHelper.UltiToolsStateExtension.class, FrameworkMessagesExtension.class})
class ConfigDirectoryReloadTest {
    @TempDir Path root;
    private Path kits;
    private boolean hideLowerCaseName;
    private final ConfigManager configs = new ConfigManager() {
        @Override Set<String> configDirectoryEntries(ConfigOwner owner, File folder) {
            Set<String> files = super.configDirectoryEntries(owner, folder);
            if (hideLowerCaseName) { files.remove("a.yml"); }
            return files;
        }
    };
    private final SimpleContainer context = new SimpleContainer();
    private final Module module = mock(Module.class);
    private final Logger logger = Logger.getLogger(ConfigManager.class.getName());
    private final Logger entityLogger = Logger.getLogger(AbstractConfigEntity.class.getName());
    private final List<String> logs = new ArrayList<>();
    private final Handler capture = new Handler() {
        @Override public void publish(LogRecord record) { logs.add(record.getMessage()); }
        @Override public void flush() {
            // Records go directly into the list.
        }
        @Override public void close() {
            // The handler owns no stream.
        }
    };

    abstract static class Module extends UltiToolsPlugin {
        @Override public void onReload(ReloadReport report) {
            // Tests that register the directory again stub this hook.
        }
    }

    @ConfigEntity("kits")
    public static class Kit extends AbstractConfigEntity {
        @ConfigEntry @Range(min = 1, max = 3600) public int cooldown = 60;
        @ConfigEntry(previousPaths = "coins") public int money = 999;
        @ConfigEntry @Range(min = 0, max = 100) public int apiToken = 1;

        public Kit(String path) {
            super(path);
            if (path.endsWith("boom.yml")) { throw new IllegalArgumentException("constructor detail"); }
        }
    }

    @BeforeEach
    void setUp() throws IOException {
        kits = Files.createDirectory(root.resolve("kits"));
        when(module.getPluginName()).thenReturn("Kits");
        when(module.getResourceFolderPath()).thenReturn(root.toString());
        ConfigFileStubs.stubConfigFolder(module, root.toFile());
        when(module.getContext()).thenReturn(context);
        when(module.reloadWithReport()).thenCallRealMethod();
        when(module.getConfigs(Kit.class)).thenCallRealMethod();
        doCallRealMethod().when(module).reloadSelf();
        TestHelper.mockUltiToolsInstance((UltiTools tools) -> when(tools.getConfigManager()).thenReturn(configs));
        logger.addHandler(capture);
        entityLogger.addHandler(capture);
    }

    @AfterEach
    void detach() {
        logger.removeHandler(capture);
        entityLogger.removeHandler(capture);
    }

    private void register() throws IOException { configs.register(module, new Kit("kits")); }

    @Test
    void directorySummarizesPreviousPathsAndDoesNotMigrateFilesAddedOnReload() throws IOException {
        String yaml = "cooldown: 8\ncoins: 25\napiToken: 1\n";
        Files.writeString(kits.resolve("a.yml"), yaml);
        Files.writeString(kits.resolve("b.yml"), yaml);
        register();
        assertThat(logs).filteredOn(line -> line.contains("coins")).singleElement().asString().contains("2 files", "money");
        assertThat(Files.readString(kits.resolve("a.yml"))).contains("coins: 25", "money: 25");
        assertThat(Files.readString(kits.resolve("b.yml"))).contains("coins: 25", "money: 25");
        Path added = Files.writeString(kits.resolve("c.yml"), yaml);
        assertThat(module.reloadWithReport().isPartial()).isFalse();
        assertThat(values()).containsEntry("kits/c.yml", "8/25");
        assertThat(Files.readString(added)).isEqualTo(yaml);
    }

    @ConfigEntity("flags.yml")
    public static class Flags extends AbstractConfigEntity {
        @ConfigEntry(previousPaths = "active") boolean enabled;
        public Flags() { super("flags.yml"); }
    }

    @ConditionalOnConfig(value = "flags.yml", path = "enabled")
    public static class Feature { }

    @Test
    void moduleConditionReadsOldKeyWhenStartupCannotRewriteIt() throws IOException {
        String yaml = "active: &flag true\n";
        Path path = Files.writeString(root.resolve("flags.yml"), yaml);
        context.registerType(UltiToolsPlugin.class, module);
        try {
            configs.register(module, new Flags());
            assertThat(ConditionalRegistrationEvaluator.shouldRegister(Feature.class, context)).isTrue();
            assertThat(ConditionalRegistrationEvaluator.reportDrift(module)).isEmpty();
            assertThat(Files.readString(path)).isEqualTo(yaml);
            Files.writeString(path, "enabled: false\nactive: true\n");
            assertThat(ConditionalRegistrationEvaluator.reportDrift(module)).hasSize(1);
        } finally {
            ConditionalRegistrationEvaluator.clear(module);
        }
    }

    @Test
    void missingDirectoryAtStartupStaysEmptyUntilRestored() throws IOException {
        Files.delete(kits);
        register();
        register();
        assertThat(logs).filteredOn(line -> line.contains("treating missing configuration path"))
                .containsExactly("Module 'Kits': treating missing configuration path 'kits' as an empty directory.");
        assertThat(kits).doesNotExist();
        assertThat(values()).isEmpty();
        Files.writeString(Files.createDirectory(kits).resolve("a.yml"), "cooldown: 8\n");
        module.reloadWithReport();
        assertThat(values()).containsOnlyKeys("kits/a.yml");
    }

    @Test
    void existingExtensionlessFileIsStillLoaded() throws IOException {
        Files.delete(kits);
        Files.writeString(kits, "cooldown: 8\n");
        register();
        assertThat(values()).containsEntry("kits", "8/999");
    }

    @Test
    void bundledExtensionlessFileIsStillLoaded() throws IOException {
        Files.delete(kits);
        try (var startup = ConfigManager.beginExternalInitialization(module)) {
            assertThat(ConfigManager.prepareBundledConfig(module, "kits", root.toFile(), kits,
                    new ByteArrayInputStream("cooldown: 7\n".getBytes(StandardCharsets.UTF_8)))).isTrue();
            register();
            assertThat(values()).containsEntry("kits", "7/999");
            ConfigManager.commitHostInitialization(module);
        }
        assertThat(kits).isRegularFile();
    }

    @Test
    void missingSingleFileStillGetsDefaults() throws IOException {
        configs.register(module, new Single("kits/a.yml"));
        assertThat(kits.resolve("a.yml")).isRegularFile();
        assertThat(values()).containsEntry("kits/a.yml", "60/999");
    }

    private void populate(boolean again) throws IOException {
        Files.writeString(kits.resolve("a.yml"), "cooldown: 10\nmoney: 1\n");
        Files.writeString(kits.resolve("b.yml"), "cooldown: 20\nmoney: 2\n");
        Files.writeString(kits.resolve("c.yml"), "cooldown: 30\nmoney: 3\n");
        register();
        if (again) {
            doAnswer(call -> { register(); return null; }).when(module).onReload(any(ReloadReport.class));
        }
    }

    private Map<String, String> values() {
        Map<String, String> result = new TreeMap<>();
        for (Kit kit : module.getConfigs(Kit.class)) {
            result.put(kit.getConfigFilePath(), kit.cooldown + "/" + kit.money);
        }
        return result;
    }

    @Test
    void aRemovedFileLeavesTheListAndIsNamedOnce() throws IOException {
        populate(false);
        Files.delete(kits.resolve("c.yml"));
        assertThat(module.reloadWithReport().getPartialReasons())
                .containsExactly("removed files that are no longer in use: kits/c.yml");
        assertThat(values()).containsOnlyKeys("kits/a.yml", "kits/b.yml");
        assertThat(module.reloadWithReport().isPartial()).isFalse();
        Files.delete(kits.resolve("b.yml"));
        configs.reloadConfigs(module);
        assertThat(values()).containsOnlyKeys("kits/a.yml");
        assertThat(logs).filteredOn(line -> line.contains("removed files that are no longer in use"))
                .singleElement().asString().endsWith("kits/b.yml");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void caseOnlyRenameDropsTheOldNameEvenWhenItStillResolves(boolean registerAgain) throws IOException {
        populate(false);
        Path lower = kits.resolve("a.yml");
        Path upper = Files.move(lower, kits.resolve("A.yml"));
        // Simulate a case-insensitive lookup on Linux. Only the new spelling appears in the listing.
        if (Files.notExists(lower)) { Files.createLink(lower, upper); }
        hideLowerCaseName = true;
        assertThat(lower).isRegularFile();
        if (registerAgain) {
            register();
        } else {
            assertThat(module.reloadWithReport().getPartialReasons())
                    .containsExactly("removed files that are no longer in use: kits/a.yml");
        }
        assertThat(values()).containsOnlyKeys("kits/A.yml", "kits/b.yml", "kits/c.yml")
                .containsEntry("kits/A.yml", "10/1");
    }

    @Test
    void bothSpellingsRemainWhenBothAreListed() throws IOException {
        populate(false);
        Path upper = kits.resolve("A.yml");
        assumeTrue(Files.notExists(upper));
        Files.writeString(upper, "cooldown: 45\nmoney: 9\n");
        assertThat(module.reloadWithReport().isPartial()).isFalse();
        register();
        assertThat(values()).containsEntry("kits/a.yml", "10/1").containsEntry("kits/A.yml", "45/9");
    }

    @Test
    void anAddedFileIsLoadedWithoutMakingTheReloadPartial() throws IOException {
        populate(false);
        Path added = Files.writeString(kits.resolve("d.yml"), "cooldown: 40\n");
        Files.createDirectory(kits.resolve("directory.yml"));
        Files.writeString(kits.resolve("d.yml.bak"), "cooldown: 80\n");
        assertThat(module.reloadWithReport().isPartial()).isFalse();
        assertThat(values()).hasSize(4).containsEntry("kits/d.yml", "40/999");
        assertThat(logs).containsOnlyOnce("Module 'Kits' loaded new configuration files: kits/d.yml");
        assertThat(Files.readString(added)).contains("money: 999");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void registeringAgainInOnReloadChangesNothing(boolean again) throws IOException {
        populate(again);
        Files.delete(kits.resolve("c.yml"));
        Files.writeString(kits.resolve("a.yml"), "cooldown: 11\nmoney: 1\n");
        Files.writeString(kits.resolve("d.yml"), "cooldown: 40\nmoney: 4\n");
        var refused = Map.of("e.yml", "cooldown: [40", "f.yml", "cooldown: -5",
                "g.yml", "apiToken: 234567", "boom.yml", "cooldown: 12");
        for (var file : refused.entrySet()) { Files.writeString(kits.resolve(file.getKey()), file.getValue()); }

        assertThat(module.reloadWithReport().getPartialReasons()).containsExactly(
                "removed files that are no longer in use: kits/c.yml",
                "new files that could not be loaded and are not in use (see the console): "
                        + "kits/boom.yml, kits/e.yml, kits/f.yml, kits/g.yml");
        assertThat(values()).isEqualTo(Map.of("kits/a.yml", "11/1", "kits/b.yml", "20/2", "kits/d.yml", "40/4"));
        for (var file : refused.entrySet()) {
            assertThat(Files.readString(kits.resolve(file.getKey()))).isEqualTo(file.getValue());
        }
        assertThat(String.join("\n", logs)).contains("kits/boom.yml", "kits/g.yml", "<redacted>")
                .doesNotContain("234567", "constructor detail");
        assertThat(logs).filteredOn(line -> line.contains("did not load the new configuration file 'kits/f.yml'"))
                .isNotEmpty().allSatisfy(line -> assertThat(line).contains("run /ul reload", "out of range")
                        .doesNotContain("and restart"));
        Files.writeString(kits.resolve("e.yml"), "cooldown: 50\n");
        assertThat(module.reloadWithReport().getPartialReasons()).singleElement().asString()
                .endsWith("kits/boom.yml, kits/f.yml, kits/g.yml");
        assertThat(values()).containsEntry("kits/e.yml", "50/999");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aMissingDirectoryEmptiesTheListAndCreatesNothing(boolean again) throws IOException {
        populate(again);
        Path moved = Files.move(kits, root.resolve("moved"));
        assertThat(module.reloadWithReport().getPartialReasons()).singleElement().asString()
                .endsWith("kits/a.yml, kits/b.yml, kits/c.yml");
        assertThat(values()).isEmpty();
        assertThat(module.reloadWithReport().isPartial()).isFalse();
        assertThat(kits).doesNotExist();
        Files.move(moved, kits);
        assertThat(module.reloadWithReport().isPartial()).isFalse();
        assertThat(values()).hasSize(3).containsEntry("kits/c.yml", "30/3");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aDirectoryReplacedByAFileDropsItsEntriesAndLeavesTheFile(boolean again) throws IOException {
        populate(again);
        Files.move(kits, root.resolve("moved"));
        Files.writeString(kits, "cooldown: 7");
        assertThat(module.reloadWithReport().isPartial()).isTrue();
        assertThat(values()).isEmpty();
        assertThat(Files.readString(kits)).isEqualTo("cooldown: 7");
    }

    @Test
    void aFailedReloadKeepsTheList() throws IOException {
        populate(false);
        var before = values();
        Files.move(kits.resolve("c.yml"), kits.resolve("d.yml"));
        Files.writeString(kits.resolve("b.yml"), "cooldown: [");
        assertThatThrownBy(module::reloadWithReport).isInstanceOf(ConfigurationException.class);
        assertThat(values()).isEqualTo(before);
        assertThat(String.join("\n", logs)).doesNotContain("loaded new configuration files");
        Files.writeString(kits.resolve("b.yml"), "cooldown: 22\n");
        assertThat(module.reloadWithReport().getPartialReasons()).singleElement().asString().endsWith("kits/c.yml");
        assertThat(values()).containsOnlyKeys("kits/a.yml", "kits/b.yml", "kits/d.yml")
                .containsEntry("kits/d.yml", "30/3");
    }

    @Test
    void changeListenersOfRemainingEntriesSeeTheNewList() throws IOException {
        populate(false);
        var observed = new ArrayList<Map<String, String>>();
        module.getConfigs(Kit.class).forEach(kit -> kit.addChangeListener(ignored -> observed.add(values())));
        Files.move(kits.resolve("c.yml"), kits.resolve("d.yml"));
        module.reloadWithReport();
        assertThat(observed).hasSize(2).allSatisfy(list -> assertThat(list)
                .containsOnlyKeys("kits/a.yml", "kits/b.yml", "kits/d.yml"));
    }

    class Observer {
        final List<Map<String, String>> seen = new ArrayList<>();
        @OnConfigChange(Kit.class) void refresh() { seen.add(values()); }
    }

    @Test
    void configHooksRunWhenTheOnlyFileIsRemovedOrTheFirstIsAdded() throws IOException {
        register();
        Observer observer = new Observer();
        context.registerSingleton("observer", observer);
        Path first = Files.writeString(kits.resolve("a.yml"), "cooldown: 7\n");
        module.reloadWithReport();
        Files.delete(first);
        module.reloadWithReport();
        assertThat(observer.seen).containsExactly(Map.of("kits/a.yml", "7/999"), Map.of());
    }

    @Test
    void configHooksRunOnceForSeveralChanges() throws IOException {
        populate(false);
        Observer observer = new Observer();
        context.registerSingleton("observer", observer);
        Files.move(kits.resolve("a.yml"), kits.resolve("d.yml"));
        module.reloadWithReport();
        assertThat(observer.seen).containsExactly(values());
    }

    @Test
    void aReloadDuringStartupKeepsStagedFiles() throws IOException {
        Path file = kits.resolve("a.yml");
        try (var startup = ConfigManager.beginExternalInitialization(module)) {
            assertThat(ConfigManager.prepareBundledConfig(module, "kits/a.yml", root.toFile(), file,
                    new ByteArrayInputStream("cooldown: 7\n".getBytes(StandardCharsets.UTF_8)))).isTrue();
            register();
            assertThat(file).doesNotExist();
            configs.reloadConfigs(module);
            assertThat(values()).containsKey("kits/a.yml");
            ConfigManager.commitHostInitialization(module);
        }
        assertThat(file).isRegularFile();
    }

    @ConfigEntity("kits/a.yml")
    public static class Single extends Kit {
        public Single(String path) { super(path); }
    }

    @ConfigEntity("kits")
    public static class Other extends Kit {
        @ConfigEntry(path = "display.title") public String title = "";

        public Other(String path) { super(path); }
    }

    @Test
    void aNewFileWarnsAboutUnquotedTextOnlyOnFirstLoad() throws IOException {
        configs.register(module, new Other("kits"));
        Files.writeString(kits.resolve("d.yml"), "display:\n  title: 12:00\n");
        assertThat(module.reloadWithReport().isPartial()).isFalse();
        assertThat(module.getConfigs(Kit.class)).singleElement()
                .satisfies(kit -> assertThat(((Other) kit).title).isEqualTo("720"));
        assertThat(logs).filteredOn(line -> line.contains("not in quotes")).containsExactly(
                "Module 'Kits', file 'kits/d.yml', key 'display.title': 12:00 is not in quotes, "
                        + "so YAML reads it as 720; write '12:00' to keep the text");
        logs.clear();
        assertThat(module.reloadWithReport().isPartial()).isFalse();
        assertThat(logs).noneMatch(line -> line.contains("not in quotes"));
    }

    @Test
    void newFileRefusalsNameTheHostOnceAndSuggestReload() throws IOException {
        configs.register(module, new Other("kits"));
        Files.writeString(kits.resolve("d.yml"), "cooldown: [40");
        Files.writeString(kits.resolve("e.yml"), "cooldown: -5");
        Files.writeString(kits.resolve("f.yml"), "display.title: flat\ndisplay:\n  title: nested\n");
        assertThat(module.reloadWithReport().isPartial()).isTrue();
        assertThat(logs).filteredOn(line -> line.contains("Cannot load kits/d.yml")).singleElement()
                .asString().startsWith("Module 'Kits': Cannot load kits/d.yml: invalid YAML");
        assertThat(logs).anyMatch(line -> line.contains("Cause: configuration file 'kits/e.yml' violates")
                && line.contains("out of range"));
        assertThat(logs).anyMatch(line -> line.contains("Cause: configuration file 'kits/f.yml' writes settings")
                && line.endsWith("Keep one form of each setting."));
        assertThat(logs).filteredOn(line -> line.contains("did not load the new configuration file"))
                .hasSize(2).allSatisfy(line -> assertThat(line).startsWith("Module 'Kits' did not load")
                        .containsOnlyOnce("Module 'Kits'").contains("run /ul reload").doesNotContain("and restart"));
    }

    @Test
    void aSingleFileClassInsideTheDirectoryKeepsItsRules() throws IOException {
        populate(false);
        Single single = new Single("kits/a.yml");
        configs.register(module, single);
        Files.delete(kits.resolve("a.yml"));
        configs.reloadConfigs(module);
        assertThat(module.getConfigs(Kit.class)).contains(single);
        assertThat(single.cooldown).isEqualTo(60);
    }

    @Test
    void theLastRegisteredClassLoadsAddedFiles() throws IOException {
        populate(false);
        configs.register(module, new Other("kits"));
        Files.createFile(kits.resolve("d.yml"));
        configs.reloadConfigs(module);
        assertThat(module.getConfigs(Kit.class)).hasSize(4).hasOnlyElementsOfType(Other.class);
    }

    @Test
    void anUnregisteredOwnerIsForgotten() throws IOException {
        populate(false);
        Files.delete(kits.resolve("a.yml"));
        module.reloadWithReport();
        configs.unregisterAll(module);
        assertThat(configs.loadWarningsForOwner(UltiToolsPlugin.configOwner(module))).isEmpty();
        Files.createFile(kits.resolve("d.yml"));
        configs.reloadConfigs(module);
        assertThat(values()).isEmpty();
    }

    @Test
    void aRefusedRegistrationIsForgotten() throws IOException {
        Files.createFile(kits.resolve("a.yml"));
        Path bad = Files.writeString(kits.resolve("b.yml"), "cooldown: -1\n");
        assertThatThrownBy(this::register).isInstanceOf(ConfigurationException.class);
        Files.delete(bad);
        configs.reloadConfigs(module);
        assertThat(values()).isEmpty();
    }

    @Test
    void anOwnerWithOnlyAnEmptyDirectoryIsFound() throws IOException {
        register();
        assertThat(configs.getAllConfigEntities(module)).isNull();
        assertThat(configs.registeredOwners(module.getClass())).contains(module);
        Files.writeString(kits.resolve("a.yml"), "cooldown: -1\n");
        assertThatThrownBy(() -> configs.register(module, new Other("kits"))).isInstanceOf(ConfigurationException.class);
        assertThat(configs.registeredOwners(module.getClass())).contains(module);
        configs.unregisterAll(module);
        assertThat(configs.registeredOwners(module.getClass())).isEmpty();
    }

    @Test
    void aLinkToAMissingFileIsDroppedOnReload() throws IOException {
        populate(false);
        Path file = kits.resolve("a.yml");
        Files.delete(file);
        Files.createSymbolicLink(file, Path.of("missing"));
        assertThat(module.reloadWithReport().getPartialReasons()).singleElement().asString().endsWith("kits/a.yml");
        assertThat(values()).doesNotContainKey("kits/a.yml");
    }

    @Test
    void moreThanTenNamesAreCounted() throws IOException {
        for (int i = 10; i < 22; i++) { Files.createFile(kits.resolve(i + ".yml")); }
        register();
        Files.move(kits, root.resolve("moved"));
        assertThat(module.reloadWithReport().getPartialReasons()).singleElement().asString()
                .contains("kits/10.yml, kits/11.yml").endsWith("kits/19.yml, +2");
        assertThat(values()).isEmpty();
    }

    private void restrict(Path path, String mode) throws IOException {
        assumeTrue(path.getFileSystem().supportedFileAttributeViews().contains("posix"));
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(mode));
    }

    @Test
    void aDirectoryThatCannotBeListedFailsTheReload() throws IOException {
        populate(false);
        var before = values();
        Files.writeString(kits.resolve("a.yml"), "cooldown: 8\n");
        restrict(kits, "--x------");
        try {
            assumeTrue(!Files.isReadable(kits));
            assertThatThrownBy(module::reloadWithReport).isInstanceOf(ConfigurationException.class)
                    .hasMessageContaining("Cannot list the configuration directory 'kits'");
            assertThat(values()).isEqualTo(before);
        } finally {
            restrict(kits, "rwx------");
        }
    }

    @Test
    void anUnreadableNewFileIsLeftOut() throws IOException {
        register();
        Path file = Files.writeString(kits.resolve("a.yml"), "cooldown: 7\n");
        restrict(file, "---------");
        assumeTrue(!Files.isReadable(file));
        assertThat(module.reloadWithReport().getPartialReasons()).singleElement().asString().endsWith("kits/a.yml");
        assertThat(values()).isEmpty();
    }

    @Test
    void aReadOnlyNewFileIsLoaded() throws IOException {
        register();
        Path file = Files.writeString(kits.resolve("a.yml"), "cooldown: 7\n");
        restrict(file, "r--------");
        assumeTrue(!Files.isWritable(file));
        configs.reloadConfigs(module);
        assertThat(values()).containsEntry("kits/a.yml", "7/999");
    }

    @ConfigEntity("settings") public static class NoArg extends AbstractConfigEntity {
        @ConfigEntry public int cooldown = 60;
        public NoArg() { super("config/config.yml"); }
    }

    @Test
    void explicitYmlEntityPathStillGetsItsFile() throws Exception {
        Files.delete(kits);
        configs.register(module, new Kit("kits/default.yml"));
        assertThat(root.resolve("kits/default.yml")).isRegularFile();
        assertThat(configs.getAllConfigEntities(module)).containsOnlyKeys("kits/default.yml");
    }

    @Test
    void noArgEntityPathStillGetsItsFile() throws Exception {
        configs.register(module, new NoArg());
        assertThat(root.resolve("config/config.yml")).isRegularFile();
        assertThat(configs.getAllConfigEntities(module)).containsOnlyKeys("config/config.yml");
    }

    @Test
    void existingOperatorFileAtTheEntityPathIsStillLoaded() throws Exception {
        Files.createDirectories(root.resolve("config"));
        Files.writeString(root.resolve("config/config.yml"), "cooldown: 7\n");
        configs.register(module, new NoArg());
        assertThat(configs.getConfigEntity(module, NoArg.class)).isNotNull();
        assertThat(configs.getConfigEntity(module, NoArg.class).cooldown).isEqualTo(7);
    }
}
