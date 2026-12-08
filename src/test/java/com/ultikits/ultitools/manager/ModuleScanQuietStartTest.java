package com.ultikits.ultitools.manager;

import static com.ultikits.ultitools.exceptions.DiagnosticAssertions.assertDiagnostic;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.bukkit.Bukkit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockbukkit.mockbukkit.MockBukkit;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.api.ExternalPluginAdapter;
import com.ultikits.ultitools.context.ComponentScanner;
import com.ultikits.ultitools.context.PluginCodeSource;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.utils.CodeSourceLocations;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.ModuleScanDiagnostics;
import com.ultikits.ultitools.utils.TestHelper;

/**
 * Module-scan regression guards retained from the former mixed audit/scan fixture (#557).
 * Each module goes through main-class loading and the real entity-scan loop. A missing
 * superclass supplies observable FINE and SEVERE records without the removed audit.
 */
@DisplayName("Module scans are quiet on a clean start and use only documented diagnostic codes (#557)")
@Timeout(value = 30, unit = TimeUnit.SECONDS)
@SuppressWarnings("PMD.AvoidAccessibilityAlteration")
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class ModuleScanQuietStartTest {

    private static final Pattern CODE_TOKEN = Pattern.compile("[A-Z]{2,}-[0-9]+");
    private static final String FIXTURE_PACKAGE = "fixture.pkgscan";
    private static final String FIXTURE_MAIN = FIXTURE_PACKAGE + ".FixtureModule";

    @TempDir
    File tempDir;

    private PluginManager pluginManager;
    private final List<LogRecord> captured = Collections.synchronizedList(new ArrayList<>());
    private Handler captureHandler;
    private Logger diagnosticsLogger;
    private Level originalDiagnosticsLevel;
    private Logger bukkitLogger;
    private Level originalBukkitLevel;

    static class CleanPlugin extends UltiToolsPlugin {
        @Override
        public boolean registerSelf() {
            return true;
        }
    }

    public static class MissingParent {
    }

    public static class BrokenScannedClass extends MissingParent {
    }

    @BeforeEach
    void setUp() throws ClassNotFoundException {
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        MockBukkit.createMockPlugin();
        TestHelper.mockUltiToolsInstance();
        pluginManager = new PluginManager();

        captured.clear();
        captureHandler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                captured.add(record);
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
        captureHandler.setLevel(Level.ALL);
        // Initialize before attaching: production may install its bridge in the static initializer.
        // The class name is a compile-time class literal, not external input.
        // nosemgrep: java.lang.security.audit.unsafe-reflection.unsafe-reflection
        Class.forName(ModuleScanDiagnostics.class.getName());
        diagnosticsLogger = Logger.getLogger(ModuleScanDiagnostics.class.getName());
        originalDiagnosticsLevel = diagnosticsLogger.getLevel();
        diagnosticsLogger.setLevel(Level.ALL);
        diagnosticsLogger.addHandler(captureHandler);
        bukkitLogger = Bukkit.getLogger();
        originalBukkitLevel = bukkitLogger.getLevel();
        bukkitLogger.setLevel(Level.ALL);
        bukkitLogger.addHandler(captureHandler);
    }

    @AfterEach
    void tearDown() {
        diagnosticsLogger.removeHandler(captureHandler);
        diagnosticsLogger.setLevel(originalDiagnosticsLevel);
        bukkitLogger.removeHandler(captureHandler);
        bukkitLogger.setLevel(originalBukkitLevel);
        MockBukkitHelper.safeUnmock();
    }

    @Test
    @DisplayName("two clean module jars registered at start-up produce no record at INFO or above")
    void twoCleanModulesAreQuiet() throws Throwable {
        startUp(createModuleJar("clean-one.jar", CleanPlugin.class));
        startUp(createModuleJar("clean-two.jar", CleanPlugin.class));

        assertThat(atInfoOrAbove()).as("records a clean start printed").isEmpty();
    }

    @Test
    @DisplayName("a broken class produces one documented diagnostic and no internal requirement code")
    void onlyThePublicErrorCodeAppearsOnABrokenScan() throws Throwable {
        startUp(createModuleJar("clean-code.jar", CleanPlugin.class));
        File brokenJar = createModuleJar("broken-code.jar", CleanPlugin.class, BrokenScannedClass.class);
        Field field = UltiTools.class.getDeclaredField("ultiToolsClassLoader");
        field.setAccessible(true);
        Object originalLoader = field.get(UltiTools.getInstance());
        // Define the scanned class from this JAR, but make its superclass genuinely unavailable.
        try (URLClassLoader loader = new URLClassLoader(new URL[]{brokenJar.toURI().toURL()},
                getClass().getClassLoader()) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                synchronized (getClassLoadingLock(name)) {
                    if (name.equals(MissingParent.class.getName())) {
                        throw new ClassNotFoundException(name);
                    }
                    if (!name.equals(BrokenScannedClass.class.getName())) {
                        return super.loadClass(name, resolve);
                    }
                    Class<?> loaded = findLoadedClass(name);
                    if (loaded == null) {
                        loaded = findClass(name);
                    }
                    if (resolve) {
                        resolveClass(loaded);
                    }
                    return loaded;
                }
            }
        }) {
            field.set(UltiTools.getInstance(), loader);
            startUp(brokenJar);
        } finally {
            field.set(UltiTools.getInstance(), originalLoader);
        }

        List<LogRecord> records = snapshot();
        assertThat(records).as("control: the capture saw real scan diagnostics")
                .anyMatch(r -> r.getLevel().equals(Level.FINE) && r.getThrown() instanceof NoClassDefFoundError);
        assertThat(atInfoOrAbove()).singleElement().satisfies(summary -> {
            assertThat(summary.getLevel()).isEqualTo(Level.SEVERE);
            assertThat(summary.getThrown()).isNull();
            assertDiagnostic(summary.getMessage(), ErrorCode.MODULE_CLASSES_SKIPPED,
                    "Module 'broken-code.jar' skipped 1 class(es)", BrokenScannedClass.class.getName());
        });
        List<String> codes = records.stream()
                .map(LogRecord::getMessage)
                .filter(Objects::nonNull)
                .flatMap(message -> CODE_TOKEN.matcher(message).results())
                .map(MatchResult::group)
                .toList();
        // Only the documented error code in the heading and its documentation path are allowed.
        assertThat(codes).containsExactly("ULTI-6017", "ULTI-6017");
    }

    @ParameterizedTest
    @ValueSource(strings = {"com/example/1Bad.class", "com/example/not-package-info.class"})
    void otherRejectedEntryNamesStillProduceOneWarning(String entry) throws Throwable {
        File jar = new File(tempDir, "metadata.jar");
        try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(jar.toPath()))) {
            output.putNextEntry(new JarEntry("plugin.yml"));
            output.write(("main: " + CleanPlugin.class.getName() + "\napi-version: 700\n")
                    .getBytes(StandardCharsets.UTF_8));
            output.closeEntry();
            // Bytes are irrelevant: name validation rejects the entry before calling the loader.
            output.putNextEntry(new JarEntry(entry));
            output.closeEntry();
        }
        startUp(jar);

        assertThat(atInfoOrAbove()).hasSize(1);
        assertThat(atInfoOrAbove().get(0).getLevel()).isEqualTo(Level.WARNING);
        assertDiagnostic(atInfoOrAbove().get(0).getMessage(), ErrorCode.MODULE_CLASSES_SKIPPED,
                "metadata.jar", entry.replace('/', '.').replace(".class", ""), "Invalid class name format");
    }

    @Test
    void externalEntityArchiveNamesTheOwnerAsAPlugin() throws IOException {
        File jar = createModuleJar("external-entity-scan.jar", BrokenScannedClass.class);
        ExternalPluginAdapter adapter = new ExternalPluginAdapter(MockBukkit.createMockPlugin("ExternalScanFixture"));
        try (var loader = new URLClassLoader(new URL[]{jar.toURI().toURL()}, ClassLoader.getPlatformClassLoader())) {
            pluginManager.createExternalDataScope(adapter, null, loader, PluginCodeSource.fromPath(jar.toPath()));
        }

        assertThat(atInfoOrAbove()).singleElement().satisfies(summary -> {
            assertThat(summary.getLevel()).isEqualTo(Level.SEVERE);
            assertDiagnostic(summary.getMessage(), ErrorCode.MODULE_CLASSES_SKIPPED,
                    "Plugin 'ExternalScanFixture' skipped 1 class(es)", BrokenScannedClass.class.getName());
        });
    }

    private List<LogRecord> snapshot() {
        synchronized (captured) {
            return new ArrayList<>(captured);
        }
    }

    private List<LogRecord> atInfoOrAbove() {
        return snapshot().stream()
                .filter(r -> r.getLevel().intValue() >= Level.INFO.intValue())
                .collect(Collectors.toList());
    }

    /** The two steps the framework runs for every module jar: read the main class, then scan for entities. */
    private void startUp(File moduleJar) throws Throwable {
        MethodHandles.Lookup lookup = MethodHandles.privateLookupIn(PluginManager.class, MethodHandles.lookup());
        MethodHandle load = lookup.findVirtual(PluginManager.class, "loadPluginMainClass",
                MethodType.methodType(Class.class, ClassLoader.class, File.class));
        ClassLoader moduleLoader = UltiTools.getJavaPluginClassLoader();
        Object mainClass = load.invoke(pluginManager, moduleLoader, moduleJar);
        assertThat(mainClass).as("control: %s's main class was found", moduleJar.getName()).isEqualTo(CleanPlugin.class);

        MethodHandle scan = lookup.findStatic(PluginManager.class, "scanEntitiesInJar",
                MethodType.methodType(Set.class, PluginCodeSource.class, ClassLoader.class));
        scan.invoke(PluginCodeSource.fromPath(moduleJar.toPath()), moduleLoader);
    }

    @ParameterizedTest(name = "entity scan: {0}")
    @ValueSource(strings = {"classes", "fixture.jar"})
    void entityScanIgnoresPackageMetadata(String layout) throws Throwable {
        assertFixtureEntityDiscovered(annotatedModule(layout));
        assertScanDiagnostics();
    }

    @Test
    void jarEntityScanIgnoresModuleDescriptor() throws Throwable {
        Path jar = jarClasses(classesWithModuleDescriptor(), "modular.jar");
        try (var archive = new JarFile(jar.toFile())) {
            assertThat(archive.getJarEntry("module-info.class")).isNotNull();
        }
        assertFixtureEntityDiscovered(jar);
        assertThat(snapshot()).extracting(LogRecord::getMessage)
                .filteredOn(message -> message.contains("module-info"))
                .as("records for the compiled module descriptor").isEmpty();
    }

    @Test
    void directoryScanOmitsRootModuleDescriptor() throws IOException {
        Path classes = classesWithModuleDescriptor();
        try (var names = CodeSourceLocations.classNamesInDirectory(classes, classes)) {
            assertThat(names).contains(FIXTURE_MAIN + "$Row").doesNotContain("module-info");
        }
    }

    private void assertFixtureEntityDiscovered(Path source) throws Throwable {
        try (var loader = new URLClassLoader(new URL[]{source.toUri().toURL()}, getClass().getClassLoader())) {
            var module = loader.loadClass(FIXTURE_MAIN).asSubclass(UltiToolsPlugin.class);
            var entities = pluginManager.scanPluginEntities("FixtureModule", module).entities();
            assertThat(entities).isEqualTo(Set.of(loader.loadClass(FIXTURE_MAIN + "$Row")));
        }
    }

    @ParameterizedTest(name = "component scan: {0}")
    @ValueSource(strings = {"classes", "fixture.jar"})
    void componentScanIsQuietForPackageMetadata(String layout) throws Exception {
        Path source = annotatedModule(layout);
        Logger components = Logger.getLogger(ComponentScanner.class.getName());
        Level originalLevel = components.getLevel();
        components.setLevel(Level.ALL);
        components.addHandler(captureHandler);
        try (var loader = new URLClassLoader(new URL[]{source.toUri().toURL()}, getClass().getClassLoader())) {
            var container = new SimpleContainer();
            container.setClassLoader(loader);
            var scanner = new ComponentScanner(container);
            if (Files.isDirectory(source)) {
                scanner.scanClassDirectory(source, loader, FIXTURE_PACKAGE);
            } else {
                scanner.scanPackage(FIXTURE_PACKAGE);
            }
            assertThat(container.getBeanNamesForType(loader.loadClass(FIXTURE_MAIN + "$Row"))).hasSize(1);
            assertScanDiagnostics();
        } finally {
            components.removeHandler(captureHandler);
            components.setLevel(originalLevel);
        }
    }

    private void assertScanDiagnostics() {
        assertThat(atInfoOrAbove()).as("a genuine linkage failure must still reach the operator")
                .anyMatch(r -> r.getMessage().contains(FIXTURE_MAIN + "$Broken"));
        assertThat(snapshot()).filteredOn(r -> r.getMessage().contains(FIXTURE_PACKAGE + ".package-info"))
                .extracting(r -> r.getLevel() + ": " + r.getMessage() + "; thrown=" + r.getThrown())
                .as("records for the compiled package descriptor").isEmpty();
    }

    private Path classesWithModuleDescriptor() throws IOException {
        Path classes = annotatedModule("classes");
        Path descriptor = Files.writeString(tempDir.toPath().resolve("module-info.java"), "module fixture.pkgscan {}");
        int result = javax.tools.ToolProvider.getSystemJavaCompiler().run(null, null, null,
                "-proc:none", "-d", classes.toString(), descriptor.toString());
        assertThat(result).as("javac module descriptor exit status").isZero();
        assertThat(classes.resolve("module-info.class")).isRegularFile();
        return classes;
    }

    /** Neither the module classes nor the omitted dependency are on the parent classpath. */
    private Path annotatedModule(String layout) throws IOException {
        Path temp = tempDir.toPath();
        Path classes = Files.createDirectory(temp.resolve("classes"));
        Path main = Files.writeString(temp.resolve("FixtureModule.java"), """
                package fixture.pkgscan;
                import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
                import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
                import com.ultikits.ultitools.annotations.Service;
                import com.ultikits.ultitools.annotations.Table;
                import com.ultikits.ultitools.annotations.UltiToolsModule;
                @UltiToolsModule(scanBasePackages = "fixture.pkgscan")
                public class FixtureModule extends UltiToolsPlugin {
                    public boolean registerSelf() { return true; }
                    @Service @Table("rows") public static class Row extends BaseDataEntity<String> {}
                    public static class MissingParent {}
                    public static class Broken extends MissingParent {}
                }
                """);
        Path descriptor = Files.writeString(temp.resolve("package-info.java"), "@Deprecated package fixture.pkgscan;");
        int result = javax.tools.ToolProvider.getSystemJavaCompiler().run(null, null, null, "-proc:none",
                "-classpath", System.getProperty("java.class.path"), "-d", classes.toString(),
                main.toString(), descriptor.toString());
        assertThat(result).as("javac exit status").isZero();
        assertThat(classes.resolve("fixture/pkgscan/package-info.class")).isRegularFile();
        Files.delete(classes.resolve("fixture/pkgscan/FixtureModule$MissingParent.class"));
        Files.writeString(classes.resolve("plugin.yml"), "name: FixtureModule\nmain: " + FIXTURE_MAIN
                + "\nversion: 1.0\napi-version: 700\n");
        return layout.equals("classes") ? classes : jarClasses(classes, layout);
    }

    private static Path jarClasses(Path classes, String fileName) {
        Path jar = classes.resolveSibling(fileName);
        int jarResult = java.util.spi.ToolProvider.findFirst("jar").orElseThrow()
                .run(System.out, System.err, "--create", "--file", jar.toString(), "-C", classes.toString(), ".");
        assertThat(jarResult).as("jar exit status").isZero();
        return jar;
    }

    private File createModuleJar(String name, Class<?>... classes) throws IOException {
        File jar = new File(tempDir, name);
        try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(jar.toPath()))) {
            output.putNextEntry(new JarEntry("plugin.yml"));
            output.write(("main: " + CleanPlugin.class.getName() + "\napi-version: 700\n").getBytes(StandardCharsets.UTF_8));
            output.closeEntry();
            for (Class<?> type : classes) {
                String resource = type.getName().replace('.', '/') + ".class";
                output.putNextEntry(new JarEntry(resource));
                try (InputStream input = type.getResourceAsStream("/" + resource)) {
                    assertThat(input).as("compiled class resource for %s", type.getName()).isNotNull();
                    byte[] buffer = new byte[4096];
                    int read;
                    while ((read = input.read(buffer)) != -1) {
                        output.write(buffer, 0, read);
                    }
                }
                output.closeEntry();
            }
        }
        return jar;
    }
}
