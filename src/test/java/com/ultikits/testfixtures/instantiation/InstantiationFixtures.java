package com.ultikits.testfixtures.instantiation;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.Bean;
import com.ultikits.ultitools.annotations.Configuration;
import com.ultikits.ultitools.annotations.PostConstruct;
import com.ultikits.ultitools.annotations.PreDestroy;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import com.ultikits.ultitools.context.BeanInstantiationExtension;
import org.bukkit.plugin.java.JavaPlugin;

import java.lang.reflect.Constructor;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

public final class InstantiationFixtures {
    private InstantiationFixtures() { }

    @UltiToolsModule(scanBasePackages = "com.ultikits.testfixtures.instantiation")
    public static class FirstModule extends UltiToolsPlugin {
        @Override public boolean registerSelf() { return true; }
    }

    @UltiToolsModule(scanBasePackages = "com.ultikits.testfixtures.instantiation")
    public static class SecondModule extends UltiToolsPlugin {
        @Override public boolean registerSelf() { return true; }
    }

    public static class FirstExternal extends JavaPlugin { }

    public static class SecondExternal extends JavaPlugin { }

    public abstract static class Choice {
        private final String selected;

        protected Choice(String selected) { this.selected = selected; }

        public String selected() { return selected; }
    }

    @Service("choice")
    public static class FirstChoice extends Choice {
        public FirstChoice() { super("no-arg"); }
        public FirstChoice(String text) { super("one-arg:" + text); }
        public FirstChoice(String text, Integer number) { super("two-arg:" + text + ":" + number); }
    }

    @Service("choice")
    public static class SecondChoice extends Choice {
        public SecondChoice() { super("no-arg"); }
        public SecondChoice(String text) { super("one-arg:" + text); }
        public SecondChoice(String text, Integer number) { super("two-arg:" + text + ":" + number); }
    }

    @Service("greedy")
    public static class GreedyChoice extends Choice {
        public GreedyChoice(String text) { super("one-arg:" + text); }
        public GreedyChoice(String text, Integer number) { super("two-arg:" + text + ":" + number); }
    }

    public static class LifecycleProbe {
        @Autowired private String dependency;
        private int initializations;
        private int destructions;

        @PostConstruct public void initialize() { initializations++; }
        @PreDestroy public void destroy() { destructions++; }
        public int initializations() { return initializations; }
        public int destructions() { return destructions; }
        public String dependency() { return dependency; }
    }

    @Service("provided")
    public static class ProvidedBean extends LifecycleProbe {
        public static final ProvidedBean INSTANCE = new ProvidedBean();
    }

    public static class ParentBean extends LifecycleProbe { }

    @Configuration
    public static class ParentAliasConfiguration {
        @Autowired private ParentBean parentBean;

        @Bean(name = {"parentAlias", "secondParentAlias"})
        public ParentBean parentAlias() { return parentBean; }

        @Bean
        public ParentBean localBean() { return new ParentBean(); }
    }

    public static final class FilteringProvider implements BeanInstantiationExtension {
        private static final AtomicInteger CONSTRUCTIONS = new AtomicInteger();

        public FilteringProvider() { CONSTRUCTIONS.incrementAndGet(); }

        public static int constructions() { return CONSTRUCTIONS.get(); }

        @Override public Object existingInstance(Class<?> declaredType) {
            return declaredType == ProvidedBean.class ? ProvidedBean.INSTANCE : null;
        }

        @Override public List<Constructor<?>> constructorCandidates(Class<?> declaredType, Class<?> instantiatedType,
                List<Constructor<?>> candidates) {
            if (declaredType == ProvidedBean.class) {
                throw new AssertionError("An existing instance bypasses constructor selection");
            }
            return Choice.class.isAssignableFrom(declaredType)
                    ? candidates.stream().filter(candidate -> candidate.getParameterCount() > 0).toList()
                    : candidates;
        }
    }

    public static final class BrokenProvider implements BeanInstantiationExtension {
        public BrokenProvider() { throw new IllegalStateException("broken fixture provider"); }
    }

    public static class UnbundledProviderBase { }

    public static final class UnlinkableProvider extends UnbundledProviderBase implements BeanInstantiationExtension { }

    public static class InvalidTarget { }

    public static final class EmptyFilter implements BeanInstantiationExtension {
        @Override public List<Constructor<?>> constructorCandidates(Class<?> declaredType, Class<?> instantiatedType,
                List<Constructor<?>> candidates) {
            return declaredType == InvalidTarget.class ? List.of() : candidates;
        }
    }

    public static final class ForeignFilter implements BeanInstantiationExtension {
        @Override public List<Constructor<?>> constructorCandidates(Class<?> declaredType, Class<?> instantiatedType,
                List<Constructor<?>> candidates) {
            return declaredType == InvalidTarget.class ? List.of(Object.class.getDeclaredConstructors()) : candidates;
        }
    }

    public static final class NullEntryFilter implements BeanInstantiationExtension {
        @Override public List<Constructor<?>> constructorCandidates(Class<?> declaredType, Class<?> instantiatedType,
                List<Constructor<?>> candidates) {
            return declaredType == InvalidTarget.class ? Collections.singletonList(null) : candidates;
        }
    }
}
