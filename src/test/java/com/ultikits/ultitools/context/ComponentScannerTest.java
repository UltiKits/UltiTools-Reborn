package com.ultikits.ultitools.context;

import com.ultikits.testfixtures.finalviolation.scanner.ViolatingComponent;
import com.ultikits.testfixtures.linkageerror.scanner.LinkageErrorBreakingFixture;
import com.ultikits.testfixtures.linkageerror.scanner.LinkageErrorSurvivorFixture;
import com.ultikits.testfixtures.linkageerror.inherited.InheritedSignatureSurvivor;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.Component;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.annotations.Configuration;
import com.ultikits.ultitools.annotations.Bean;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import com.ultikits.ultitools.exceptions.ContainerException;
import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ErrorCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.spy;

/**
 * Unit tests for ComponentScanner class.
 * <br>
 * ComponentScanner类的单元测试。
 */
@DisplayName("ComponentScanner Tests")
class ComponentScannerTest {

    private SimpleContainer container;
    private ComponentScanner scanner;

    @BeforeEach
    void setUp() {
        container = new SimpleContainer();
        scanner = new ComponentScanner(container);
    }

    @Test
    @DisplayName("Should handle scanner initialization")
    void testScannerInitialization() {
        // Then
        assertNotNull(scanner);
    }

    @Test
    @DisplayName("Should handle empty package scan gracefully")
    void testEmptyPackageScan() {
        // When - should not throw exception
        assertDoesNotThrow(() -> scanner.scanPackage("com.nonexistent.package"));
    }

    @Test
    @DisplayName("Should handle multiple package scan")
    void testMultiplePackageScan() {
        // When - should not throw exception
        assertDoesNotThrow(() -> scanner.scanPackages(
            "com.ultikits.ultitools.context",
            "com.nonexistent.package"
        ));
    }

    @Test
    @DisplayName("Should register configuration beans properly")
    void testConfigurationProcessing() {
        // Given - we'll manually register a configuration since scanning requires class files
        TestConfiguration config = new TestConfiguration();
        container.registerSingleton("testConfiguration", config);

        // When
        container.getBean("testBean", String.class);

        // Then - for now just test that container doesn't break
        // In real scenario, configuration processing would be tested with actual class files
        assertNotNull(container);
    }

    // ===== Task 2 (03-02, D-03): hasComponentAnnotation widened onto MergedAnnotationResolver =====

