package com.ultikits.ultitools.manager;

import static com.ultikits.ultitools.exceptions.DiagnosticAssertions.assertDiagnostic;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import net.bytebuddy.jar.asm.ClassWriter;
import net.bytebuddy.jar.asm.Opcodes;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.extension.ExtendWith;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.security.cert.Certificate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.SimpleFormatter;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;

import com.ultikits.ultitools.ModuleClassLoader;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.api.ExternalPluginAdapter;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import com.ultikits.ultitools.context.PluginCodeSource;
import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.interfaces.IPlugin;
import com.ultikits.ultitools.utils.ClassLoaderUtils;
import net.bytebuddy.ByteBuddy;
import net.bytebuddy.dynamic.loading.ClassLoadingStrategy;
import net.bytebuddy.implementation.FixedValue;
import net.bytebuddy.matcher.ElementMatchers;

/**
 * PluginManager module main-class scanning tests.
 */
@DisplayName("PluginManager 模块主类扫描测试")
@Timeout(value = 30, unit = TimeUnit.SECONDS)
@SuppressWarnings("PMD.AvoidAccessibilityAlteration")
@ExtendWith(com.ultikits.ultitools.utils.TestHelper.UltiToolsStateExtension.class)
class PluginManagerClassScanningTest {
    @RegisterExtension
    final FrameworkMessagesExtension frameworkMessages = new FrameworkMessagesExtension("zh");

    private static final String DUPLICATE_MAIN_CLASS =
            "以下 JAR 文件都声明了同一个模块主类 %s：%s。该模块的类只从 %s 加载，其余副本不会加载。";

    @TempDir
    File tempDir;

    private PluginManager pluginManager;
    private final List<LogRecord> bukkitLogs = new ArrayList<>();
    private Handler captureHandler;

    @BeforeEach
    void setUp() {
        com.ultikits.ultitools.utils.MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        MockBukkit.createMockPlugin();
        com.ultikits.ultitools.utils.TestHelper.mockUltiToolsInstance();
        pluginManager = new PluginManager();

        bukkitLogs.clear();
        captureHandler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                bukkitLogs.add(record);
            }

            @Override
            public void flush() {
                // nothing buffered
            }

