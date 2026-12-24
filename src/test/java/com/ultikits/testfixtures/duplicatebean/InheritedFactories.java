package com.ultikits.testfixtures.duplicatebean;

import com.ultikits.ultitools.annotations.Bean;
import com.ultikits.ultitools.annotations.Configuration;
import java.util.concurrent.atomic.AtomicInteger;

/** One source {@code @Bean} method that subclasses expose again through compiler bridges. */
public class InheritedFactories {
    public static final AtomicInteger CALLS = new AtomicInteger();

    public interface View {}

    public static class Product implements View {
        public final int number = CALLS.incrementAndGet();
    }

    interface Factory<T> { T create(); }

    interface ViewFactory { View create(); }

    @Configuration public static class Base {
        @Bean public Product create() { return new Product(); }
    }

    @Configuration public static class Child extends Base implements Factory<Product> {}

    @Configuration public static class Sibling extends Base implements Factory<Product> {}

    static class Middle extends Base {}

    @Configuration public static class Grandchild extends Middle implements Factory<Product> {}

    /** Its own bridge returns {@link View}; {@link Child} already has one that returns Object. */
    @Configuration public static class Covariant extends Child implements ViewFactory {}

    @Configuration public static class GenericBase<T> {
        @SuppressWarnings("unchecked")
        @Bean public T create() { return (T) new Product(); }
    }

    @Configuration public static class GenericChild extends GenericBase<Product> implements ViewFactory {}

    static class Hidden {
        @Bean public Product create() { return new Product(); }
    }

    @Configuration public static class Visible extends Hidden {}

    @Configuration public static class OtherVisible extends Hidden {}

    @Configuration public static class VisibleChild extends Visible implements Factory<Product> {}

    @Configuration public static class Override extends Base implements Factory<Product> {
        @java.lang.Override @Bean public Product create() { return new Product(); }
    }
}
