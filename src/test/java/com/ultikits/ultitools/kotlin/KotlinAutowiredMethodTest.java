package com.ultikits.ultitools.kotlin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.ultikits.testfixtures.kotlin.injection.KotlinInjectedDependency;
import com.ultikits.testfixtures.kotlin.injection.KotlinMethodInjectionComponent;
import com.ultikits.testfixtures.kotlin.injection.KotlinOptionalMethodComponent;
import com.ultikits.testfixtures.kotlin.injection.KotlinOverriddenComponent;
import com.ultikits.testfixtures.kotlin.injection.KotlinRequiredMethodComponent;
import com.ultikits.testfixtures.kotlin.injection.KotlinThrowingMethodComponent;
import com.ultikits.ultitools.context.AutowireFactory;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.exceptions.ContainerException;

@DisplayName("Kotlin @Autowired method injection")
class KotlinAutowiredMethodTest {

    private SimpleContainer container;
    private AutowireFactory autowireFactory;

    @BeforeEach
    void setUp() {
        container = new SimpleContainer();
        autowireFactory = new AutowireFactory(container);
    }

    @Test
    @DisplayName("superclass and subclass @Autowired methods both run")
    void superclassAndSubclassMethodsRun() {
        KotlinInjectedDependency dependency = new KotlinInjectedDependency("injected");
        container.registerType(KotlinInjectedDependency.class, dependency);
        KotlinMethodInjectionComponent bean = new KotlinMethodInjectionComponent();

        autowireFactory.autowireBean(bean);

        assertThat(bean.getBaseDependency()).isSameAs(dependency);
        assertThat(bean.getOwnDependency()).isSameAs(dependency);
        assertThat(bean.getOwnInvocationCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("an unannotated override cancels the annotated superclass injection")
    void unannotatedOverrideCancelsInjection() {
        container.registerType(KotlinInjectedDependency.class, new KotlinInjectedDependency("injected"));
        KotlinOverriddenComponent bean = new KotlinOverriddenComponent();

        autowireFactory.autowireBean(bean);

        assertThat(bean.getCalls())
                .as("the override is the declaration that runs and it is not annotated")
                .isZero();
    }

    @Test
    @DisplayName("an optional method receives null instead of failing")
    void optionalMethodReceivesNull() {
        KotlinOptionalMethodComponent bean = new KotlinOptionalMethodComponent();

        autowireFactory.autowireBean(bean);

        assertThat(bean.getInvoked()).isTrue();
        assertThat(bean.getOptionalDependency()).isNull();
    }

    @Test
    @DisplayName("a required missing method dependency fails, naming the method and type")
    void requiredMethodDependencyFails() {
        KotlinRequiredMethodComponent bean = new KotlinRequiredMethodComponent();

        assertThatThrownBy(() -> autowireFactory.autowireBean(bean))
                .isInstanceOf(ContainerException.class)
                .hasMessageContaining("Required @Autowired dependency")
                .hasMessageContaining("KotlinMissingInjectionDependency")
                .hasMessageContaining(KotlinRequiredMethodComponent.class.getName())
                .hasMessageContaining("injectMissing");
    }

    @Test
    @DisplayName("an exception from the injected method reaches the caller as the cause")
    void methodFailurePreservesCause() {
        container.registerType(KotlinInjectedDependency.class, new KotlinInjectedDependency("injected"));
        KotlinThrowingMethodComponent bean = new KotlinThrowingMethodComponent();

        assertThatThrownBy(() -> autowireFactory.autowireBean(bean))
                .isInstanceOf(ContainerException.class)
                .hasMessageContaining("Failed to invoke @Autowired method")
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .hasRootCauseMessage("injected method failed");
    }
}
