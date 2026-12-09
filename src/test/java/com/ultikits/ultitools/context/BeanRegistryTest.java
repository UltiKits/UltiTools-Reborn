package com.ultikits.ultitools.context;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.ultikits.ultitools.annotations.Service;

class BeanRegistryTest {
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void collectionsUseLocalNamesAndOrderDistinctInstances(boolean preferredFirst) {
        SimpleContainer parent = new SimpleContainer();
        SimpleContainer child = new SimpleContainer(parent);
        try {
            BeanRegistry registry = child;
            Helper preferred = new PreferredHelper();
            Helper ordinary = new Helper();
            Helper first = preferredFirst ? preferred : ordinary;
            Helper second = preferredFirst ? ordinary : preferred;
            parent.registerSingleton("parentOnly", new Helper());
            registry.registerSingleton("first", first);
            registry.registerSingleton("second", second);
            registry.registerSingleton("firstAlias", first);
            registry.registerType(Helper.class, new Helper());

            assertThat(registry.getBeansOfType(Helper.class))
                    .containsExactlyInAnyOrderEntriesOf(Map.of("first", first, "second", second, "firstAlias", first));
            assertThat(registry.getOrderedBeansOfType(Helper.class)).containsExactly(preferred, ordinary);
            assertThat(registry.getBeansOfType(String.class)).isEmpty();
            assertThat(registry.getOrderedBeansOfType(String.class)).isEmpty();
        } finally {
            child.close();
            parent.close();
        }
    }

    @Test
    void orderedLookupKeepsDistinctButEqualObjects() {
        SimpleContainer context = new SimpleContainer();
        try {
            BeanRegistry registry = context;
            ValueBean first = new ValueBean("same value");
            ValueBean second = new ValueBean("same value");
            registry.registerSingleton("first", first);
            registry.registerSingleton("second", second);

            assertThat(registry.getOrderedBeansOfType(ValueBean.class)).satisfiesExactlyInAnyOrder(
                    bean -> assertThat(bean).isSameAs(first),
                    bean -> assertThat(bean).isSameAs(second));
        } finally {
            context.close();
        }
    }

    private record ValueBean(String value) {}

    private static class Helper {}

    @Service(priority = 10)
    private static class PreferredHelper extends Helper {}
}