            @Override
            public void close() {
                // nothing to release
            }
        };
        Bukkit.getLogger().addHandler(captureHandler);
    }

    @AfterEach
    void tearDown() {
        Bukkit.getLogger().removeHandler(captureHandler);
        com.ultikits.ultitools.utils.MockBukkitHelper.safeUnmock();
    }

    @Test
    @DisplayName("plan 17-30: 主类通过 plugin.yml 的 main: 声明解析，而不是遍历 jar 条目找第一个可赋值的子类")
    void shouldResolveMainClassFromPluginYmlMainEntry() throws Exception {
        // Decoys are still physically present in the jar (a real module jar also carries plenty
        // of classes with nothing to do with main-class discovery), but with plugin.yml driving
        // discovery none of them is ever loaded to find the main class -- only ConcretePlugin,
        // named explicitly by main:, matters.
        File pluginJar = createModuleJar(
                "mixed-plugin.jar",
                ConcretePlugin.class.getName(),
                IPlugin.class,
                PluginContract.class,
                AbstractPlugin.class,
                PlainPlugin.class,
                ConcretePlugin.class
        );

        assertThat(invokeLoadPluginMainClass(pluginJar)).isEqualTo(ConcretePlugin.class);
    }

    @Test
    @DisplayName("plan 17-30: 一个只服务于可选插件、加载即失败的类不应被main类发现过程接触或记录")
    void shouldNeverLoadOrLogAClassUnrelatedToTheDeclaredMainClass() throws Exception {
        // "com.ultikits.ultitools.manager.OptionalPluginExpansion" names no real class anywhere
        // on the test classpath (see writeClassEntry's javadoc) -- loading it would throw
        // ClassNotFoundException, standing in for the LinkageError a real class referencing an
        // absent optional plugin's type throws (e.g. a PlaceholderAPI expansion without
        // PlaceholderAPI installed): loadPluginMainClass catches both identically, and the point
        // of this test is that neither is ever attempted. Before plan 17-30 this class, sitting
        // ahead of ConcretePlugin in jar entry order, would have been loaded, failed, and logged.
        // Under plugin.yml-driven discovery it must never be touched at all.
        String decoyClassName = "com.ultikits.ultitools.manager.OptionalPluginExpansion";
        File pluginJar = createModuleJar(
                "optional-dependency-plugin.jar",
                ConcretePlugin.class.getName(),
                decoyClassName,
                ConcretePlugin.class
        );

        assertThat(invokeLoadPluginMainClass(pluginJar)).isEqualTo(ConcretePlugin.class);
        assertThat(bukkitLogs).as("no log record should ever mention the untouched decoy class")
                .noneMatch(record -> record.getMessage() != null && record.getMessage().contains(decoyClassName));
    }

    @Test
    @DisplayName("plan 17-30: plugin.yml 中没有 main: 时应明确拒绝加载，而不是静默跳过")
    void shouldRefuseWhenPluginYmlHasNoMainEntry() throws Exception {
        File pluginJar = new File(tempDir, "no-main-plugin.jar");
        try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(pluginJar.toPath()))) {
            output.putNextEntry(new JarEntry("plugin.yml"));
            output.write("name: NoMainModule\n".getBytes(StandardCharsets.UTF_8));
            output.closeEntry();
            writeClassEntry(output, ConcretePlugin.class);
        }

        assertThat(invokeLoadPluginMainClass(pluginJar)).isNull();
        assertThat(logsNaming(Level.SEVERE, pluginJar.getName())).singleElement().satisfies(record -> {
            assertThat(record.getThrown()).isNull();
            assertDiagnostic(record.getMessage(), ErrorCode.MODULE_DESCRIPTOR_MAIN_MISSING, pluginJar.getName(), "main:", "plugin.yml");
        });
    }

    @Test
    @DisplayName("plan 17-30: jar 中完全没有 plugin.yml 时应明确拒绝加载，而不是静默跳过")
    void shouldRefuseWhenJarHasNoPluginYmlAtAll() throws Exception {
        File pluginJar = createJar("no-plugin-yml.jar", ConcretePlugin.class);

        assertThat(invokeLoadPluginMainClass(pluginJar)).isNull();
        assertThat(logsNaming(Level.SEVERE, pluginJar.getName())).singleElement().satisfies(record -> {
            assertThat(record.getThrown()).isNull();
            assertDiagnostic(record.getMessage(), ErrorCode.MODULE_DESCRIPTOR_MAIN_MISSING, pluginJar.getName(), "plugin.yml");
        });
    }

    @Test
    @DisplayName("plan 17-30: 声明的 main: 类加载失败时应明确拒绝加载，而不是静默跳过")
    void shouldRefuseWhenDeclaredMainClassFailsToLoad() throws Exception {
        String brokenMainClassName = "fixture.discovery.BrokenMainClass";
        File pluginJar = createModuleJar("broken-main-plugin.jar", brokenMainClassName);

        try (ModuleClassLoader loader = ModuleClassLoader.create(
                new URL[]{pluginJar.toURI().toURL()}, getClass().getClassLoader())) {
            injectUltiToolsClassLoader(loader);
            assertThat(invokeLoadPluginMainClass(pluginJar)).isNull();
            assertThat(logsNaming(Level.SEVERE, pluginJar.getName())).singleElement().satisfies(record -> {
                Throwable original = Diagnostic.originalFailure(record.getThrown());
                assertThat(original).isExactlyInstanceOf(ClassNotFoundException.class)
                        .hasCauseInstanceOf(ClassNotFoundException.class);
                assertThat(Diagnostic.originalFailure(record.getThrown().getCause())).isSameAs(original.getCause());
                assertThat(record.getThrown().getStackTrace()).isEqualTo(original.getStackTrace());
                assertDiagnostic(record.getMessage(), ErrorCode.MODULE_MAIN_CLASS_UNLOADABLE,
                        pluginJar.getName(), brokenMainClassName);
                assertThat(new SimpleFormatter().format(record)).containsOnlyOnce("How to fix:")
                        .containsOnlyOnce("Where to read:");
                assertThat(record.getMessage()).doesNotContain("ULTI-6019");
            });
        } finally {
            injectUltiToolsClassLoader(null);
        }
    }

    @Test
    @DisplayName("plan 17-30: 声明的 main: 不是具体的 UltiToolsPlugin 子类时应明确拒绝加载")
    void shouldRefuseWhenDeclaredMainClassIsNotAConcreteUltiToolsPlugin() throws Exception {
        File pluginJar = createModuleJar(
                "not-a-plugin.jar", PlainPlugin.class.getName(), PlainPlugin.class);

        assertThat(invokeLoadPluginMainClass(pluginJar)).isNull();
        assertThat(logsNaming(Level.SEVERE, pluginJar.getName())).singleElement().satisfies(record -> {
            assertThat(record.getThrown()).isNull();
            assertDiagnostic(record.getMessage(), ErrorCode.MODULE_MAIN_TYPE_INVALID,
                    pluginJar.getName(), PlainPlugin.class.getName(), "UltiToolsPlugin");
        });
    }

    @Test
    @DisplayName("plan 17-30: 声明的 main: 不是合法类名格式时应明确拒绝加载而不是抛出异常")
    void shouldRefuseWhenDeclaredMainClassNameIsInvalidFormat() throws Exception {
        String invalidMainClassName = "1nvalid-class-name";
        File pluginJar = createModuleJar("invalid-main-name-plugin.jar", invalidMainClassName);

        assertThat(invokeLoadPluginMainClass(pluginJar)).isNull();
        assertThat(logsNaming(Level.WARNING, pluginJar.getName())).singleElement().satisfies(record -> {
            assertThat(record.getThrown()).isNull();
            assertDiagnostic(record.getMessage(), ErrorCode.MODULE_DESCRIPTOR_MAIN_MISSING,
                    pluginJar.getName(), invalidMainClassName);
        });
    }

    @Test
    @DisplayName("Codex P2 (PR #549 round 1): 声明的 main: 类实际属于另一个已安装模块的 jar 时应被拒绝")
    void shouldRefuseWhenDeclaredMainClassBelongsToADifferentJar() throws Exception {
        // Every module shares ONE classloader over the whole module directory (see
        // UltiTools.getJavaPluginClassLoader()), so this test needs a REAL classloader spanning
        // two REAL jar files on disk -- only that makes the loaded class's own CodeSource
        // genuinely resolve to one specific jar, which a mocked/ambient test classloader cannot
        // exercise (see writeClassEntry's own javadoc on why bare fabricated jars are not enough).
        // legitimateJar physically carries ConcretePlugin but declares another main: -- so a JAR
        // borrowing ConcretePlugin is borrowing a class, not duplicating a module. (A second JAR
        // declaring the same main: as the one that supplies the class is a duplicate copy, reported
        // once for every copy together; see duplicateMainClass_logsOneWarningNamingEveryJar.)
        File legitimateJar = createModuleJar(
                "legitimate-plugin.jar", OtherConcretePlugin.class.getName(), ConcretePlugin.class,
                OtherConcretePlugin.class);
        // brokenJar's plugin.yml claims ConcretePlugin as its main:, but does not physically carry
        // that class's bytecode at all -- the shape Codex's finding named: "a module's main: names a
        // class absent from that module but present in another installed module".
        File brokenJar = createModuleJar("broken-plugin.jar", ConcretePlugin.class.getName());

        URLClassLoader sharedModuleLoader = new ChildFirstClassLoader(
                new URL[]{legitimateJar.toURI().toURL(), brokenJar.toURI().toURL()},
                Thread.currentThread().getContextClassLoader(),
                ConcretePlugin.class.getName());
        injectUltiToolsClassLoader(sharedModuleLoader);
        try {
            // Compared by name, not by Class identity: the returned Class was loaded by
            // sharedModuleLoader (a ChildFirstClassLoader), a DIFFERENT loader from the one that
            // loaded the ConcretePlugin.class literal used elsewhere in this test file, so the two
            // are never == or #equals even on success -- same reason
            // PluginDependencyResolverTest's own jar-backed fixtures are never compared against a
            // plain `.class` literal either.
            Class<? extends UltiToolsPlugin> legitimateResult = invokeLoadPluginMainClass(legitimateJar);
            assertThat(legitimateResult)
                    .as("the legitimate, matching pairing must still succeed")
                    .isNotNull();
            assertThat(legitimateResult.getName())
                    .isEqualTo(OtherConcretePlugin.class.getName());

            assertThat(invokeLoadPluginMainClass(brokenJar))
                    .as("a main: borrowed from a different module's jar must be refused")
                    .isNull();
            assertThat(logsNaming(Level.SEVERE, brokenJar.getName())).singleElement().satisfies(record -> {
                assertThat(record.getThrown()).isNull();
                assertDiagnostic(record.getMessage(), ErrorCode.MODULE_MAIN_CLASS_FOREIGN,
                        brokenJar.getName(), ConcretePlugin.class.getName(), legitimateJar.getName());
            });
        } finally {
            injectUltiToolsClassLoader(null);
            sharedModuleLoader.close();
        }
    }

    /** A module JAR in {@code folder} whose {@code plugin.yml} is {@code pluginYml}, carrying {@code classes}. */
    private File moduleJarIn(File folder, String name, String pluginYml, Class<?>... classes) throws IOException {
        File jar = new File(folder, name);
        try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(jar.toPath()))) {
            output.putNextEntry(new JarEntry("plugin.yml"));
            output.write((pluginYml + "api-version: 700\n").getBytes(StandardCharsets.UTF_8));
            output.closeEntry();
            for (Class<?> type : classes) {
                writeClassEntry(output, type);
            }
        }
        return jar;
    }

    private List<LogRecord> logsNaming(Level level, String... fragments) {
        List<LogRecord> matching = new ArrayList<>();
        for (LogRecord record : bukkitLogs) {
            String message = record.getMessage();
            boolean all = level.equals(record.getLevel()) && message != null;
            for (String fragment : fragments) {
                all = all && message.contains(fragment);
            }
            if (all) {
                matching.add(record);
            }
        }
        return matching;
    }

    @Test
    @DisplayName("UltiTools-Dev-Doc#96: two JARs declaring one main class give one warning naming both and the one the classes load from")
    void duplicateMainClass_logsOneWarningNamingEveryJar() throws Exception {
        File modules = new File(tempDir, "modules");
        assertThat(modules.mkdirs()).isTrue();
        String main = ConcretePlugin.class.getName();
        File a = moduleJarIn(modules, "A.jar", "name: Fixture\nmain: " + main + "\n", ConcretePlugin.class);
        File b = moduleJarIn(modules, "B.jar", "name: RenamedFixture\nmain: " + main + "\n", ConcretePlugin.class);
        // The module class loader's URLs are in file-name order (#476), so A.jar supplies the class.
        try (URLClassLoader loader = new ChildFirstClassLoader(new URL[]{a.toURI().toURL(), b.toURI().toURL()},
                Thread.currentThread().getContextClassLoader(), main)) {
            injectUltiToolsClassLoader(loader);
            assertThat(pluginManager.discoverModuleClasses(modules)).isTrue();
        } finally {
            injectUltiToolsClassLoader(null);
        }

        assertThat(logsNaming(Level.WARNING, "A.jar", "B.jar"))
                .as("exactly one warning names both copies")
                .singleElement().satisfies(record -> assertDiagnostic(record.getMessage(), ErrorCode.MODULE_DUPLICATE_COPY,
                        String.format(DUPLICATE_MAIN_CLASS, main, "A.jar, B.jar", "A.jar")));
        assertThat(logsNaming(Level.SEVERE, "B.jar")).as("no second report of the same copy").isEmpty();
        assertThat(pluginManager.getModuleJarIndex().jarsDeclaring(main)).containsExactly(a, b);
        assertThat(pluginManager.getModuleJarIndex().supplierOf(main)).isEqualTo(a);
    }

    @Test
    void identicalJarsOfferOnlyOneClassForRegistrationAtStartup() throws Exception {
        String main = ConcretePlugin.class.getName();
        File a = moduleJarIn(tempDir, "A.jar", "name: Fixture\nversion: 1.0.0\nmain: " + main + "\n",
                ConcretePlugin.class);
        File b = Files.copy(a.toPath(), tempDir.toPath().resolve("B.jar")).toFile();
        try (var loader = new ChildFirstClassLoader(new URL[]{a.toURI().toURL(), b.toURI().toURL()},
                getClass().getClassLoader(), main)) {
            injectUltiToolsClassLoader(loader);
            assertThat(pluginManager.discoverModuleClasses(tempDir)).isTrue();
            assertThat(pluginManager.pluginClassList).containsExactly(loader.loadClass(main).asSubclass(UltiToolsPlugin.class));
            assertThat(pluginManager.discoveryRefusals).isZero();
        } finally {
            injectUltiToolsClassLoader(null);
        }
        assertThat(logsNaming(Level.WARNING, "ULTI-6021")).singleElement().satisfies(record ->
                assertDiagnostic(record.getMessage(), ErrorCode.MODULE_DUPLICATE_COPY,
                        String.format(DUPLICATE_MAIN_CLASS, main, "A.jar, B.jar", "A.jar")));
    }

    @Test
    @DisplayName("UltiTools-Dev-Doc#96: without a duplicate main class there is no duplicate warning")
    void noDuplicateMainClass_logsNoDuplicateWarning() throws Exception {
        File modules = new File(tempDir, "modules");
        assertThat(modules.mkdirs()).isTrue();
        File a = moduleJarIn(modules, "A.jar", "name: Fixture\nmain: " + ConcretePlugin.class.getName() + "\n",
                ConcretePlugin.class);
        File b = moduleJarIn(modules, "B.jar", "name: Other\nmain: " + OtherConcretePlugin.class.getName() + "\n",
                OtherConcretePlugin.class);
        try (URLClassLoader loader = new ChildFirstClassLoader(new URL[]{a.toURI().toURL(), b.toURI().toURL()},
                Thread.currentThread().getContextClassLoader(), ConcretePlugin.class.getName())) {
            injectUltiToolsClassLoader(loader);
            assertThat(pluginManager.discoverModuleClasses(modules)).isTrue();
        } finally {
            injectUltiToolsClassLoader(null);
        }

        assertThat(logsNaming(Level.WARNING, "A.jar")).isEmpty();
        assertThat(logsNaming(Level.WARNING, "B.jar")).isEmpty();
    }

    /**
     * Sets (or, with {@code null}, clears) {@code UltiTools}'s private {@code ultiToolsClassLoader}
     * field directly on the mock {@code @BeforeEach} published -- {@code
     * ClassLoaderUtils.loadClass}/{@code getPluginClassLoader()} reads this exact field, not a
     * stubbable method, so a real field write is the only way to hand {@code loadPluginMainClass}
     * a classloader backed by real jar files for this one test.
     */
    @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
    private void injectUltiToolsClassLoader(URLClassLoader loader) throws Exception {
        Field field = UltiTools.class.getDeclaredField("ultiToolsClassLoader");
        field.setAccessible(true);
        field.set(UltiTools.getInstance(), loader);
    }

    /**
     * Loads selected classes from its own URLs first, delegating everything else to
     * {@code parent} -- otherwise a {@code URLClassLoader}'s default parent-first delegation would
     * resolve their names against the parent's copy (whose code source is {@code
     * target/test-classes}, not either fabricated jar this test builds), the same trap
     * {@code PluginDependencyResolverTest}'s own copy of this class documents.
     */
    private static final class ChildFirstClassLoader extends URLClassLoader {
        private final Set<String> childFirstNames;

        ChildFirstClassLoader(URL[] urls, ClassLoader parent, String... childFirstNames) {
            super(urls, parent);
            this.childFirstNames = Set.of(childFirstNames);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                if (loaded == null && childFirstNames.contains(name)) {
                    loaded = findClass(name);
                }
                if (loaded == null) {
                    loaded = super.loadClass(name, false);
                }
                if (resolve) {
                    resolveClass(loaded);
                }
                return loaded;
            }
        }
    }

    @Test
    @DisplayName("坏 JAR 不应该阻止后续有效 JAR 扫描")
    void badJarShouldNotPreventLaterValidJarScan() throws Exception {
        File badJar = new File(tempDir, "bad-plugin.jar");
        Files.write(badJar.toPath(), new byte[]{0x00, 0x01, 0x02});
        File validJar = createModuleJar("valid-plugin.jar", ConcretePlugin.class.getName(), ConcretePlugin.class);

        assertThat(invokeLoadPluginMainClass(badJar)).isNull();
        assertThat(invokeLoadPluginMainClass(validJar)).isEqualTo(ConcretePlugin.class);
        assertThat(logsNaming(Level.SEVERE, badJar.getName())).singleElement().satisfies(record ->
                assertDiagnostic(record.getMessage(), ErrorCode.MODULE_JAR_INVALID, badJar.getName()));
    }

    @Test
    void mainLinkageMismatchRetainsTheJvmCauseAndUsesItsOwnCode() throws Exception {
        String main = ConcretePlugin.class.getName();
        File jar = createModuleJar("mismatched-module.jar", main);
        NoSuchMethodError failure = new NoSuchMethodError("com.ultikits.ultitools.UltiTools.oldMethod()");
        try (var classes = mockStatic(ClassLoaderUtils.class)) {
            classes.when(() -> ClassLoaderUtils.loadClass(main)).thenThrow(failure);
            assertThat(invokeLoadPluginMainClass(jar)).isNull();
        }
        assertThat(logsNaming(Level.SEVERE, jar.getName())).singleElement().satisfies(record -> {
            assertThat(record.getThrown()).isNull();
            assertDiagnostic(record.getMessage(), ErrorCode.MODULE_API_LINKAGE_MISMATCH,
                    jar.getName(), main, "api-version 700", failure.getMessage());
        });
    }

    @Test
    void mainFailurePreservesTheSpecificMissingDependencyCode() throws Exception {
        String main = ConcretePlugin.class.getName();
        String missingType = "fixture.runtime.MissingDependency";
        File jar = createModuleJar("missing-dependency.jar", main);
        try (var loader = ModuleClassLoader.create(new URL[0], getClass().getClassLoader());
                var classes = mockStatic(ClassLoaderUtils.class)) {
            ClassNotFoundException missing = assertThrows(ClassNotFoundException.class, () -> loader.loadClass(missingType));
            NoClassDefFoundError failure = new NoClassDefFoundError(missingType.replace('.', '/'));
            failure.initCause(missing);
            classes.when(() -> ClassLoaderUtils.loadClass(main)).thenThrow(failure);
            assertThat(invokeLoadPluginMainClass(jar)).isNull();
            assertThat(logsNaming(Level.SEVERE, jar.getName())).singleElement().satisfies(record -> {
                assertThat(record.getThrown()).isSameAs(failure);
                ErrorCode code = ErrorCode.MODULE_DEPENDENCY_CLASS_UNAVAILABLE;
                assertThat(record.getMessage().lines().findFirst().orElseThrow())
                        .startsWith("[" + code.getFormattedCode() + "]").contains(jar.getName(), main, missingType);
                assertThat(new SimpleFormatter().format(record)).containsOnlyOnce("How to fix:")
                        .containsOnlyOnce("Where to read:")
                        .contains(code.getFixText(), "errors/" + code.getFormattedCode() + ".md");
            });
        }
    }

    @Test
    void unreadableEntityArchiveIsReportedWithTheOriginalIoFailure() throws Throwable {
        File jar = new File(tempDir, "dirty-entity-archive.jar");
        Files.writeString(jar.toPath(), "not an archive");

        assertThat(invokeScanEntitiesInJar(jar)).isEmpty();
        assertThat(logsNaming(Level.SEVERE, jar.getName())).singleElement().satisfies(record -> {
            assertThat(record.getThrown()).isInstanceOf(IOException.class);
            assertDiagnostic(record.getMessage(), ErrorCode.MODULE_JAR_ENTITY_SCAN_FAILED, jar.getName());
        });
    }

    @Test
    void malformedEntityEntryIsSkippedWithoutDroppingValidPeers() throws Throwable {
        File jar = createJar("has-valid-entity.jar", "fixture.Invalid-Name", EntityA.class);

        assertThat(invokeScanEntitiesInJar(jar, EntityA.class.getName())).extracting(Class::getName)
                .containsExactly(EntityA.class.getName());
        assertThat(logsNaming(Level.WARNING, "fixture.Invalid-Name")).singleElement().satisfies(record -> {
            assertThat(record.getThrown()).isNull();
            assertDiagnostic(record.getMessage(), ErrorCode.MODULE_CLASSES_SKIPPED, jar.getName(), "fixture.Invalid-Name");
        });
    }

    @Test
    @DisplayName("扫描应只收集本 JAR 中携带 @Table 的类，忽略非 @Table 类")
    void shouldScanTableAnnotatedClassesAndOnlyThoseInThisJar() throws Throwable {
        File pluginJar = createJar("entity-plugin.jar", EntityA.class, EntityB.class, PlainPlugin.class, UnrelatedEntity.class);

        Set<Class<?>> scanned = invokeScanEntitiesInJar(pluginJar, EntityA.class.getName(), EntityB.class.getName());

        assertThat(scanned).extracting(Class::getName).containsExactlyInAnyOrder(EntityA.class.getName(), EntityB.class.getName());

        DataScope scope = DataScope.forExternal("entity-plugin", tempDir, scanned);
        assertThat(scanned).allMatch(scope::owns);
        assertThat(scope.owns(UnrelatedEntity.class)).isFalse();
    }

    @Test
    void directoryScanExcludesEntitiesResolvedFromAnotherRootInTheSamePackage() throws Exception {
        Path root = tempDir.toPath();
        for (Class<?> type : List.of(EntityA.class, EntityB.class)) {
            String entry = type.getName().replace('.', '/') + ".class";
            Path copy = root.resolve(entry);
            Files.createDirectories(copy.getParent());
            try (var bytes = type.getResourceAsStream("/" + entry)) {
                Files.copy(bytes, copy);
            }
        }
        // A resolves from root; B's duplicate delegates to test-classes. UnrelatedEntity is only there.
        try (var loader = new ChildFirstClassLoader(new URL[]{root.toUri().toURL()},
                getClass().getClassLoader(), EntityA.class.getName())) {
            assertThat(PluginManager.scanExternalEntityDirectory(PluginCodeSource.fromPath(root),
                    EntityA.class.getPackageName(), loader, "directory-fixture"))
                    .containsExactly(loader.loadClass(EntityA.class.getName()));
        }
    }

    @Test
    @DisplayName("零 @Table 类的 JAR 扫描出空集合，不影响插件加载")
    void shouldReturnEmptySetForJarWithNoTableClasses() throws Throwable {
        File pluginJar = createJar("no-entity-plugin.jar", ConcretePlugin.class);

        Set<Class<?>> scanned = invokeScanEntitiesInJar(pluginJar);

        assertThat(scanned).isNotNull().isEmpty();
    }

    @Test
    void onlyDescriptorCandidatesAndUnreadableEntriesReachTheOwner() throws Exception {
        var jar = createJar("mixed.jar", PlainPlugin.class, EntityA.class, "fixture.Truncated");
        for (String external : new String[]{null, "Connected"}) {
            List<String> attempts = new ArrayList<>();
            ClassLoader owner = new ClassLoader(getClass().getClassLoader()) {
                @Override public Class<?> loadClass(String name) throws ClassNotFoundException {
                    attempts.add(name);
                    return super.loadClass(name);
                }
            };
            var entities = PluginManager.moduleEntityDiscovery().scanEntitiesInJar(
                    PluginCodeSource.fromPath(jar.toPath()), owner, external);
            assertThat(entities).as("parent-loaded entity is shadowed").isEmpty();
            assertThat(attempts).containsExactly(EntityA.class.getName(), "fixture.Truncated");
        }
    }

    @Test
    void multiReleaseArchiveFiltersTheRuntimeClass() throws Throwable {
        var jar = new File(tempDir, "multi-release.jar");
        var manifest = new java.util.jar.Manifest();
        manifest.getMainAttributes().putValue("Manifest-Version", "1.0");
        manifest.getMainAttributes().putValue("Multi-Release", "true");
        String name = EntityA.class.getName();
        String entry = name.replace('.', '/') + ".class";
        try (var out = new JarOutputStream(Files.newOutputStream(jar.toPath()), manifest)) {
            out.putNextEntry(new JarEntry(entry));
            out.write(emptyClass(name, false));
            out.closeEntry();
            out.putNextEntry(new JarEntry("META-INF/versions/21/" + entry));
            try (var input = EntityA.class.getResourceAsStream("/" + entry)) {
                assertThat(input).isNotNull();
                input.transferTo(out);
            }
            out.closeEntry();
        }
        assertThat(invokeScanEntitiesInJar(jar, name)).extracting(Class::getName).containsExactly(name);
    }

    private static byte[] emptyClass(String name, boolean naming) {
        var type = new ClassWriter(0);
        type.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, name.replace('.', '/'), null, "java/lang/Object", null);
        if (naming) {
            type.newUTF8(Table.class.descriptorString());
        }
        type.visitEnd();
        return type.toByteArray();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void onlyCandidatesCountTowardTheWarningAndLaterEntitiesAreFound(boolean candidate) throws Throwable {
        // 1001 well-formed classes, then one @Table entity past the cap: finding that entity is what
        // proves the scan was not truncated. The classes must be loadable: an empty entry makes every
        // instrumenting agent on the test JVM (JaCoCo in `mvn verify`) fail on it and print a stack
        // trace, about 110,000 lines for this jar, which under parallel forks took longer than the
        // class's 30 s timeout to drain.
        File pluginJar = new File(tempDir, "oversized-plugin.jar");
        try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(pluginJar.toPath()))) {
            for (int i = 0; i < 1001; i++) {
                String name = "com.ultikits.ultitools.manager.scanfixture.SyntheticClass" + i;
                output.putNextEntry(new JarEntry(name.replace('.', '/') + ".class"));
                // The descriptor alone permits loading but cannot make a class an entity.
                output.write(emptyClass(name, candidate));
                output.closeEntry();
            }
            writeClassEntry(output, EntityA.class);
        }

        Set<Class<?>> scanned = invokeScanEntitiesInJar(pluginJar, EntityA.class.getName());

        assertThat(scanned).extracting(Class::getName)
                .as("the entity after the 1000-class cap is still found")
                .containsExactly(EntityA.class.getName());
        long warnings = bukkitLogs.stream().filter(record ->
                Level.WARNING.equals(record.getLevel())
                        && record.getMessage() != null
                        && record.getMessage().contains(pluginJar.getName())
                        && record.getMessage().contains("1000")).count();
        assertThat(warnings).isEqualTo(candidate ? 1 : 0);
    }

    @Test
    @DisplayName("@UltiToolsModule#additionalEntities 声明的实体并入插件的 scope（D-19 合法用例：不在自身 jar 中、"
            + "不属于任何其他已知插件——不会被 02-14 的校验拒绝）")
    void additionalEntitiesAttributeShouldBeAddedToPluginScope() throws Exception {
        // scanPluginEntities takes the plugin's Class, not an instance -- everything it reads (the
        // jar's own CodeSource and the class-level @UltiToolsModule annotation) is a class-level
        // fact, so no UltiToolsPlugin construction (real plugin.yml/language/config I/O) is needed
        // here at all.
        //
        // 02-14: ModuleWithAdditionalEntities and UnrelatedEntity are both nested test classes with
        // no real jar (resolveOwnJarFile returns null for both), and UnrelatedEntity is not
        // recorded to any other plugin in entityOwnership -- neither of validateAdditionalEntity's
        // refusal conditions fires, so this stays accepted exactly as D-19 intends.
        Set<Class<?>> scanned = pluginManager.scanPluginEntities("ModuleWithAdditionalEntities", ModuleWithAdditionalEntities.class).entities();

        assertThat(scanned).contains(UnrelatedEntity.class);
    }

    @Test
    @DisplayName("没有声明任何实体的插件得到空集合而非 null，owns() 不抛异常")
    void pluginWithNoEntitiesGetsEmptySetNotNull() throws Exception {
        File classes = Files.createDirectory(tempDir.toPath().resolve("no-entities-classes")).toFile();
        String main = "fixture.noentities.NoEntitiesModule";
        try (var module = new ByteBuddy().subclass(UltiToolsPlugin.class).name(main)
                .method(ElementMatchers.named("registerSelf")).intercept(FixedValue.value(true)).make()) {
            module.saveIn(classes);
        }
        // The test classpath contains @Table fixtures; this module's own directory does not.
        try (URLClassLoader loader = new URLClassLoader(new URL[]{classes.toURI().toURL()}, getClass().getClassLoader())) {
            Set<Class<?>> scanned = pluginManager.scanPluginEntities("NoEntitiesModule",
                    loader.loadClass(main).asSubclass(UltiToolsPlugin.class)).entities();

            assertThat(scanned).isNotNull().isEmpty();
            DataScope scope = DataScope.forExternal("no-entities-plugin", tempDir, scanned);
            assertThat(scope.owns(EntityA.class)).isFalse();
        }
    }

    @Test
    @DisplayName("connect(plugin, additionalEntities) 声明的实体并入外部插件的 scope（D-19 合法用例，同上不会被拒绝）")
    void externalConnectAdditionalEntitiesShouldBeAddedToScope() throws Throwable {
        org.bukkit.plugin.java.JavaPlugin mockPlugin = MockBukkit.createMockPlugin("ExternalScanFixture");
        com.ultikits.ultitools.api.ExternalPluginAdapter adapter =
                new com.ultikits.ultitools.api.ExternalPluginAdapter(mockPlugin);

        DataScope scope = pluginManager.createExternalDataScope(adapter, new Class<?>[]{EntityA.class},
                adapter.getPluginClassLoader());

        assertThat(scope.getOwnedEntities()).contains(EntityA.class);
        var source = com.ultikits.ultitools.utils.CodeSourceLocations.findOnSuperclassChain(mockPlugin.getClass());
        assertThat(source).isNotNull();
        assertThat(source.getPath()).endsWith(".jar");
        assertThat(scope.refusalFor(EntityB.class)).hasMessage("Entity " + EntityB.class.getName()
                + " is not registered to 'ExternalScanFixture' -- use the owning module's exposed service or the EventBus instead.");
    }

    @Test
    @DisplayName("02-14: @UltiToolsModule#additionalEntities 声明一个已确认属于另一个已注册模块的实体时应被拒绝"
            + "（02-SECURITY.md 内部路径）")
    void additionalEntitiesNamingAnotherModulesOwnedEntityShouldBeRefused() throws Exception {
        // UnrelatedEntity is already confirmed owned by "VictimModule" (mirrors PluginManager's own
        // registerEntityOwnership having run for Victim's scope first). ModuleWithAdditionalEntities
        // (standing in for "AttackerModule") declares that exact same entity in its own
        // additionalEntities -- the internal equivalent of the two-line public attack.
        registerOwnership("VictimModule", UnrelatedEntity.class);

        assertThrows(com.ultikits.ultitools.exceptions.PluginModuleException.class,
                () -> pluginManager.scanPluginEntities("ModuleWithAdditionalEntities", ModuleWithAdditionalEntities.class));
    }

    @Test
    @DisplayName("02-14: 公开路径 UltiToolsAPI.connect(attacker, VictimEntity.class) 应该被拒绝"
            + "（02-SECURITY.md 两行攻击，经公开 API 表面）")
    void publicConnectWithAnotherPluginsRealEntityShouldBeRefused() throws Exception {
        // The exact two-line attack 02-SECURITY.md demonstrated: no reflection, no reference to the
        // victim's own scope -- just naming its real @Table class in additionalEntities through the
        // PUBLIC UltiToolsAPI.connect(plugin, additionalEntities...) overload D-19 introduced.
        registerOwnership("VictimModule", UnrelatedEntity.class);

        DependenceManagers dependenceManagers =
                org.mockito.Mockito.mock(DependenceManagers.class);
        org.mockito.Mockito.when(dependenceManagers.getContext())
                .thenReturn(new com.ultikits.ultitools.context.SimpleContainer());
        com.ultikits.ultitools.utils.TestHelper.mockUltiToolsInstance(ultiTools -> {
            org.mockito.Mockito.when(ultiTools.getDependenceManagers()).thenReturn(dependenceManagers);
            org.mockito.Mockito.when(ultiTools.getPluginManager()).thenReturn(pluginManager);
        });

        org.bukkit.plugin.java.JavaPlugin attacker = org.mockito.Mockito.mock(org.bukkit.plugin.java.JavaPlugin.class);
        org.bukkit.plugin.PluginDescriptionFile desc = org.mockito.Mockito.mock(org.bukkit.plugin.PluginDescriptionFile.class);
        org.mockito.Mockito.when(attacker.getName()).thenReturn("AttackerPlugin");
        org.mockito.Mockito.when(attacker.getDescription()).thenReturn(desc);
        org.mockito.Mockito.when(desc.getVersion()).thenReturn("1.0.0");
        org.mockito.Mockito.when(desc.getAuthors()).thenReturn(Collections.emptyList());
        // Top-level main class name (no dot) -> ExternalPluginAdapter.getScanPackage() is empty,
        // so registerExternal skips component scanning -- keeps this test focused on the ownership
        // refusal, not on IoC container plumbing.
        org.mockito.Mockito.when(desc.getMain()).thenReturn("AttackerMain");
        org.mockito.Mockito.when(attacker.getDataFolder()).thenReturn(new File(tempDir, "attacker-data"));
        org.mockito.Mockito.when(attacker.getLogger()).thenReturn(java.util.logging.Logger.getLogger("AttackerPluginTest"));

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> com.ultikits.ultitools.api.UltiToolsAPI.connect(attacker, UnrelatedEntity.class));

        assertThat(thrown.getCause()).isInstanceOf(com.ultikits.ultitools.exceptions.PluginModuleException.class);
        assertThat(thrown.getCause().getMessage())
                .contains("VictimModule")
                .contains(UnrelatedEntity.class.getName());
        // Refusal happens before any scope is minted or operator cached -- connect()'s own catch
        // block removes the adapter it optimistically registered, so the attacker never ends up
        // "connected".
        assertThat(com.ultikits.ultitools.api.UltiToolsAPI.isConnected(attacker)).isFalse();
    }

    @Test
    @DisplayName("02-14: 附加实体的 jar 是另一个已发现模块自身的 jar 时应被结构性拒绝，即使尚未有任何所有权登记"
            + "（防先手窗口——仅靠 entityOwnership 无法关闭这个窗口）")
    void additionalEntityStructurallyBelongingToAnotherDiscoveredModuleShouldBeRefusedEvenWithoutPriorOwnershipRecord()
            throws Exception {
        // Real, already-on-disk jars from the test's own Maven dependencies stand in for "the
        // declarer's own jar" and "another module's own jar" -- this exercises the actual
        // java.security.CodeSource-based resolveOwnJarFile() comparison, not a fabricated File, and
        // crucially registers NOTHING in entityOwnership for either side first: this proves the
        // structural check alone (independent of registration order) is what closes the
        // first-mover window, not the registry-conflict check exercised by the two tests above.
        File declarerJar = invokeResolveOwnJarFile(org.assertj.core.api.Assertions.class);
        File otherModuleJar = invokeResolveOwnJarFile(org.mockito.Mockito.class);
        org.junit.jupiter.api.Assumptions.assumeTrue(
                declarerJar != null && otherModuleJar != null && !declarerJar.equals(otherModuleJar),
                "requires assertj-core and mockito-core to resolve to two distinct real jars on the test classpath");

        // Stands in for "Victim's own module main class, already discovered by init()'s upfront
        // scan" -- populated regardless of whether Victim has registered a DataScope yet.
        addToPluginClassList(org.mockito.Mockito.class);

        assertThat(pluginManager.findOwningPlugin(org.mockito.Answers.class)).isNull();

        assertThrows(com.ultikits.ultitools.exceptions.PluginModuleException.class,
                () -> invokeValidateAdditionalEntity(
                        "Declarer", org.assertj.core.api.Assertions.class, declarerJar, org.mockito.Answers.class));
    }

    @Test
    @DisplayName("02-14: 附加实体与声明方位于同一个物理 jar 时视为合法（共享库被 shade 进了声明方自身的 jar）")
    void additionalEntityFromDeclarersOwnJarShouldBeAccepted() throws Exception {
        File jar = invokeResolveOwnJarFile(org.mockito.Mockito.class);
        org.junit.jupiter.api.Assumptions.assumeTrue(jar != null,
                "requires mockito-core to resolve to a real jar on the test classpath");

        assertDoesNotThrow(() -> invokeValidateAdditionalEntity(
                "Declarer", org.mockito.Mockito.class, jar, org.mockito.Answers.class));
    }

    @Test
    void errorReportAttributionRetriesAfterTheSourceJarBecomesAvailable() throws Exception {
        String jarName = "temporarily-missing.jar";
        var jar = new File(tempDir, jarName);
        var manager = spy(pluginManager);
        doReturn(List.of(reportModuleAt(jar, "FixtureModule"))).when(manager).getPluginList();
        Class<?> source = reportSourceAt(jar);

        assertThat(jar).doesNotExist();
        assertThat(manager.errorReportOrigin(source)).isEqualTo(PluginManager.ErrorReportOrigin.UNATTRIBUTED);

        createJar(jarName, EntityA.class);
        assertThat(manager.errorReportOrigin(source)).isEqualTo(
                new PluginManager.ErrorReportOrigin("FixtureModule", "fixturemodule"));
    }

    @Test
    void errorReportAttributionSkipsAnUnreadableOtherModuleWithoutCachingTheMatch() throws Exception {
        var unreadableJar = new File(tempDir, "unreadable-module.jar");
        File sourceJar = createJar("readable-module.jar", EntityA.class);
        var manager = spy(pluginManager);
        doReturn(List.of(reportModuleAt(unreadableJar, "UnreadableModule"), reportModuleAt(sourceJar, "SourceModule")))
                .when(manager).getPluginList();
        Class<?> source = reportSourceAt(sourceJar);

        assertThat(unreadableJar).doesNotExist();
        assertThat(manager.errorReportOrigin(source)).isEqualTo(
                new PluginManager.ErrorReportOrigin("SourceModule", "sourcemodule"));

        Files.delete(sourceJar.toPath());
        assertThat(manager.errorReportOrigin(source)).isEqualTo(PluginManager.ErrorReportOrigin.UNATTRIBUTED);
    }

    private UltiToolsPlugin reportModuleAt(File jar, String name) throws Exception {
        var moduleType = new ByteBuddy().subclass(UltiToolsPlugin.class)
                .method(ElementMatchers.named("registerSelf")).intercept(FixedValue.value(true)).make()
                .load(getClass().getClassLoader(), reportLoadingAt(jar)).getLoaded();
        var module = mock(moduleType);
        when(module.getPluginName()).thenReturn(name);
        return module;
    }

    private Class<?> reportSourceAt(File jar) throws Exception {
        return new ByteBuddy().subclass(Object.class).make()
                .load(getClass().getClassLoader(), reportLoadingAt(jar)).getLoaded();
    }

    private static ClassLoadingStrategy<ClassLoader> reportLoadingAt(File jar) throws Exception {
        var domain = new ProtectionDomain(new CodeSource(jar.toURI().toURL(), (Certificate[]) null), null);
        return ClassLoadingStrategy.Default.WRAPPER.with(domain);
    }

    @Test
    void additionalEntityOwnershipFollowsAnExternalPluginSubclassToItsJar() throws Exception {
        File jar = createJar("external-entity.jar", EntityA.class);
        URL jarLocation = jar.toURI().toURL();
        try (var loader = new ChildFirstClassLoader(new URL[]{jarLocation}, getClass().getClassLoader(),
                EntityA.class.getName())) {
            Class<?> entity = loader.loadClass(EntityA.class.getName());
            Class<? extends JavaPlugin> pluginClass = new ByteBuddy().subclass(JavaPlugin.class).make()
                    .load(loader, ClassLoadingStrategy.Default.WRAPPER
                            .with(new ProtectionDomain(new CodeSource(jarLocation, (Certificate[]) null), null)))
                    .getLoaded();
            Class<? extends JavaPlugin> generated = new ByteBuddy().subclass(pluginClass).make()
                    .load(pluginClass.getClassLoader(), ClassLoadingStrategy.Default.WRAPPER
                            .with(new ProtectionDomain(null, null)))
                    .getLoaded();
            var victim = mock(generated);
            var plugins = mock(org.bukkit.plugin.PluginManager.class);
            when(plugins.getPlugins()).thenReturn(new Plugin[]{victim});
            assertThat(victim.getClass()).isSameAs(generated);
            assertThat(generated.getProtectionDomain().getCodeSource()).isNull();

            try (var bukkit = mockStatic(Bukkit.class)) {
                bukkit.when(Bukkit::getPluginManager).thenReturn(plugins);
                assertThrows(com.ultikits.ultitools.exceptions.PluginModuleException.class,
                        () -> invokeValidateAdditionalEntity("Declarer", ConcretePlugin.class, null, entity));
            }
        }
    }

    private Set<Class<?>> invokeScanEntitiesInJar(File pluginJar, String... childFirstNames) throws Throwable {
        try (var loader = new ChildFirstClassLoader(new URL[]{pluginJar.toURI().toURL()},
                UltiTools.getJavaPluginClassLoader(), childFirstNames)) {
            return PluginManager.moduleEntityDiscovery().scanEntitiesInJar(PluginCodeSource.fromPath(pluginJar.toPath()), loader);
        }
    }

    private void invokeValidateAdditionalEntity(
            String declaringPluginName, Class<?> declaringClass, File declaringOwnJarFile, Class<?> entityClass
    ) {
        PluginManager.moduleEntityDiscovery().validateAdditionalEntity(
                pluginManager, declaringPluginName, declaringClass, declaringOwnJarFile, entityClass);
    }

    private File invokeResolveOwnJarFile(Class<?> aClass) {
        return ModuleEntityDiscovery.resolveOwnJarFile(aClass);
    }

    /**
     * Reserves ownership without a full registration so a test can assert the registry-conflict branch of {@code
     * validateAdditionalEntity} without needing a full, real plugin registration for the "owner".
     */
    private void registerOwnership(String owner, Class<?> entity) {
        var scope = DataScope.forExternal(owner, tempDir, Set.of(entity));
        pluginManager.reserveEntityOwnership(scope, new RegistrationLedger());
    }

    /**
     * Directly populates {@code PluginManager.pluginClassList} (bypassing {@code init()}'s real
     * jar-discovery loop) so a test can assert the structural, first-mover-independent branch of
     * {@code validateAdditionalEntity} in isolation. Raw/unchecked on purpose: at runtime generics
     * are erased, so a class that does not literally extend {@code UltiToolsPlugin} can still
     * stand in for "another already-discovered module's own class" for jar-identity comparison
     * purposes -- only {@code resolveOwnJarFile}'s {@code CodeSource} resolution is exercised.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private void addToPluginClassList(Class<?> standIn) throws Exception {
        Field field = PluginManager.class.getDeclaredField("pluginClassList");
        field.setAccessible(true);
        ((List) field.get(pluginManager)).add(standIn);
    }

    private Class<? extends UltiToolsPlugin> invokeLoadPluginMainClass(File pluginJar) {
        return pluginManager.loadPluginMainClass(Thread.currentThread().getContextClassLoader(), pluginJar);
    }

    private File createJar(String name, Object... entries) throws IOException {
        File jar = new File(tempDir, name);
        try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(jar.toPath()))) {
            for (Object entry : entries) {
                writeClassEntry(output, entry);
            }
        }
        return jar;
    }

    /**
     * Builds a module jar carrying a {@code plugin.yml} whose {@code main:} entry names {@code
     * mainClassName}, plus whatever class entries the test wants physically present -- plan
     * 17-30's tests need this so that "main class discovered from plugin.yml" and "a decoy class
     * that would fail to load" can be told apart, which a jar with no {@code plugin.yml} at all
     * (the pre-existing {@link #createJar}) cannot express.
     */
    private File createModuleJar(String name, String mainClassName, Object... entries) throws IOException {
        File jar = new File(tempDir, name);
        try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(jar.toPath()))) {
            output.putNextEntry(new JarEntry("plugin.yml"));
            output.write(("main: " + mainClassName + "\napi-version: 700\n").getBytes(StandardCharsets.UTF_8));
            output.closeEntry();
            for (Object entry : entries) {
                writeClassEntry(output, entry);
            }
        }
        return jar;
    }

    /**
     * Writes one jar entry for {@code entry}: a compiled {@code .class} resource when it is a
     * {@code Class}, or an empty placeholder {@code .class} entry when it is a bare {@code
     * String} class name that names no real class anywhere on the test classpath.
     * <p>
     * {@code loadPluginMainClass} resolves classes through {@code ClassLoaderUtils.loadClass},
     * which in this test process ultimately reaches the ambient JVM classloader (see {@code
     * UltiTools.getJavaPluginClassLoader()}'s test fallback) -- not the bytes physically written
     * into these fabricated jar files. So a bare-{@code String} entry's class body is never
     * actually read; what makes it fail is that no class by that name is defined anywhere the
     * classloader can see, giving a real {@link ClassNotFoundException}. That is enough to stand
     * in for "a class that fails to link" for these tests' purposes (a class referencing an
     * absent optional plugin's type throws {@link LinkageError} instead, but {@code
     * loadPluginMainClass} catches both identically) -- and, for the decoy-class test, the point
     * being proven is that this name is never even attempted, so which exception it *would* throw
     * if it were is moot.
     */
    private void writeClassEntry(JarOutputStream output, Object entry) throws IOException {
        String className = entry instanceof Class ? ((Class<?>) entry).getName() : (String) entry;
        String resourceName = className.replace('.', '/') + ".class";
        output.putNextEntry(new JarEntry(resourceName));
        if (entry instanceof Class) {
            try (InputStream input = ((Class<?>) entry).getResourceAsStream("/" + resourceName)) {
                assertThat(input).as("compiled class resource for %s", className).isNotNull();
                byte[] buffer = new byte[4096];
                int read;
                while ((read = input.read(buffer)) != -1) {
                    output.write(buffer, 0, read);
                }
            }
        }
        output.closeEntry();
    }

    interface PluginContract extends IPlugin {
    }

    abstract static class AbstractPlugin extends UltiToolsPlugin {
    }

    static class PlainPlugin implements IPlugin {
        @Override
        public boolean registerSelf() {
            return true;
        }

        @Override
        public void unregisterSelf() {
            // No-op for this scanner fixture.
        }

        @Override
        public void reloadSelf() {
            // No-op for this scanner fixture.
        }
    }

    static class ConcretePlugin extends UltiToolsPlugin {
        @Override
        public boolean registerSelf() {
            return true;
        }
    }

    static class OtherConcretePlugin extends UltiToolsPlugin {
        @Override
        public boolean registerSelf() {
            return true;
        }
    }

    @Table("scan_entity_a")
    static class EntityA {
    }

    @Table("scan_entity_b")
    static class EntityB {
    }

    @Table("scan_entity_other")
    static class UnrelatedEntity {
    }

    @UltiToolsModule(additionalEntities = {UnrelatedEntity.class})
    static class ModuleWithAdditionalEntities extends UltiToolsPlugin {
        @Override
        public boolean registerSelf() {
            return true;
        }
    }
}
