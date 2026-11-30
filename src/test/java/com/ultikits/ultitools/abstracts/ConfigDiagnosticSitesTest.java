package com.ultikits.ultitools.abstracts;

import com.google.gson.JsonObject;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.annotations.config.NotEmpty;
import com.ultikits.ultitools.config.EntryPresence;
import com.ultikits.ultitools.config.convert.ConversionException;
import com.ultikits.ultitools.config.convert.ConverterRegistry;
import com.ultikits.ultitools.exceptions.ConfigurationException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.manager.ConfigManager;
import com.ultikits.ultitools.utils.ReflectionUtil;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static com.ultikits.ultitools.exceptions.ErrorCode.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ConfigDiagnosticSitesTest {
    private static final String FILE = "settings.yml";
    private static final String INITIAL = "# {settings.limit}\nlimit: 1\nentries: {first: 3}\nitems: [4]\n";
    private static final String BROKEN = "limit: [\n";
    private static final String KEY = "'limit'";
    @TempDir Path directory;
    private Path file;
    private UltiToolsPlugin plugin;
    private Values config;

    @BeforeEach
    void setUp() {
        file = directory.resolve(FILE);
        plugin = module(directory);
        config = new Values(FILE);
    }

    private static UltiToolsPlugin module(Path root) {
        UltiToolsPlugin owner = mock(UltiToolsPlugin.class);
        when(owner.getPluginName()).thenReturn("Fixture");
        when(owner.getResourceFolderPath()).thenReturn(root.toString());
        when(owner.getConfigFile(FILE)).thenReturn(root.resolve(FILE).toFile());
        return owner;
    }

    private void init() throws IOException {
        Files.writeString(file, INITIAL);
        config.init(plugin);
    }

    private static Consumer<String> matchesDiagnostic(ErrorCode code, String... subject) {
        return message -> {
            String[] parts = message.split("\n", -1);
            assertThat(parts).hasSize(3);
            assertThat(parts[0]).startsWith("[" + code.getFormattedCode() + "] What happened: ").contains(subject);
            assertThat(parts[1]).isEqualTo("How to fix: " + code.getFixText());
            assertThat(parts[2]).isEqualTo("Where to read: META-INF/ultitools-docs/errors/"
                    + code.getFormattedCode() + ".md in the UltiTools-API JAR");
        };
    }

    private static void diagnostic(ErrorCode code, ConfigurationException failure, String... subject) {
        assertThat(failure.getMessage()).satisfies(matchesDiagnostic(code, subject));
        assertThat(failure.getErrorCode()).isSameAs(code);
    }

    @Test void saveRefusesNewlyMalformedFile() throws IOException {
        init();
        config.limit = 2;
        Files.writeString(file, BROKEN);
        var failure = assertThrowsExactly(IOException.class, config::save);
        assertThat(failure.getMessage()).satisfies(
                matchesDiagnostic(CONFIG_EDIT_REQUIRES_RELOAD, FILE, "UNPARSEABLE"));
        assertThat(Files.readString(file)).isEqualTo(BROKEN);
    }

    @Test void explicitSaveNeedsEntries() throws IOException {
        init();
        var failure = assertThrowsExactly(IllegalArgumentException.class, config::saveOperatorChange);
        assertThat(failure.getMessage()).satisfies(
                matchesDiagnostic(CONFIG_WRITE_ENTRIES_MISSING, FILE, "at least one"));
    }

    @Test void mapEditRequiresPresencePrecondition() {
        var failure = assertThrowsExactly(IllegalArgumentException.class,
                () -> config.saveOperatorMapEntry((EntryPresence) null, "entries", "first"));
        assertThat(failure.getMessage()).satisfies(
                matchesDiagnostic(CONFIG_MAP_ENTRY_INVALID, FILE, "'entries'", "EntryPresence.MUST_BE_ABSENT"));
    }

    @Test void mapEditRequiresMapField() throws IOException {
        init();
        var failure = assertThrowsExactly(IllegalArgumentException.class, () -> config.saveOperatorMapEntry("limit", "first"));
        assertThat(failure.getMessage()).satisfies(
                matchesDiagnostic(CONFIG_MAP_ENTRY_INVALID, FILE, KEY, "not a map"));
    }

    @Test void mapEditRequiresKeyPath() throws IOException {
        init();
        var failure = assertThrowsExactly(IllegalArgumentException.class, () -> config.saveOperatorMapEntry("entries"));
        assertThat(failure.getMessage()).satisfies(
                matchesDiagnostic(CONFIG_MAP_ENTRY_INVALID, FILE, "'entries'", "entry"));
    }

    @Test void mapEditRejectsNullKey() throws IOException {
        init();
        var failure = assertThrowsExactly(IllegalArgumentException.class,
                () -> config.saveOperatorMapEntry("entries", (String) null));
        assertThat(failure.getMessage()).satisfies(
                matchesDiagnostic(CONFIG_MAP_ENTRY_INVALID, FILE, "'entries'", "null"));
    }

    @Test void mapEditCannotSplitScalarEntry() throws IOException {
        init();
        var failure = assertThrowsExactly(IllegalArgumentException.class,
                () -> config.saveOperatorMapEntry("entries", "first", "nested"));
        assertThat(failure.getMessage()).satisfies(
                matchesDiagnostic(CONFIG_MAP_ENTRY_INVALID, FILE, "'entries'", "first", "nested", "not a map"));
    }

    @Test void operatorWriteRequiresInitializedEntity() {
        var failure = assertThrowsExactly(IllegalStateException.class, () -> config.saveOperatorChange("limit"));
        assertThat(failure.getMessage()).satisfies(
                matchesDiagnostic(CONFIG_ENTITY_NOT_INITIALIZED, FILE, Values.class.getName(), "not initialized"));
    }

    @Test void operatorWriteThrowsOnWrongThread() throws IOException {
        init();
        try (var bukkit = offThread(mock(Logger.class))) {
            var failure = assertThrowsExactly(IllegalStateException.class, () -> config.saveOperatorChange("limit"));
            assertThat(failure.getMessage()).satisfies(
                    matchesDiagnostic(CONFIG_OPERATION_WRONG_THREAD, FILE, "server thread"));
        }
    }

    @Test void operatorWriteRejectsUndeclaredEntry() throws IOException {
        init();
        var failure = assertThrowsExactly(IllegalArgumentException.class, () -> config.saveOperatorChange("unknown"));
        assertThat(failure.getMessage()).satisfies(
                matchesDiagnostic(CONFIG_ENTRY_UNDECLARED, FILE, "'unknown'", "not a declared"));
    }

    @Test void serializationFailureRetainsConverterCause() throws IOException, ConversionException {
        init();
        ConversionException cause = conversionFailure("serialize");
        ConverterRegistry registry = spy(new ConverterRegistry(ConverterRegistry.framework()));
        config.limit = 2;
        doThrow(cause).when(registry).toPlainResult(eq(2), any(), eq(FILE), eq(List.of("limit")), any(), any());
        try (var ignored = registry(registry)) {
            var failure = assertThrowsExactly(ConfigurationException.class, config::save);
            diagnostic(CONFIG_VALUE_SERIALIZATION_FAILED, failure, FILE, KEY, "serialize");
            assertThat(failure).hasCause(cause);
        }
    }

    @Test void mergedConversionFailureRetainsCauseAndRunningValue() throws IOException, ConversionException {
        init();
        config.limit = 2;
        ConversionException cause = conversionFailure("merged value");
        ConverterRegistry registry = spy(new ConverterRegistry(ConverterRegistry.framework()));
        doThrow(cause).when(registry).fromPlainResult(eq(2), any(), eq(FILE), eq(List.of("limit")), any());
        try (var ignored = registry(registry)) {
            var failure = assertThrowsExactly(ConfigurationException.class, config::reload);
            diagnostic(CONFIG_MERGED_VALUE_CONVERSION_FAILED, failure, FILE, KEY, "merged value");
            assertThat(failure).hasCause(cause);
            assertThat(config.limit).isEqualTo(2);
            assertThat(Files.readString(file)).isEqualTo(INITIAL);
        }
    }

    @Test void defaultConversionFailureWhenOperatorDeletesKey() throws IOException, ConversionException {
        init();
        String edited = INITIAL.replace("limit: 1\n", "");
        Files.writeString(file, edited);
        ConversionException cause = conversionFailure("deleted key default");
        ConverterRegistry registry = spy(new ConverterRegistry(ConverterRegistry.framework()));
        doThrow(cause).when(registry).fromPlainResult(eq(7), any(), eq(FILE), eq(List.of("limit")), any());
        try (var ignored = registry(registry)) {
            var failure = assertThrowsExactly(ConfigurationException.class, config::reload);
            diagnostic(CONFIG_DEFAULT_CONVERSION_FAILED, failure, FILE, KEY, "deleted key default");
            assertThat(failure.toString()).isEqualTo("ConfigurationException: " + failure.getMessage());
            assertThat(failure).hasCause(cause);
            assertThat(Files.readString(file)).isEqualTo(edited);
        }
    }

    @Test void panelEditRefusesFileThatFailedLoad() throws IOException {
        Files.writeString(file, BROKEN);
        config.init(plugin);
        JsonObject change = new JsonObject();
        change.addProperty("limit", 2);
        var failure = assertThrowsExactly(ConfigurationException.class, () -> config.updateProperties(change));
        diagnostic(CONFIG_EDIT_REQUIRES_RELOAD, failure, FILE, "unreadable or unparseable");
        assertThat(Files.readString(file)).isEqualTo(BROKEN);
    }

    @Test void panelEditRefusesUnknownKeys() throws IOException {
        init();
        JsonObject change = new JsonObject();
        change.addProperty("unknown", 2);
        var failure = assertThrowsExactly(ConfigurationException.class, () -> config.updateProperties(change));
        diagnostic(CONFIG_UPDATE_VALUES_REFUSED, failure, FILE, "'unknown'", "no declared entry");
        assertThat(Files.readString(file)).isEqualTo(INITIAL);
    }

    @Test void defaultConversionFailureAfterStoredValueIsRejected() throws IOException, ConversionException {
        init();
        String edited = INITIAL.replace("limit: 1", "limit: invalid");
        Files.writeString(file, edited);
        ConversionException cause = conversionFailure("unusable fallback");
        ConverterRegistry registry = spy(new ConverterRegistry(ConverterRegistry.framework()));
        doThrow(cause).when(registry).fromPlainResult(eq(7), any(), eq(FILE), eq(List.of("limit")), any());
        try (var ignored = registry(registry)) {
            var failure = assertThrowsExactly(ConfigurationException.class, config::reload);
            diagnostic(CONFIG_DEFAULT_CONVERSION_FAILED, failure, FILE, KEY, "unusable fallback");
            assertThat(failure).hasCause(cause);
            assertThat(Files.readString(file)).isEqualTo(edited);
        }
    }

    @Test void defaultConversionFailureForNotEmptyContainer() throws IOException, ConversionException {
        String edited = INITIAL.replace("items: [4]", "items: []");
        Files.writeString(file, edited);
        ConversionException cause = new ConversionException("invalid nonempty default", FILE, List.of("items"), List.class);
        ConverterRegistry registry = spy(new ConverterRegistry(ConverterRegistry.framework()));
        doThrow(cause).when(registry).fromPlainResult(eq(List.of(9)), any(), eq(FILE), eq(List.of("items")), any());
        try (var ignored = registry(registry)) {
            var failure = assertThrowsExactly(ConfigurationException.class, () -> config.init(plugin));
            diagnostic(CONFIG_DEFAULT_CONVERSION_FAILED, failure, FILE, "'items'", "invalid nonempty default");
            assertThat(failure).hasCause(cause);
            assertThat(Files.readString(file)).isEqualTo(edited);
        }
    }

    @Test void reloadRequiresInitializedEntity() {
        var failure = assertThrowsExactly(IllegalStateException.class, config::reload);
        assertThat(failure.getMessage()).satisfies(
                matchesDiagnostic(CONFIG_ENTITY_NOT_INITIALIZED, FILE, Values.class.getName(), "not initialized"));
    }

    @Test void saveWarnsWhenOperatorChangedSameKey() throws IOException {
        init();
        config.limit = 2;
        String edited = INITIAL.replace("limit: 1", "limit: 3");
        Files.writeString(file, edited);
        UltiTools framework = mock(UltiTools.class);
        Logger logger = mock(Logger.class);
        when(framework.getLogger()).thenReturn(logger);
        try (var core = mockStatic(UltiTools.class, CALLS_REAL_METHODS)) {
            core.when(UltiTools::getInstance).thenReturn(framework);
            config.save();
            var warning = org.mockito.ArgumentCaptor.forClass(String.class);
            verify(logger).log(eq(Level.WARNING), warning.capture());
            assertThat(warning.getValue()).satisfies(
                    matchesDiagnostic(CONFIG_MODULE_CHANGE_CONFLICT, FILE, KEY, "were not written"));
        }
        assertThat(Files.readString(file)).isEqualTo(edited);
        assertThat(config.limit).isEqualTo(2);
    }

    @Test void savesCollectionWithoutNullElements() throws IOException {
        init();
        config.items = Arrays.asList(4, null, 5);
        try (var capture = new Warnings()) {
            config.save();
            assertThat(capture.message("omitted null")).satisfies(
                    matchesDiagnostic(CONFIG_NULL_ELEMENTS_OMITTED, FILE, "'items'", "[1]"));
        }
    }

    @Test void missingCommentKeyWarnsDuringInitialization() throws IOException {
        try (var capture = new Warnings()) {
            config.init(plugin);
            assertThat(capture.message("missing comment catalogue key")).satisfies(
                    matchesDiagnostic(CONFIG_COMMENT_KEY_MISSING, FILE, KEY, "'settings.limit'", "Fixture"));
        }
    }

    @Test void reloadWarnsWhenOperatorValueWins() throws IOException {
        init();
        config.limit = 2;
        Files.writeString(file, INITIAL.replace("limit: 1", "limit: 3"));
        try (var capture = new Warnings()) {
            config.reload();
            assertThat(capture.message("file wins")).satisfies(
                    matchesDiagnostic(CONFIG_MODULE_CHANGE_CONFLICT, FILE, KEY));
            assertThat(config.limit).isEqualTo(3);
        }
    }

    @Test void invalidStoredValueWarnsDuringInitialization() throws IOException {
        String edited = INITIAL.replace("limit: 1", "limit: invalid");
        Files.writeString(file, edited);
        try (var capture = new Warnings()) {
            config.init(plugin);
            assertThat(capture.message("skipped or using the declared default")).satisfies(
                    matchesDiagnostic(CONFIG_STORED_VALUE_CONVERSION_FAILED, FILE, KEY, "invalid"));
            assertThat(Files.readString(file)).isEqualTo(edited);
            assertThat(config.limit).isEqualTo(7);
        }
    }

    @Test void inaccessibleFieldWarnsAndRetainsReflectiveCause() throws IllegalAccessException {
        // Inject the defensive branch's reflection failure without changing Java access rights or product code.
        Field field = mock(Field.class);
        IllegalAccessException cause = new IllegalAccessException("test access failure");
        when(field.isAnnotationPresent(ConfigEntry.class)).thenReturn(true);
        when(field.getName()).thenReturn("limit");
        when(field.getDeclaringClass()).thenAnswer(ignored -> Values.class);
        ConfigEntry entry = mock(ConfigEntry.class);
        when(entry.path()).thenReturn("limit");
        when(field.getAnnotation(ConfigEntry.class)).thenReturn(entry);
        when(field.get(config)).thenThrow(cause);
        try (var util = mockStatic(ReflectionUtil.class, CALLS_REAL_METHODS); var capture = new Warnings()) {
            util.when(() -> ReflectionUtil.getFields(Values.class)).thenReturn(new Field[]{field});
            config.validateFields();
            LogRecord record = capture.record("validate field");
            assertThat(record.getMessage()).satisfies(
                    matchesDiagnostic(CONFIG_VALIDATION_FAILED, FILE, KEY, "limit"));
            assertThat(record.getThrown()).isSameAs(cause);
        }
    }

    @Test void emptyNotEmptyContainerWarnsAndUsesInMemoryDefault() throws IOException {
        String edited = INITIAL.replace("items: [4]", "items: []");
        Files.writeString(file, edited);
        try (var capture = new Warnings()) {
            config.init(plugin);
            assertThat(capture.message("declared @NotEmpty")).satisfies(
                    matchesDiagnostic(CONFIG_VALIDATION_FAILED, FILE, "'items'", "in memory"));
            assertThat(config.items).containsExactly(9);
            assertThat(Files.readString(file)).isEqualTo(edited);
        }
    }

    @Test void registryOperationThrowsOnWrongThread() {
        try (var ignored = offThread(mock(Logger.class))) {
            var failure = assertThrowsExactly(IllegalStateException.class, () -> new ConfigManager().loadFromJson(FILE, "{}"));
            assertThat(failure.getMessage()).satisfies(
                    matchesDiagnostic(CONFIG_OPERATION_WRONG_THREAD, "loadFromJson", "'" + FILE + "'", "server thread"));
        }
    }

    @Test void registryRefusalWarnsOnWrongThread() throws IOException {
        init();
        Logger logger = mock(Logger.class);
        try (var ignored = offThread(logger)) {
            config.reload();
            var warning = org.mockito.ArgumentCaptor.forClass(String.class);
            verify(logger).log(eq(Level.WARNING), warning.capture());
            assertThat(warning.getValue()).satisfies(
                    matchesDiagnostic(CONFIG_OPERATION_WRONG_THREAD, "reload", FILE, "Fixture", "operation refused"));
        }
    }

    @Test void registryUpdateRejectsUnregisteredPath() {
        var failure = assertThrowsExactly(IOException.class, () -> new ConfigManager().loadFromJson(FILE, "{}"));
        assertThat(failure.getMessage()).satisfies(
                matchesDiagnostic(CONFIG_ENTITY_PATH_UNREGISTERED, "'" + FILE + "'", "No registered config"));
    }

    @Test void registryUpdateRejectsAmbiguousPath() throws IOException {
        var manager = new ConfigManager();
        manager.register(plugin, config);
        manager.register(module(Files.createDirectory(directory.resolve("other"))), new Values(FILE));
        var failure = assertThrowsExactly(IOException.class, () -> manager.loadFromJson(FILE, "{}"));
        assertThat(failure.getMessage()).satisfies(
                matchesDiagnostic(CONFIG_ENTITY_PATH_AMBIGUOUS, "'" + FILE + "'", "ambiguous across plugins"));
    }

    @Test void shutdownWarnsAndDoesNotSaveUnsavedKey() throws IOException {
        Files.writeString(file, INITIAL);
        var manager = new ConfigManager();
        manager.register(plugin, config);
        config.limit = 3;
        Logger logger = mock(Logger.class);
        UltiTools framework = mock(UltiTools.class);
        when(framework.getLogger()).thenReturn(logger);
        try (var core = mockStatic(UltiTools.class)) {
            core.when(UltiTools::getInstance).thenReturn(framework);
            manager.saveAll();
            var warning = org.mockito.ArgumentCaptor.forClass(String.class);
            verify(logger).log(eq(Level.WARNING), warning.capture());
            assertThat(warning.getValue()).satisfies(
                    matchesDiagnostic(CONFIG_UNSAVED_CHANGES_DROPPED, FILE, KEY, "never saved", "Fixture"));
        }
        assertThat(Files.readString(file)).isEqualTo(INITIAL);
    }

    @Test void moduleSaveRejectsUnregisteredPath() throws IOException {
        try (var core = mockStatic(UltiTools.class)) {
            UltiToolsPlugin owner = spyOwner(new ConfigManager(), core);
            var failure = assertThrowsExactly(IllegalStateException.class, () -> owner.saveConfig(FILE, Values.class));
            assertThat(failure.getMessage()).satisfies(
                    matchesDiagnostic(CONFIG_ENTITY_PATH_UNREGISTERED, "'" + FILE + "'", "Fixture"));
        }
    }

    @Test void moduleSaveRejectsWrongRegisteredType() throws IOException {
        var manager = new ConfigManager();
        try (var core = mockStatic(UltiTools.class)) {
            UltiToolsPlugin owner = spyOwner(manager, core);
            manager.register(owner, config);
            var failure = assertThrowsExactly(ClassCastException.class, () -> owner.saveConfig(FILE, OtherValues.class));
            assertThat(failure.getMessage()).satisfies(
                    matchesDiagnostic(CONFIG_ENTITY_TYPE_MISMATCH, "'" + FILE + "'", "Fixture",
                    "expected " + OtherValues.class.getName(), "found " + Values.class.getName()));
        }
    }

    private UltiToolsPlugin spyOwner(ConfigManager manager, MockedStatic<UltiTools> core) throws IOException {
        UltiTools framework = mock(UltiTools.class);
        when(framework.getConfigManager()).thenReturn(manager);
        core.when(UltiTools::getInstance).thenReturn(framework);
        doCallRealMethod().when(plugin).saveConfig(anyString(), any());
        return plugin;
    }

    private static MockedStatic<ConverterRegistry> registry(ConverterRegistry registry) {
        var override = mockStatic(ConverterRegistry.class, CALLS_REAL_METHODS);
        override.when(() -> ConverterRegistry.forModule(any())).thenReturn(registry);
        return override;
    }

    private static ConversionException conversionFailure(String reason) {
        return new ConversionException(reason, FILE, List.of("limit"), Integer.class);
    }

    private static MockedStatic<Bukkit> offThread(Logger logger) {
        var bukkit = mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getServer).thenReturn(mock(Server.class));
        bukkit.when(Bukkit::getLogger).thenReturn(logger);
        return bukkit;
    }

    @ConfigEntity(FILE)
    public static class Values extends AbstractConfigEntity {
        @ConfigEntry(comment = "{settings.limit}") int limit = 7;
        @ConfigEntry Map<String, Integer> entries = new LinkedHashMap<>();
        @ConfigEntry @NotEmpty List<Integer> items = List.of(9);
        public Values(String file) { super(file); }
    }

    public static class OtherValues extends AbstractConfigEntity {
        public OtherValues(String file) { super(file); }
    }

    private static final class Warnings extends Handler implements AutoCloseable {
        private final Logger logger = Logger.getLogger(AbstractConfigEntity.class.getName());
        private final List<LogRecord> records = new java.util.ArrayList<>();
        private Warnings() { logger.addHandler(this); }
        @Override public void publish(LogRecord record) { records.add(record); }
        @Override public void flush() { /* No buffer. */ }
        @Override public void close() { logger.removeHandler(this); }
        LogRecord record(String fragment) {
            var found = records.stream().filter(r -> r.getLevel() == Level.WARNING && r.getMessage().contains(fragment)).toList();
            assertThat(found).hasSize(1);
            return found.getFirst();
        }
        String message(String fragment) { return record(fragment).getMessage(); }
    }
}
