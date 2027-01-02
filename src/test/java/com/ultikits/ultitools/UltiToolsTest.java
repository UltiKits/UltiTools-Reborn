package com.ultikits.ultitools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;

import net.bytebuddy.jar.asm.AnnotationVisitor;
import net.bytebuddy.jar.asm.ClassReader;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.ApiStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvFileSource;

import com.ultikits.ultitools.exceptions.ConfigurationException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.manager.CommandExecutionManager;
import com.ultikits.ultitools.manager.CommandManager;
import com.ultikits.ultitools.manager.ConfigManager;
import com.ultikits.ultitools.manager.DependenceManagers;
import com.ultikits.ultitools.manager.FileOperationManager;
import com.ultikits.ultitools.manager.ListenerManager;
import com.ultikits.ultitools.manager.LogStreamManager;
import com.ultikits.ultitools.manager.PlayerEventManager;
import com.ultikits.ultitools.manager.PluginManager;
import com.ultikits.ultitools.manager.ServerMonitorManager;
import com.ultikits.ultitools.utils.TestHelper;

/**
 * Tests for the {@link UltiTools} main plugin class.
 */
@DisplayName("UltiTools Main Class Tests")
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class UltiToolsTest {

    @Nested
    @DisplayName("版本解析测试")
    class VersionParsingTests {
        @Test
        @DisplayName("应解析数字核心并忽略 SNAPSHOT 限定符")
        void parsesNumericCoreAndSnapshotQualifiers() {
            assertThat(UltiTools.parsePluginVersion("6.2.5")).isEqualTo(625);
            assertThat(UltiTools.parsePluginVersion("6.2.5-SNAPSHOT")).isEqualTo(625);
            assertThat(UltiTools.parsePluginVersion("6.2.5-SNAPSHOT-abcdefg")).isEqualTo(625);
            assertThat(UltiTools.parsePluginVersion("6.2.0")).isEqualTo(620);
        }

        @Test
        @DisplayName("应拒绝缺失、格式错误或溢出的版本")
        void rejectsMissingMalformedAndOverflowVersions() {
            assertThatThrownBy(() -> UltiTools.parsePluginVersion(null)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> UltiTools.parsePluginVersion(" ")).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> UltiTools.parsePluginVersion("6.2-SNAPSHOT")).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> UltiTools.parsePluginVersion("6.2.x")).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> UltiTools.parsePluginVersion("7.09.0")).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> UltiTools.parsePluginVersion("2147483648.1.1")).isInstanceOf(IllegalArgumentException.class);
        }

        // The release scripts run the same file: .github/scripts/tests/test_release_handoff.py.
        @ParameterizedTest(name = "{0} -> {1}")
        @CsvFileSource(resources = "/api-level-cases.csv", numLinesToSkip = 1)
        void versionsHaveTheSharedApiLevels(String version, Integer level) {
            for (String candidate : List.of(version, version + "-SNAPSHOT")) {
                if (level == null) {
                    assertThatThrownBy(() -> UltiTools.parsePluginVersion(candidate))
                            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining(candidate);
                } else {
                    assertThat(UltiTools.parsePluginVersion(candidate)).isEqualTo(level);
                }
            }
        }

        @Test
        void everyAcceptedVersionHasAHigherLevelThanTheOneBeforeIt() {
            int previous = -1;
            int accepted = 0;
            for (int major = 0; major <= 10; major++) {
                for (int minor = 0; minor <= 100; minor++) {
                    for (int patch = 0; patch <= 100; patch++) {
                        int level;
                        try {
                            level = UltiTools.parsePluginVersion(major + "." + minor + "." + patch);
                        } catch (IllegalArgumentException refused) {
                            continue;
                        }
                        assertThat(level).as("%s.%s.%s", major, minor, patch).isGreaterThan(previous);
                        previous = level;
                        accepted++;
                    }
                }
            }
            // 0.0.0-7.9.9 with one-digit parts, then 7.10.0-9.99.99 with up to two digits.
            assertThat(accepted).isEqualTo(800 + 9_000 + 20_000);
            assertThat(previous).isEqualTo(99_999);
        }
    }

    @Nested
    @DisplayName("Class Structure Tests")
    class ClassStructureTests {

        @Test
        @DisplayName("Should be non-extendable but not final")
        void shouldBeNonExtendableButNotFinal() throws IOException {
            assertThat(Modifier.isFinal(UltiTools.class.getModifiers())).isFalse();
            try (InputStream bytes = UltiTools.class.getResourceAsStream("UltiTools.class")) {
                assertThat(bytes).isNotNull();
                var annotations = new java.util.ArrayList<String>();
                new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
                    @Override public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                        annotations.add(descriptor);
                        return null;
                    }
                }, ClassReader.SKIP_CODE);
                assertThat(annotations).contains(ApiStatus.NonExtendable.class.descriptorString());
            }
        }

        @Test
        @DisplayName("Should extend JavaPlugin")
        void shouldExtendJavaPlugin() {
            assertThat(org.bukkit.plugin.java.JavaPlugin.class.isAssignableFrom(UltiTools.class)).isTrue();
        }

        @Test
        @DisplayName("Should have getInstance static method")
        void shouldHaveGetInstanceMethod() throws NoSuchMethodException {
            Method method = UltiTools.class.getMethod("getInstance");
            assertThat(Modifier.isStatic(method.getModifiers())).isTrue();
            assertThat(method.getReturnType()).isEqualTo(UltiTools.class);
        }

        @Test
        @DisplayName("Should have getPluginVersion static method")
        void shouldHaveGetPluginVersionMethod() throws NoSuchMethodException {
            Method method = UltiTools.class.getMethod("getPluginVersion");
            assertThat(Modifier.isStatic(method.getModifiers())).isTrue();
            assertThat(method.getReturnType()).isEqualTo(int.class);
        }

        @Test
        @DisplayName("Should have getEnv static method")
        void shouldHaveGetEnvMethod() throws NoSuchMethodException {
            Method method = UltiTools.class.getMethod("getEnv");
            assertThat(Modifier.isStatic(method.getModifiers())).isTrue();
            assertThat(method.getReturnType()).isEqualTo(YamlConfiguration.class);
        }
    }

    @Nested
    @DisplayName("GATE-05 group two (08-21): getEnv() failure routing")
    class GetEnvFailureTests {

        // getTextResource(String) is `protected final` on org.bukkit.plugin.java.JavaPlugin, in
        // a different package this test class does not extend -- javac refuses a direct
        // `when(ultiTools.getTextResource(...))` call at the source level even though Mockito's
        // inline mock maker can stub it at the bytecode level. Invoking it reflectively still
        // dispatches through the mock's interceptor, so Mockito's `when(...)` still picks up the
        // recorded invocation; only the *call syntax*, not the mocking itself, needs to route
        // around the access check.
        private Method getTextResourceMethod;

        // Deliberate access alteration: reaching a protected JavaPlugin method and the
        // private UltiTools singleton field is the point of this fixture, not a leak.
        @org.junit.jupiter.api.BeforeEach
        @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
        void resolveProtectedMethod() throws NoSuchMethodException {
            getTextResourceMethod = org.bukkit.plugin.java.JavaPlugin.class
                    .getDeclaredMethod("getTextResource", String.class);
            getTextResourceMethod.setAccessible(true);
        }

        @org.junit.jupiter.api.AfterEach
        @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
        void resetInstance() throws Exception {
            Field instanceField = UltiTools.class.getDeclaredField("ultiTools");
            instanceField.setAccessible(true);
            instanceField.set(null, null);
        }

        private java.io.Reader invokeGetTextResource(UltiTools ultiTools, String name) throws Exception {
            return (java.io.Reader) getTextResourceMethod.invoke(ultiTools, name);
        }

        @Test
        void versionIsParsedOncePerInstanceAndEnvRemainsIndependent() throws Exception {
            var reads = new java.util.concurrent.atomic.AtomicInteger();
            var instance = TestHelper.mockUltiToolsInstance();
            when(invokeGetTextResource(instance, "env.yml")).thenAnswer(call -> {
                reads.incrementAndGet();
                return new java.io.StringReader("version: 7.8.0");
            });
            assertThat(UltiTools.getPluginVersion()).isEqualTo(780);
            assertThat(UltiTools.getPluginVersion()).isEqualTo(780);
            assertThat(reads.get()).isOne();
            UltiTools.getEnv().set("version", "1.0.0");
            assertThat(UltiTools.getEnv().getString("version")).isEqualTo("7.8.0");
            assertThat(UltiTools.getPluginVersion()).isEqualTo(780);
            assertThat(reads.get()).isEqualTo(3);
            var replacement = TestHelper.mockUltiToolsInstance();
            when(invokeGetTextResource(replacement, "env.yml")).thenReturn(new java.io.StringReader("version: 7.8.1"));
            assertThat(UltiTools.getPluginVersion()).isEqualTo(781);
        }

        @Test
        @DisplayName("Should throw ConfigurationException when env.yml is absent from resources")
        void shouldThrowConfigurationExceptionWhenEnvYmlMissing() {
            TestHelper.mockUltiToolsInstance(ultiTools -> {
                try {
                    when(invokeGetTextResource(ultiTools, "env.yml")).thenReturn(null);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });

            assertThatThrownBy(UltiTools::getEnv)
                    .isInstanceOf(ConfigurationException.class)
                    .hasMessageContaining("env.yml not found")
                    .extracting(t -> ((ConfigurationException) t).getErrorCode())
                    .isEqualTo(ErrorCode.CONFIG_LOAD_FAILED);
        }

        @Test
        @DisplayName("Should throw ConfigurationException when env.yml content is not valid YAML")
        void shouldThrowConfigurationExceptionWhenEnvYmlMalformed() {
            TestHelper.mockUltiToolsInstance(ultiTools -> {
                try {
                    when(invokeGetTextResource(ultiTools, "env.yml"))
                            .thenReturn(new java.io.StringReader("api-url: [unterminated"));
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });

            assertThatThrownBy(UltiTools::getEnv)
                    .isInstanceOf(ConfigurationException.class)
                    .hasMessageContaining("env.yml")
                    .extracting(t -> ((ConfigurationException) t).getErrorCode())
                    .isEqualTo(ErrorCode.CONFIG_LOAD_FAILED);
        }
    }

    @Nested
    @DisplayName("Field Tests")
    class FieldTests {

        @Test
        @DisplayName("Should have listenerManager field")
        void shouldHaveListenerManagerField() throws NoSuchFieldException {
            Field field = UltiTools.class.getDeclaredField("listenerManager");
            assertThat(field.getType()).isEqualTo(ListenerManager.class);
        }

        @Test
        @DisplayName("Should have commandManager field")
        void shouldHaveCommandManagerField() throws NoSuchFieldException {
            Field field = UltiTools.class.getDeclaredField("commandManager");
            assertThat(field.getType()).isEqualTo(CommandManager.class);
        }

        @Test
        @DisplayName("Should have configManager field")
        void shouldHaveConfigManagerField() throws NoSuchFieldException {
            Field field = UltiTools.class.getDeclaredField("configManager");
            assertThat(field.getType()).isEqualTo(ConfigManager.class);
        }

        @Test
        @DisplayName("Should have dataStore field")
        void shouldHaveDataStoreField() throws NoSuchFieldException {
            Field field = UltiTools.class.getDeclaredField("dataStore");
            assertThat(field.getType()).isEqualTo(DataStore.class);
        }

        @Test
        @DisplayName("Should have dependenceManagers field")
        void shouldHaveDependenceManagersField() throws NoSuchFieldException {
            Field field = UltiTools.class.getDeclaredField("dependenceManagers");
            assertThat(field.getType()).isEqualTo(DependenceManagers.class);
        }

        @Test
        @DisplayName("Should have serverMonitorManager field")
        void shouldHaveServerMonitorManagerField() throws NoSuchFieldException {
            Field field = UltiTools.class.getDeclaredField("serverMonitorManager");
            assertThat(field.getType()).isEqualTo(ServerMonitorManager.class);
        }

        @Test
        @DisplayName("Should have commandExecutionManager field")
        void shouldHaveCommandExecutionManagerField() throws NoSuchFieldException {
            Field field = UltiTools.class.getDeclaredField("commandExecutionManager");
            assertThat(field.getType()).isEqualTo(CommandExecutionManager.class);
        }

        @Test
        @DisplayName("Should have fileOperationManager field")
        void shouldHaveFileOperationManagerField() throws NoSuchFieldException {
            Field field = UltiTools.class.getDeclaredField("fileOperationManager");
            assertThat(field.getType()).isEqualTo(FileOperationManager.class);
        }

        @Test
        @DisplayName("Should have logStreamManager field")
        void shouldHaveLogStreamManagerField() throws NoSuchFieldException {
            Field field = UltiTools.class.getDeclaredField("logStreamManager");
            assertThat(field.getType()).isEqualTo(LogStreamManager.class);
        }

        @Test
        @DisplayName("Should have playerEventManager field")
        void shouldHavePlayerEventManagerField() throws NoSuchFieldException {
            Field field = UltiTools.class.getDeclaredField("playerEventManager");
            assertThat(field.getType()).isEqualTo(PlayerEventManager.class);
        }
    }

    @Nested
    @DisplayName("Lifecycle Method Tests")
    class LifecycleMethodTests {

        @Test
        @DisplayName("Should have onLoad method")
        void shouldHaveOnLoadMethod() throws NoSuchMethodException {
            Method method = UltiTools.class.getMethod("onLoad");
            assertThat(method.getReturnType()).isEqualTo(void.class);
        }

        @Test
        @DisplayName("Should have onEnable method")
        void shouldHaveOnEnableMethod() throws NoSuchMethodException {
            Method method = UltiTools.class.getMethod("onEnable");
            assertThat(method.getReturnType()).isEqualTo(void.class);
        }

        @Test
        @DisplayName("Should have onDisable method")
        void shouldHaveOnDisableMethod() throws NoSuchMethodException {
            Method method = UltiTools.class.getMethod("onDisable");
            assertThat(method.getReturnType()).isEqualTo(void.class);
        }

        @Test
        @DisplayName("Should have reloadPlugins method")
        void shouldHaveReloadPluginsMethod() throws NoSuchMethodException {
            Method method = UltiTools.class.getMethod("reloadPlugins");
            assertThat(method.getReturnType()).isEqualTo(void.class);
            assertThat(method.getExceptionTypes()).contains(java.io.IOException.class);
        }
    }

    @Nested
    @DisplayName("Getter Method Tests")
    class GetterMethodTests {

        @Test
        @DisplayName("Should have getListenerManager method")
        void shouldHaveGetListenerManagerMethod() throws NoSuchMethodException {
            Method method = UltiTools.class.getMethod("getListenerManager");
            assertThat(method.getReturnType()).isEqualTo(ListenerManager.class);
        }

        @Test
        @DisplayName("Should have getCommandManager method")
        void shouldHaveGetCommandManagerMethod() throws NoSuchMethodException {
            Method method = UltiTools.class.getMethod("getCommandManager");
            assertThat(method.getReturnType()).isEqualTo(CommandManager.class);
        }

        @Test
        @DisplayName("Should have getPluginManager method")
        void shouldHaveGetPluginManagerMethod() throws NoSuchMethodException {
            Method method = UltiTools.class.getMethod("getPluginManager");
            assertThat(method.getReturnType()).isEqualTo(PluginManager.class);
        }

        @Test
        @DisplayName("Should have getConfigManager method")
        void shouldHaveGetConfigManagerMethod() throws NoSuchMethodException {
            Method method = UltiTools.class.getMethod("getConfigManager");
            assertThat(method.getReturnType()).isEqualTo(ConfigManager.class);
        }

        @Test
        @DisplayName("Should have getDataStore method")
        void shouldHaveGetDataStoreMethod() throws NoSuchMethodException {
            Method method = UltiTools.class.getMethod("getDataStore");
            assertThat(method.getReturnType()).isEqualTo(DataStore.class);
        }

        @Test
        @DisplayName("Should have setDataStore method")
        void shouldHaveSetDataStoreMethod() throws NoSuchMethodException {
            Method method = UltiTools.class.getMethod("setDataStore", DataStore.class);
            assertThat(method.getReturnType()).isEqualTo(void.class);
        }

        @Test
        @DisplayName("Should have getDependenceManagers method")
        void shouldHaveGetDependenceManagersMethod() throws NoSuchMethodException {
            Method method = UltiTools.class.getMethod("getDependenceManagers");
            assertThat(method.getReturnType()).isEqualTo(DependenceManagers.class);
        }

        @Test
        @DisplayName("Should have getServerMonitorManager method")
        void shouldHaveGetServerMonitorManagerMethod() throws NoSuchMethodException {
            Method method = UltiTools.class.getMethod("getServerMonitorManager");
            assertThat(method.getReturnType()).isEqualTo(ServerMonitorManager.class);
        }

        @Test
        @DisplayName("Should have getCommandExecutionManager method")
        void shouldHaveGetCommandExecutionManagerMethod() throws NoSuchMethodException {
            Method method = UltiTools.class.getMethod("getCommandExecutionManager");
            assertThat(method.getReturnType()).isEqualTo(CommandExecutionManager.class);
        }

        @Test
        @DisplayName("Should have getFileOperationManager method")
        void shouldHaveGetFileOperationManagerMethod() throws NoSuchMethodException {
            Method method = UltiTools.class.getMethod("getFileOperationManager");
            assertThat(method.getReturnType()).isEqualTo(FileOperationManager.class);
        }

        @Test
        @DisplayName("Should have getLogStreamManager method")
        void shouldHaveGetLogStreamManagerMethod() throws NoSuchMethodException {
            Method method = UltiTools.class.getMethod("getLogStreamManager");
            assertThat(method.getReturnType()).isEqualTo(LogStreamManager.class);
        }

        @Test
        @DisplayName("Should have getPlayerEventManager method")
        void shouldHaveGetPlayerEventManagerMethod() throws NoSuchMethodException {
            Method method = UltiTools.class.getMethod("getPlayerEventManager");
            assertThat(method.getReturnType()).isEqualTo(PlayerEventManager.class);
        }

        @Test
        @DisplayName("Should NOT have a getEconomy method — removed in 6.3.0 (#451, D-08, same-release exception clause 2)")
        void shouldNotHaveGetEconomyMethod() {
            assertThatThrownBy(() -> UltiTools.class.getMethod("getEconomy"))
                    .isInstanceOf(NoSuchMethodException.class);
        }
    }

    @Nested
    @DisplayName("Static Field Tests")
    class StaticFieldTests {

        @Test
        @DisplayName("Should have ultiTools static field")
        void shouldHaveUltiToolsStaticField() throws NoSuchFieldException {
            Field field = UltiTools.class.getDeclaredField("ultiTools");
            assertThat(Modifier.isStatic(field.getModifiers())).isTrue();
            assertThat(field.getType()).isEqualTo(UltiTools.class);
        }
    }

    @Nested
    @DisplayName("Singleton Pattern Tests")
    class SingletonPatternTests {

        @Test
        @DisplayName("getInstance should return null before initialization")
        @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
        void getInstanceShouldReturnNullBeforeInitialization() {
            try {
                Field ultiToolsField = UltiTools.class.getDeclaredField("ultiTools");
                ultiToolsField.setAccessible(true);
                Object originalValue = ultiToolsField.get(null);
                ultiToolsField.set(null, null);
                
                assertThat(UltiTools.getInstance()).isNull();
                
                ultiToolsField.set(null, originalValue);
            } catch (Exception e) {
                // Expected in some test environments
            }
        }
    }

    @Nested
    @DisplayName("ClassLoader Tests")
    class ClassLoaderTests {

        @Test
        @DisplayName("getJavaPluginClassLoader should return a ClassLoader")
        void getJavaPluginClassLoaderShouldReturnClassLoader() {
            ClassLoader classLoader = UltiTools.getJavaPluginClassLoader();
            assertThat(classLoader).isNotNull();
        }

        @Test
        @DisplayName("getJavaPluginClassLoader should return context ClassLoader when instance is null")
        void getJavaPluginClassLoaderShouldReturnContextClassLoaderWhenInstanceNull() {
            try {
                Field ultiToolsField = UltiTools.class.getDeclaredField("ultiTools");
                ultiToolsField.setAccessible(true);
                Object originalValue = ultiToolsField.get(null);
                ultiToolsField.set(null, null);
                
                ClassLoader classLoader = UltiTools.getJavaPluginClassLoader();
                assertThat(classLoader).isEqualTo(Thread.currentThread().getContextClassLoader());
                
                ultiToolsField.set(null, originalValue);
            } catch (Exception e) {
                // Test may fail in some environments, which is acceptable
            }
        }
    }
}
