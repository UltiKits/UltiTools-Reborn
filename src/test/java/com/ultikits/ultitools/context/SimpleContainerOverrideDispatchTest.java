package com.ultikits.ultitools.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.ultikits.ultitools.context.SimpleContainerAmbiguityTest.Greeter;
import com.ultikits.ultitools.context.SimpleContainerAmbiguityTest.HighPriorityGreeter;

class SimpleContainerOverrideDispatchTest {
    private static final String GREETER_NAME = "highPriorityGreeter";

    @ParameterizedTest(name = "{0}")
    @MethodSource("dispatchPaths")
    void dispatchesToOverridesInOrder(String path, Consumer<RecordingContainer> exercise, List<String> expected) {
        var container = new RecordingContainer();
        try {
            container.registerBean(HighPriorityGreeter.class);
            exercise.accept(container);
            assertThat(container.calls).as(path).containsSubsequence(expected);
        } finally {
            RegisteredContainerHook.closeAndRemove(container, null);
        }
    }

    static Stream<Arguments> dispatchPaths() {
        return Stream.of(
                path("exact type delegates to both named lookups", container -> container.getBean(HighPriorityGreeter.class),
                        "type:HighPriorityGreeter", "name and type:" + GREETER_NAME, "name:" + GREETER_NAME),
                path("assignable type delegates to the winning name", container -> container.getBean(Greeter.class),
                        "type:Greeter", "name:" + GREETER_NAME),
                path("named singleton lookup permits early references", container -> container.getBean(GREETER_NAME),
                        "name:" + GREETER_NAME, "singleton:" + GREETER_NAME + ":true"),
                path("presence check excludes early references", container -> container.hasConstructedInstanceOfType(Greeter.class),
                        "singleton:" + GREETER_NAME + ":false"),
                path("constructor injection delegates to type lookup", container -> {
                    container.registerBean(ConstructorConsumer.class);
                    container.getBean("constructorConsumer");
                }, "name:constructorConsumer", "type:HighPriorityGreeter"),
                path("singleton creation exposes its factory before autowiring", container -> container.getBean(GREETER_NAME),
                        "factory:" + GREETER_NAME, "autowire factory"),
                path("registered instance checks for a stand-in before autowiring",
                        container -> container.registerSingleton("instance", new HighPriorityGreeter()),
                        "isTestStandIn", "autowire factory"),
                path("priority lookup delegates through ordered, typed and named lookup",
                        container -> container.getHighestPriorityBean(Greeter.class),
                        "ordered:Greeter", "all:Greeter", "name:" + GREETER_NAME),
                path("refresh delegates eager creation", SimpleContainer::refresh,
                        "preInstantiateSingletons", "definition names", "name:" + GREETER_NAME),
                path("start delegates eager creation", SimpleContainer::start,
                        "preInstantiateSingletons", "definition names", "name:" + GREETER_NAME),
                path("the registered shutdown hook delegates close", container -> {
                    container.registerShutdownHook();
                    RegisteredContainerHook.capture(container).run();
                }, "close"));
    }

    private static Arguments path(String name, Consumer<RecordingContainer> exercise, String... expected) {
        return arguments(name, exercise, List.of(expected));
    }

    private record ConstructorConsumer(HighPriorityGreeter greeter) { }

    private static class LookupRecordingContainer extends SimpleContainer {
        final List<String> calls = new ArrayList<>();

        @Override
        public Object getBean(String name) {
            calls.add("name:" + name);
            return super.getBean(name);
        }

        @Override
        public <T> T getBean(String name, Class<T> type) {
            calls.add("name and type:" + name);
            return super.getBean(name, type);
        }

        @Override
        public <T> T getBean(Class<T> type) {
            calls.add("type:" + type.getSimpleName());
            return super.getBean(type);
        }

        @Override
        protected Object getSingleton(String name, boolean allowEarlyReference) {
            calls.add("singleton:" + name + ":" + allowEarlyReference);
            return super.getSingleton(name, allowEarlyReference);
        }

        @Override
        public <T> List<T> getOrderedBeansOfType(Class<T> type) {
            calls.add("ordered:" + type.getSimpleName());
            return super.getOrderedBeansOfType(type);
        }

        @Override
        public <T> Map<String, T> getBeansOfType(Class<T> type) {
            calls.add("all:" + type.getSimpleName());
            return super.getBeansOfType(type);
        }
    }

    private static final class RecordingContainer extends LookupRecordingContainer {
        @Override
        protected void addSingletonFactory(String name, Supplier<Object> factory) {
            calls.add("factory:" + name);
            super.addSingletonFactory(name, factory);
        }

        @Override
        public AutowireFactory getAutowireCapableBeanFactory() {
            calls.add("autowire factory");
            return super.getAutowireCapableBeanFactory();
        }

        @Override
        public boolean isTestStandIn(Object instance) {
            calls.add("isTestStandIn");
            return super.isTestStandIn(instance);
        }

        @Override
        public String[] getBeanDefinitionNames() {
            calls.add("definition names");
            return super.getBeanDefinitionNames();
        }

        @Override
        public void preInstantiateSingletons() {
            calls.add("preInstantiateSingletons");
            super.preInstantiateSingletons();
        }

        @Override
        public void close() {
            calls.add("close");
            super.close();
        }
    }
}