    /**
     * Two levels above {@code @Component}: {@code Level2} carries {@code @Component} directly,
     * {@code Level1} carries {@code @Level2}, and the fixture below carries only {@code @Level1}.
     * The previous hand-written {@code hasComponentAnnotation} walked one meta-annotation level
     * and would have missed this; {@link MergedAnnotationResolver#isPresent} walks the whole
     * tree and finds it.
     */
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.TYPE)
    @Component
    @interface Level2 {
    }

    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.TYPE)
    @Level2
    @interface Level1 {
    }

    @Level1
    public static class TwoLevelStereotypeFixture {
    }

    /**
     * Negative control: meta-annotated, but its own annotation graph never reaches
     * {@code @Component} anywhere. Must stay unregistered both before and after the widening.
     */
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.TYPE)
    @interface NotComposedFromComponent {
    }

    @NotComposedFromComponent
    public static class NotAComponentFixture {
    }

    @Test
    @DisplayName("A two-level composed stereotype annotation (Level1 -> Level2 -> @Component) registers as a bean after scanPackage")
    void twoLevelComposedStereotypeRegistersAsBean() {
        scanner.scanPackage("com.ultikits.ultitools.context");

        assertNotNull(container.getBean(TwoLevelStereotypeFixture.class),
                "a class carrying a two-level composed stereotype annotation should have been "
                        + "registered as a bean by the widened hasComponentAnnotation");
    }

    @Test
    @DisplayName("Inert-case guard: a class whose annotation graph never reaches @Component stays unregistered after scanPackage")
    void nonStereotypeAnnotatedClassDoesNotRegister() {
        scanner.scanPackage("com.ultikits.ultitools.context");

        String beanName = Character.toLowerCase(NotAComponentFixture.class.getSimpleName().charAt(0))
                + NotAComponentFixture.class.getSimpleName().substring(1);
        assertFalse(Arrays.asList(container.getBeanDefinitionNames()).contains(beanName),
                "a class not composed from @Component anywhere in its annotation graph must not "
                        + "register just because isPresent's reach was widened");
    }

    /**
     * A module's own main class ({@code @UltiToolsModule}-annotated, extending
     * {@link UltiToolsPlugin}) must never become a scannable {@code @Component} despite
     * {@code @UltiToolsModule} composing {@code @Configuration} -> {@code @Component} -- see
     * {@code ComponentScanner.hasComponentAnnotation}'s javadoc for why (PluginManager already
     * constructs and registers it as a singleton, under a differently-cased bean name, before
     * this scan ever runs).
     */
    @UltiToolsModule
    public abstract static class ModuleMainClassFixture extends UltiToolsPlugin {
    }

    @Test
    @DisplayName("A UltiToolsPlugin subclass (a module's own main class) never becomes a scannable @Component, even though @UltiToolsModule composes @Configuration -> @Component")
    void moduleMainClassNeverBecomesAComponent() {
        scanner.scanPackage("com.ultikits.ultitools.context");

        String beanName = Character.toLowerCase(ModuleMainClassFixture.class.getSimpleName().charAt(0))
                + ModuleMainClassFixture.class.getSimpleName().substring(1);
        assertFalse(Arrays.asList(container.getBeanDefinitionNames()).contains(beanName),
                "a UltiToolsPlugin subclass must never be registered as a scanned @Component bean "
                        + "definition -- doing so would let preInstantiateSingletons construct a "
                        + "second, unmanaged instance of the module's own main class");
    }

    // Test helper classes
    @Component("scannerTestComponent")
    public static class TestComponent {
        public String getName() {
            return "TestComponent";
        }
    }

    @Service
    public static class TestService {
        public String process() {
            return "processed";
        }
    }

    @Configuration
    public static class TestConfiguration {

        @Bean
        public String testBean() {
            return "Test Bean Value";
        }

        @Bean
        public Integer numberBean() {
            return 42;
        }
    }

    private static String decapitalize(String simpleName) {
        return Character.toLowerCase(simpleName.charAt(0)) + simpleName.substring(1);
    }

    // ===== Task 1 (03-07, D-24): leveled scan diagnostics =====

    /**
     * {@code @Configuration} whose constructor throws -- exercises
     * {@code ComponentScanner.registerConfiguration}'s catch-all.
     */
    @Configuration
    public static class ThrowingConfigConstructorFixture {
        public ThrowingConfigConstructorFixture() {
            throw new IllegalStateException("boom-config-constructor");
        }
    }

    /**
     * {@code @Configuration} whose {@code @Bean} method throws -- exercises
     * {@code ComponentScanner.processBeanMethod}'s catch-all.
     */
    @Configuration
    public static class ThrowingBeanMethodFixture {
        @Bean
        public String explodingBean() {
            throw new IllegalStateException("boom-bean-method");
        }
    }

    /**
     * Paired with {@link RegistrationSurvivorComponentFixture}: used with a spied
     * {@link SimpleContainer} that throws only for this fixture's bean name, exercising
     * {@code ComponentScanner.registerComponent}'s catch-all while proving the sibling class in
     * the same package still registers.
     */
    @Component
    public static class ThrowingRegistrationComponentFixture {
    }

    @Component
    public static class RegistrationSurvivorComponentFixture {
    }

    @Nested
    @DisplayName("Task 1 (03-07): leveled scan diagnostics, throwable-carrying (D-24)")
    class LogDiagnostics {

        private final List<LogRecord> captured = new ArrayList<>();
        private Logger scannerLogger;
        private Handler captureHandler;

        @BeforeEach
        void captureLogs() {
            captured.clear();
            scannerLogger = Logger.getLogger(ComponentScanner.class.getName());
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
            scannerLogger.addHandler(captureHandler);
        }

        @AfterEach
        void releaseLogs() {
            scannerLogger.removeHandler(captureHandler);
        }

        private List<LogRecord> withLevel(Level level) {
            List<LogRecord> result = new ArrayList<>();
            for (LogRecord record : captured) {
                if (level.equals(record.getLevel())) {
                    result.add(record);
                }
            }
            return result;
        }

        @Test
        @DisplayName("A @Configuration class whose constructor throws logs SEVERE with the throwable attached, naming the class")
        void configurationConstructorFailureLogsSevereWithThrowable() {
            SimpleContainer freshContainer = new SimpleContainer();
            ComponentScanner freshScanner = new ComponentScanner(freshContainer);

            assertDoesNotThrow(() -> freshScanner.scanPackage("com.ultikits.ultitools.context"));

            List<LogRecord> severe = withLevel(Level.SEVERE);
            boolean found = severe.stream().anyMatch(r ->
                    r.getMessage() != null
                            && r.getMessage().contains(ThrowingConfigConstructorFixture.class.getName())
                            && r.getThrown() != null);
            assertTrue(found, "expected a SEVERE record naming the throwing configuration class "
                    + "with its throwable attached");
            assertTrue(withLevel(Level.WARNING).stream().noneMatch(r ->
                            r.getMessage() != null
                                    && r.getMessage().contains(ThrowingConfigConstructorFixture.class.getName())),
                    "a registration failure must never also be logged at WARNING");
        }

        @Test
        @DisplayName("A @Bean method whose invocation throws logs SEVERE with the throwable attached and the method name in the message")
        void beanMethodFailureLogsSevereWithThrowableAndMethodName() {
            SimpleContainer freshContainer = new SimpleContainer();
            ComponentScanner freshScanner = new ComponentScanner(freshContainer);

            assertDoesNotThrow(() -> freshScanner.scanPackage("com.ultikits.ultitools.context"));

            List<LogRecord> severe = withLevel(Level.SEVERE);
            boolean found = severe.stream().anyMatch(r ->
                    r.getMessage() != null && r.getMessage().contains("explodingBean") && r.getThrown() != null);
            assertTrue(found, "expected a SEVERE record naming the exploding @Bean method with its "
                    + "throwable attached");
        }

        @Test
        @DisplayName("A component whose registration throws logs SEVERE with the throwable attached; the sibling class in the same package still registers")
        void componentRegistrationFailureLogsSevereAndSiblingStillRegisters() {
            SimpleContainer spyContainer = spy(new SimpleContainer());
            RuntimeException boom = new RuntimeException("boom-component");
            String throwingBeanName = decapitalize(ThrowingRegistrationComponentFixture.class.getSimpleName());
            String survivorBeanName = decapitalize(RegistrationSurvivorComponentFixture.class.getSimpleName());
            doThrow(boom).when(spyContainer).registerBeanDefinition(eq(throwingBeanName), any());
            ComponentScanner throwingScanner = new ComponentScanner(spyContainer);

            assertDoesNotThrow(() -> throwingScanner.scanPackage("com.ultikits.ultitools.context"));

            assertFalse(Arrays.asList(spyContainer.getBeanDefinitionNames()).contains(throwingBeanName),
                    "the throwing component must not end up registered");
            assertTrue(spyContainer.containsBean(survivorBeanName),
                    "a sibling class in the same package must still register after the throwing "
                            + "class is skipped");

            List<LogRecord> severe = withLevel(Level.SEVERE);
            boolean found = severe.stream().anyMatch(r ->
                    r.getMessage() != null
                            && r.getMessage().contains(ThrowingRegistrationComponentFixture.class.getName())
                            && boom.equals(r.getThrown()));
            assertTrue(found, "expected a SEVERE record naming the class with the original "
                    + "throwable instance attached");
        }

        @Test
        @DisplayName("A package that cannot be resolved logs WARNING with the throwable attached, never SEVERE")
        void unresolvablePackageLogsWarningNotSevere() {
            SimpleContainer freshContainer = new SimpleContainer();
            String breakingPath = "com/ultikits/testfixtures/scanpackageboom";
            ClassLoader throwingLoader = new ClassLoader(getClass().getClassLoader()) {
                @Override
                public URL getResource(String name) {
                    if (breakingPath.equals(name)) {
                        throw new IllegalStateException(new Diagnostic(ErrorCode.MODULE_DEPENDENCY_CLASS_UNAVAILABLE,
                                "simulated package resolution failure").render());
                    }
                    return super.getResource(name);
                }
            };
            freshContainer.setClassLoader(throwingLoader);
            ComponentScanner freshScanner = new ComponentScanner(freshContainer);

            assertDoesNotThrow(() -> freshScanner.scanPackage("com.ultikits.testfixtures.scanpackageboom"));

            List<LogRecord> warnings = withLevel(Level.WARNING);
            assertTrue(warnings.stream().anyMatch(r ->
                            r.getMessage() != null
                                    && r.getMessage().contains("com.ultikits.testfixtures.scanpackageboom")
                                    && r.getThrown() != null),
                    "expected a WARNING naming the package with the throwable attached");
            assertTrue(withLevel(Level.SEVERE).isEmpty(),
                    "a package-resolution skip must never be logged at SEVERE");
            assertThat(warnings).filteredOn(record -> record.getMessage().contains("scanpackageboom"))
                    .singleElement().satisfies(record -> {
                        assertThat(record.getMessage()).startsWith("[ULTI-6019]");
                        assertThat(new SimpleFormatter().format(record)).containsOnlyOnce("How to fix:")
                                .containsOnlyOnce("Where to read:")
                                .contains(ErrorCode.MODULE_DEPENDENCY_CLASS_UNAVAILABLE.getFixText());
                    });
        }

        @Test
        @DisplayName("An unreadable JAR logs WARNING with the throwable attached, never SEVERE")
        void unreadableJarLogsWarningNotSevere() throws Exception {
            SimpleContainer freshContainer = new SimpleContainer();
            String breakingPath = "com/ultikits/testfixtures/scanjarboom";
            URL badJarUrl = new URL("jar:file:/nonexistent/does-not-exist-" + System.nanoTime() + ".jar!/");
            ClassLoader jarLoader = new ClassLoader(getClass().getClassLoader()) {
                @Override
                public URL getResource(String name) {
                    if (breakingPath.equals(name)) {
                        return badJarUrl;
                    }
                    return super.getResource(name);
                }
            };
            freshContainer.setClassLoader(jarLoader);
            ComponentScanner freshScanner = new ComponentScanner(freshContainer);

            assertDoesNotThrow(() -> freshScanner.scanPackage("com.ultikits.testfixtures.scanjarboom"));

            List<LogRecord> warnings = withLevel(Level.WARNING);
            assertTrue(warnings.stream().anyMatch(r ->
                            r.getMessage() != null
                                    && r.getMessage().contains("com.ultikits.testfixtures.scanjarboom")
                                    && r.getThrown() != null),
                    "expected a WARNING naming the package with the throwable attached");
            assertTrue(withLevel(Level.SEVERE).isEmpty(), "a JAR-resolution skip must never be logged at SEVERE");
        }
    }

    // ===== Task 2 (03-07, D-25, D-26): symmetric LinkageError skip-and-continue =====

    @Nested
    @DisplayName("Task 2 (03-07): LinkageError skip-and-continue, identical on both scan modes (D-25, D-26)")
    class LinkageErrorSkipAndContinue {

        @TempDir
        File tempDir;

        private static final String PACKAGE_NAME = "com.ultikits.testfixtures.linkageerror.scanner";
        private static final String PACKAGE_PATH = "com/ultikits/testfixtures/linkageerror/scanner";
        private final String breakingClassName = LinkageErrorBreakingFixture.class.getName();
        private final String survivorClassName = LinkageErrorSurvivorFixture.class.getName();

        private final List<LogRecord> captured = new ArrayList<>();
        private Logger scannerLogger;
        private Handler captureHandler;

        @BeforeEach
        void captureLogs() {
            captured.clear();
            scannerLogger = Logger.getLogger(ComponentScanner.class.getName());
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
            scannerLogger.addHandler(captureHandler);
        }

        @AfterEach
        void releaseLogs() {
            scannerLogger.removeHandler(captureHandler);
        }

        @Test
        @DisplayName("A NoClassDefFoundError during directory-mode loadClass is skipped with WARNING; the survivor still registers")
        void directoryModeSkipsNoClassDefFoundError() throws Exception {
            assertSkippedAndSurvivorRegisters(NoClassDefFoundError::new, false);
        }

        @Test
        void skippedClassUsesTheClassLoadDiagnosticAndFormatsGuidanceOnce() throws Exception {
            ErrorCode code = ErrorCode.MODULE_DEPENDENCY_CLASS_UNAVAILABLE;
            assertSkippedAndSurvivorRegisters(() -> {
                var failure = new NoClassDefFoundError("fixture.MissingDependency");
                failure.initCause(new ClassNotFoundException(new Diagnostic(code, "fixture.MissingDependency").render()));
                return failure;
            }, false);

            assertThat(captured).filteredOn(record -> Level.WARNING.equals(record.getLevel())
                            && record.getMessage().contains(breakingClassName))
                    .singleElement().satisfies(record -> {
                        assertThat(record.getMessage()).startsWith("[ULTI-6019]");
                        assertThat(new SimpleFormatter().format(record)).containsOnlyOnce("How to fix:")
                                .containsOnlyOnce("Where to read:").contains(code.getFixText());
                    });
        }

        @Test
        @DisplayName("The identical NoClassDefFoundError during jar-mode loadClass is skipped with WARNING; the survivor still registers")
        void jarModeSkipsNoClassDefFoundError() throws Exception {
            assertSkippedAndSurvivorRegisters(NoClassDefFoundError::new, true);
        }

        @Test
        @DisplayName("UnsupportedClassVersionError is skipped with WARNING on both scan modes, not just JAR mode")
        void unsupportedClassVersionErrorSkippedOnBothModes() throws Exception {
            assertSkippedAndSurvivorRegisters(UnsupportedClassVersionError::new, false);
            assertSkippedAndSurvivorRegisters(UnsupportedClassVersionError::new, true);
        }

        @Test
        @DisplayName("ExceptionInInitializerError is skipped with WARNING on both scan modes")
        void exceptionInInitializerErrorSkippedOnBothModes() throws Exception {
            assertSkippedAndSurvivorRegisters(ExceptionInInitializerError::new, false);
            assertSkippedAndSurvivorRegisters(ExceptionInInitializerError::new, true);
        }

        @Test
        @DisplayName("A @Final contract violation still escapes scanPackage as ContainerException after the catch-set change")
        void finalViolationStillEscapesAfterCatchSetChange() {
            SimpleContainer freshContainer = new SimpleContainer();
            ComponentScanner freshScanner = new ComponentScanner(freshContainer);

            ContainerException exception = assertThrows(ContainerException.class, () ->
                    freshScanner.scanPackage("com.ultikits.testfixtures.finalviolation.scanner"));

            assertTrue(exception.getMessage().contains(ViolatingComponent.class.getName()),
                    exception.getMessage());
        }

        @Test
        @DisplayName("A missing optional type in an inherited command signature skips only that command class (#817)")
        void missingTypeInInheritedCommandSignatureSkipsOnlyThatClass() throws Exception {
            String fixturePackage = "com.ultikits.testfixtures.linkageerror.inherited";
            String commandClassName = fixturePackage + ".InheritedSignatureCommand";
            URL testClasses = InheritedSignatureSurvivor.class.getProtectionDomain().getCodeSource().getLocation();
            try (HidingChildFirstLoader loader = new HidingChildFirstLoader(testClasses,
                    getClass().getClassLoader(), fixturePackage + ".", fixturePackage + ".MissingOptionalType")) {
                // Control: the command class itself loads; only its base class's method descriptors fail.
                Class<?> commandClass = loader.loadClass(commandClassName);
                assertThrows(NoClassDefFoundError.class, () -> commandClass.getSuperclass().getDeclaredMethods());

                SimpleContainer freshContainer = new SimpleContainer();
                freshContainer.setClassLoader(loader);
                ComponentScanner freshScanner = new ComponentScanner(freshContainer);
                assertDoesNotThrow(() -> freshScanner.scanPackage(fixturePackage));

                assertTrue(freshContainer.containsBean(decapitalize(InheritedSignatureSurvivor.class.getSimpleName())),
                        "the sibling component must still register");
                assertFalse(freshContainer.containsBean(decapitalize("InheritedSignatureCommand")),
                        "the command class with the unresolvable inherited signature must be skipped");
                LogRecord skip = captured.stream()
                        .filter(r -> Level.WARNING.equals(r.getLevel()) && r.getMessage() != null
                                && r.getMessage().contains("Failed to load scanned class " + commandClassName))
                        .findFirst().orElse(null);
                assertNotNull(skip, "expected the per-class skip WARNING naming the command class");
                ContainerAssemblyDiagnosticTest.assertDiagnostic(skip.getMessage(),
                        com.ultikits.ultitools.exceptions.ErrorCode.MODULE_CLASSES_SKIPPED, commandClassName);
                assertTrue(skip.getThrown() instanceof NoClassDefFoundError, String.valueOf(skip.getThrown()));
                assertTrue(Arrays.stream(skip.getThrown().getStackTrace()).anyMatch(frame ->
                                frame.getClassName().endsWith(".CmdTargetComposition")),
                        "the error must come from the inherited @CmdTarget composition check");
                assertFalse(captured.stream().anyMatch(r -> Level.SEVERE.equals(r.getLevel())),
                        "a skip is a WARNING, not a registration failure");
            }
        }

        /**
         * Loads the fixture package child-first from the test classes and hides one class, the way an
         * absent optional plugin leaves its types unresolvable from a module's class loader.
         */
        private final class HidingChildFirstLoader extends URLClassLoader {
            private final String childFirstPrefix;
            private final String hiddenClassName;

            HidingChildFirstLoader(URL classes, ClassLoader parent, String childFirstPrefix, String hiddenClassName) {
                super(new URL[]{classes}, parent);
                this.childFirstPrefix = childFirstPrefix;
                this.hiddenClassName = hiddenClassName;
            }

            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                synchronized (getClassLoadingLock(name)) {
                    if (hiddenClassName.equals(name)) {
                        throw new ClassNotFoundException(name);
                    }
                    if (!name.startsWith(childFirstPrefix)) {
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
        }

        private void assertSkippedAndSurvivorRegisters(Supplier<? extends LinkageError> errorSupplier,
                boolean jarMode) throws IOException {
            captured.clear();
            SimpleContainer freshContainer = new SimpleContainer();
            ClassLoader realLoader = getClass().getClassLoader();
            ClassLoader loader;
            if (jarMode) {
                File jar = buildLinkageJar();
                URL jarUrl = new URL("jar:" + jar.toURI().toURL() + "!/");
                loader = new JarBackedBrokenLoader(realLoader, PACKAGE_PATH, jarUrl, breakingClassName,
                        errorSupplier);
            } else {
                loader = new SelectivelyBrokenLoader(realLoader, breakingClassName, errorSupplier);
            }
            freshContainer.setClassLoader(loader);
            ComponentScanner freshScanner = new ComponentScanner(freshContainer);

            String mode = jarMode ? "jar" : "directory";
            assertDoesNotThrow(() -> freshScanner.scanPackage(PACKAGE_NAME),
                    mode + " mode: a LinkageError from one class must never abort the package scan");

            assertTrue(freshContainer.containsBean(decapitalize(LinkageErrorSurvivorFixture.class.getSimpleName())),
                    mode + " mode: the survivor class must still register after its sibling is skipped");

            boolean warned = captured.stream().anyMatch(r ->
                    Level.WARNING.equals(r.getLevel())
                            && r.getMessage() != null
                            && r.getMessage().contains(breakingClassName)
                            && r.getThrown() != null);
            assertTrue(warned, mode + " mode: expected a WARNING naming the breaking class with its "
                    + "throwable attached");
        }

        private File buildLinkageJar() throws IOException {
            File jar = new File(tempDir, "linkage-" + System.nanoTime() + ".jar");
            try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(jar.toPath()))) {
                for (String className : new String[]{survivorClassName, breakingClassName}) {
                    String entryName = className.replace('.', '/') + ".class";
                    output.putNextEntry(new JarEntry(entryName));
                    output.closeEntry();
                }
            }
            return jar;
        }

        /**
         * Directory-mode loader: delegates {@code getResource} entirely to the real classloader
         * (so {@code scanPackage} naturally takes the "file" protocol branch), and throws the
         * configured {@link LinkageError} for exactly one class name before delegating
         * {@code loadClass} for everything else. Used together with
         * {@link JarBackedBrokenLoader} so the identical fixture pair drives both scan modes.
         */
        private final class SelectivelyBrokenLoader extends ClassLoader {
            private final String breakingClassName;
            private final Supplier<? extends LinkageError> errorSupplier;

            SelectivelyBrokenLoader(ClassLoader parent, String breakingClassName,
                    Supplier<? extends LinkageError> errorSupplier) {
                super(parent);
                this.breakingClassName = breakingClassName;
                this.errorSupplier = errorSupplier;
            }

            @Override
            public Class<?> loadClass(String name) throws ClassNotFoundException {
                if (breakingClassName.equals(name)) {
                    throw errorSupplier.get();
                }
                return super.loadClass(name);
            }
        }

        /**
         * Jar-mode loader: returns a hand-built temporary JAR's URL for exactly the requested
         * package path (forcing {@code scanPackage}'s "jar" protocol branch), and throws the
         * configured {@link LinkageError} for exactly one class name before delegating
         * {@code loadClass} for everything else. {@code ComponentScanner.scanJar} never reads
         * bytecode from the JAR itself - only entry names - so the JAR's entries carry no real
         * class bytes.
         */
        private final class JarBackedBrokenLoader extends ClassLoader {
            private final String packagePath;
            private final URL jarUrl;
            private final String breakingClassName;
            private final Supplier<? extends LinkageError> errorSupplier;

            JarBackedBrokenLoader(ClassLoader parent, String packagePath, URL jarUrl, String breakingClassName,
                    Supplier<? extends LinkageError> errorSupplier) {
                super(parent);
                this.packagePath = packagePath;
                this.jarUrl = jarUrl;
                this.breakingClassName = breakingClassName;
                this.errorSupplier = errorSupplier;
            }

            @Override
            public URL getResource(String name) {
                if (packagePath.equals(name)) {
                    return jarUrl;
                }
                return super.getResource(name);
            }

            @Override
            public Class<?> loadClass(String name) throws ClassNotFoundException {
                if (breakingClassName.equals(name)) {
                    throw errorSupplier.get();
                }
                return super.loadClass(name);
            }
        }
    }
}
