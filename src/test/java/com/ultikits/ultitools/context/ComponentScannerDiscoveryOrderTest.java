package com.ultikits.ultitools.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.File;
import java.io.InputStream;
import java.net.MalformedURLException;
import java.net.URL;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.ultikits.testfixtures.collision.Collision;
import com.ultikits.testfixtures.duplicatebean.InheritedFactories;
import com.ultikits.testfixtures.firstassembly.factory.FactoryOrderFixtureModule.FactoryConfiguration;
import com.ultikits.testfixtures.firstassembly.factory.FactoryOrderFixtureModule.FactoryProduct;
import com.ultikits.testfixtures.firstassembly.factory.FactoryOrderFixtureModule.FactoryService;
import com.ultikits.ultitools.exceptions.ContainerException;
import com.ultikits.ultitools.exceptions.ErrorCode;

/**
 * C51 (decision P-07): every component definition in the requested packages is registered before
 * any {@code @Configuration} class or {@code @Bean} product is created, so a factory product that
 * needs a {@code @Service} loads whatever order the JAR lists the two classes in.
 * <p>
 * Each JAR holds exactly the two nested classes of
 * {@code com.ultikits.testfixtures.firstassembly.factory.FactoryOrderFixtureModule} named above,
 * in the order the test writes them. The loader answers a requested package's resource lookup with
 * the JAR mapped to it, which sends {@code ComponentScanner} down its JAR branch; that branch reads
 * only entry names from the JAR, and the classes themselves load from the test class path.
 */
@DisplayName("ComponentScanner registers every definition before configuration classes (C51)")
class ComponentScannerDiscoveryOrderTest {

    private static final String FACTORY_PACKAGE = "com.ultikits.testfixtures.firstassembly.factory";
    private static final String PARENT_PACKAGE = "com.ultikits.testfixtures.firstassembly";

    @TempDir
    File tempDir;

    /** Answers each mapped package path with its own JAR; everything else as the parent does. */
    private static final class PackageJarLoader extends ClassLoader {
        private final Map<String, URL> jarByPath = new HashMap<>();

        PackageJarLoader(ClassLoader parent) {
            super(parent);
        }

        PackageJarLoader map(String packageName, File jar) throws MalformedURLException {
            jarByPath.put(packageName.replace('.', '/'), new URL("jar:" + jar.toURI().toURL() + "!/"));
            return this;
        }

        @Override
        public URL getResource(String name) {
            URL jar = jarByPath.get(name);
            return jar != null ? jar : super.getResource(name);
        }
    }

