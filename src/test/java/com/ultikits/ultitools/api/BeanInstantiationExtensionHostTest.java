package com.ultikits.ultitools.api;

import com.ultikits.testfixtures.instantiation.InstantiationFixtures;
import com.ultikits.testfixtures.instantiation.InstantiationFixtures.BrokenProvider;
import com.ultikits.testfixtures.instantiation.InstantiationFixtures.Choice;
import com.ultikits.testfixtures.instantiation.InstantiationFixtures.EmptyFilter;
import com.ultikits.testfixtures.instantiation.InstantiationFixtures.FilteringProvider;
import com.ultikits.testfixtures.instantiation.InstantiationFixtures.FirstChoice;
import com.ultikits.testfixtures.instantiation.InstantiationFixtures.FirstExternal;
import com.ultikits.testfixtures.instantiation.InstantiationFixtures.FirstModule;
import com.ultikits.testfixtures.instantiation.InstantiationFixtures.ForeignFilter;
import com.ultikits.testfixtures.instantiation.InstantiationFixtures.GreedyChoice;
import com.ultikits.testfixtures.instantiation.InstantiationFixtures.InvalidTarget;
import com.ultikits.testfixtures.instantiation.InstantiationFixtures.LifecycleProbe;
import com.ultikits.testfixtures.instantiation.InstantiationFixtures.NullEntryFilter;
import com.ultikits.testfixtures.instantiation.InstantiationFixtures.ParentAliasConfiguration;
import com.ultikits.testfixtures.instantiation.InstantiationFixtures.ParentBean;
import com.ultikits.testfixtures.instantiation.InstantiationFixtures.ProvidedBean;
import com.ultikits.testfixtures.instantiation.InstantiationFixtures.SecondChoice;
import com.ultikits.testfixtures.instantiation.InstantiationFixtures.SecondExternal;
import com.ultikits.testfixtures.instantiation.InstantiationFixtures.SecondModule;
import com.ultikits.testfixtures.instantiation.InstantiationFixtures.UnlinkableProvider;
import com.ultikits.ultitools.ModuleClassLoader;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.context.BeanDefinition;
import com.ultikits.ultitools.context.BeanPostProcessor;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.exceptions.ContainerException;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.manager.CommandManager;
import com.ultikits.ultitools.manager.ConfigManager;
import com.ultikits.ultitools.manager.DependenceManagers;
import com.ultikits.ultitools.manager.ListenerManager;
import com.ultikits.ultitools.manager.PluginManager;
import org.bukkit.Bukkit;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BeanInstantiationExtensionHostTest {
    private static final String SERVICE = "META-INF/services/com.ultikits.ultitools.context.BeanInstantiationExtension";
    private static final String WIRED_TWO_ARG = "two-arg:wired:42";
    private static final Logger LOGGER = Logger.getLogger(BeanInstantiationExtensionHostTest.class.getName());
    private static final ClassLoader FRAMEWORK_LOADER = BeanInstantiationExtensionHostTest.class.getClassLoader();
    private static final ClassLoader JAR_PARENT = new ClassLoader(FRAMEWORK_LOADER) {
        @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (name.startsWith(InstantiationFixtures.class.getName())) {
                throw new ClassNotFoundException(name);
            }
            return super.loadClass(name, resolve);
        }
    };

    private enum Host { MODULE, EXTERNAL }

    private record Registration(SimpleContainer context, Runnable detach) implements AutoCloseable {
        @Override public void close() { detach.run(); }
    }

    @TempDir Path temp;
    private SimpleContainer root;
    private PluginManager manager;
    private MockedStatic<UltiTools> frameworkStatic;
    private MockedStatic<Bukkit> bukkitStatic;

    @BeforeEach
    void setUp() {
        root = new SimpleContainer();
        root.registerType(String.class, "wired");
        root.registerType(Integer.class, 42);
        manager = new PluginManager();
        UltiTools framework = mock(UltiTools.class);
        DependenceManagers dependencies = mock(DependenceManagers.class);
        when(dependencies.getContext()).thenReturn(root);
        when(framework.getDependenceManagers()).thenReturn(dependencies);
        when(framework.getDataFolder()).thenReturn(temp.toFile());
        when(framework.getPluginManager()).thenReturn(manager);
        when(framework.getConfigManager()).thenReturn(mock(ConfigManager.class));
        when(framework.getCommandManager()).thenReturn(mock(CommandManager.class));
        when(framework.getListenerManager()).thenReturn(mock(ListenerManager.class));
        when(framework.getDataStore()).thenReturn(mock(DataStore.class, CALLS_REAL_METHODS));
        frameworkStatic = mockStatic(UltiTools.class);
        frameworkStatic.when(UltiTools::getInstance).thenReturn(framework);
        frameworkStatic.when(UltiTools::getJavaPluginClassLoader).thenReturn(FRAMEWORK_LOADER);
        frameworkStatic.when(UltiTools::getPluginVersion).thenReturn(Integer.MAX_VALUE);
        bukkitStatic = mockStatic(Bukkit.class);
        bukkitStatic.when(Bukkit::getLogger).thenReturn(LOGGER);
    }

    @AfterEach
    void tearDown() {
        try {
            root.close();
        } finally {
            try {
                bukkitStatic.close();
            } finally {
                frameworkStatic.close();
            }
        }
    }

    @ParameterizedTest
    @EnumSource(Host.class)
    void noProviderKeepsBothDefaultConstructorPriorities(Host host) throws Exception {
        try (var loader = loader(host, JAR_PARENT, jar("first", host, false));
             var registered = register(host, loader, "first", false)) {
            assertThat(constructors(registered.context())).containsExactly("no-arg", WIRED_TWO_ARG);
        }
    }

    @ParameterizedTest
    @EnumSource(Host.class)
    void choosesTheMostParametersAfterFilteringOutTheNoArgConstructor(Host host) throws Exception {
        try (var loader = loader(host, JAR_PARENT, jar("first", host, false, FilteringProvider.class));
             var registered = register(host, loader, "first", false)) {
            assertThat(constructors(registered.context())).containsExactly(WIRED_TWO_ARG, WIRED_TWO_ARG);
        }
    }

    @ParameterizedTest
    @EnumSource(Host.class)
    void discoversAProviderDeclaredInTheHostsClassDirectory(Host host) throws Exception {
        URL directory = classDirectory("first", host, false, FilteringProvider.class);
        try (var loader = new URLClassLoader(new URL[]{directory}, JAR_PARENT);
             var registered = register(host, loader, "first", false)) {
            assertThat(constructors(registered.context())).containsExactly(WIRED_TWO_ARG, WIRED_TWO_ARG);
        }
    }

    @ParameterizedTest
    @EnumSource(Host.class)
    void ignoresAVisibleProviderDeclaredOnlyInAnotherClassDirectory(Host host) throws Exception {
        URL plain = classDirectory("second", host, true);
        URL peer = classDirectory("first", host, false, FilteringProvider.class);
        try (var loader = new URLClassLoader(new URL[]{plain, peer}, JAR_PARENT);
             var registered = register(host, loader, "second", true)) {
            assertThat(Collections.list(loader.getResources(SERVICE))).hasSize(1);
            assertThat(constructors(registered.context())).containsExactly("no-arg");
            assertThat(providerConstructions(loader)).isEqualTo(0);
        }
    }

    @ParameterizedTest
    @EnumSource(Host.class)
    void aMatchingExplicitConstructorStillBeatsTheLargerCandidate(Host host) throws Exception {
        try (var loader = loader(host, JAR_PARENT, jar("first", host, false, FilteringProvider.class));
             var registered = register(host, loader, "first", false)) {
            var definition = new BeanDefinition(loader.loadClass(FirstChoice.class.getName()));
            definition.setConstructorArgValues(new Object[]{"explicit"});
            registered.context().registerBeanDefinition("explicit", definition);
            assertThat(selected(registered.context().getBean("explicit"))).isEqualTo("one-arg:explicit");
        }
    }

    @ParameterizedTest
    @EnumSource(Host.class)
    void theFrameworkContainerDoesNotUseHostProviders(Host host) throws Exception {
        try (var loader = loader(host, JAR_PARENT, jar("first", host, false, FilteringProvider.class));
             var registered = register(host, loader, "first", false)) {
            root.registerBeanDefinition("rootChoice", new BeanDefinition(loader.loadClass(FirstChoice.class.getName())));
            assertThat(selected(registered.context().getBean("choice"))).isEqualTo(WIRED_TWO_ARG);
            assertThat(selected(root.getBean("rootChoice"))).isEqualTo("no-arg");
        }
    }

    @ParameterizedTest
    @EnumSource(Host.class)
    void suppliedInstanceIsTheFinalAutowiredBean(Host host) throws Exception {
        try (var loader = loader(host, JAR_PARENT, jar("first", host, false, FilteringProvider.class));
             var registered = register(host, loader, "first", false)) {
            Object bean = registered.context().getBean("provided");
            Class<?> type = loader.loadClass(ProvidedBean.class.getName());
            assertThat(bean).isSameAs(type.getField("INSTANCE").get(null));
            assertThat(type.getMethod("dependency").invoke(bean)).isEqualTo("wired");
        }
    }

    @ParameterizedTest
    @EnumSource(Host.class)
    void previouslyManagedInstanceIsOnlyAliasedAndDestroyedOnce(Host host) throws Exception {
        Object bean;
        Class<?> type;
        try (var loader = loader(host, JAR_PARENT, jar("first", host, false, FilteringProvider.class))) {
            type = loader.loadClass(ProvidedBean.class.getName());
            try (var registered = register(host, loader, "first", false)) {
                var context = registered.context();
                bean = context.getBean("provided");
                context.registerType(String.class, "not the original dependency");
                context.registerBeanDefinition("alias", new BeanDefinition(type));
                Object alias = context.getBean("alias");
                assertThat(type.getMethod("initializations").invoke(bean)).isEqualTo(1);
                assertThat(alias).isSameAs(bean).isSameAs(type.getField("INSTANCE").get(null));
                assertThat(type.getMethod("dependency").invoke(bean)).isEqualTo("wired");
            }
            assertThat(type.getMethod("destructions").invoke(bean)).isEqualTo(1);
        }
    }

    @ParameterizedTest
    @EnumSource(Host.class)
    void beanMethodAliasesParentWithoutTakingOwnership(Host host) throws Exception {
        var fixtures = List.<Class<?>>of(ParentBean.class, ParentAliasConfiguration.class);
        try (var loader = loader(host, JAR_PARENT, jar("first", host, false, fixtures))) {
            Class<?> type = loader.loadClass(ParentBean.class.getName());
            Object parentBean = type.getConstructor().newInstance();
            root.registerSingleton("parentBean", parentBean);
            root.registerType(String.class, "new dependency");
            SimpleContainer child;
            Object localBean;
            try (var registered = register(host, loader, "first", false)) {
                child = registered.context();
                localBean = child.getBean("localBean");
                assertThat(child.getBean("parentAlias")).isSameAs(parentBean);
                assertThat(child.getBean("secondParentAlias")).isSameAs(parentBean);
                assertThat(type.getMethod("initializations").invoke(parentBean)).isEqualTo(1);
                assertThat(type.getMethod("dependency").invoke(parentBean)).isEqualTo("wired");
                assertThat(type.getMethod("initializations").invoke(localBean)).isEqualTo(1);
                assertThat(type.getMethod("dependency").invoke(localBean)).isEqualTo("new dependency");
                assertThat(child.getSingletonValues()).contains(localBean).doesNotContain(parentBean);
            }
            assertThat(child.containsBean("parentAlias")).isFalse();
            assertThat(child.containsBean("secondParentAlias")).isFalse();
            assertThat(root.getBean("parentBean")).isSameAs(parentBean);
            assertThat(type.getMethod("destructions").invoke(parentBean)).isEqualTo(0);
            assertThat(type.getMethod("destructions").invoke(localBean)).isEqualTo(1);
            root.close();
            assertThat(type.getMethod("destructions").invoke(parentBean)).isEqualTo(1);
        }
    }

    @ParameterizedTest
    @EnumSource(Host.class)
    void suppliedParentInstanceIsOnlyAliased(Host host) throws Exception {
        try (var loader = loader(host, JAR_PARENT, jar("first", host, false, FilteringProvider.class))) {
            Class<?> type = loader.loadClass(ProvidedBean.class.getName());
            Object bean = type.getField("INSTANCE").get(null);
            root.registerSingleton("parentProvided", bean);
            root.registerType(String.class, "new dependency");
            try (var registered = register(host, loader, "first", false)) {
                assertThat(registered.context().getBean("provided")).isSameAs(bean);
                assertThat(type.getMethod("initializations").invoke(bean)).isEqualTo(1);
                assertThat(type.getMethod("dependency").invoke(bean)).isEqualTo("wired");
            }
            assertThat(type.getMethod("destructions").invoke(bean)).isEqualTo(0);
            root.close();
            assertThat(type.getMethod("destructions").invoke(bean)).isEqualTo(1);
        }
    }

    @ParameterizedTest
    @EnumSource(Host.class)
    void suppliedOriginalIsAliasedToThePublishedParentReplacement(Host host) throws Exception {
        try (var loader = loader(host, JAR_PARENT, jar("first", host, false, FilteringProvider.class))) {
            Class<?> type = loader.loadClass(ProvidedBean.class.getName());
            Object original = type.getField("INSTANCE").get(null);
            Object replacement = type.getConstructor().newInstance();
            root.addBeanPostProcessor(new BeanPostProcessor() {
                @Override public Object postProcessBeforeInitialization(Object bean, String name) { return replacement; }
            });
            root.registerSingleton("parentProvided", original);
            try (var registered = register(host, loader, "first", false)) {
                assertThat(registered.context().getBean("provided")).isSameAs(replacement);
                registered.context().registerSingleton("rawAlias", original);
                assertThat(registered.context().getBean("rawAlias")).isSameAs(replacement);
                assertThat(type.getMethod("initializations").invoke(replacement)).isEqualTo(1);
                assertThat(type.getMethod("initializations").invoke(original)).isEqualTo(0);
            }
            assertThat(type.getMethod("destructions").invoke(replacement)).isEqualTo(0);
            assertThat(type.getMethod("destructions").invoke(original)).isEqualTo(0);
            root.close();
            assertThat(type.getMethod("destructions").invoke(replacement)).isEqualTo(1);
        }
    }

    @ParameterizedTest
    @EnumSource(Host.class)
    void aVisibleProviderDescriptorDoesNotAffectAHostThatDoesNotShipOne(Host host) throws Exception {
        URL firstJar = jar("first", host, false, FilteringProvider.class);
        URL secondJar = jar("second", host, true);
        URL[] firstSources = host == Host.MODULE ? new URL[]{firstJar, secondJar} : new URL[]{firstJar};
        try (var first = loader(host, JAR_PARENT, firstSources);
             var second = new URLClassLoader(new URL[]{secondJar}, withVisibleProvider(first));
             var enabled = register(host, first, "first", false)) {
            ClassLoader plainLoader = host == Host.MODULE ? first : second;
            assertThat(Collections.list(plainLoader.getResources(SERVICE))).hasSize(1);
            assertThat(plainLoader.loadClass(FilteringProvider.class.getName()))
                    .isSameAs(first.loadClass(FilteringProvider.class.getName()));
            assertThat(constructors(enabled.context())).containsExactly(WIRED_TWO_ARG, WIRED_TWO_ARG);
            try (var plain = register(host, plainLoader, "second", true)) {
                assertThat(constructors(plain.context())).containsExactly("no-arg");
                assertThat(providerConstructions(first)).isEqualTo(1);
            }
        }
    }

    @Test
    void bothDeclaringModulesUseTheFirstResolvedProviderClass() throws Exception {
        URL firstJar = jar("first", Host.MODULE, false, FilteringProvider.class);
        URL secondJar = jar("second", Host.MODULE, true, FilteringProvider.class);
        try (var shared = loader(Host.MODULE, JAR_PARENT, firstJar, secondJar);
             var second = register(Host.MODULE, shared, "second", true);
             var first = register(Host.MODULE, shared, "first", false)) {
            assertThat(Collections.list(shared.getResources(SERVICE))).hasSize(2);
            assertThat(constructors(first.context())).containsExactly(WIRED_TWO_ARG, WIRED_TWO_ARG);
            assertThat(constructors(second.context())).containsExactly(WIRED_TWO_ARG);
            assertThat(providerConstructions(shared)).isEqualTo(2);
            assertThat(shared.loadClass(FilteringProvider.class.getName()).getProtectionDomain()
                    .getCodeSource().getLocation()).isEqualTo(firstJar);
        }
    }

    @ParameterizedTest
    @EnumSource(Host.class)
    void brokenProvidersDoNotStopHostRegistrationOrOtherProviders(Host host) throws Exception {
        Handler capture = mock(Handler.class);
        LOGGER.addHandler(capture);
        try (var loader = loader(host, JAR_PARENT,
                     jar("first", host, false, BrokenProvider.class, UnlinkableProvider.class, FilteringProvider.class));
             var registered = register(host, loader, "first", false)) {
            var records = ArgumentCaptor.forClass(LogRecord.class);
            verify(capture, atLeastOnce()).publish(records.capture());
            var warnings = records.getAllValues().stream()
                    .filter(record -> Level.WARNING.equals(record.getLevel()))
                    .map(LogRecord::getMessage)
                    .toList();
            assertThat(warnings).anySatisfy(message -> assertThat(message).contains("first", BrokenProvider.class.getName()));
            assertThat(warnings).anySatisfy(message -> assertThat(message).contains("first", UnlinkableProvider.class.getName()));
            assertThat(constructors(registered.context())).containsExactly(WIRED_TWO_ARG, WIRED_TWO_ARG);
        } finally {
            LOGGER.removeHandler(capture);
        }
    }

    @ParameterizedTest
    @MethodSource("invalidFilters")
    void rejectsInvalidConstructorFilters(Host host, Class<?> provider, String reason) throws Exception {
        try (var loader = loader(host, JAR_PARENT, jar("first", host, false, provider));
             var registered = register(host, loader, "first", false)) {
            var context = registered.context();
            context.registerBeanDefinition("invalid", new BeanDefinition(loader.loadClass(InvalidTarget.class.getName())));
            assertThatThrownBy(() -> context.getBean("invalid"))
                    .isInstanceOf(ContainerException.class)
                    .hasMessageContainingAll(provider.getName(), InvalidTarget.class.getName(), reason);
        }
    }

    private static Stream<Arguments> invalidFilters() {
        return Stream.of(Host.values()).flatMap(host -> Stream.of(
                Arguments.of(host, EmptyFilter.class, "empty"),
                Arguments.of(host, ForeignFilter.class, "subset"),
                Arguments.of(host, NullEntryFilter.class, "subset")));
    }

    private static List<Object> constructors(SimpleContainer context) throws Exception {
        Object choice = context.getBean("choice");
        List<Object> selected = new ArrayList<>();
        selected.add(selected(choice));
        Object greedy = context.getBean("greedy");
        if (greedy != null) {
            selected.add(selected(greedy));
        }
        return selected;
    }

    private static Object selected(Object bean) throws Exception {
        return bean.getClass().getMethod("selected").invoke(bean);
    }

    private static Object providerConstructions(ClassLoader loader) throws Exception {
        return loader.loadClass(FilteringProvider.class.getName()).getMethod("constructions").invoke(null);
    }

    private Registration register(Host host, ClassLoader loader, String name, boolean second) throws Exception {
        Class<?> type = loader.loadClass(mainType(host, second).getName());
        assertThat(type.getClassLoader()).isSameAs(loader);
        if (host == Host.MODULE) {
            assertThat(manager.register(type.asSubclass(UltiToolsPlugin.class))).isTrue();
            UltiToolsPlugin module = manager.getPluginList().stream().filter(type::isInstance).findFirst().orElseThrow();
            return new Registration(module.getContext(), () -> manager.unregister(module));
        }
        JavaPlugin plugin = mock(type.asSubclass(JavaPlugin.class));
        when(plugin.getName()).thenReturn(name);
        when(plugin.getDescription()).thenReturn(new PluginDescriptionFile(name, "1.0.0", type.getName()));
        when(plugin.getDataFolder()).thenReturn(temp.resolve(name).toFile());
        UltiToolsAPI.connect(plugin);
        return new Registration(UltiToolsAPI.getAdapter(plugin).getContext(), () -> UltiToolsAPI.disconnect(plugin));
    }

    private URL jar(String name, Host host, boolean second, Class<?>... providers) throws IOException {
        return jar(name, host, second, List.of(), providers);
    }

    private URL jar(String name, Host host, boolean second, List<Class<?>> extraFixtures, Class<?>... providers)
            throws IOException {
        Path archive = temp.resolve(name + ".jar");
        Class<?> main = mainType(host, second);
        try (var output = new JarOutputStream(Files.newOutputStream(archive))) {
            for (Class<?> fixture : List.of(InstantiationFixtures.class, main, Choice.class,
                    second ? SecondChoice.class : FirstChoice.class, LifecycleProbe.class, ProvidedBean.class,
                    InvalidTarget.class)) {
                copyClass(output, fixture);
            }
            for (Class<?> fixture : extraFixtures) {
                copyClass(output, fixture);
            }
            if (!second) {
                copyClass(output, GreedyChoice.class);
            }
            if (providers.length > 0) {
                List<String> names = new ArrayList<>();
                for (Class<?> provider : providers) {
                    copyClass(output, provider);
                    names.add(provider.getName());
                }
                addText(output, SERVICE, String.join("\n", names) + "\n");
            }
            addText(output, "plugin.yml", "name: " + name + "\nmain: " + main.getName()
                    + "\nversion: 1.0.0\napi-version: " + (host == Host.MODULE ? "700" : "'26.3'") + "\n");
        }
        return archive.toUri().toURL();
    }

    private URL classDirectory(String name, Host host, boolean second, Class<?>... providers)
            throws IOException, URISyntaxException {
        Path directory = temp.resolve(name + "-classes");
        try (var archive = FileSystems.newFileSystem(Path.of(jar(name, host, second, providers).toURI()))) {
            Path sourceRoot = archive.getPath("/");
            try (var entries = Files.walk(sourceRoot)) {
                for (Path entry : entries.filter(Files::isRegularFile).toList()) {
                    Path target = directory.resolve(sourceRoot.relativize(entry).toString());
                    Files.createDirectories(target.getParent());
                    Files.copy(entry, target);
                }
            }
        }
        return directory.toUri().toURL();
    }

    private static URLClassLoader loader(Host host, ClassLoader parent, URL... archives) {
        return host == Host.MODULE ? ModuleClassLoader.create(archives, parent) : new URLClassLoader(archives, parent);
    }

    private static ClassLoader withVisibleProvider(ClassLoader peer) {
        return new ClassLoader(JAR_PARENT) {
            @Override public Enumeration<URL> getResources(String name) throws IOException {
                return SERVICE.equals(name) ? peer.getResources(name) : super.getResources(name);
            }

            @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                return FilteringProvider.class.getName().equals(name) ? peer.loadClass(name) : super.loadClass(name, resolve);
            }
        };
    }

    private static Class<?> mainType(Host host, boolean second) {
        return host == Host.MODULE ? (second ? SecondModule.class : FirstModule.class)
                : (second ? SecondExternal.class : FirstExternal.class);
    }

    private static void copyClass(JarOutputStream output, Class<?> type) throws IOException {
        String entry = type.getName().replace('.', '/') + ".class";
        output.putNextEntry(new JarEntry(entry));
        try (var bytes = FRAMEWORK_LOADER.getResourceAsStream(entry)) {
            bytes.transferTo(output);
        }
        output.closeEntry();
    }

    private static void addText(JarOutputStream output, String entry, String text) throws IOException {
        output.putNextEntry(new JarEntry(entry));
        output.write(text.getBytes(StandardCharsets.UTF_8));
        output.closeEntry();
    }
}
