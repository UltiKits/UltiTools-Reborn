package com.ultikits.ultitools.kotlin;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.ultikits.testfixtures.kotlin.beans.KotlinConfiguredBean;
import com.ultikits.testfixtures.kotlin.beans.KotlinObjectComponent;
import com.ultikits.testfixtures.kotlin.beans.KotlinObjectConfiguration;
import com.ultikits.ultitools.context.ComponentScanner;
import com.ultikits.ultitools.context.SimpleContainer;

@DisplayName("Kotlin object declarations")
class KotlinObjectInstantiationTest {

    private static final String BEANS_PACKAGE = "com.ultikits.testfixtures.kotlin.beans";

    private SimpleContainer container;

    @BeforeEach
    void setUp() {
        container = new SimpleContainer();
        // The fixtures are JVM singletons shared by every test in this class; reset their state so
        // an assertion about "exactly once" measures this test's scan, not a previous one.
        KotlinObjectConfiguration.INSTANCE.getConstructions().clear();
        KotlinObjectComponent.INSTANCE.getState().clear();
    }

    @Test
    @DisplayName("the container returns the declaration's INSTANCE, not a second copy")
    void containerReturnsTheObjectInstance() {
        container.registerBean(KotlinObjectComponent.class);

        KotlinObjectComponent bean = container.getBean(KotlinObjectComponent.class);

        assertThat(bean).isSameAs(KotlinObjectComponent.INSTANCE);
        bean.getState().add("shared");
        assertThat(KotlinObjectComponent.INSTANCE.getState()).containsExactly("shared");
    }

    @Test
    @DisplayName("a scanned object component and an object configuration both keep identity")
    void scannerRegistersObjectComponentsAndConfigurations() {
        ComponentScanner scanner = new ComponentScanner(container);

        scanner.scanPackage(BEANS_PACKAGE);

        assertThat(container.getBean(KotlinObjectComponent.class)).isSameAs(KotlinObjectComponent.INSTANCE);
        assertThat(container.getBean(KotlinConfiguredBean.class)).isNotNull();
        assertThat(KotlinObjectConfiguration.INSTANCE.getConstructions())
                .containsExactly("kotlinConfiguredBean");
    }

    @Test
    @DisplayName("a repeated scan does not run the object configuration's @Bean methods again")
    void repeatedScanAssemblesTheObjectConfigurationOnce() {
        ComponentScanner scanner = new ComponentScanner(container);

        scanner.scanPackage(BEANS_PACKAGE);
        scanner.scanPackage(BEANS_PACKAGE);

        assertThat(KotlinObjectConfiguration.INSTANCE.getConstructions())
                .as("the @Bean factory runs once per object configuration instance")
                .containsExactly("kotlinConfiguredBean");
    }
}
