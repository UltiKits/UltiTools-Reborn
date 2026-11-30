package com.ultikits.ultitools.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.Configuration;
import com.ultikits.ultitools.annotations.PostConstruct;
import com.ultikits.ultitools.annotations.PreDestroy;

class TestBeanReplacementsTest {
    private final SimpleContainer container = new SimpleContainer();

    @AfterEach
    void closeContainer() {
        container.close();
    }

    @Test
    void interfaceAndConcreteRequestsCannotReplaceTheSameDefinition() {
        Map<Class<?>, Object> requests = new LinkedHashMap<>();
        requests.put(ServiceImplementation.class, new ServiceImplementation());
        requests.put(Contract.class, new ServiceImplementation());
        var replacements = replacementsFor(requests);
        replacements.recordComponent(ServiceImplementation.class, "sample");

        assertThatThrownBy(() -> install(replacements)).isInstanceOf(InvalidTestBeanReplacement.class)
                .hasMessageContainingAll("Fixture", ServiceImplementation.class.getName(), "more than one replacement targets [sample]");
        assertThat(container.getBean("sample")).isNull();
    }

    @Test
    void nameCollisionRefusesAnOtherwiseUniqueType() {
        var replacements = replacementsFor(Map.of(Contract.class, new ServiceImplementation()));
        replacements.recordComponent(ServiceImplementation.class, "sample");
        replacements.recordComponent(String.class, "sample");

        assertThatThrownBy(() -> install(replacements)).isInstanceOf(InvalidTestBeanReplacement.class)
                .hasMessageContainingAll("Fixture", Contract.class.getName(), "ambiguous bean names [sample]");
    }

    @Test
    void preScanTypeBindingIsNotReplaced() {
        Contract preBound = new ServiceImplementation();
        container.registerType(Contract.class, preBound);
        var replacements = replacementsFor(Map.of(Contract.class, new ServiceImplementation()));
        replacements.recordComponent(ServiceImplementation.class, "sample");

        assertThatThrownBy(() -> install(replacements)).isInstanceOf(InvalidTestBeanReplacement.class)
                .hasMessageContainingAll("Fixture", Contract.class.getName(), "already has a framework or configuration binding");
        assertThat(container.getBean(Contract.class)).isSameAs(preBound);
    }

    @Test
    void configurationTargetRequiresTheConcreteConfigurationType() {
        var replacements = replacementsFor(Map.of(Contract.class, new ServiceImplementation()));
        replacements.recordComponent(SampleConfiguration.class, "sampleConfiguration");

        assertThatThrownBy(() -> install(replacements)).isInstanceOf(InvalidTestBeanReplacement.class)
                .hasMessageContainingAll("Fixture", Contract.class.getName(),
                        "configuration stand-ins must also implement " + SampleConfiguration.class.getName());
    }

    @Test
    void firstInvalidRequestIsSelectedByTypeNameNotMapOrder() {
        Map<Class<?>, Object> requests = new LinkedHashMap<>();
        requests.put(String.class, "z");
        requests.put(Integer.class, 1);
        var replacements = replacementsFor(requests);

        assertThatThrownBy(() -> install(replacements)).isInstanceOf(InvalidTestBeanReplacement.class)
                .hasMessageStartingWith("Cannot replace " + Integer.class.getName() + " in test module Fixture:");
    }

    @Test
    void prebuiltStandInIsNotAssembledIfAFactoryReturnsItUnderAnotherName() {
        var standIn = new CallbackService();
        var replacements = replacementsFor(Map.of(CallbackService.class, standIn));
        replacements.recordComponent(CallbackService.class, "sample");
        container.registerType(String.class, "autowired");
        install(replacements);

        container.registerSingleton("anotherName", standIn);

        assertThat(container.getBean("anotherName")).isSameAs(standIn);
        container.close();
        assertThat(standIn.wired).isNull();
        assertThat(standIn.initialized).isFalse();
        assertThat(standIn.destroyed).isFalse();
    }

    private TestBeanReplacements replacementsFor(Map<Class<?>, Object> requests) {
        return new TestBeanReplacements(container, "Fixture", requests);
    }

    private static void install(TestBeanReplacements replacements) {
        replacements.install(List.of(), method -> new String[]{method.getName()});
    }

    private interface Contract {}

    private static class ServiceImplementation implements Contract {}

    @Configuration
    private static class SampleConfiguration implements Contract {}

    private static class CallbackService {
        @Autowired private String wired;
        private boolean initialized;
        private boolean destroyed;

        @PostConstruct
        public void initialize() {
            initialized = true;
        }

        @PreDestroy
        public void destroy() {
            destroyed = true;
        }
    }
}
