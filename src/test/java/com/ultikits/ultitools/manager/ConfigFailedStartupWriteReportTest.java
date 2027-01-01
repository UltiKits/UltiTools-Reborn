package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.gson.JsonObject;
import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.abstracts.ConfigFileStubs;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.config.convert.ConverterRegistry;
import com.ultikits.ultitools.exceptions.ConfigurationException;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.TestHelper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

/** A valid file whose startup write failed is not reported as a file that could not be parsed (#1812). */
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class ConfigFailedStartupWriteReportTest {
    private static final String VALID = "limit: 25\n";
    private static final String BROKEN = "limit: [\n";
    @TempDir Path directory;
    private Path file;
    private Set<PosixFilePermission> filePermissions;
    private Set<PosixFilePermission> directoryPermissions;
    private Logger frameworkLogger;
    private UltiToolsPlugin plugin;
    private ConfigManager manager;
    private Values config;

    @ConfigEntity("worlds.yml")
    public static class Values extends AbstractConfigEntity {
        @ConfigEntry(path = "limit") int limit = 10;
        @ConfigEntry(path = "added") String added = "default";
        public Values(String path) { super(path); }
        @Override protected void validateFields() {
            if (limit < 0) { throw new ConfigurationException("limit must not be negative"); }
        }
    }

    @BeforeEach void setUp() throws Exception {
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        frameworkLogger = mock(Logger.class);
        TestHelper.mockUltiToolsInstance(framework -> when(framework.getLogger()).thenReturn(frameworkLogger));
        plugin = mock(UltiToolsPlugin.class);
        when(plugin.getPluginName()).thenReturn("WorldsModule");
        when(plugin.getResourceFolderPath()).thenReturn(directory.toString());
        ConfigFileStubs.stubConfigFolder(plugin, directory.toFile());
        file = directory.resolve("worlds.yml");
        Files.writeString(file, VALID);
        filePermissions = Files.getPosixFilePermissions(file);
        directoryPermissions = Files.getPosixFilePermissions(directory);
        manager = new ConfigManager();
        config = new Values("worlds.yml");
    }

    @AfterEach void tearDown() throws Exception {
        try { allowWrites(); } finally { MockBukkitHelper.safeUnmock(); }
    }

    @ParameterizedTest
    @EnumSource(Startup.class)
    void stopNamesTheFailedWriteAndLeavesTheFileAlone(Startup startup) throws Exception {
        register(startup);
        assertThat(config.limit).as("the valid file was read").isEqualTo(25);
        clearInvocations(frameworkLogger);
        config.limit = 99;
        config.save();
        assertThat(stopReports()).as("the save itself").singleElement().asString()
                .contains(file.toString(), "'limit' were not written", "could not be written when it was last loaded");
        clearInvocations(frameworkLogger);

        manager.reportUnsavedAtStop();

        assertThat(stopReports()).singleElement().asString()
                .contains(file.toString(), "could not be written", "WorldsModule", "were not saved",
                        "Check that the server may write to the file and its folder")
                .doesNotContain("parsed");
        assertThat(Files.readString(file)).isEqualTo(VALID);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void stopNamesAFileThatCouldNotBeReadOrParsed(boolean unreadable) throws Exception {
        Files.writeString(file, BROKEN);
        if (unreadable) { Files.setPosixFilePermissions(file, Set.of()); }
        manager.register(plugin, config);

        manager.reportUnsavedAtStop();

        assertThat(stopReports()).containsExactly("Configuration file " + file.toFile().getAbsolutePath()
                + " could not be read or parsed when it was last loaded, so it was left untouched and module"
                + " WorldsModule's in-memory changes to this configuration were not saved. Fix the file or its"
                + " permissions, then reload or restart.");
        allowWrites();
        assertThat(Files.readString(file)).isEqualTo(BROKEN);
    }

    @Test void aLaterUnparseableReloadReplacesTheCause() throws Exception {
        denyWrites();
        registerBatch();
        allowWrites();
        Files.writeString(file, BROKEN);
        assertThatThrownBy(config::reload).isInstanceOf(ConfigurationException.class);

        manager.reportUnsavedAtStop();

        assertThat(stopReports()).singleElement().asString().contains("could not be read or parsed").doesNotContain("written");
    }

    @Test void aReloadRefusedForItsValuesKeepsTheCause() throws Exception {
        denyWrites();
        registerBatch();
        allowWrites();
        Files.writeString(file, "limit: -1\n");
        assertThatThrownBy(config::reload).isInstanceOf(ConfigurationException.class);

        manager.reportUnsavedAtStop();

        assertThat(stopReports()).singleElement().asString().contains("could not be written").doesNotContain("parsed");
    }

    @Test void aSuccessfulReloadClearsTheCause() throws Exception {
        denyWrites();
        registerBatch();
        allowWrites();
        config.reload();

        manager.reportUnsavedAtStop();

        assertThat(stopReports()).isEmpty();
        config.limit = 99;
        config.save();
        assertThat(Files.readString(file)).contains("limit: 99");
    }

    @Test void refusedEditsNameTheFailedWrite() throws Exception {
        denyWrites();
        registerBatch();
        JsonObject change = new JsonObject();
        change.addProperty("limit", 2);

        assertThatThrownBy(() -> config.updateProperties(change)).isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("[ULTI-5012]").hasMessageContaining("could not be written")
                .hasMessageNotContaining("unparseable");
        config.limit = 99;
        assertThatThrownBy(() -> config.saveOperatorChange("limit"))
                .hasMessageContaining("could not be written").hasMessageNotContaining("parsed");
        assertThat(Files.readString(file)).isEqualTo(VALID);
    }

    /** Registration through a scanned package, during a module's prepared startup, and on its own. */
    enum Startup { BATCH, PREPARED, SINGLE }

    @ParameterizedTest
    @EnumSource(Startup.class)
    void aFailedStartupWriteKeepsThePresenceOfTheKeysThatWereRead(Startup startup) throws Exception {
        String content = "limit: 25\nextra:\n  nested: null\n";
        Files.writeString(file, content);
        register(startup);

        assertThat(Files.readString(file)).as("the startup write failed").isEqualTo(content);
        assertThat(config.isPresentInFile("limit")).isTrue();
        assertThat(config.isPresentInFile("extra.nested")).isTrue();
        assertThat(config.isPresentInFile("added")).as("the key that could not be written").isFalse();
    }

    @ParameterizedTest
    @EnumSource(Startup.class)
    void presenceFollowsTheReloadsAfterAFailedStartupWrite(Startup startup) throws Exception {
        register(startup);
        allowWrites();
        Files.writeString(file, "limit: -1\nadded: x\n");
        assertThatThrownBy(config::reload).isInstanceOf(ConfigurationException.class);
        assertThat(config.isPresentInFile("limit")).as("a refused value keeps the last read").isTrue();
        assertThat(config.isPresentInFile("added")).isFalse();

        Files.writeString(file, BROKEN);
        assertThatThrownBy(config::reload).isInstanceOf(ConfigurationException.class);
        assertThat(config.isPresentInFile("limit")).as("an unparseable file reports nothing").isFalse();

        Files.writeString(file, "added: x\n");
        config.reload();
        assertThat(config.isPresentInFile("limit")).isFalse();
        assertThat(config.isPresentInFile("added")).isTrue();
    }

    /** The values read before the write failed are the baseline the next reload compares with (#1959). */
    @ParameterizedTest
    @EnumSource(Startup.class)
    void aKeyRemovedAfterAFailedStartupWriteReturnsToItsDefaultOnReload(Startup startup) throws Exception {
        register(startup);
        assertThat(config.limit).isEqualTo(25);
        allowWrites();
        String edited = "# by hand\nadded:   'x'\nextra: 1.50\n";
        Files.writeString(file, edited);

        config.reload();

        assertThat(config.limit).as("the declared default").isEqualTo(10);
        assertThat(config.added).isEqualTo("x");
        assertThat(Files.readString(file)).as("a reload writes nothing").isEqualTo(edited);
        assertThat(config.unsavedEntryPaths()).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(Startup.class)
    void aModuleChangeAfterAFailedStartupWriteSurvivesTheReload(Startup startup) throws Exception {
        register(startup);
        config.limit = 99;
        allowWrites();
        String edited = "# by hand\nlimit: 25\nextra: 1.50 # mine\n";
        Files.writeString(file, edited);

        config.reload();

        assertThat(config.limit).as("the unsaved change").isEqualTo(99);
        assertThat(Files.readString(file)).as("a reload writes nothing").isEqualTo(edited);
        config.save();
        assertThat(Files.readString(file)).isEqualTo(edited.replace("25", "99"));
    }

    @ParameterizedTest
    @EnumSource(Startup.class)
    void onlyASuccessfulReloadCompletesAFailedInitialization(Startup startup) throws Exception {
        register(startup);
        boolean incomplete = config.isLastInitIncomplete();
        allowWrites();
        Files.writeString(file, "limit: -1\n");
        assertThatThrownBy(config::reload).isInstanceOf(ConfigurationException.class);
        assertThat(config.isLastInitIncomplete()).as("after a refused reload").isEqualTo(incomplete);

        Files.writeString(file, VALID);
        config.reload();

        assertThat(config.isLastInitIncomplete()).as("after a reload that read and validated the file").isFalse();
    }

    @Test void aMissingFileThatCannotBeCreatedHasNoPresence() throws Exception {
        Files.delete(file);
        Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("r-x------"));
        manager.register(plugin, config);
        assertThat(file).as("the startup write failed").doesNotExist();
        Files.setPosixFilePermissions(directory, directoryPermissions);
        Files.writeString(file, VALID);

        assertThat(config.isPresentInFile("limit")).isFalse();
    }

    private void register(Startup startup) throws Exception {
        denyWrites();
        switch (startup) {
            case BATCH -> registerBatch();
            case PREPARED -> registerDuringPreparedStartup();
            case SINGLE -> manager.register(plugin, config);
            default -> throw new IllegalArgumentException("Unexpected startup: " + startup);
        }
    }

    private void registerBatch() {
        try (MockedStatic<ConverterRegistry> registry = mockStatic(ConverterRegistry.class, CALLS_REAL_METHODS)) {
            registry.when(() -> ConverterRegistry.prepareSelectedConfigs(plugin, new String[]{"batch"},
                    getClass().getClassLoader())).thenReturn(new LinkedHashSet<>(List.of(Values.class)));
            manager.registerAll(plugin, "batch", getClass().getClassLoader());
        }
        config = manager.getConfigEntity(plugin, Values.class);
    }

    private void registerDuringPreparedStartup() throws Exception {
        try (var startup = ConfigManager.beginModuleInitialization(plugin.getClass().asSubclass(UltiToolsPlugin.class))) {
            ConfigManager.claimModuleInitialization(plugin);
            manager.register(plugin, config);
            ConfigManager.commitHostInitialization(plugin);
        }
    }

    private void denyWrites() throws Exception {
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("r--------"));
        Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("r-x------"));
        assertThat(Files.isWritable(file)).as("the write failure must be active, not skipped").isFalse();
    }

    private void allowWrites() throws Exception {
        Files.setPosixFilePermissions(directory, directoryPermissions);
        Files.setPosixFilePermissions(file, filePermissions);
    }

    private List<String> stopReports() {
        ArgumentCaptor<String> messages = ArgumentCaptor.forClass(String.class);
        verify(frameworkLogger, atLeast(0)).log(eq(Level.WARNING), messages.capture());
        return messages.getAllValues();
    }
}
