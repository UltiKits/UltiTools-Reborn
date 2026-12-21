package com.ultikits.ultitools.context;

import com.ultikits.ultitools.annotations.Service;
import org.bukkit.command.CommandExecutor;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ContainerLocalMissTest {
    private final SimpleContainer root = new SimpleContainer();
    private final SimpleContainer child = new SimpleContainer(root);
    private final Preferred preferred = new Preferred();

    interface Message {}
    static class Local implements Message {}
    @Service(priority = 5)
    static class Preferred implements Message {}

    @Test
    void repeatedParentLookupsScanChildOnceAndFollowLiveParent() {
        var visits = new AtomicInteger();
        child.registerBeanDefinition("probe", new BeanDefinition(Object.class) {
            @Override public Class<?> getBeanClass() {
                visits.incrementAndGet();
                return super.getBeanClass();
            }
        });
        visits.set(0);
        assertThat(child.getBean(Message.class)).isNull();
        assertThat(visits.get()).isOne();
        var first = new Local();
        root.registerType(Message.class, first);
        assertThat(child.getBean(Message.class)).isSameAs(first);
        root.registerType(Message.class, preferred);
        assertThat(child.getBean(Message.class)).isSameAs(preferred);
        assertThat(visits.get()).isOne();
        assertThat(child.resolvedTypeCache).containsKey(Message.class);
        assertThat(root.resolvedTypeCache).isEmpty();
        child.close();
        assertThat(child.resolvedTypeCache).isEmpty();
    }

    private void prime(boolean hit) {
        var initial = new Local();
        (hit ? child : root).registerSingleton("initial", initial);
        assertThat(child.getBean(Message.class)).isSameAs(initial);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void firstNamedSupplierPublicationInvalidatesBothResults(boolean hit) {
        child.registerSupplier("late", () -> preferred, Object.class);
        prime(hit);
        assertThat(child.getBean("late")).isSameAs(preferred);
        assertThat(child.getBean(Message.class)).isSameAs(preferred);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void runtimeClassCanExposeMoreTypesThanDefinition(boolean hit) {
        child.registerBeanDefinition("late", new BeanDefinition(Object.class));
        child.addBeanPostProcessor(new BeanPostProcessor() {
            @Override public Object postProcessAfterInitialization(Object bean, String name) {
                return "late".equals(name) ? preferred : bean;
            }
        });
        prime(hit);
        assertThat(child.getBean("late")).isSameAs(preferred);
        assertThat(child.getBean(Message.class)).isSameAs(preferred);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void protectedSingletonPublicationInvalidatesBothResults(boolean hit) {
        prime(hit);
        child.addSingleton("late", preferred);
        assertThat(child.getBean(Message.class)).isSameAs(preferred);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aliasPublicationInvalidatesBothResults(boolean hit) {
        prime(hit);
        root.addSingleton("shared", preferred);
        child.publishSingletonAlias("alias", preferred);
        assertThat(child.getBean(Message.class)).isSameAs(preferred);
    }

    @Test
    void lookupThatOverlapsPublicationCannotRepopulateTheNewGeneration() {
        var inFlight = new AtomicBoolean();
        child.registerBeanDefinition("probe", new BeanDefinition(Object.class) {
            @Override public Class<?> getBeanClass() {
                if (inFlight.getAndSet(false)) {
                    child.addSingleton("published", preferred);
                }
                return super.getBeanClass();
            }
        });
        inFlight.set(true);
        assertThat(child.getBean(Message.class)).isNull();
        assertThat(child.getBean(Message.class)).isSameAs(preferred);
    }

    @Test
    void callbackLookupUsesTheCurrentHostBinding() {
        Plugin first = mock(Plugin.class);
        child.addSingleton("callback", first);
        assertThat(child.getBean(CommandExecutor.class)).isSameAs(first);
        child.registerType(Plugin.class, first);
        assertThat(child.getBean(CommandExecutor.class)).isNull();
        child.registerType(Plugin.class, mock(Plugin.class));
        assertThat(child.getBean(CommandExecutor.class)).isSameAs(first);
    }

    @Test
    void registrationAndTestReplacementDisplaceCachedMiss() {
        prime(false);
        child.registerBeanDefinition("late", new BeanDefinition(Preferred.class));
        assertThat(child.getBean(Message.class)).isInstanceOf(Preferred.class);
        assertThat(child.getBean(Runnable.class)).isNull();
        Runnable standIn = () -> {};
        child.installTestReplacement(Runnable.class, List.of("replacement"), standIn);
        assertThat(child.getBean(Runnable.class)).isSameAs(standIn);
    }
}