    private File jarOf(String name, Class<?>... classes) throws Exception {
        File jar = new File(tempDir, name);
        try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(jar.toPath()))) {
            for (Class<?> clazz : classes) {
                String resourceName = clazz.getName().replace('.', '/') + ".class";
                output.putNextEntry(new JarEntry(resourceName));
                try (InputStream input = clazz.getResourceAsStream("/" + resourceName)) {
                    assertNotNull(input, "compiled class resource for " + clazz.getName());
                    byte[] buffer = new byte[4096];
                    int read;
                    while ((read = input.read(buffer)) != -1) {
                        output.write(buffer, 0, read);
                    }
                }
                output.closeEntry();
            }
        }
        return jar;
    }

    private SimpleContainer containerWith(PackageJarLoader loader) {
        SimpleContainer container = new SimpleContainer();
        container.setClassLoader(loader);
        return container;
    }

    private void assertProductHoldsService(SimpleContainer container) {
        FactoryProduct product = container.getBean(FactoryProduct.class);
        assertThat(product).as("the @Bean product").isNotNull();
        assertThat(product.getService()).as("the product's injected service")
                .isSameAs(container.getBean(FactoryService.class));
    }

    @Test
    @DisplayName("a JAR listing the configuration class before the service scans and injects the product")
    void configurationFirstJarLoads() throws Exception {
        File jar = jarOf("configuration-first.jar", FactoryConfiguration.class, FactoryService.class);
        SimpleContainer container = containerWith(new PackageJarLoader(getClass().getClassLoader())
                .map(FACTORY_PACKAGE, jar));

        container.scanComponents(FACTORY_PACKAGE);

        assertProductHoldsService(container);
    }

    @Test
    @DisplayName("control: a JAR listing the service before the configuration class scans and injects the product")
    void serviceFirstJarLoads() throws Exception {
        File jar = jarOf("service-first.jar", FactoryService.class, FactoryConfiguration.class);
        SimpleContainer container = containerWith(new PackageJarLoader(getClass().getClassLoader())
                .map(FACTORY_PACKAGE, jar));

        container.scanComponents(FACTORY_PACKAGE);

        assertProductHoldsService(container);
    }

    @Test
    @DisplayName("two requested packages: a configuration class in the first, the service it needs in the second")
    void definitionsOfEveryRequestedPackageComeFirst() throws Exception {
        // Each requested package resolves to its own JAR, as two class-path roots would: the first
        // holds only the configuration class, the second only the service.
        File configurationJar = jarOf("first-package.jar", FactoryConfiguration.class);
        File serviceJar = jarOf("second-package.jar", FactoryService.class);
        SimpleContainer container = containerWith(new PackageJarLoader(getClass().getClassLoader())
                .map(FACTORY_PACKAGE, configurationJar)
                .map(PARENT_PACKAGE, serviceJar));

        container.scanComponents(FACTORY_PACKAGE, PARENT_PACKAGE);

        assertProductHoldsService(container);
    }

    @Test
    void rejectsDefaultNameCollision() throws Exception {
        assertCollision("playerListener", Collision.Chat.PlayerListener.class, Collision.Shop.PlayerListener.class);
    }

    @Test
    void rejectsExplicitNameCollision() throws Exception {
        assertCollision("shared", Collision.First.class, Collision.Second.class);
    }

    private void assertCollision(String name, Class<?> first, Class<?> second) throws Exception {
        String pkg = first.getPackageName();
        SimpleContainer container = containerWith(new PackageJarLoader(getClass().getClassLoader())
                .map(pkg, jarOf("collision.jar", first, second)));

        ContainerException failure = assertThrows(ContainerException.class, () -> container.scanComponents(pkg));
        assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.DUPLICATE_BEAN);
        assertThat(failure.getMessage()).contains(name, first.getName(), second.getName());
        assertThat(container.beanDefinitions.get(name).getBeanClass()).isEqualTo(first);
    }

    @Test
    void repeatedDiscoveryAllowsExplicitReplacementAndIndependentHosts() throws Exception {
        String pkg = Collision.class.getPackageName();
        PackageJarLoader loader = new PackageJarLoader(getClass().getClassLoader())
                .map(pkg, jarOf("first.jar", Collision.First.class));
        SimpleContainer container = containerWith(loader);
        container.scanComponents(pkg, pkg);
        loader.map(pkg, jarOf("second.jar", Collision.Second.class));
        containerWith(loader).scanComponents(pkg);
        assertThrows(ContainerException.class, () -> container.scanComponents(pkg));
        container.registerBeanDefinition("shared", new BeanDefinition(Collision.Second.class, "shared"));
        assertThat(container.getBean("shared")).isInstanceOf(Collision.Second.class);
    }

    static Stream<List<Class<?>>> oneInheritedDeclaration() {
        return Stream.<List<Class<?>>>of(
                List.of(InheritedFactories.Base.class, InheritedFactories.Child.class),
                List.of(InheritedFactories.Base.class, InheritedFactories.Grandchild.class),
                List.of(InheritedFactories.GenericBase.class, InheritedFactories.GenericChild.class),
                List.of(InheritedFactories.Visible.class, InheritedFactories.VisibleChild.class),
                List.of(InheritedFactories.Base.class, InheritedFactories.Child.class, InheritedFactories.Covariant.class),
                List.of(InheritedFactories.Base.class, InheritedFactories.Child.class, InheritedFactories.Sibling.class),
                List.of(InheritedFactories.Child.class, InheritedFactories.Sibling.class),
                List.of(InheritedFactories.Visible.class, InheritedFactories.OtherVisible.class)
        ).flatMap(ComponentScannerDiscoveryOrderTest::everyOrder);
    }

    private static Stream<List<Class<?>>> everyOrder(List<Class<?>> classes) {
        return IntStream.range(0, classes.size()).boxed().flatMap(shift -> {
            var rotated = new ArrayList<>(classes);
            Collections.rotate(rotated, shift);
            return Stream.of(rotated, rotated.reversed());
        }).map(List::copyOf).distinct();
    }

    @ParameterizedTest
    @MethodSource("oneInheritedDeclaration")
    void bridgesToOneInheritedFactoryWarnAndKeepTheLastProduct(List<Class<?>> classes) throws Exception {
        List<String> warnings = new ArrayList<>();
        var product = (InheritedFactories.Product) scanInherited(classes, warnings).getBean("create");
        assertThat(product.number).isEqualTo(classes.size());
        assertThat(warnings).hasSize(classes.size() - 1);
        for (int i = 1; i < classes.size(); i++) {
            assertThat(warnings.get(i - 1)).contains("Duplicate @Bean name 'create'. " + classes.get(i - 1).getName()
                    + "#create() was replaced by " + classes.get(i).getName() + "#create()", "one inherited @Bean method");
        }
    }

    @ParameterizedTest
    @ValueSource(classes = {InheritedFactories.Child.class, InheritedFactories.Grandchild.class,
            InheritedFactories.GenericChild.class, InheritedFactories.Visible.class, InheritedFactories.VisibleChild.class})
    void bridgeProvidesTheBeanWhenItsBaseIsNotScanned(Class<?> child) throws Exception {
        List<String> warnings = new ArrayList<>();
        assertThat(scanInherited(List.of(child), warnings).getBean("create")).isInstanceOf(InheritedFactories.Product.class);
        assertThat(warnings).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void overrideWithItsOwnAnnotationIsStillRefused(boolean baseFirst) {
        List<Class<?>> classes = List.of(InheritedFactories.Overriding.class, InheritedFactories.Base.class);
        var failure = assertThrows(ContainerException.class,
                () -> scanInherited(baseFirst ? classes.reversed() : classes, new ArrayList<>()));
        assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.DUPLICATE_BEAN);
        assertThat(failure.getMessage()).contains("'create'", classes.get(0).getName(), classes.get(1).getName());
    }

    private SimpleContainer scanInherited(List<Class<?>> classes, List<String> warnings) throws Exception {
        InheritedFactories.CALLS.set(0);
        String pkg = InheritedFactories.class.getPackageName();
        SimpleContainer container = containerWith(new PackageJarLoader(getClass().getClassLoader())
                .map(pkg, jarOf("inherited.jar", classes.toArray(Class<?>[]::new))));
        Logger logger = Logger.getLogger(ComponentScanner.class.getName());
        Handler capture = new Handler() {
            @Override public void publish(LogRecord record) { warnings.add(record.getMessage()); }
            @Override public void flush() { /* Messages are captured immediately. */ }
            @Override public void close() { /* No external resources to release. */ }
        };
        logger.addHandler(capture);
        try {
            container.scanComponents(pkg);
        } finally {
            logger.removeHandler(capture);
        }
        return container;
    }
}
