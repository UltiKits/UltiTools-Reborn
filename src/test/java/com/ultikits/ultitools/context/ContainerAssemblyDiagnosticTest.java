package com.ultikits.ultitools.context;

import com.ultikits.testfixtures.duplicatebean.BeanNameFactories;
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
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ErrorCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.lang.annotation.Annotation;
import java.lang.reflect.InvocationTargetException;
import java.net.URI;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

import static com.ultikits.ultitools.exceptions.ErrorCode.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ContainerAssemblyDiagnosticTest {
    private static final String PACKAGE = "fixture.diagnostics";
    private static final String CLASS = PACKAGE + ".Unavailable";
    // JUL can reclaim loggers that are not held strongly while the test is running.
    private final List<Logger> loggers = List.of(SimpleContainer.class, ComponentScanner.class,
            ConditionalRegistrationEvaluator.class).stream().map(type -> Logger.getLogger(type.getName())).toList();
    private final SimpleContainer container = new SimpleContainer();
    private final List<LogRecord> records = new ArrayList<>();
    private final Handler capture = new Handler() {
        @Override public void publish(LogRecord record) { records.add(record); }
        @Override public void flush() {
            // Each record is captured immediately; nothing is buffered.
        }
        @Override public void close() {
            // This handler owns no resources.
        }
    };

    @BeforeEach
    void attachCapture() {
        loggers.forEach(logger -> logger.addHandler(capture));
    }

    @AfterEach
    void detachCapture() {
        loggers.forEach(logger -> logger.removeHandler(capture));
    }

    interface Factory<T> {
        T create();
    }

    static final class Product {}

    @Configuration public static class GenericFactory implements Factory<Product> {
        private int calls;

        @Override @Bean public Product create() {
            calls++;
            return new Product();
        }
    }

    static class PackagePrivateBase {
        @Bean public Product inheritedProduct() { return new Product(); }
    }

    @Configuration public static class PublicFactory extends PackagePrivateBase {}

    @Test
    void genericFactoryRunsOnceWithoutWarningAboutItsOwnBridge() throws Exception {
        assemble(GenericFactory.class);
        assertThat(container.getBean(GenericFactory.class).calls).isOne();
        assertThat(container.getBean("create")).isInstanceOf(Product.class);
        assertThat(records).noneMatch(r -> r.getLevel() == Level.WARNING);
    }

    @Test
    void visibilityBridgeIsTheOnlyFactoryForAnInaccessibleBase() throws Exception {
        assertThat(PublicFactory.class.getDeclaredMethod("inheritedProduct").isBridge()).isTrue();
        assemble(PublicFactory.class);
        assertThat(container.getBean("inheritedProduct")).isInstanceOf(Product.class);
        assertThat(records).noneMatch(r -> r.getLevel() == Level.WARNING);
    }

    @Test
    void replacementTargetsTheGenericFactoryWithoutClaimingItsBridge() throws Exception {
        var standIn = new Product();
        var replacements = new TestBeanReplacements(container, "Probe", Map.of(Product.class, standIn));
        replacements.install(List.of(GenericFactory.class), method -> new String[]{method.getName()});
        assemble(new ComponentScanner(container, replacements), GenericFactory.class);
        assertThat(container.getBean(GenericFactory.class).calls).isZero();
        assertThat(container.getBean("create")).isSameAs(standIn);
    }

    @Test
    void duplicatePrimaryNameAcrossConfigurationsIsRefused() throws Exception {
        assemble(BeanNameFactories.First.class);
        Object first = container.getBean("shared");

        var refusal = assertThrows(SimpleContainer.ComponentNameConflict.class, () -> assemble(BeanNameFactories.Second.class));

        assertThat(refusal.getErrorCode()).isEqualTo(DUPLICATE_BEAN);
        assertThat(refusal.getMessage()).contains("@Bean", "'shared'",
                BeanNameFactories.First.class.getName() + "#first()",
                BeanNameFactories.Second.class.getName() + "#second()");
        assertThat(container.getBean("shared")).isSameAs(first);
        assertThat(records).noneMatch(r -> r.getLevel().intValue() >= Level.WARNING.intValue());
    }

    @Test
    void repeatedAssemblyAndAFreshStartAreNotDuplicates() throws Exception {
        assemble(BeanNameFactories.Second.class);
        assemble(BeanNameFactories.Second.class);
        container.close();
        assertThat(container.beanFactories).isEmpty();
        assemble(BeanNameFactories.First.class);
        assertThat(container.getBean("shared")).isNotNull();
        assertThat(records).noneMatch(r -> r.getLevel() == Level.WARNING);
    }

    @Test
    void refusedProductIsNeverAssembledAndTheRegisteredOneIsDestroyedOnce() throws Exception {
        assertThrows(ContainerException.class, () -> assemble(BeanNameFactories.SameClass.class));
        var events = container.getBean(BeanNameFactories.SameClass.class).events;
        assertThat(events).containsExactly("created", "started", "created");
        container.close();
        assertThat(events).containsExactly("created", "started", "created", "stopped");
    }

    @Test
    void aliasThatMatchesAnotherPrimaryNameIsNotADuplicate() throws Exception {
        assemble(BeanNameFactories.AliasMatch.class);
        assertThat(container.getBean("primary")).isInstanceOf(BeanNameFactories.Product.class);
        assertThat(container.getBean("alias")).isInstanceOf(BeanNameFactories.Product.class);
    }

    @Test
    void factoriesThatRegisterNothingAreNotDuplicates() throws Exception {
        assemble(BeanNameFactories.OneUsable.class);
        assertThat(container.getBean("shared")).isSameAs(container.getBean(BeanNameFactories.OneUsable.class).product);
    }

    @Test
    void covariantFactoryAndItsBridgeAreOneDeclaration() throws Exception {
        assemble(BeanNameFactories.Covariant.class);
        assertThat(container.getBean(BeanNameFactories.Covariant.class).calls).isOne();
        assertThat(container.getBean("shared")).isInstanceOf(BeanNameFactories.Product.class);
    }

    @Test
    void replacedFactoriesAndTheirAliasesAreNotDeclarations() throws Exception {
        var standIn = new Object();
        var replacements = new TestBeanReplacements(container, "Probe", Map.of(Object.class, standIn));
        replacements.install(List.of(BeanNameFactories.First.class), method -> method.getAnnotation(Bean.class).name());
        assemble(new ComponentScanner(container, replacements), BeanNameFactories.First.class);
        assertThat(container.getBean("shared")).isSameAs(standIn);
        assemble(BeanNameFactories.Second.class);
        assertThat(container.getBean("shared")).isNotSameAs(standIn);
        assertThat(container.getBean("other")).isSameAs(standIn);
        assertThat(records).noneMatch(r -> r.getLevel() == Level.WARNING);
    }

    @Test
    void missingConfigurationEntityFailureStatesTheAutoRegistrationFix() {
        // This asserts the failure text only: the bare container never receives config entities,
        // so the module's annotations do not influence the outcome.
        var module = mock(UnannotatedModule.class, CALLS_REAL_METHODS);
        container.registerType(UltiToolsPlugin.class, module);
        var failure = assertThrows(ContainerException.class,
                () -> new AutowireFactory(container).autowireBean(new ConfigurationConsumer()));
        assertDiagnostic(failure.getMessage(), DEPENDENCY_INJECTION_FAILED,
                FixtureConfiguration.class.getName(), ConfigurationConsumer.class.getName() + ".configuration");
        assertThat(failure.getMessage().lines().skip(1).findFirst().orElseThrow())
                .contains("@ConfigEntity", "@UltiToolsModule or @EnableAutoRegister on the module main class",
                        "getAllConfigs()", "For an external plugin", "plugin's own JAR", "UltiToolsAPI.connect(this)");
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
    void nullConstructorArgumentsUseTheGenericRegistrationCode() {
        var failure = assertThrows(ContainerException.class,
                () -> container.registerBean(PlainBean.class, (Object[]) null));
        assertThat(failure).hasCauseInstanceOf(NullPointerException.class);
        assertThat(failure.getErrorCode()).isEqualTo(BEAN_CREATION_FAILED);
        assertDiagnostic(failure.getMessage(), BEAN_CREATION_FAILED, PlainBean.class.getName());
    }

    @Test
    void genericDefinitionFailureKeepsTheGenericRegistrationCode() {
        var cause = new ContainerException(BEAN_CREATION_FAILED, "definition rejected");
        var rejecting = new SimpleContainer() {
            @Override public void registerBeanDefinition(String name, BeanDefinition definition) { throw cause; }
        };
        var failure = assertThrows(ContainerException.class, () -> rejecting.registerBean(PlainBean.class));
        assertThat(failure.getCause()).isSameAs(cause);
        assertThat(failure.getErrorCode()).isEqualTo(BEAN_CREATION_FAILED);
        assertDiagnostic(failure.getMessage(), BEAN_CREATION_FAILED, PlainBean.class.getName());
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
    void registrationWithRenderedCauseKeepsBothExceptionMessages() {
        var cause = diagnosedConfigFailure("invalid bean config");
        var rejecting = new SimpleContainer() {
            @Override public void registerBeanDefinition(String name, BeanDefinition definition) { throw cause; }
        };
        var failure = assertThrows(ContainerException.class, () -> rejecting.registerBean(PlainBean.class));
        assertThat(failure.getCause()).isSameAs(cause);
        assertThat(failure.getErrorCode()).isEqualTo(CONFIG_VALIDATION_FAILED);
        assertDiagnostic(failure.getMessage(), CONFIG_VALIDATION_FAILED, PlainBean.class.getName());
        assertDiagnostic(cause.getMessage(), CONFIG_VALIDATION_FAILED, "invalid bean config");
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
        assertDiagnostic(failure.getMessage(), BEAN_POST_CONSTRUCT_FAILED,
                "`" + BrokenCallback.class.getName() + "#start()`", "of bean 'broken'");
    }

    @Test
    void postConstructLogNamesMethodOnFirstLineAndPrintsEachPartOnce() {
        container.registerBean(BrokenCallback.class);
        var failure = assertThrows(ContainerException.class, () -> container.getBean("brokenCallback"));
        String occurrence = "Failed to invoke @PostConstruct method `"
                + BrokenCallback.class.getName() + "#start()` of bean 'brokenCallback'";
        var log = findLog(SimpleContainer.class, Level.SEVERE, "brokenCallback");
        String entry = new SimpleFormatter().format(log);
        assertAll(
                () -> assertThat(log.getMessage().lines().findFirst().orElseThrow()).contains(occurrence),
                () -> assertSingleDiagnostic(entry, BEAN_POST_CONSTRUCT_FAILED),
                () -> assertDiagnostic(failure.getMessage(), BEAN_POST_CONSTRUCT_FAILED, occurrence),
                () -> assertThat(log.getThrown()).isSameAs(failure),
                () -> assertThat(failure).hasCauseInstanceOf(InvocationTargetException.class)
                        .hasRootCauseMessage("callback failed"),
                () -> assertThat(entry).contains("at " + BrokenCallback.class.getName() + ".start("));
    }

    @Test
    void dependentBeanPointsToTheEarlierCallbackErrorWithoutRepeatingGuidance() {
        assertDependencyCallbackFailure(CallbackConsumer.class, "callbackConsumer");
    }

    @Test
    void constructorInjectionPointsToTheEarlierCallbackErrorWithoutRepeatingGuidance() {
        assertDependencyCallbackFailure(ConstructorCallbackConsumer.class, "constructorCallbackConsumer");
    }

    @Test
    void independentCallbackFailureKeepsItsOwnDiagnosticAfterHandlingADependencyFailure() {
        container.registerBean(BrokenCallback.class);
        container.registerBean(RecoveringCallbackConsumer.class);
        container.addBeanPostProcessor(new BeanPostProcessor() {
            @Override public Object postProcessBeforeInitialization(Object bean, String beanName) {
                if (bean instanceof RecoveringCallbackConsumer) {
                    assertThrows(ContainerException.class, () -> container.getBean("brokenCallback"));
                }
                return bean;
            }
        });

        var failure = assertThrows(ContainerException.class,
                () -> container.getBean("recoveringCallbackConsumer"));
        var severe = containerSevereRecords();
        assertThat(severe).hasSize(2);
        var dependency = severe.getFirst();
        assertCallbackFailureLog(dependency, BrokenCallback.class, "brokenCallback");
        assertThat(Diagnostic.originalFailure(dependency.getThrown())).isNotNull().isNotSameAs(failure);

        var ownCallback = severe.getLast();
        assertCallbackFailureLog(ownCallback, RecoveringCallbackConsumer.class, "recoveringCallbackConsumer");
        assertThat(Diagnostic.originalFailure(ownCallback.getThrown())).isSameAs(failure);
        assertThat(new SimpleFormatter().format(ownCallback))
                .contains("recovering callback failed")
                .doesNotContain("because a dependency failed");
    }

    @Test
    void firstAndRepeatedStaticInitializerFailuresKeepTheirCauseAndFix() {
        String beanName = "brokenStaticInitializer";
        container.registerBean(BrokenStaticInitializer.class);
        var first = assertThrows(ExceptionInInitializerError.class, () -> container.getBean(beanName));
        assertThat(first).hasCauseInstanceOf(IllegalStateException.class);

        // A fresh container reaches the JVM again instead of hitting the first container's memo.
        var secondContainer = new SimpleContainer();
        secondContainer.registerBean(BrokenStaticInitializer.class);
        var repeated = assertThrows(NoClassDefFoundError.class, () -> secondContainer.getBean(beanName));
        assertThat(repeated).hasMessageStartingWith("Could not initialize class");

        var warnings = records.stream().filter(record -> record.getLevel() == Level.WARNING
                && record.getMessage().contains(beanName)).toList();
        assertThat(warnings).extracting(LogRecord::getThrown).containsExactly(first, repeated);
        assertAll(warnings.stream().map(warning -> () -> {
            assertDiagnostic(warning.getMessage(), BEAN_CREATION_FAILED, beanName, "static initializer failed");
            assertThat(warning.getMessage()).contains("fix the initializer").doesNotContain("ULTI-6017");
        }));
    }

    @Test
    void postConstructUsesSiteCodeWhenDataAccessCauseHasOnlyAnAreaFallback() {
        var cause = new DataAccessException("Failed to read cache");
        var bean = new DataAccessCallback(cause);
        var failure = assertThrows(ContainerException.class, () -> container.registerSingleton("dataAccess", bean));
        assertThat(failure.getCause()).isInstanceOf(InvocationTargetException.class).hasCause(cause);
        assertThat(failure.getErrorCode()).isEqualTo(BEAN_POST_CONSTRUCT_FAILED);
        assertDiagnostic(failure.getMessage(), BEAN_POST_CONSTRUCT_FAILED, DataAccessCallback.class.getName() + "#start");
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
    void reflectiveNoArgCreationWithRenderedCauseLogsGuidanceOnce() {
        container.registerBean(RenderedFailureConstructor.class);
        var failure = assertThrows(ContainerException.class, () -> container.getBean("renderedFailureConstructor"));
        assertThat(failure.getErrorCode()).isEqualTo(CONFIG_VALIDATION_FAILED);
        assertDiagnostic(failure.getMessage(), CONFIG_VALIDATION_FAILED, RenderedFailureConstructor.class.getName());
        var log = assertSingleDiagnosticLog(SimpleContainer.class, Level.SEVERE, CONFIG_VALIDATION_FAILED,
                RenderedFailureConstructor.class.getName());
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
    void constructorInjectionWithRenderedCauseLogsGuidanceOnce() {
        container.registerType(String.class, "dependency");
        container.registerBean(RenderedInjectingConstructor.class);
        var failure = assertThrows(ContainerException.class, () -> container.getBean("renderedInjectingConstructor"));
        assertThat(failure.getErrorCode()).isEqualTo(CONFIG_VALIDATION_FAILED);
        assertDiagnostic(failure.getMessage(), CONFIG_VALIDATION_FAILED, RenderedInjectingConstructor.class.getName());
        assertThat(failure).hasCauseInstanceOf(InvocationTargetException.class);
        var log = assertSingleDiagnosticLog(SimpleContainer.class, Level.SEVERE, CONFIG_VALIDATION_FAILED,
                "renderedInjectingConstructor");
        assertThat(Diagnostic.originalFailure(log.getThrown())).isSameAs(failure);
    }

    @Test
    void postConstructReflectionPreservesNestedCode() {
        container.registerBean(CodedCallback.class);
        var failure = assertThrows(ContainerException.class, () -> container.getBean("codedCallback"));
        assertDiagnostic(failure.getMessage(), CONFIG_VALIDATION_FAILED, CodedCallback.class.getName() + "#start");
        assertSingleDiagnosticLog(SimpleContainer.class, Level.SEVERE, CONFIG_VALIDATION_FAILED, "codedCallback");
    }

    @Test
    void postConstructWithRenderedCauseLogsGuidanceOnce() {
        container.registerBean(RenderedCallback.class);
        var failure = assertThrows(ContainerException.class, () -> container.getBean("renderedCallback"));
        assertThat(failure.getErrorCode()).isEqualTo(CONFIG_VALIDATION_FAILED);
        String method = RenderedCallback.class.getName() + "#start()";
        assertDiagnostic(failure.getMessage(), CONFIG_VALIDATION_FAILED, method);
        var record = assertSingleDiagnosticLog(SimpleContainer.class, Level.SEVERE, CONFIG_VALIDATION_FAILED,
                "renderedCallback");
        assertThat(record.getMessage().lines().findFirst().orElseThrow()).contains(method);
        assertThat(Diagnostic.originalFailure(record.getThrown())).isSameAs(failure);
        assertThat(new SimpleFormatter().format(record)).contains("at " + RenderedCallback.class.getName() + ".start(");
        assertThat(failure.getCause()).hasCauseInstanceOf(ConfigurationException.class);
    }

    @Test
    void annotationAccessorFailureKeepsTypedCause() throws Exception {
        var annotation = mock(Probe.class);
        when(annotation.annotationType()).thenAnswer(invocation -> Probe.class);
        var cause = new ConfigurationException(CONFIG_VALIDATION_FAILED, "invalid annotation value");
        when(annotation.value()).thenThrow(cause);
        var failure = invokeAccessor(annotation);
        assertThat(failure).isInstanceOf(ContainerException.class).hasCauseInstanceOf(InvocationTargetException.class);
        assertDiagnostic(failure.getMessage(), CONFIG_VALIDATION_FAILED, Probe.class.getName(), "value");
    }

    @Test
    void annotationAccessorWithRenderedCauseKeepsBothExceptionMessages() throws Exception {
        var annotation = mock(Probe.class);
        when(annotation.annotationType()).thenAnswer(invocation -> Probe.class);
        var cause = diagnosedConfigFailure("invalid annotation value");
        when(annotation.value()).thenThrow(cause);
        var failure = invokeAccessor(annotation);
        assertThat(failure).isInstanceOf(ContainerException.class).hasCauseInstanceOf(InvocationTargetException.class);
        assertThat(failure.getCause().getCause()).isSameAs(cause);
        assertDiagnostic(failure.getMessage(), CONFIG_VALIDATION_FAILED, Probe.class.getName(), "value");
        assertDiagnostic(cause.getMessage(), CONFIG_VALIDATION_FAILED, "invalid annotation value");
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
    void componentRegistrationLogsSpecificCodeWithoutThrowing() throws Exception {
        var cause = new ConfigurationException(CONFIG_VALIDATION_FAILED, "invalid component config");
        var rejecting = new SimpleContainer() {
            @Override public void registerBeanDefinition(String name, BeanDefinition definition) { throw cause; }
        };
        registerComponent(rejecting);
        assertThat(assertLog(ComponentScanner.class, Level.SEVERE, CONFIG_VALIDATION_FAILED, PlainBean.class.getName())
                .getThrown()).isSameAs(cause);
    }

    @Test
    void componentRegistrationWithRenderedCauseLogsGuidanceOnce() throws Exception {
        var cause = diagnosedConfigFailure("invalid component config");
        var rejecting = new SimpleContainer() {
            @Override public void registerBeanDefinition(String name, BeanDefinition definition) { throw cause; }
        };
        registerComponent(rejecting);
        assertThat(assertSingleDiagnosticLog(ComponentScanner.class, Level.SEVERE, CONFIG_VALIDATION_FAILED,
                PlainBean.class.getName())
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
    void configurationConstructorWithRenderedCauseLogsGuidanceOnce() throws Exception {
        assemble(RenderedConfiguration.class);
        assertThat(assertSingleDiagnosticLog(ComponentScanner.class, Level.SEVERE, CONFIG_VALIDATION_FAILED,
                RenderedConfiguration.class.getName()).getThrown()).isInstanceOf(InvocationTargetException.class);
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
    void factoryMethodWithRenderedCauseLogsGuidanceOnce() throws Exception {
        assemble(FactoryConfiguration.class);
        assertThat(assertSingleDiagnosticLog(ComponentScanner.class, Level.SEVERE, CONFIG_VALIDATION_FAILED,
                FactoryConfiguration.class.getName() + "#rendered").getThrown())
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

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void driftCheckDoesNotEmbedAnAlreadyRenderedDiagnostic(boolean frameworkException, @TempDir Path temp) throws IOException {
        var plugin = mock(UltiToolsPlugin.class);
        when(plugin.getResourceFolderPath()).thenReturn(temp.toString());
        container.registerType(UltiToolsPlugin.class, plugin);
        Files.writeString(temp.resolve("settings.yml"), "features.enabled: true\n");
        try {
            assertThat(ConditionalRegistrationEvaluator.shouldRegister(ConditionalBean.class, container)).isTrue();
            String detail = "Could not resolve settings.yml.";
            var failure = frameworkException ? diagnosedConfigFailure(detail) : new IllegalArgumentException(
                    new Diagnostic(CONFIG_VALIDATION_FAILED, detail).render());
            when(plugin.getResourceFolderPath()).thenThrow(failure);
            assertThat(ConditionalRegistrationEvaluator.reportDrift(plugin)).isEmpty();
            var record = assertSingleDiagnosticLog(ConditionalRegistrationEvaluator.class, Level.WARNING,
                    CONFIG_VALIDATION_FAILED, ConditionalBean.class.getName());
            assertThat(record.getMessage().lines().findFirst().orElseThrow()).contains("settings.yml");
        } finally {
            ConditionalRegistrationEvaluator.clear(plugin);
        }
    }

    @Test
    void autowireFieldFailureKeepsItsCodeThroughTheContainer() {
        container.registerType(String.class, "replacement");
        container.registerBean(StaticFinalFieldBean.class);
        var failure = assertThrows(ContainerException.class, () -> container.getBean("staticFinalFieldBean"));
        assertThat(failure.getErrorCode()).isEqualTo(BEAN_AUTOWIRE_FIELD_INACCESSIBLE);
        assertThat(failure.getMessage()).startsWith("[ULTI-2012]");
        assertThat(records).filteredOn(record -> record.getLevel() == Level.SEVERE
                && record.getMessage().contains("Failed to create bean"))
                .allSatisfy(record -> assertThat(record.getMessage()).startsWith("[ULTI-2012]")).isNotEmpty();
    }

    @Test
    void autoRegistrationFixTextCoversConfigDisabledAndGetAllConfigs() {
        assertThat(DEPENDENCY_INJECTION_FAILED.getFixText())
                .contains("with config enabled (the default)", "getAllConfigs()");
    }

    @Test
    void finalContractClassUnavailableFixTextMentionsRebuild() {
        assertThat(MODULE_DEPENDENCY_CLASS_UNAVAILABLE.getFixText())
                .contains("update UltiTools-API if the module was built for a newer version")
                .contains("rebuild the module against the running UltiTools-API");
    }

    @ParameterizedTest
    @ValueSource(strings = {"settings unreadable", "settings unreadable."})
    void driftCheckSeparatesTheSkipSentence(String message, @TempDir Path temp) throws IOException {
        var plugin = mock(UltiToolsPlugin.class);
        when(plugin.getResourceFolderPath()).thenReturn(temp.toString());
        container.registerType(UltiToolsPlugin.class, plugin);
        Files.writeString(temp.resolve("settings.yml"), "features.enabled: true\n");
        try {
            assertThat(ConditionalRegistrationEvaluator.shouldRegister(ConditionalBean.class, container)).isTrue();
            when(plugin.getResourceFolderPath()).thenThrow(new IllegalStateException(message));
            assertThat(ConditionalRegistrationEvaluator.reportDrift(plugin)).isEmpty();
            var record = assertLog(ConditionalRegistrationEvaluator.class, Level.WARNING, CONFIG_LOAD_FAILED,
                    ConditionalBean.class.getName());
            assertThat(record.getMessage().lines().findFirst().orElseThrow())
                    .contains("settings unreadable. Skipping this class for this reload.")
                    .doesNotContain("..");
        } finally {
            ConditionalRegistrationEvaluator.clear(plugin);
        }
    }

    @Test
    void driftCheckNamesTheExceptionClassWhenThereIsNoMessage(@TempDir Path temp) throws IOException {
        var plugin = mock(UltiToolsPlugin.class);
        when(plugin.getResourceFolderPath()).thenReturn(temp.toString());
        container.registerType(UltiToolsPlugin.class, plugin);
        Files.writeString(temp.resolve("settings.yml"), "features.enabled: true\n");
        try {
            assertThat(ConditionalRegistrationEvaluator.shouldRegister(ConditionalBean.class, container)).isTrue();
            when(plugin.getResourceFolderPath()).thenThrow(new NullPointerException());
            assertThat(ConditionalRegistrationEvaluator.reportDrift(plugin)).isEmpty();
            var record = assertLog(ConditionalRegistrationEvaluator.class, Level.WARNING, CONFIG_LOAD_FAILED,
                    ConditionalBean.class.getName());
            assertThat(record.getMessage().lines().findFirst().orElseThrow())
                    .contains("java.lang.NullPointerException. Skipping this class").doesNotContain("null Skipping");
        } finally {
            ConditionalRegistrationEvaluator.clear(plugin);
        }
    }

    private static ConfigurationException diagnosedConfigFailure(String detail) {
        return new ConfigurationException(CONFIG_VALIDATION_FAILED,
                new Diagnostic(CONFIG_VALIDATION_FAILED, detail).render());
    }

    private void assertDependencyCallbackFailure(Class<?> consumerClass, String consumerName) {
        container.registerBean(BrokenCallback.class);
        container.registerBean(consumerClass);
        var failure = assertThrows(ContainerException.class, () -> container.getBean(consumerName));
        var severe = containerSevereRecords();
        assertThat(severe).hasSize(2);

        var callback = severe.getFirst();
        assertCallbackFailureLog(callback, BrokenCallback.class, "brokenCallback");
        assertThat(callback.getThrown()).isSameAs(failure);

        var dependent = severe.getLast();
        assertThat(dependent.getMessage()).isEqualTo("Failed to create bean '" + consumerName + "' ("
                + consumerClass.getName() + ") because a dependency failed; see the earlier error");
        assertThat(dependent.getThrown()).isNull();
        assertThat(new SimpleFormatter().format(dependent))
                .doesNotContain("ULTI-2009", "How to fix:", "Where to read:", "fix the underlying exception");
        assertThat(failure.getErrorCode()).isEqualTo(BEAN_POST_CONSTRUCT_FAILED);
    }

    private List<LogRecord> containerSevereRecords() {
        return records.stream().filter(record -> record.getLevel() == Level.SEVERE
                && SimpleContainer.class.getName().equals(record.getLoggerName())).toList();
    }

    private static void assertCallbackFailureLog(LogRecord record, Class<?> type, String beanName) {
        assertThat(record.getMessage()).isEqualTo("[ULTI-2009] Failed to invoke @PostConstruct method `"
                + type.getName() + "#start()` of bean '" + beanName + "'");
        assertSingleDiagnostic(new SimpleFormatter().format(record), BEAN_POST_CONSTRUCT_FAILED);
    }

    private static void assertSingleDiagnostic(String entry, ErrorCode code) {
        assertThat(entry).containsOnlyOnce("What happened:")
                .containsOnlyOnce("How to fix:").containsOnlyOnce("Where to read:")
                .contains("How to fix: " + code.getFixText(), "errors/" + code.getFormattedCode() + ".md");
    }

    private LogRecord assertSingleDiagnosticLog(Class<?> source, Level level, ErrorCode code, String subject) {
        var log = findLog(source, level, subject);
        assertThat(log.getMessage()).startsWith("[" + code.getFormattedCode() + "]");
        assertSingleDiagnostic(new SimpleFormatter().format(log), code);
        return log;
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
        var log = findLog(source, level, subject);
        assertDiagnostic(log.getMessage(), code, extra);
        assertThat(log.getMessage().lines().findFirst().orElseThrow()).contains(subject);
        return log;
    }

    private LogRecord findLog(Class<?> source, Level level, String subject) {
        var log = records.stream().filter(r -> r.getLevel() == level && source.getName().equals(r.getLoggerName())
                && r.getMessage().contains(subject)).findFirst();
        assertThat(log).as("log naming %s", subject).isPresent();
        return log.orElseThrow();
    }

    @SuppressWarnings("PMD.AvoidAccessibilityAlteration") // Exercise failure of the reflective annotation accessor.
    private static Throwable invokeAccessor(Probe annotation) throws Exception {
        var read = MergedAnnotationResolver.class.getDeclaredMethod("invokeAttribute", java.lang.reflect.Method.class,
                Annotation.class);
        read.setAccessible(true);
        return assertThrows(InvocationTargetException.class,
                () -> read.invoke(null, Probe.class.getMethod("value"), annotation)).getCause();
    }

    @SuppressWarnings("PMD.AvoidAccessibilityAlteration") // Exercise the scanner's single-component registration boundary.
    private static void registerComponent(SimpleContainer container) throws Exception {
        var method = ComponentScanner.class.getDeclaredMethod("registerComponent", Class.class);
        method.setAccessible(true);
        method.invoke(new ComponentScanner(container), PlainBean.class);
    }

    private void assemble(Class<?> configuration) throws Exception {
        assemble(new ComponentScanner(container), configuration);
    }

    @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
    private void assemble(ComponentScanner scanner, Class<?> configuration) throws Exception {
        var method = ComponentScanner.class.getDeclaredMethod("assembleConfiguration", Class.class, String.class);
        method.setAccessible(true);
        try {
            method.invoke(scanner, configuration, PACKAGE);
        } catch (InvocationTargetException failure) {
            if (failure.getCause() instanceof ContainerException refusal) {
                throw refusal;
            }
            throw failure;
        }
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
    public static class StaticFinalFieldBean { @Autowired static final String VALUE = "fixed"; }
    public static class EarlyBean { @Autowired EarlyConsumer consumer; }
    public static class EarlyConsumer { @Autowired EarlyBean early; }
    public static class BrokenStaticInitializer {
        static {
            failInitialization();
        }

        private static void failInitialization() {
            throw new IllegalStateException("static initialization failed");
        }
    }
    static class DataAccessCallback {
        private final DataAccessException cause;

        DataAccessCallback(DataAccessException cause) {
            this.cause = cause;
        }

        @PostConstruct void start() { throw cause; }
    }
    public static class BrokenCallback {
        @PostConstruct void start() { throw new IllegalStateException("callback failed"); }
    }
    public static class CallbackConsumer {
        @Autowired BrokenCallback dependency;
    }
    public record ConstructorCallbackConsumer(BrokenCallback dependency) { }
    public static class RecoveringCallbackConsumer {
        @PostConstruct void start() { throw new IllegalStateException("recovering callback failed"); }
    }
    public static class CodedCallback {
        @PostConstruct void start() { throw new ConfigurationException(CONFIG_VALIDATION_FAILED, "invalid callback config"); }
    }
    public static class RenderedCallback {
        @PostConstruct void start() { throw diagnosedConfigFailure("invalid callback config"); }
    }
    public static class NestedFailureConstructor {
        NestedFailureConstructor() { throw new ConfigurationException(CONFIG_VALIDATION_FAILED, "invalid constructor config"); }
    }
    public static class RenderedFailureConstructor {
        RenderedFailureConstructor() { throw diagnosedConfigFailure("invalid constructor config"); }
    }
    public static class PlainFailureConstructor {
        PlainFailureConstructor() { throw new IllegalStateException("constructor failed"); }
    }
    public static class BrokenInjectingConstructor {
        BrokenInjectingConstructor(String dependency) {
            throw new ConfigurationException(CONFIG_VALIDATION_FAILED, "invalid constructor config: " + dependency);
        }
    }
    public static class RenderedInjectingConstructor {
        RenderedInjectingConstructor(String dependency) {
            throw diagnosedConfigFailure("invalid constructor config: " + dependency);
        }
    }
    @interface Probe { String value(); }
    @Configuration public record NoDefaultConfiguration(String dependency) { }
    @Configuration public static class CodedConfiguration {
        public CodedConfiguration() { throw new ConfigurationException(CONFIG_VALIDATION_FAILED, "invalid configuration"); }
    }
    @Configuration public static class RenderedConfiguration {
        public RenderedConfiguration() { throw diagnosedConfigFailure("invalid configuration"); }
    }
    @Configuration public static class FactoryConfiguration {
        @Bean public Object broken() { throw new IllegalStateException("factory failed"); }
        @Bean public Object coded() { throw new ConfigurationException(CONFIG_VALIDATION_FAILED, "invalid factory config"); }
        @Bean public Object rendered() { throw diagnosedConfigFailure("invalid factory config"); }
    }
    @ConditionalOnConfig(value = "settings.yml", path = "features.enabled") static class ConditionalBean { }
}
