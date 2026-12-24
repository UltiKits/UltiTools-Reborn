package com.ultikits.testfixtures.duplicatebean;

import com.ultikits.ultitools.annotations.Bean;
import com.ultikits.ultitools.annotations.Configuration;
import java.util.ArrayList;
import java.util.List;

/** Factories that share the bean name {@code shared}; tests assemble each class on its own. */
public final class BeanNameFactories {
    private BeanNameFactories() {
    }

    public static final class Product {}

    @Configuration
    public static class First {
        @Bean(name = {"shared", "other", "other"}) public Object first() { return new Object(); }
    }

    @Configuration
    public static class Second {
        @Bean("shared") public Object second() { return new Object(); }
    }

    @Configuration
    public static class SameClass {
        public final List<String> events = new ArrayList<>();

        @Bean("shared") public DuplicateProduct first() { return new DuplicateProduct(events, () -> { }); }

        @Bean("shared") public DuplicateProduct second() { return new DuplicateProduct(events, () -> { }); }
    }

    /** One alias equals the other factory's primary name. */
    @Configuration
    public static class AliasMatch {
        @Bean(name = {"primary", "alias"}) public Product first() { return new Product(); }

        @Bean("alias") public Product second() { return new Product(); }
    }

    /** Only {@link #usable()} yields a bean; the other three never register one. */
    @Configuration
    public static class OneUsable {
        public final Product product = new Product();

        @Bean("shared") public Product usable() { return product; }

        @Bean("shared") public Product unavailable() { throw new IllegalStateException("integration is missing"); }

        @Bean("shared") public Product absent() { return null; }

        @Bean("shared") public Product parameterized(String argument) { return new Product(); }
    }

    interface Factory {
        Object create();
    }

    /** The narrower return type makes the compiler add an annotated bridge method. */
    @Configuration
    public static class Covariant implements Factory {
        public int calls;

        @Override
        @Bean("shared")
        public Product create() {
            calls++;
            return new Product();
        }
    }
}
