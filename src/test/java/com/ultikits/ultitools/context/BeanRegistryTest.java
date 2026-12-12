package com.ultikits.ultitools.context;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.ultikits.ultitools.annotations.Service;

class BeanRegistryTest {
    @Test
    void replacementShadowsDefinition() {
        SimpleContainer context = new SimpleContainer();
        try {
            BeanRegistry registry = context;
            registry.registerBean(Helper.class);
            assertThat(registry.getBean(Helper.class)).isNotNull();
            registry.registerSingleton("helper", new Object());

            assertThat(registry.getBean(Helper.class)).isNull();
            assertThat(registry.getBeansOfType(Helper.class)).isEmpty();
            assertThat(registry.getOrderedBeansOfType(Helper.class)).isEmpty();
            assertThat(context.getBeanNamesForType(Helper.class)).isEmpty();
        } finally {
            context.close();
        }
    }

    @Test
    void replacingLastNameRemovesOldConcreteTypeBinding() {
        SimpleContainer context = new SimpleContainer();
        try {
            BeanRegistry registry = context;
            PreferredHelper original = new PreferredHelper();
            Helper replacement = new Helper();
            registry.registerSingleton("primary", original);
            registry.registerSingleton("alias", original);
            assertThat(registry.getBean(PreferredHelper.class)).isSameAs(original);

            registry.registerSingleton("primary", replacement);
            assertThat(registry.getBean("primary")).isSameAs(replacement);
            assertThat(registry.getBean(PreferredHelper.class)).isSameAs(original);

            registry.registerSingleton("alias", replacement);
            assertThat(registry.getBean("alias")).isSameAs(replacement);
            assertThat(registry.getBean(Helper.class)).isSameAs(replacement);
            assertThat(registry.getBean(PreferredHelper.class)).isNull();
        } finally {
            context.close();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"svc", "helper"})
    void replacingLastNameRemovesTypeBindingsForDefinitionSubclass(String name) {
        SimpleContainer context = new SimpleContainer();
        try {
            BeanRegistry registry = context;
            PreferredHelper original = new PreferredHelper();
            Object replacement = new Object();
            context.setBeanInstantiationExtensions(List.of(new BeanInstantiationExtension() {
                @Override
                public Object existingInstance(Class<?> declaredType) {
                    return declaredType == Helper.class ? original : null;
                }
            }));
            context.registerBeanDefinition(name, new BeanDefinition(Helper.class));
            assertThat(registry.getBean(name)).isSameAs(original);
            assertThat(registry.getBean(Helper.class)).isSameAs(original);
            registry.registerType(PreferredHelper.class, original);
            assertThat(registry.getBean(PreferredHelper.class)).isSameAs(original);

            registry.registerSingleton(name, replacement);

            assertThat(registry.getBean(name)).isSameAs(replacement);
            assertThat(registry.getBean(Helper.class)).isNull();
            assertThat(registry.getBean(PreferredHelper.class)).isNull();
        } finally {
            context.close();
        }
    }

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
