package com.ultikits.ultitools.context;

import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.ultikits.ultitools.annotations.Autowired;

@DisplayName("@Autowired field is populated regardless of refresh() state")
class ContainerBeanAssemblyTest {
    static class Dependency {
    }

    static class WithAutowiredField {
        @Autowired
        Dependency dependency;
    }

    @Test
    @DisplayName("before refresh(): field is populated")
    void populatedBeforeRefresh() {
        SimpleContainer container = new SimpleContainer();
        Dependency dependency = new Dependency();
        container.registerSingleton("dependency", dependency);

        WithAutowiredField bean = new WithAutowiredField();
        new ContainerBeanAssembly(container).registerSingleton("withAutowiredField", bean);

        assertSame(dependency, bean.dependency,
                "the @Autowired field must be populated even though refresh() has not run yet");
    }

    @Test
    @DisplayName("after refresh(): field is populated too -- same outcome, not gated on refresh state")
    void populatedAfterRefresh() {
        SimpleContainer container = new SimpleContainer();
        Dependency dependency = new Dependency();
        container.registerSingleton("dependency", dependency);
        container.refresh();

        WithAutowiredField bean = new WithAutowiredField();
        new ContainerBeanAssembly(container).registerSingleton("withAutowiredField", bean);

        assertSame(dependency, bean.dependency,
                "the @Autowired field must be populated after refresh() has already run -- "
                        + "D-14 explicitly rejects gating assembly on refresh state");
    }
}
