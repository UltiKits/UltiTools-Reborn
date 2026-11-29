package com.ultikits.ultitools.context;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.Bean;
import com.ultikits.ultitools.annotations.ConditionalOnConfig;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.Configuration;
import com.ultikits.ultitools.annotations.PostConstruct;
import com.ultikits.ultitools.exceptions.ConfigurationException;
import com.ultikits.ultitools.exceptions.ContainerException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.lang.annotation.Annotation;
import java.lang.reflect.InvocationTargetException;
import java.net.URI;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static com.ultikits.ultitools.exceptions.ErrorCode.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ContainerAssemblyDiagnosticTest {
    private static final String PACKAGE = "fixture.diagnostics";
    private static final String CLASS = PACKAGE + ".Unavailable";
    private static final List<Class<?>> LOG_SOURCES = List.of(
            SimpleContainer.class, ComponentScanner.class, ConditionalRegistrationEvaluator.class);
    private final SimpleContainer container = new SimpleContainer();
    private final List<LogRecord> records = new ArrayList<>();
    private final Handler capture = new Handler() {
        @Override public void publish(LogRecord record) { records.add(record); }
        @Override public void flush() { }
        @Override public void close() { }
    };

    @BeforeEach
    void attachCapture() {
        LOG_SOURCES.forEach(type -> Logger.getLogger(type.getName()).addHandler(capture));
    }

    @AfterEach
    void detachCapture() {
        LOG_SOURCES.forEach(type -> Logger.getLogger(type.getName()).removeHandler(capture));
    }

    @Test
    @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
    void unannotatedModuleWithConfigurationGetsTheScanHint() throws Exception {
        var module = mock(UnannotatedModule.class, CALLS_REAL_METHODS);
        var initConfig = UltiToolsPlugin.class.getDeclaredMethod("initConfig");
        initConfig.setAccessible(true);
        // The real config-registration gate must not call the config manager without either annotation.
        initConfig.invoke(module);
        container.registerType(UltiToolsPlugin.class, module);
        var failure = assertThrows(ContainerException.class,
                () -> new AutowireFactory(container).autowireBean(new ConfigurationConsumer()));
        assertDiagnostic(failure.getMessage(), DEPENDENCY_INJECTION_FAILED,
                FixtureConfiguration.class.getName(), ConfigurationConsumer.class.getName() + ".configuration");
        assertThat(failure.getMessage().lines().skip(1).findFirst().orElseThrow())
                .contains("configuration classes", "@UltiToolsModule or @EnableAutoRegister", "module main class");
        assertThat(failure.getFormattedMessage()).isEqualTo(failure.getMessage());
    }

    @Test
    void inactiveRecordFieldKeepsIllegalStateException() {
        container.registerType(String.class, "replacement");
        var failure = assertThrows(IllegalStateException.class,
                () -> new AutowireFactory(container).autowireBean(new ImmutableBean("original")));
        assertThat(failure).isExactlyInstanceOf(IllegalStateException.class)
                .hasCauseInstanceOf(IllegalAccessException.class);
        assertDiagnostic(failure.getMessage(), BEAN_AUTOWIRE_FIELD_INACCESSIBLE,
                ImmutableBean.class.getName() + ".value");
    }

    @Test
    void anonymousBeanReportsNameDerivationFailure() {
        var anonymous = new Object() { };
        var failure = assertThrows(ContainerException.class, () -> container.registerBean(anonymous.getClass()));
        assertDiagnostic(failure.getMessage(), BEAN_NAME_UNDETERMINED, anonymous.getClass().getName());
    }

    @Test
    void registrationKeepsSpecificCauseCode() {
        var cause = new ConfigurationException(CONFIG_VALIDATION_FAILED, "invalid bean config");
        var rejecting = new SimpleContainer() {
            @Override public void registerBeanDefinition(String name, BeanDefinition definition) { throw cause; }
        };
        var failure = assertThrows(ContainerException.class, () -> rejecting.registerBean(PlainBean.class));
        assertThat(failure.getCause()).isSameAs(cause);
        assertDiagnostic(failure.getMessage(), CONFIG_VALIDATION_FAILED, PlainBean.class.getName());
    }

    @Test
    void earlyReferenceWarningNamesTheBeanAndKeepsCompletedBean() {
        container.registerBean(EarlyBean.class);
        container.registerBean(EarlyConsumer.class);
        var replacement = new EarlyBean();
        container.addBeanPostProcessor(new BeanPostProcessor() {
            @Override public Object postProcessAfterInitialization(Object bean, String name) {
                return bean instanceof EarlyBean ? replacement : bean;
            }
        });
        assertThat(container.getBean("earlyBean")).isSameAs(replacement);
        assertThat(container.getBean(EarlyConsumer.class).early).isNotSameAs(replacement);
        assertLog(SimpleContainer.class, Level.WARNING, CIRCULAR_DEPENDENCY, "earlyBean");
    }

    @Test
    void postConstructFailureNamesDeclaringClassAndMethod() {
        var failure = assertThrows(ContainerException.class,
                () -> container.registerSingleton("broken", new BrokenCallback()));
        assertThat(failure).hasCauseInstanceOf(InvocationTargetException.class);
        assertDiagnostic(failure.getMessage(), BEAN_POST_CONSTRUCT_FAILED, BrokenCallback.class.getName() + "#start");
    }

    @Test
    void typedCreationFailureIsLoggedAndRethrownWithSpecificCode() {
        container.registerBean(BrokenCallback.class);
        var failure = assertThrows(ContainerException.class, () -> container.getBean("brokenCallback"));
        assertDiagnostic(failure.getMessage(), BEAN_POST_CONSTRUCT_FAILED, BrokenCallback.class.getName() + "#start");
        assertThat(assertLog(SimpleContainer.class, Level.SEVERE, BEAN_POST_CONSTRUCT_FAILED, "brokenCallback")
                .getThrown()).isSameAs(failure);
    }

    @Test
    void reflectiveNoArgCreationFailureKeepsNestedCodeInLogAndWrapper() {
        container.registerBean(NestedFailureConstructor.class);
        var failure = assertThrows(ContainerException.class, () -> container.getBean("nestedFailureConstructor"));
        assertDiagnostic(failure.getMessage(), CONFIG_VALIDATION_FAILED, NestedFailureConstructor.class.getName());
        var log = assertLog(SimpleContainer.class, Level.SEVERE, CONFIG_VALIDATION_FAILED,
                NestedFailureConstructor.class.getName());
        assertThat(log.getMessage()).isEqualTo(failure.getMessage());
        assertThat(log.getThrown()).isSameAs(failure.getCause()).isInstanceOf(InvocationTargetException.class);
    }

    @Test
    void uncodedCreationFailureUsesBeanCreationFallbackInLogAndWrapper() {
        container.registerBean(PlainFailureConstructor.class);
        var failure = assertThrows(ContainerException.class, () -> container.getBean("plainFailureConstructor"));
        assertDiagnostic(failure.getMessage(), BEAN_CREATION_FAILED, PlainFailureConstructor.class.getName());
        assertThat(assertLog(SimpleContainer.class, Level.SEVERE, BEAN_CREATION_FAILED, "plainFailureConstructor")
                .getMessage()).isEqualTo(failure.getMessage());
    }

    @Test
    void constructorInjectionPreservesNestedCodeAndReflectionCause() {
        container.registerType(String.class, "dependency");
        container.registerBean(BrokenInjectingConstructor.class);
        var failure = assertThrows(ContainerException.class, () -> container.getBean("brokenInjectingConstructor"));
        assertDiagnostic(failure.getMessage(), CONFIG_VALIDATION_FAILED, BrokenInjectingConstructor.class.getName());
        assertThat(failure).hasCauseInstanceOf(InvocationTargetException.class);
    }

    @Test
    void postConstructReflectionPreservesNestedCode() {
        container.registerBean(CodedCallback.class);
        var failure = assertThrows(ContainerException.class, () -> container.getBean("codedCallback"));
        assertDiagnostic(failure.getMessage(), CONFIG_VALIDATION_FAILED, CodedCallback.class.getName() + "#start");
        assertLog(SimpleContainer.class, Level.SEVERE, CONFIG_VALIDATION_FAILED, "codedCallback");
    }

    @Test
    @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
    void annotationAccessorFailureKeepsTypedCause() throws Exception {
        var annotation = mock(Probe.class);
        when(annotation.annotationType()).thenAnswer(invocation -> Probe.class);
        var cause = new ConfigurationException(CONFIG_VALIDATION_FAILED, "invalid annotation value");
        when(annotation.value()).thenThrow(cause);
        var read = MergedAnnotationResolver.class.getDeclaredMethod("invokeAttribute", java.lang.reflect.Method.class,
                Annotation.class);
        read.setAccessible(true);
        var failure = assertThrows(InvocationTargetException.class,
                () -> read.invoke(null, Probe.class.getMethod("value"), annotation)).getCause();
        assertThat(failure).isInstanceOf(ContainerException.class).hasCauseInstanceOf(InvocationTargetException.class);
        assertDiagnostic(failure.getMessage(), CONFIG_VALIDATION_FAILED, Probe.class.getName(), "value");
    }

    @Test
    void packageEnumerationFailureIsLogged() {
        container.setClassLoader(new ClassLoader(getClass().getClassLoader()) {
            @Override public URL getResource(String name) {
                throw new IllegalStateException("package resources unavailable");
            }
        });
        container.scanComponents(PACKAGE);
        assertThat(assertLog(ComponentScanner.class, Level.WARNING, BEAN_PACKAGE_SCAN_FAILED, PACKAGE)
                .getThrown()).isExactlyInstanceOf(IllegalStateException.class);
    }

    @Test
    void unreadableJarIsLogged(@TempDir Path temp) throws Exception {
        scan(URI.create("jar:" + temp.resolve("missing.jar").toUri() + "!/fixture/diagnostics").toURL());
        assertLog(ComponentScanner.class, Level.WARNING, BEAN_PACKAGE_SCAN_FAILED, PACKAGE, "missing.jar");
    }

    @Test
    void unavailableJarClassIsSkipped(@TempDir Path temp) throws Exception {
        var jar = temp.resolve("fixture.jar");
        try (var output = new JarOutputStream(Files.newOutputStream(jar))) {
            output.putNextEntry(new JarEntry("fixture/diagnostics/Unavailable.class"));
            output.closeEntry();
        }
        scan(URI.create("jar:" + jar.toUri() + "!/").toURL());
        assertThat(assertLog(ComponentScanner.class, Level.WARNING, MODULE_CLASSES_SKIPPED, CLASS)
                .getThrown()).isInstanceOf(ClassNotFoundException.class);
    }

    @Test
    void unavailableDirectoryClassIsSkipped(@TempDir Path temp) throws Exception {
        Files.createFile(temp.resolve("Unavailable.class"));
        scan(temp.toUri().toURL());
        assertThat(assertLog(ComponentScanner.class, Level.WARNING, MODULE_CLASSES_SKIPPED, CLASS)
                .getThrown()).isInstanceOf(ClassNotFoundException.class);
    }

    @Test
    @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
    void componentRegistrationLogsSpecificCodeWithoutThrowing() throws Exception {
        var cause = new ConfigurationException(CONFIG_VALIDATION_FAILED, "invalid component config");
        var rejecting = new SimpleContainer() {
            @Override public void registerBeanDefinition(String name, BeanDefinition definition) { throw cause; }
        };
        var method = ComponentScanner.class.getDeclaredMethod("registerComponent", Class.class);
        method.setAccessible(true);
        method.invoke(new ComponentScanner(rejecting), PlainBean.class);
        assertThat(assertLog(ComponentScanner.class, Level.SEVERE, CONFIG_VALIDATION_FAILED, PlainBean.class.getName())
                .getThrown()).isSameAs(cause);
    }

    @Test
    void configurationConstructorLogsFallback() throws Exception {
        assemble(NoDefaultConfiguration.class);
        assertThat(assertLog(ComponentScanner.class, Level.SEVERE, BEAN_CONFIGURATION_CREATION_FAILED,
                NoDefaultConfiguration.class.getName()).getThrown()).isInstanceOf(NoSuchMethodException.class);
    }

    @Test
    void configurationConstructorKeepsNestedCode() throws Exception {
        assemble(CodedConfiguration.class);
        assertThat(assertLog(ComponentScanner.class, Level.SEVERE, CONFIG_VALIDATION_FAILED,
                CodedConfiguration.class.getName()).getThrown()).isInstanceOf(InvocationTargetException.class);
    }

    @Test
    void factoryMethodLogsFallback() throws Exception {
        assemble(FactoryConfiguration.class);
        assertLog(ComponentScanner.class, Level.SEVERE, BEAN_FACTORY_METHOD_FAILED,
                FactoryConfiguration.class.getName() + "#broken");
    }

    @Test
    void factoryMethodKeepsNestedCode() throws Exception {
        assemble(FactoryConfiguration.class);
        assertThat(assertLog(ComponentScanner.class, Level.SEVERE, CONFIG_VALIDATION_FAILED,
                FactoryConfiguration.class.getName() + "#coded").getThrown())
                .isInstanceOf(InvocationTargetException.class);
    }

    @Test
    void driftCheckKeepsSpecificConfigCodeAndNamesFileAndClass(@TempDir Path temp) throws IOException {
        var plugin = mock(UltiToolsPlugin.class);
        when(plugin.getResourceFolderPath()).thenReturn(temp.toString());
        container.registerType(UltiToolsPlugin.class, plugin);
        var file = temp.resolve("settings.yml");
        Files.writeString(file, "features.enabled: true\n");
        try {
            assertThat(ConditionalRegistrationEvaluator.shouldRegister(ConditionalBean.class, container)).isTrue();
            Files.writeString(file, "features.enabled: true\nfeatures:\n  enabled: false\n");
            assertThat(ConditionalRegistrationEvaluator.reportDrift(plugin)).isEmpty();
            assertLog(ConditionalRegistrationEvaluator.class, Level.WARNING, CONFIG_VALIDATION_FAILED,
                    ConditionalBean.class.getName(), "settings.yml", "features.enabled");
        } finally {
            ConditionalRegistrationEvaluator.clear(plugin);
        }
    }

    static void assertDiagnostic(String message, ErrorCode code, String... subjects) {
        var lines = message.lines().toList();
        assertThat(lines).hasSize(3);
        assertThat(lines.getFirst()).startsWith("[" + code.getFormattedCode() + "] What happened: ");
        for (String subject : subjects) {
            assertThat(lines.getFirst()).contains(subject);
        }
        assertThat(lines.get(1)).isEqualTo("How to fix: " + code.getFixText());
        assertThat(lines.get(2)).isEqualTo("Where to read: META-INF/ultitools-docs/errors/"
                + code.getFormattedCode() + ".md in the UltiTools-API JAR");
    }

    private LogRecord assertLog(Class<?> source, Level level, ErrorCode code, String subject, String... extra) {
        var log = records.stream().filter(r -> r.getLevel() == level && source.getName().equals(r.getLoggerName())
                && r.getMessage().contains(subject)).findFirst();
        assertThat(log).as("log naming %s", subject).isPresent();
        assertDiagnostic(log.orElseThrow().getMessage(), code, extra);
        assertThat(log.orElseThrow().getMessage().lines().findFirst().orElseThrow()).contains(subject);
        return log.orElseThrow();
    }

    @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
    private void assemble(Class<?> configuration) throws Exception {
        var method = ComponentScanner.class.getDeclaredMethod("assembleConfiguration", Class.class, String.class);
        method.setAccessible(true);
        method.invoke(new ComponentScanner(container), configuration, PACKAGE);
    }

    private void scan(URL resource) {
        container.setClassLoader(new ClassLoader(getClass().getClassLoader()) {
            @Override public URL getResource(String name) {
                return name.equals("fixture/diagnostics") ? resource : super.getResource(name);
            }
        });
        container.scanComponents(PACKAGE);
    }

    static final class UnannotatedModule extends UltiToolsPlugin {
        @Override public boolean registerSelf() { return true; }
    }
    @ConfigEntity("settings.yml")
    static class FixtureConfiguration extends AbstractConfigEntity {
        FixtureConfiguration(String path) { super(path); }
    }
    static class ConfigurationConsumer { @Autowired FixtureConfiguration configuration; }
    record ImmutableBean(@Autowired String value) { }
    public static class PlainBean { }
    public static class EarlyBean { @Autowired EarlyConsumer consumer; }
    public static class EarlyConsumer { @Autowired EarlyBean early; }
    public static class BrokenCallback {
        @PostConstruct void start() { throw new IllegalStateException("callback failed"); }
    }
    public static class CodedCallback {
        @PostConstruct void start() { throw new ConfigurationException(CONFIG_VALIDATION_FAILED, "invalid callback config"); }
    }
    public static class NestedFailureConstructor {
        NestedFailureConstructor() { throw new ConfigurationException(CONFIG_VALIDATION_FAILED, "invalid constructor config"); }
    }
    public static class PlainFailureConstructor {
        PlainFailureConstructor() { throw new IllegalStateException("constructor failed"); }
    }
    public static class BrokenInjectingConstructor {
        BrokenInjectingConstructor(String dependency) { throw new ConfigurationException(CONFIG_VALIDATION_FAILED, "invalid constructor config"); }
    }
    @interface Probe { String value(); }
    @Configuration public static class NoDefaultConfiguration {
        public NoDefaultConfiguration(String dependency) { }
    }
    @Configuration public static class CodedConfiguration {
        public CodedConfiguration() { throw new ConfigurationException(CONFIG_VALIDATION_FAILED, "invalid configuration"); }
    }
    @Configuration public static class FactoryConfiguration {
        @Bean public Object broken() { throw new IllegalStateException("factory failed"); }
        @Bean public Object coded() { throw new ConfigurationException(CONFIG_VALIDATION_FAILED, "invalid factory config"); }
    }
    @ConditionalOnConfig(value = "settings.yml", path = "features.enabled") static class ConditionalBean { }
}
