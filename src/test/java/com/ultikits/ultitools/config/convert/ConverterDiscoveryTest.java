package com.ultikits.ultitools.config.convert;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;

import java.lang.annotation.Annotation;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.abstracts.ConfigFileStubs;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.annotations.EnableAutoRegister;
import org.bukkit.configuration.file.YamlConfiguration;
import com.ultikits.ultitools.exceptions.ConfigurationException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.manager.ConfigManager;
import com.ultikits.ultitools.manager.PluginManager;
import com.ultikits.ultitools.utils.TestHelper;

@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class ConverterDiscoveryTest {
    private static final String FIRST = "fixture.first";
    private static final String SECOND = "fixture.second";
    private static UltiToolsPlugin constructingPlugin;
    private static boolean constructed;
    private static int manualCalls;

    @TempDir
    Path directory;
    private UltiToolsPlugin plugin;

    @BeforeEach
    void setUp() throws Exception {
        TestHelper.mockUltiToolsInstance();
        plugin = mock(UltiToolsPlugin.class);
        lenient().when(plugin.getPluginName()).thenReturn("FixtureModule");
        lenient().when(plugin.getResourceFolderPath()).thenReturn(directory.toString());
        ConfigFileStubs.stubConfigFolder(plugin, directory.toFile());
        constructingPlugin = plugin;
        constructed = false;
        manualCalls = 0;
        TestHelper.mockUltiToolsInstance(ultiTools -> {
            YamlConfiguration config = new YamlConfiguration();
            config.set("language", "en");
            lenient().when(ultiTools.getConfig()).thenReturn(config);
            lenient().when(ultiTools.getLogger()).thenReturn(java.util.logging.Logger.getAnonymousLogger());
            lenient().when(ultiTools.getConfigManager()).thenReturn(new ConfigManager());
        });
    }

    @Test
    void allPackagesConvertersExistBeforeFirstEntityConstructor() {
        try (MockedStatic<ConfigSourceScan> scanner = scanner(ValidConverter.class, GoodConfig.class)) {
            ConfigManager manager = new ConfigManager();
            manager.registerAll(plugin, new String[]{FIRST, SECOND}, getClass().getClassLoader());
            assertThat(constructed).isTrue();
            assertThat(manager.getAllConfigEntities(plugin)).containsKey("config/good.yml");
            ConverterRegistry prepared = ConverterRegistry.forModule(plugin);
            manager.registerAll(plugin, new String[]{FIRST, SECOND}, getClass().getClassLoader());
            assertThat(ConverterRegistry.forModule(plugin)).isSameAs(prepared);
        }
    }

    @Test
    void missingTypeRefusesBeforeConstructorOrFileCreation() {
        try (MockedStatic<ConfigSourceScan> scanner = scanner(null, BadConfig.class)) {
            var failure = org.junit.jupiter.api.Assertions.assertThrowsExactly(ConfigurationException.class, () -> new ConfigManager().registerAll(plugin,
                    new String[]{FIRST, SECOND}, getClass().getClassLoader()));
            assertDiagnostic(ErrorCode.CONFIG_CONVERTER_MISSING, failure);
            assertThat(failure)
                    .hasMessageContaining("no config converter for")
                    .hasMessageContaining(Value.class.getName())
                    .hasMessageContaining("Map<String, Object>");
            assertThat(constructed).isFalse();
            assertThat(Files.exists(directory.resolve("config/bad.yml"))).isFalse();
            assertThat(ConverterRegistry.hasModule(plugin)).isTrue();
        }
    }

    @Test
    void converterRequiresPublicNoArgumentConstructorAndPreparationIsAtomic() {
        try (MockedStatic<ConfigSourceScan> scanner = scanner(PrivateConverter.class, null)) {
            var failure = org.junit.jupiter.api.Assertions.assertThrowsExactly(ConfigurationException.class, () -> ConverterRegistry.prepareModule(plugin,
                    new String[]{FIRST, SECOND}, getClass().getClassLoader()));
            assertDiagnostic(ErrorCode.CONFIG_CONVERTER_DECLARATION_INVALID, failure);
            assertThat(failure)
                    .hasMessageContaining(PrivateConverter.class.getName())
                    .hasMessageContaining("does not declare a public no-argument constructor");
            assertThat(ConverterRegistry.hasModule(plugin)).isFalse();
        }
    }

    @Test
    void annotatedClassMustImplementConverterInterface() {
        try (MockedStatic<ConfigSourceScan> scanner = scanner(NotAConverter.class, null)) {
            var failure = org.junit.jupiter.api.Assertions.assertThrowsExactly(ConfigurationException.class,
                    () -> ConverterRegistry.prepareModule(plugin, new String[]{SECOND}, getClass().getClassLoader()));
            assertDiagnostic(ErrorCode.CONFIG_CONVERTER_DECLARATION_INVALID, failure);
            assertThat(failure.getMessage().lines().findFirst().orElseThrow())
                    .contains(NotAConverter.class.getName(), "must implement ConfigConverter");
            assertThat(ConverterRegistry.hasModule(plugin)).isFalse();
        }
    }

    private static void assertDiagnostic(ErrorCode code, ConfigurationException failure) {
        var parts = failure.getMessage().lines().toList();
        assertThat(parts).hasSize(3);
        assertThat(parts.get(0)).startsWith("[" + code.getFormattedCode() + "] What happened: ");
        assertThat(parts.get(1)).isEqualTo("How to fix: " + code.getFixText());
        assertThat(parts.get(2)).isEqualTo("Where to read: META-INF/ultitools-docs/errors/"
                + code.getFormattedCode() + ".md in the UltiTools-API JAR");
        assertThat(failure.getErrorCode()).isSameAs(code);
    }

    @ConfigConverterFor(Value.class)
    public static class NotAConverter { }

    @Test
    void duplicateExactTypeFailsNamingBothClassesWithoutPublishingRegistry() {
        try (MockedStatic<ConfigSourceScan> scanner = mockStatic(ConfigSourceScan.class)) {
            scanner.when(() -> ConfigSourceScan.scanAnnotatedClasses(any(), anyString(), any(), any(), anyString()))
                    .thenAnswer(call -> call.getArgument(0) == ConfigConverterFor.class
                            ? new HashSet<>(java.util.Arrays.asList(ValidConverter.class, DuplicateConverter.class))
                            : Collections.emptySet());
            var failure = org.junit.jupiter.api.Assertions.assertThrowsExactly(ConfigurationException.class, () -> ConverterRegistry.prepareModule(plugin,
                    new String[]{FIRST}, getClass().getClassLoader()));
            assertDiagnostic(ErrorCode.CONFIG_CONVERTER_DUPLICATE, failure);
            assertThat(failure)
                    .hasMessageContaining(ValidConverter.class.getName())
                    .hasMessageContaining(DuplicateConverter.class.getName());
            assertThat(ConverterRegistry.hasModule(plugin)).isFalse();
        }
    }

    @Test
    void directRegistrationChecksBeforeInit() throws Exception {
        BadConfig config = new BadConfig("config/bad.yml");
        try (MockedStatic<ConfigSourceScan> scanner = scanner(null, null)) {
            assertThatThrownBy(() -> new ConfigManager().register(plugin, config))
                    .isInstanceOf(ConfigurationException.class)
                    .hasMessageContaining(Value.class.getName());
            assertThat(Files.exists(directory.resolve("config/bad.yml"))).isFalse();
        }
    }

    @Test
    void connectorConstructorChecksTypesBeforeLanguageOrResourceExtraction() {
        try (MockedStatic<ConfigSourceScan> scanner = scanner(null, BadConfig.class)) {
            assertThatThrownBy(() -> new Connector(directory.toString()))
                    .isInstanceOf(ConfigurationException.class)
                    .hasMessageContaining(Value.class.getName());
            assertThat(constructed).isFalse();
            assertThat(Files.exists(directory.resolve("config/bad.yml"))).isFalse();
        }
    }

    @Test
    void disabledAutoRegistrationIgnoresUnusedEntitiesButDiscoversConverters() {
        try (MockedStatic<ConfigSourceScan> scanner = scanner(ValidConverter.class, BadConfig.class)) {
            scanner.when(() -> ConfigSourceScan.scanAnnotatedClasses(any(), anyString(), any(), any(), anyString()))
                    .thenAnswer(call -> call.getArgument(0) == ConfigConverterFor.class
                            ? Collections.singleton(ValidConverter.class) : Collections.singleton(BadConfig.class));
            ManualConnector connector = new ManualConnector(directory.toString());
            assertThat(ConverterRegistry.forModule(connector).resolve(Value.class)).isInstanceOf(ValidConverter.class);
            assertThat(constructed).isFalse();
            assertThat(manualCalls).isEqualTo(1);
        }
    }

    @Test
    void absentAutoAnnotationIgnoresUnusedEntitiesAtOriginalManualCallPoint() {
        try (MockedStatic<ConfigSourceScan> scanner = scanner(null, BadConfig.class)) {
            assertThatCode(() -> new UnannotatedConnector(directory.toString())).doesNotThrowAnyException();
            assertThat(constructed).isFalse();
            assertThat(manualCalls).isEqualTo(1);
        }
    }

    @Test
    void cachedDiscoveryDoesNotBypassExplicitManualWholeBatchValidation() {
        try (MockedStatic<ConfigSourceScan> scanner = scanner(null, null)) {
            ConverterRegistry.prepareModule(plugin, new String[]{FIRST, SECOND}, getClass().getClassLoader());
            scanner.when(() -> ConfigSourceScan.scanAnnotatedClasses(any(), anyString(), any(), any(), anyString()))
                    .thenAnswer(call -> call.getArgument(0) != ConfigEntity.class ? Collections.emptySet()
                            : FIRST.equals(call.getArgument(1)) ? Collections.singleton(PlainConfig.class)
                            : Collections.singleton(BadConfig.class));
            assertThatThrownBy(() -> new ConfigManager().registerAll(plugin,
                    new String[]{FIRST, SECOND}, getClass().getClassLoader()))
                    .isInstanceOf(ConfigurationException.class).hasMessageContaining(Value.class.getName());
            assertThat(constructed).isFalse();
            assertThat(directory.resolve("config/plain.yml")).doesNotExist();
        }
    }

    @Test
    void directRegistrationValidatesOnlyActualEntityNotUnusedScanClasses() throws Exception {
        PlainConfig selected = new PlainConfig("config/plain.yml");
        try (MockedStatic<ConfigSourceScan> scanner = scanner(null, BadConfig.class)) {
            ConfigManager manager = new ConfigManager();
            manager.register(plugin, selected);
            assertThat(manager.getAllConfigEntities(plugin)).containsEntry("config/plain.yml", selected);
        }
    }

    @Test
    void emptyConfigAnnotationIsStillIgnoredWithoutValidatingItsFields() {
        try (MockedStatic<ConfigSourceScan> scanner = scanner(null, EmptyConfig.class)) {
            ConfigManager manager = new ConfigManager();
            assertThatCode(() -> manager.registerAll(plugin, FIRST, getClass().getClassLoader()))
                    .doesNotThrowAnyException();
            assertThat(constructed).isFalse();
            assertThat(manager.getAllConfigEntities(plugin)).isNull();
        }
    }

    @Test
    void repeatedRegistrationScansEachSelectedPackageOnlyOnce() {
        ClassLoader loader = getClass().getClassLoader();
        try (MockedStatic<ConfigSourceScan> scanner = scanner(null, PlainConfig.class)) {
            ConfigManager manager = new ConfigManager();
            manager.registerAll(plugin, new String[]{FIRST, SECOND}, loader);
            manager.registerAll(plugin, new String[]{FIRST, SECOND}, loader);
            assertThat(manager.getAllConfigEntities(plugin)).containsKey("config/plain.yml");
            scanner.verify(() -> ConfigSourceScan.scanAnnotatedClasses(eq(ConfigEntity.class), eq(FIRST), eq(loader), any(), anyString()),
                    org.mockito.Mockito.times(1));
            scanner.verify(() -> ConfigSourceScan.scanAnnotatedClasses(eq(ConfigEntity.class), eq(SECOND), eq(loader), any(), anyString()),
                    org.mockito.Mockito.times(1));
        }
    }

    @Test
    void cachedSelectionsAreDefensiveAndSurviveConverterPackageExpansion() {
        ClassLoader loader = getClass().getClassLoader();
        try (MockedStatic<ConfigSourceScan> scanner = scanner(null, PlainConfig.class)) {
            Set<Class<?>> selected = ConverterRegistry.prepareSelectedConfigs(plugin, new String[]{FIRST}, loader);
            selected.clear();
            ConverterRegistry.prepareModule(plugin, new String[]{FIRST, SECOND}, loader);
            assertThat(ConverterRegistry.prepareSelectedConfigs(plugin, new String[]{FIRST}, loader))
                    .containsExactly(PlainConfig.class);
            assertThat(ConverterRegistry.prepareSelectedConfigs(plugin, new String[]{SECOND}, loader)).isEmpty();
            assertThat(ConverterRegistry.prepareSelectedConfigs(plugin, new String[]{SECOND}, loader)).isEmpty();
            scanner.verify(() -> ConfigSourceScan.scanAnnotatedClasses(eq(ConfigEntity.class), eq(FIRST), eq(loader), any(), anyString()),
                    org.mockito.Mockito.times(1));
            scanner.verify(() -> ConfigSourceScan.scanAnnotatedClasses(eq(ConfigEntity.class), eq(SECOND), eq(loader), any(), anyString()),
                    org.mockito.Mockito.times(1));
        }
    }

    @Test
    void cachedInvalidEntityStillRefusesEverySelectedBatch() {
        ClassLoader loader = getClass().getClassLoader();
        try (MockedStatic<ConfigSourceScan> scanner = scanner(null, BadConfig.class)) {
            for (int attempt = 0; attempt < 2; attempt++) {
                assertThatThrownBy(() -> ConverterRegistry.prepareSelectedConfigs(plugin, new String[]{FIRST}, loader))
                        .isInstanceOf(ConfigurationException.class).hasMessageContaining(Value.class.getName());
            }
            assertThat(constructed).isFalse();
            scanner.verify(() -> ConfigSourceScan.scanAnnotatedClasses(eq(ConfigEntity.class), eq(FIRST), eq(loader), any(), anyString()),
                    org.mockito.Mockito.times(1));
        }
    }

    @Test
    void cachedEntityIsRevalidatedAgainstExpandedConverterRegistry() {
        ClassLoader loader = getClass().getClassLoader();
        try (MockedStatic<ConfigSourceScan> scanner = scanner(ValidConverter.class, BadConfig.class)) {
            assertThatThrownBy(() -> ConverterRegistry.prepareSelectedConfigs(plugin, new String[]{FIRST}, loader))
                    .isInstanceOf(ConfigurationException.class).hasMessageContaining(Value.class.getName());
            ConverterRegistry.prepareModule(plugin, new String[]{FIRST, SECOND}, loader);
            assertThat(ConverterRegistry.prepareSelectedConfigs(plugin, new String[]{FIRST}, loader))
                    .containsExactly(BadConfig.class);
            scanner.verify(() -> ConfigSourceScan.scanAnnotatedClasses(eq(ConfigEntity.class), eq(FIRST), eq(loader), any(), anyString()),
                    org.mockito.Mockito.times(1));
        }
    }

    @Test
    void selectedDiscoveryIsScopedToModuleAndLoader() {
        ClassLoader firstLoader = getClass().getClassLoader();
        ClassLoader secondLoader = new ClassLoader(firstLoader) { };
        UltiToolsPlugin other = mock(UltiToolsPlugin.class);
        org.mockito.Mockito.when(other.getPluginName()).thenReturn("OtherModule");
        try (MockedStatic<ConfigSourceScan> scanner = mockStatic(ConfigSourceScan.class)) {
            scanner.when(() -> ConfigSourceScan.scanAnnotatedClasses(eq(ConfigEntity.class), eq(FIRST), eq(firstLoader), any(), anyString()))
                    .thenReturn(Collections.singleton(PlainConfig.class));
            scanner.when(() -> ConfigSourceScan.scanAnnotatedClasses(eq(ConfigEntity.class), eq(FIRST), eq(secondLoader), any(), anyString()))
                    .thenReturn(Collections.singleton(GoodConfig.class));
            assertThat(ConverterRegistry.prepareSelectedConfigs(plugin, new String[]{FIRST}, firstLoader))
                    .containsExactly(PlainConfig.class);
            assertThat(ConverterRegistry.prepareSelectedConfigs(plugin, new String[]{FIRST}, secondLoader))
                    .containsExactly(GoodConfig.class);
            assertThat(ConverterRegistry.prepareSelectedConfigs(other, new String[]{FIRST}, firstLoader))
                    .containsExactly(PlainConfig.class);
            scanner.verify(() -> ConfigSourceScan.scanAnnotatedClasses(eq(ConfigEntity.class), eq(FIRST), eq(firstLoader), any(), anyString()),
                    org.mockito.Mockito.times(2));
            scanner.verify(() -> ConfigSourceScan.scanAnnotatedClasses(eq(ConfigEntity.class), eq(FIRST), eq(secondLoader), any(), anyString()),
                    org.mockito.Mockito.times(1));
        }
    }

    @Test
    void failedSelectedScanCanBeRetried() {
        ClassLoader loader = getClass().getClassLoader();
        try (MockedStatic<ConfigSourceScan> scanner = scanner(null, PlainConfig.class)) {
            scanner.when(() -> ConfigSourceScan.scanAnnotatedClasses(eq(ConfigEntity.class), eq(FIRST), eq(loader), any(), anyString()))
                    .thenThrow(new IllegalStateException("scan failed"))
                    .thenReturn(Collections.singleton(PlainConfig.class));
            assertThatThrownBy(() -> ConverterRegistry.prepareSelectedConfigs(plugin, new String[]{FIRST}, loader))
                    .isInstanceOf(IllegalStateException.class).hasMessage("scan failed");
            assertThat(ConverterRegistry.prepareSelectedConfigs(plugin, new String[]{FIRST}, loader))
                    .containsExactly(PlainConfig.class);
        }
    }

    private MockedStatic<ConfigSourceScan> scanner(Class<?> converter, Class<?> entity) {
        MockedStatic<ConfigSourceScan> scanner = mockStatic(ConfigSourceScan.class);
        scanner.when(() -> ConfigSourceScan.scanAnnotatedClasses(any(), anyString(), any(), any(), anyString()))
                .thenAnswer(call -> {
                    Class<? extends Annotation> annotation = call.getArgument(0);
                    String scannedPackage = call.getArgument(1);
                    if (annotation == ConfigConverterFor.class && converter != null && SECOND.equals(scannedPackage)) {
                        return Collections.singleton(converter);
                    }
                    if (annotation == ConfigEntity.class && entity != null && !SECOND.equals(scannedPackage)) {
                        return Collections.singleton(entity);
                    }
                    return Collections.emptySet();
                });
        return scanner;
    }

    public static class Value { }

    @ConfigConverterFor(Value.class)
    public static class ValidConverter implements ConfigConverter<Value> {
        @Override
        public Object toPlain(Value value, ConversionContext ctx) {
            return "value";
        }
        @Override
        public Value fromPlain(Object plain, ConversionContext ctx) {
            return new Value();
        }
    }

    @ConfigConverterFor(Value.class)
    public static class DuplicateConverter extends ValidConverter { }

    @ConfigConverterFor(Value.class)
    public static class PrivateConverter extends ValidConverter {
        private PrivateConverter() { }
    }

    @Test
    void converterConstructorKeepsTheSpecificErrorCodeAndItsDetail() {
        try (MockedStatic<ConfigSourceScan> scanner = scanner(FailingConverter.class, null)) {
            var failure = org.junit.jupiter.api.Assertions.assertThrowsExactly(ConfigurationException.class,
                    () -> ConverterRegistry.prepareModule(plugin, new String[]{FIRST, SECOND}, getClass().getClassLoader()));
            assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.CONFIG_PARSE_FAILED);
            assertThat(failure).hasMessageContaining(FailingConverter.class.getName())
                    .hasMessageContaining("constructor threw").hasMessageContaining("Invalid fixture YAML");
            assertThat(ConverterRegistry.hasModule(plugin)).isFalse();
        }
    }

    @ConfigConverterFor(Value.class)
    public static class FailingConverter extends ValidConverter {
        public FailingConverter() { throw new ConfigurationException(ErrorCode.CONFIG_PARSE_FAILED, "Invalid fixture YAML"); }
    }

    @Test
    void converterConstructorKeepsItsSpecificCodeWhenCauseIsGeneric() {
        try (MockedStatic<ConfigSourceScan> scanner = scanner(GenericFailingConverter.class, null)) {
            var failure = org.junit.jupiter.api.Assertions.assertThrowsExactly(ConfigurationException.class,
                    () -> ConverterRegistry.prepareModule(plugin, new String[]{FIRST, SECOND}, getClass().getClassLoader()));
            assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.CONFIG_CONVERTER_DECLARATION_INVALID);
            assertThat(failure).hasMessageContaining(GenericFailingConverter.class.getName())
                    .hasMessageContaining("constructor threw").hasMessageContaining("bad fixture configuration");
            assertThat(ConverterRegistry.hasModule(plugin)).isFalse();
        }
    }

    @Test
    @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
    void startupRefusalLogsTheSpecificConverterCodeWhenItsConstructorThrowsAGenericCode() throws Exception {
        Logger logger = mock(Logger.class);
        try (MockedStatic<ConfigSourceScan> scanner = scanner(GenericFailingConverter.class, null);
                MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getLogger).thenReturn(logger);
            var failure = assertThrowsExactly(ConfigurationException.class,
                    () -> ConverterRegistry.prepareModule(plugin, new String[]{SECOND}, getClass().getClassLoader()));
            assertThat(failure.getCause()).isInstanceOf(InvocationTargetException.class);
            assertThat(failure.getCause().getCause()).isInstanceOfSatisfying(ConfigurationException.class,
                    cause -> assertThat(cause.getErrorCode()).isEqualTo(ErrorCode.CONFIG_ERROR));

            Method logFailure = PluginManager.class.getDeclaredMethod("logPluginInitializationFailure", String.class,
                    Throwable.class);
            logFailure.setAccessible(true);
            logFailure.invoke(null, "FixtureModule", failure);

            var message = ArgumentCaptor.forClass(String.class);
            verify(logger).log(eq(Level.WARNING), message.capture(), any(Throwable.class));
            assertThat(message.getValue()).startsWith("[ULTI-5006] ").contains("Cannot initialize plugin for FixtureModule",
                    GenericFailingConverter.class.getName(), "bad fixture configuration");
        }
    }

    @ConfigConverterFor(Value.class)
    public static class GenericFailingConverter extends ValidConverter {
        public GenericFailingConverter() { throw new ConfigurationException("bad fixture configuration"); }
    }

    @ConfigEntity("config/good.yml")
    public static class GoodConfig extends AbstractConfigEntity {
    @SuppressWarnings("PMD.AssignmentToNonFinalStatic") // Test-only constructor probe is reset and asserted by each discovery scenario.
        public GoodConfig(String path) {
            super(path);
            assertThat(ConverterRegistry.forModule(constructingPlugin).resolve(Value.class))
                    .isInstanceOf(ValidConverter.class);
            constructed = true;
        }
    }

    @ConfigEntity("config/bad.yml")
    public static class BadConfig extends AbstractConfigEntity {
        @ConfigEntry(path = "values")
        private List<Value> values;
    @SuppressWarnings("PMD.AssignmentToNonFinalStatic") // Test-only constructor probe is reset and asserted by each discovery scenario.
        public BadConfig(String path) {
            super(path);
            constructed = true;
        }
    }

    @ConfigEntity("config/plain.yml")
    public static class PlainConfig extends AbstractConfigEntity {
        @ConfigEntry private String value = "ready";
    @SuppressWarnings("PMD.AssignmentToNonFinalStatic") // Test-only constructor probe is reset and asserted by each discovery scenario.
        public PlainConfig(String path) { super(path); constructed = true; }
    }

    @ConfigEntity("")
    public static class EmptyConfig extends BadConfig {
        public EmptyConfig(String path) { super(path); }
    }

    public static class UnannotatedConnector extends UltiToolsPlugin {
        public UnannotatedConnector(String directory) {
            super("FixtureModule", "1.0", Collections.emptyList(), Collections.emptyList(),
                    630, UnannotatedConnector.class.getName(), directory);
        }
        @Override public List<AbstractConfigEntity> getAllConfigs() {
            manualCalls++;
            return Collections.emptyList();
        }
        @Override public boolean registerSelf() { return true; }
    }

    @EnableAutoRegister(config = false)
    public static class ManualConnector extends UnannotatedConnector {
        public ManualConnector(String directory) { super(directory); }
    }

    @EnableAutoRegister
    public static class Connector extends UltiToolsPlugin {
        public Connector(String directory) {
            super("FixtureModule", "1.0", Collections.emptyList(), Collections.emptyList(),
                    630, Connector.class.getName(), directory);
        }
        @Override
        public boolean registerSelf() { return true; }
    }
}
