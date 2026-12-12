package com.ultikits.ultitools.context.shadowing;

import static org.assertj.core.api.Assertions.assertThat;

import com.ultikits.ultitools.annotations.Bean;
import com.ultikits.ultitools.annotations.Component;
import com.ultikits.ultitools.annotations.Configuration;
import com.ultikits.ultitools.context.ComponentScanner;
import com.ultikits.ultitools.context.SimpleContainer;
import org.junit.jupiter.api.Test;

class FactoryShadowingTest {
    @Component
    public static class Helper {}

    @Configuration
    public static class Config {
        @Bean
        public Object helper() {
            return new Object();
        }
    }

    @Test
    void factoryShadowsScannedDefinition() {
        var container = new SimpleContainer();
        try {
            new ComponentScanner(container).scanPackage(getClass().getPackageName());
            container.refresh();
            assertThat(container.getBean("helper")).isExactlyInstanceOf(Object.class);
            assertThat(container.getBeanNamesForType(Helper.class)).isEmpty();
            assertThat(container.getBeansOfType(Helper.class)).isEmpty();
            assertThat(container.getOrderedBeansOfType(Helper.class)).isEmpty();
        } finally {
            container.close();
        }
    }
}
