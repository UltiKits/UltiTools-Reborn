package com.ultikits.ultitools.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.junit.jupiter.api.Test;

import com.ultikits.ultitools.annotations.PostConstruct;
import com.ultikits.ultitools.annotations.PreDestroy;
import com.ultikits.ultitools.context.ContainerBeanAssembly.SkippedClassRecorder;
import com.ultikits.ultitools.utils.ModuleScanDiagnostics;

class SimpleContainerDependencyTest {
    @Test
    void assemblyReportsInitializationThroughInjectedLogger() {
        var container = new SimpleContainer();
        var logger = mock(Logger.class);
        var recorder = mock(SkippedClassRecorder.class);
        var assembly = new ContainerBeanAssembly(container, logger, recorder);
        var bean = new LifecycleBean();
        try {
            verifyNoInteractions(logger, recorder);
            assembly.registerSingleton("bean", bean);
            assertSame(bean, container.getBean("bean"));
            assertThat(bean.callbacks).containsExactly("initialize");
            verify(logger).fine("Invoked @PostConstruct method: initialize");
            verifyNoInteractions(recorder);
        } finally {
            container.close();
        }
    }

    @Test
    void assemblyUsesInjectedRecorderOnlyOnLinkageFailure() {
        var container = new SimpleContainer();
        var recorder = mock(SkippedClassRecorder.class);
        var assembly = new ContainerBeanAssembly(container, mock(Logger.class), recorder);
        var definition = new BeanDefinition(LifecycleBean.class);
        definition.setScope(SimpleContainer.BeanScope.PROTOTYPE);
        var failure = new NoClassDefFoundError("missing/Dependency");
        container.setBeanInstantiationExtensions(List.of(new BeanInstantiationExtension() {
            @Override
            public Object existingInstance(Class<?> declaredType) {
                throw failure;
            }
        }));

        verifyNoInteractions(recorder);
        assertSame(failure, assertThrows(NoClassDefFoundError.class,
                () -> assembly.createPrototype("bean", definition, container.closeGeneration)));
        verify(recorder).record(null, LifecycleBean.class.getName(), failure);
    }

    @Test
    void registeredHookUsesInjectedActionsAndCloseLogger() {
        var container = new SimpleContainer();
        var bean = new LifecycleBean();
        container.registerSingleton("bean", bean);
        var logger = mock(Logger.class);
        var register = threadAction();
        var remove = threadAction();
        var lifecycle = new ContainerLifecycle(container, logger, register, remove, mock());
        Thread hook = null;
        try {
            verifyNoInteractions(register, remove, logger);
            lifecycle.registerShutdownHook();
            hook = RegisteredContainerHook.candidate(container);
            assertThat(hook).isNotNull();
            verify(register).accept(hook);
            verifyNoInteractions(remove);
            lifecycle.close();
            assertThat(bean.callbacks).containsExactly("initialize", "destroy");
            verify(remove).accept(hook);
            verify(logger).fine("Invoked @PreDestroy method: destroy");
            verify(logger).info("Container closed.");
        } finally {
            RegisteredContainerHook.closeAndRemove(container, hook);
        }
    }

    @Test
    void preInstantiationEmitsInjectedSummaryAfterEagerLookupFails() {
        List<String> calls = new ArrayList<>();
        var failure = new IllegalStateException("lookup failed");
        var container = new SimpleContainer() {
            @Override
            public Object getBean(String name) {
                calls.add("lookup:" + name);
                throw failure;
            }
        };
        container.setDisplayName("owner");
        container.registerBean(LifecycleBean.class);
        var lifecycle = new ContainerLifecycle(container, mock(Logger.class), threadAction(), threadAction(),
                owner -> calls.add("summary:" + owner));

        assertThat(calls).isEmpty();
        assertSame(failure, assertThrows(IllegalStateException.class, lifecycle::preInstantiateSingletons));
        assertThat(calls).containsExactly("lookup:lifecycleBean", "summary:Module 'owner'");
    }

    @Test
    void facadeWiresTheContainerLoggerIntoAssemblyAndClose() {
        var container = new SimpleContainer();
        var bean = new LifecycleBean();
        var logger = Logger.getLogger(SimpleContainer.class.getName());
        var originalLevel = logger.getLevel();
        var handler = mock(Handler.class);
        logger.addHandler(handler);
        logger.setLevel(Level.FINE);
        try {
            container.registerSingleton("bean", bean);
            container.close();

            assertThat(bean.callbacks).containsExactly("initialize", "destroy");
            verify(handler).publish(argThat(record -> record.getLevel() == Level.FINE
                    && record.getMessage().equals("Invoked @PostConstruct method: initialize")));
            verify(handler).publish(argThat(record -> record.getLevel() == Level.FINE
                    && record.getMessage().equals("Invoked @PreDestroy method: destroy")));
        } finally {
            logger.removeHandler(handler);
            logger.setLevel(originalLevel);
            container.close();
        }
    }

    @Test
    void facadeWiresTheModuleScanRecorderAndSummaryEmitter() {
        var container = new SimpleContainer();
        container.setDisplayName("owner");
        container.registerBean(LifecycleBean.class);
        var failure = new NoClassDefFoundError("missing/Dependency");
        container.setBeanInstantiationExtensions(List.of(new BeanInstantiationExtension() {
            @Override
            public Object existingInstance(Class<?> declaredType) {
                throw failure;
            }
        }));

        try (var diagnostics = mockStatic(ModuleScanDiagnostics.class)) {
            assertDoesNotThrow(container::preInstantiateSingletons);

            diagnostics.verify(() -> ModuleScanDiagnostics.recordSkippedClass(
                    "Module 'owner'", LifecycleBean.class.getName(), failure));
            diagnostics.verify(() -> ModuleScanDiagnostics.emitSummary("Module 'owner'"));
            diagnostics.verifyNoMoreInteractions();
        } finally {
            container.close();
        }
    }

    private static Consumer<Thread> threadAction() {
        return mock();
    }

    static final class LifecycleBean {
        private final List<String> callbacks = new ArrayList<>();

        @PostConstruct
        void initialize() {
            callbacks.add("initialize");
        }

        @PreDestroy
        void destroy() {
            callbacks.add("destroy");
        }
    }
}
