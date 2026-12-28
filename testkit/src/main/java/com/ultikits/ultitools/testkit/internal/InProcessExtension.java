package com.ultikits.ultitools.testkit.internal;
import com.ultikits.ultitools.testkit.ui.TestDialogs;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Optional;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.jetbrains.annotations.ApiStatus;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.DynamicTestInvocationContext;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.InvocationInterceptor;
import org.junit.jupiter.api.extension.LifecycleMethodExecutionExceptionHandler;
import org.junit.jupiter.api.extension.ParameterContext;
import org.junit.jupiter.api.extension.ParameterResolver;
import org.junit.jupiter.api.extension.TestExecutionExceptionHandler;
import org.junit.jupiter.api.extension.TestInstancePostProcessor;
import org.junit.jupiter.api.extension.TestWatcher;
import org.junit.platform.commons.support.AnnotationSupport;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.exception.UnimplementedOperationException;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.exceptions.ContainerException;
import com.ultikits.ultitools.testkit.UltiToolsTest;
import com.ultikits.ultitools.testkit.data.StorageFaults;
import com.ultikits.ultitools.testkit.log.CapturedLog;

/** Jupiter adapter for {@link UltiToolsTest}; not a separate test-kit API. */
@ApiStatus.Internal
public final class InProcessExtension implements BeforeAllCallback, AfterAllCallback, BeforeEachCallback, AfterEachCallback,
        TestInstancePostProcessor, ParameterResolver, TestExecutionExceptionHandler, LifecycleMethodExecutionExceptionHandler, TestWatcher,
        InvocationInterceptor {
    private static final ExtensionContext.Namespace NAMESPACE = ExtensionContext.Namespace.create(InProcessExtension.class);
    private static final String SESSION = "session";
    private static final String FAIL_ON_SKIP = "ultitools.test.failOnSkip";

    @Override
    public void beforeAll(ExtensionContext context) {
        var annotation = AnnotationSupport.findAnnotation(context.getRequiredTestClass(), UltiToolsTest.class);
        if (annotation.isEmpty()) {
            // Jupiter inherits the enclosing class's extensions in a @Nested class.
            if (!BeanOverrideCollector.configureMethods(context.getRequiredTestClass()).isEmpty()) {
                throw InProcessDiagnostic.CONFIGURATION.failure("A @Nested class shares its enclosing server; declare "
                        + "@ConfigureTestBeans on the enclosing @UltiToolsTest class instead.", null);
            }
            return;
        }
        requirePaperApi();
        var modules = List.of(annotation.get().value());
        var externalPlugins = List.of(annotation.get().externalPlugins());
        if (modules.isEmpty() && externalPlugins.isEmpty()) {
            throw InProcessDiagnostic.CONFIGURATION.failure(
                    "@UltiToolsTest needs at least one module or external plugin class.", null);
        }
        if (modules.stream().distinct().count() != modules.size()) {
            throw InProcessDiagnostic.CONFIGURATION.failure("@UltiToolsTest must not list the same module class twice.", null);
        }
        if (externalPlugins.stream().distinct().count() != externalPlugins.size()) {
            throw InProcessDiagnostic.CONFIGURATION.failure(
                    "@UltiToolsTest must not list the same external plugin class twice.", null);
        }
        var replacements = BeanOverrideCollector.collect(context.getRequiredTestClass(), modules);
        try {
            FrameworkBoot boot = FrameworkBoot.start(modules, List.of(annotation.get().config()), replacements,
                    List.of(annotation.get().additionalModuleCodeSources()));
            Session session = null;
            var log = new LogCapture();
            try {
                var registeredModules = boot.register(modules);
                boot.enableExternalPlugins(externalPlugins);
                session = new Session(boot, registeredModules, log);
                // PER_CLASS instances were constructed and post-processed before this callback.
                context.getTestInstance().ifPresent(session::inject);
                context.getStore(NAMESPACE).put(SESSION, session);
            } catch (RuntimeException | Error failure) {
                if (session != null) {
                    session.commandFailures.close();
                }
                log.close();
                boot.closeAfter(failure);
                throw failure;
            }
        } catch (UnimplementedOperationException skipped) {
            handleClassSkip(context, skipped);
        }
    }

    private static void requirePaperApi() {
        // Probe without class literals before reflection resolves the ServerMock parameter type.
        ClassLoader loader = InProcessExtension.class.getClassLoader();
        try {
            Class.forName("org.bukkit.Server", false, loader);
            Class.forName("io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents", false, loader);
        } catch (ClassNotFoundException missing) {
            throw InProcessDiagnostic.PAPER_API_MISSING.failure(
                    "Paper API is missing from the test class path (cannot load " + missing.getMessage() + ").", missing);
        }
    }

    @Override
    public void afterAll(ExtensionContext context) {
        // A nested class shares its enclosing class's plans, which must not break the plugins' shutdown either.
        var shared = session(context);
        var unusedFaults = shared == null ? List.<String>of() : shared.faults.drain();
        // Don't close an enclosing class's session from a nested extension callback.
        var session = context.getStore(NAMESPACE).remove(SESSION, Session.class);
        if (session != null) {
            session.close();
            session.checkCommandFailures();
            if (session.unsupported > 0 && session.unsupported == session.outcomes) {
                notice(context, "all " + session.unsupported + " test(s) aborted on unsupported MockBukkit operations");
            }
            if (session.loggedUnsupported > 0 && !Boolean.getBoolean(FAIL_ON_SKIP)) {
                notice(context, session.loggedUnsupported + " unsupported MockBukkit operation(s) logged by command bodies");
            }
        }
        if (context.getExecutionException().isEmpty()) {
            requireUsed(unusedFaults);
        }
    }

    @Override
    public void beforeEach(ExtensionContext context) {
        var session = session(context);
        if (session != null) {
            session.log.beginTest();
        }
    }

    @Override
    public void afterEach(ExtensionContext context) {
        var session = session(context);
        if (session != null) {
            var unusedFaults = session.faults.drain();
            session.checkCommandFailures();
            // A failed or aborted test may have stopped before the write, so keep its own outcome.
            boolean stopped = session.dynamicTestStopped || context.getExecutionException().isPresent();
            session.dynamicTestStopped = false;
            if (!stopped) {
                requireUsed(unusedFaults);
            }
        }
    }

    private static void requireUsed(List<String> unusedFaults) {
        if (!unusedFaults.isEmpty()) {
            throw new AssertionError(InProcessDiagnostic.STORAGE_FAULT_UNUSED.message(
                    "The test ended without the write it planned to fail: " + String.join(", ", unusedFaults) + "."));
        }
    }

    @Override
    public void postProcessTestInstance(Object instance, ExtensionContext context) {
        var session = session(context);
        if (session != null) {
            session.inject(instance);
        }
    }

    @Override
    public boolean supportsParameter(ParameterContext parameter, ExtensionContext context) {
        var type = parameter.getParameter().getType();
        return (type == TestDialogs.class || type == ServerMock.class || type == CapturedLog.class || type == StorageFaults.class) && session(context) != null;
    }

    @Override
    public Object resolveParameter(ParameterContext parameter, ExtensionContext context) {
        var session = session(context);
        var type = parameter.getParameter().getType();
        if (type == TestDialogs.class) { return ((InProcessServer) session.boot.server()).capture; }
        if (type == CapturedLog.class) {
            return session.log;
        }
        return type == StorageFaults.class ? session.faults : session.boot.server();
    }

    @Override
    public void handleTestExecutionException(ExtensionContext context, Throwable failure) throws Throwable {
        throw applySkipPolicy(failure);
    }

    @Override
    public void interceptDynamicTest(Invocation<Void> invocation, DynamicTestInvocationContext dynamicTest,
                                     ExtensionContext context) throws Throwable {
        // Jupiter's TestWatcher and AfterEachCallback do not cover individual dynamic children.
        var session = session(context);
        try {
            invocation.proceed();
        } catch (Throwable failure) {
            Throwable outcome = applySkipPolicy(failure);
            recordOutcome(context, outcome instanceof UnimplementedOperationException);
            if (session != null) {
                session.dynamicTestStopped = true;
                try {
                    session.checkCommandFailures();
                } catch (AssertionError loggedFailure) {
                    outcome.addSuppressed(loggedFailure);
                }
            }
            throw outcome;
        }
        recordOutcome(context, false);
        if (session != null) {
            session.checkCommandFailures();
        }
    }

    @Override
    public void handleBeforeEachMethodExecutionException(ExtensionContext context, Throwable failure) throws Throwable {
        throw applySkipPolicy(failure);
    }

    @Override
    public void handleAfterEachMethodExecutionException(ExtensionContext context, Throwable failure) throws Throwable {
        throw applySkipPolicy(failure);
    }

    @Override
    public void handleBeforeAllMethodExecutionException(ExtensionContext context, Throwable failure) throws Throwable {
        if (failure instanceof UnimplementedOperationException skipped) {
            handleClassSkip(context, skipped);
        }
        throw failure;
    }

    @Override
    public void handleAfterAllMethodExecutionException(ExtensionContext context, Throwable failure) throws Throwable {
        throw applySkipPolicy(failure);
    }

    private static Throwable applySkipPolicy(Throwable failure) {
        if (failure instanceof UnimplementedOperationException && Boolean.getBoolean(FAIL_ON_SKIP)) {
            return new AssertionError(InProcessDiagnostic.UNIMPLEMENTED.message(
                    "MockBukkit does not implement this operation and " + FAIL_ON_SKIP + " is enabled."), failure);
        }
        return failure;
    }

    private static void handleClassSkip(ExtensionContext context, UnimplementedOperationException skipped) {
        var outcome = applySkipPolicy(skipped);
        if (outcome instanceof AssertionError strict) {
            throw strict;
        }
        notice(context, "class setup aborted on an unsupported MockBukkit operation");
        throw skipped;
    }

    private static void notice(ExtensionContext context, String detail) {
        System.err.println("*** " + InProcessDiagnostic.UNIMPLEMENTED.message(
                context.getRequiredTestClass().getName() + ": " + detail + "."));
    }

    @Override
    public void testAborted(ExtensionContext context, Throwable cause) {
        recordOutcome(context, cause instanceof UnimplementedOperationException);
    }

    @Override
    public void testSuccessful(ExtensionContext context) {
        recordOutcome(context, false);
    }

    @Override
    public void testFailed(ExtensionContext context, Throwable cause) {
        recordOutcome(context, false);
    }

    @Override
    public void testDisabled(ExtensionContext context, Optional<String> reason) {
        recordOutcome(context, false);
    }

    private static void recordOutcome(ExtensionContext context, boolean unsupported) {
        var session = session(context);
        if (session != null) {
            session.outcomes++;
            if (unsupported) {
                session.unsupported++;
            }
        }
    }

    private static Session session(ExtensionContext context) {
        return context.getStore(NAMESPACE).get(SESSION, Session.class);
    }

    private static final class CommandFailures extends Handler implements AutoCloseable {
        private final Logger logger = Logger.getLogger(BaseCommandExecutor.class.getName());
        private UnimplementedOperationException first;
        private int count;

        private CommandFailures() {
            logger.addHandler(this);
        }

        @Override
        public synchronized void publish(LogRecord record) {
            if (record.getLevel().intValue() < Level.SEVERE.intValue()) {
                return;
            }
            for (Throwable cause = record.getThrown(); cause != null; cause = cause.getCause()) {
                if (cause instanceof UnimplementedOperationException unsupported) {
                    if (first == null) {
                        first = unsupported;
                    }
                    count++;
                    return;
                }
            }
        }

        private synchronized LoggedFailures drain() {
            var failures = new LoggedFailures(count, first);
            count = 0;
            first = null;
            return failures;
        }

        @Override
        public void flush() {
            // This handler has no buffered output to flush.
        }
        @Override public void close() { logger.removeHandler(this); }
    }

    private record LoggedFailures(int count, UnimplementedOperationException first) { }

    private static final class Session implements AutoCloseable {
        private final FrameworkBoot boot;
        private final List<UltiToolsPlugin> modules;
        private final LogCapture log;
        private final CommandFailures commandFailures = new CommandFailures();
        private final StorageFaultPlan faults;
        // Jupiter does not report a dynamic test's failure to its factory method's callbacks.
        private boolean dynamicTestStopped;
        private int outcomes;
        private int unsupported;
        private int loggedUnsupported;

        private Session(FrameworkBoot boot, List<UltiToolsPlugin> modules, LogCapture log) {
            this.boot = boot;
            this.modules = modules;
            this.log = log;
            this.faults = new StorageFaultPlan(modules, boot.server());
        }

        private void checkCommandFailures() {
            var failures = commandFailures.drain();
            loggedUnsupported += failures.count();
            if (failures.count() > 0 && Boolean.getBoolean(FAIL_ON_SKIP)) {
                throw new AssertionError(InProcessDiagnostic.UNIMPLEMENTED.message(
                        "A command body used an unsupported MockBukkit operation and " + FAIL_ON_SKIP + " is enabled."),
                        failures.first());
            }
        }

        private void inject(Object instance) {
            for (Class<?> type = instance.getClass(); type != Object.class; type = type.getSuperclass()) {
                for (var field : type.getDeclaredFields()) {
                    Object bean = beanFor(field);
                    if (bean == null) {
                        continue;
                    }
                    try {
                        field.setAccessible(true);
                        field.set(instance, bean);
                    } catch (ReflectiveOperationException | RuntimeException failure) {
                        throw InProcessDiagnostic.INJECTION.failure("Could not set " + field + ".", failure);
                    }
                }
            }
        }

        /** Returns the bean for this field, or null when the field is to be left alone. */
        private Object beanFor(Field field) {
            var autowired = field.getAnnotation(Autowired.class);
            if (autowired == null || Modifier.isStatic(field.getModifiers())) {
                return null;
            }
            Object bean = null;
            for (var module : modules) {
                bean = chooseBean(field, module, bean);
            }
            if (bean == null && autowired.required()) {
                throw InProcessDiagnostic.INJECTION.failure("No bean was found for " + field + ".", null);
            }
            return bean;
        }

        /** Returns the bean to use after also asking this module; {@code bean} is the choice so far, or null. */
        // The question is whether two containers returned the same bean, not two equal ones.
        @SuppressWarnings("PMD.CompareObjectsWithEquals")
        private Object chooseBean(Field field, UltiToolsPlugin module, Object bean) {
            Object candidate;
            Object shared = null;
            try {
                candidate = module.getContext().getBean(field.getType());
                if (bean != null && candidate != null && bean != candidate) {
                    shared = boot.frameworkBean(field.getType());
                }
            } catch (ContainerException failure) {
                throw InProcessDiagnostic.INJECTION.failure(
                        "Could not resolve " + field + " in module '" + module.getPluginName() + "'.", failure);
            }
            // A module without its own bean answers with the framework's; another module's own bean wins.
            if (candidate != null && (bean == null || candidate != shared)) {
                if (bean != null && bean != candidate && bean != shared) {
                    throw InProcessDiagnostic.INJECTION.failure("Multiple modules supplied a bean for " + field + ".", null);
                }
                return candidate;
            }
            return bean;
        }

        @Override
        public void close() {
            try (log; var handler = commandFailures) {
                boot.close();
            }
        }
    }
}
