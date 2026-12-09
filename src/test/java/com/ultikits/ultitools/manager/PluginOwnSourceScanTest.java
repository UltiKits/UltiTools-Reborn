package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.withSettings;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import javax.tools.ToolProvider;

import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockMakers;

import com.ultikits.ultitools.ModuleClassLoader;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.api.ExternalPluginAdapter;
import com.ultikits.ultitools.bootstrap.BootstrapResult;
import com.ultikits.ultitools.config.ConfigOwner;
import com.ultikits.ultitools.config.convert.ConverterRegistry;
import com.ultikits.ultitools.context.ComponentScanner;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.exceptions.ConfigurationException;
import com.ultikits.ultitools.utils.ModuleScanDiagnostics;

class PluginOwnSourceScanTest {
    private static final String SHARED = "sourcefixture.shared";
    private static final String FIRST = SHARED + ".First";
    private static final String SECOND = SHARED + ".Second";
    private static final String FOREIGN = "sourcefixture.foreign";

    @TempDir
    Path temp;

    @Test
    void samePackageModulesOnOneLoaderRegisterAndWriteOnlyTheirOwnConfigs() throws Exception {
        Path first = jar("first", true, configModule(FIRST), config("FirstConfig", "first.yml"));
        Path second = jar("second", true, configModule(SECOND), config("SecondConfig", "second.yml"));
        try (var loader = loader(first, second)) {
            assertModuleConfigs(loader, SECOND, "second.yml", "first.yml");
            assertModuleConfigs(loader, FIRST, "first.yml", "second.yml");
        }
    }

    @Test
    void samePackageModulesOnOneLoaderPrepareOnlyTheirOwnConverters() throws Exception {
        Path first = jar("first", true, configModule(FIRST), converter("FirstConverter", "java.net.URI", "create"));
        Path second = jar("second", true, configModule(SECOND), converter("SecondConverter", "java.time.Duration", "parse"));
        try (var loader = loader(first, second)) {
            var configs = new ConfigManager();
            var firstModule = instantiateConfigModule(loader, configs, FIRST, temp.resolve("first-configs"));
            var secondModule = instantiateConfigModule(loader, configs, SECOND, temp.resolve("second-configs"));

            assertSoftly(softly -> {
                softly.assertThat(ConverterRegistry.forModule(firstModule).registeredTypes())
                        .contains(URI.class).doesNotContain(Duration.class);
                softly.assertThat(ConverterRegistry.forModule(secondModule).registeredTypes())
                        .contains(Duration.class).doesNotContain(URI.class);
            });
        }
    }

    @Test
    void moduleDiscoversConfigsInAJarWithoutDirectoryEntries() throws Exception {
        Path first = jar("first", false, configModule(FIRST), config("FirstConfig", "first.yml"));
        Path second = jar("second", false, configModule(SECOND), config("SecondConfig", "second.yml"));
        try (var loader = loader(first, second)) {
            assertThat(loader.getResource(SHARED.replace('.', '/'))).isNull();
            assertModuleConfigs(loader, SECOND, "second.yml", "first.yml");
        }
    }

    @Test
    void moduleDiscoversOnlyItsOwnConfigsFromAClassDirectory() throws Exception {
        Path first = compile("first", configModule(FIRST), config("FirstConfig", "first.yml"));
        Path second = compile("second", configModule(SECOND), config("SecondConfig", "second.yml"));
        try (var loader = loader(first, second)) {
            assertModuleConfigs(loader, SECOND, "second.yml", "first.yml");
        }
    }

    @Test
    void moduleIgnoresAConfigClassShadowedByADifferentJar() throws Exception {
        Path first = jar("first", true, config("ShadowedConfig", "shadowed.yml"));
        Path second = jar("second", true, configModule(SECOND), config("ShadowedConfig", "shadowed.yml"),
                config("SecondConfig", "second.yml"));
        Logger scanner = Logger.getLogger("com.ultikits.ultitools.config.convert.ConfigSourceScan");
        try (var loader = loader(first, second); var logs = new ScanLogs(scanner)) {
            scanner.setLevel(Level.FINE);
            assertThat(loader.loadClass(SHARED + ".ShadowedConfig").getProtectionDomain().getCodeSource().getLocation())
                    .isEqualTo(first.toUri().toURL());
            assertModuleConfigs(loader, SECOND, "second.yml", "shadowed.yml");
            logs.assertOneLog(Level.FINE, SHARED + ".ShadowedConfig", "shadowed", second.toString());
        }
    }

    @Test
    void legacyConnectorRegistersItsOwnConfigsAndRefusesInvalidValues() throws Exception {
        var config = source(SHARED + ".ConnectorConfig", "@ConfigEntity(\"connector.yml\")",
                "extends com.ultikits.ultitools.abstracts.AbstractConfigEntity", """
                @ConfigEntry(path = "interval")
                @com.ultikits.ultitools.annotations.config.Range(min = 1, max = 10)
                public int interval = 5;
                public ConnectorConfig(String path) { super(path); }
                """);
        Path jar = jar("connector", true, configModule(FIRST), config);
        try (var connector = new URLClassLoader(new URL[]{jar.toUri().toURL()}, getClass().getClassLoader());
             var shared = loader()) {
            assertThat(shared.getResource(SHARED.replace('.', '/') + "/ConnectorConfig.class")).isNull();
            var configs = new ConfigManager();
            Path folder = temp.resolve("connector-configs");
            var module = instantiateConfigModule(connector, configs, FIRST, folder, shared);
            assertThat(configs.getAllConfigEntities(module)).containsOnlyKeys("connector.yml");
            assertThat(folder.resolve("connector.yml")).content().contains("interval: 5");
            Path invalid = Files.createDirectory(temp.resolve("invalid-configs"));
            Files.writeString(invalid.resolve("connector.yml"), "interval: 20\n");
            assertThatThrownBy(() -> instantiateConfigModule(connector, configs, FIRST, invalid, shared))
                    .hasRootCauseInstanceOf(ConfigurationException.class);
        }
    }

    @Test
    void moduleStillSkipsAConfigWhoseStaticInitializationFails() throws Exception {
        var broken = source(SHARED + ".BrokenConfig", "@ConfigEntity(\"broken.yml\")",
                "extends com.ultikits.ultitools.abstracts.AbstractConfigEntity", """
                private static final int BROKEN = Integer.parseInt("unavailable");
                public BrokenConfig(String path) { super(path); }
                """);
        Path first = jar("first", true, configModule(FIRST), broken, config("FirstConfig", "first.yml"));
        try (var loader = loader(first); var logs = ScanLogs.atModuleDiagnostics()) {
            assertModuleConfigs(loader, FIRST, "first.yml", "broken.yml");
            logs.assertOneLog(Level.SEVERE, "ULTI-6017", "Module 'First'", SHARED + ".BrokenConfig",
                    "class initialization failed");
        }
    }

    @Test
    void moduleStillSkipsAConverterWhoseStaticInitializationFails() throws Exception {
        var broken = converter("BrokenConverter", "java.time.Duration", "parse",
                "private static final int BROKEN = Integer.parseInt(\"unavailable\");");
        Path first = jar("first", true, configModule(FIRST), broken,
                converter("FirstConverter", "java.net.URI", "create"));
        try (var loader = loader(first); var logs = ScanLogs.atModuleDiagnostics()) {
            var module = instantiateConfigModule(loader, new ConfigManager(), FIRST, temp.resolve("first-configs"));
            assertThat(ConverterRegistry.forModule(module).registeredTypes()).contains(URI.class)
                    .doesNotContain(Duration.class);
            logs.assertOneLog(Level.SEVERE, "ULTI-6017", "Module 'First'", SHARED + ".BrokenConverter",
                    "class initialization failed");
        }
    }

    private void assertModuleConfigs(ModuleClassLoader loader, String main, String own, String foreign) throws Exception {
        var configs = new ConfigManager();
        Path folder = temp.resolve(main + "-configs");
        var unpacked = instantiateConfigModule(loader, configs, main, folder);

        assertSoftly(softly -> {
            softly.assertThat(configs.getAllConfigEntities(unpacked)).containsOnlyKeys(own);
            softly.assertThat(folder.resolve(own)).isRegularFile();
            softly.assertThat(folder.resolve(foreign)).doesNotExist();
        });
    }

    private static UltiToolsPlugin instantiateConfigModule(ModuleClassLoader loader, ConfigManager configs,
            String main, Path folder) throws Exception {
        return instantiateConfigModule(loader, configs, main, folder, loader);
    }

    private static UltiToolsPlugin instantiateConfigModule(ClassLoader loader, ConfigManager configs,
            String main, Path folder, ClassLoader shared) throws Exception {
        var framework = mock(UltiTools.class);
        when(framework.getConfigManager()).thenReturn(configs);
        try (var singleton = mockStatic(UltiTools.class)) {
            singleton.when(UltiTools::getInstance).thenReturn(framework);
            singleton.when(UltiTools::getJavaPluginClassLoader).thenReturn(shared);
            return loader.loadClass(main).asSubclass(UltiToolsPlugin.class)
                    .getConstructor(String.class).newInstance(folder.toString());
        }
    }

    @Test
    void samePackageModulesOnOneLoaderDiscoverOnlyTheirOwnComponents() throws Exception {
        Path first = jar("first", true, module(FIRST, SHARED), service(SHARED + ".FirstService"));
        Path second = jar("second", true, module(SECOND, SHARED), service(SHARED + ".SecondService"));
        try (var loader = loader(first, second);
             var firstContext = container(loader, "First"); var secondContext = container(loader, "Second")) {
            assertThat(loader.getResource(SHARED.replace('.', '/')).toString()).contains("first.jar");
            scanModule(firstContext, loader, FIRST, SHARED);
            scanModule(secondContext, loader, SECOND, SHARED);

            assertThat(firstContext.getBeanNamesForType(loader.loadClass(SHARED + ".FirstService"))).hasSize(1);
            assertThat(firstContext.getBeanNamesForType(loader.loadClass(SHARED + ".SecondService"))).isEmpty();
            assertThat(secondContext.getBeanNamesForType(loader.loadClass(SHARED + ".FirstService"))).isEmpty();
            assertThat(secondContext.getBeanNamesForType(loader.loadClass(SHARED + ".SecondService"))).hasSize(1);
        }
    }

    @Test
    void moduleDiscoversItsComponentsWhenANestedPackageJarComesFirst() throws Exception {
        String nested = SHARED + ".extra";
        Path first = jar("nested", true, module(nested + ".First", nested), service(nested + ".NestedService"));
        Path second = jar("outer", true, module(SECOND, SHARED), service(SHARED + ".OuterService"));
        try (var loader = loader(first, second); var context = container(loader, "Second")) {
            assertThat(loader.getResource(SHARED.replace('.', '/')).toString()).contains("nested.jar");
            scanModule(context, loader, SECOND, SHARED);

            assertThat(context.getBeanNamesForType(loader.loadClass(SHARED + ".OuterService"))).hasSize(1);
            assertThat(context.getBeanNamesForType(loader.loadClass(nested + ".NestedService"))).isEmpty();
        }
    }

    @Test
    void moduleJarWithoutDirectoryEntriesRunsComponentPostConstruct() throws Exception {
        Path jar = jar("no-dirs", false, module(FIRST, SHARED), service(SHARED + ".Lifecycle"));
        try (var loader = loader(jar); var context = container(loader, "First")) {
            assertThat(loader.getResource(SHARED.replace('.', '/'))).isNull();
            scanModule(context, loader, FIRST, SHARED);

            assertStarted(context, loader);
        }
    }

    @Test
    void externalPluginJarWithoutDirectoryEntriesRunsComponentPostConstruct() throws Exception {
        Path jar = jar("no-dirs", false, source(FIRST, "", "extends org.bukkit.plugin.java.JavaPlugin", ""),
                service(SHARED + ".Lifecycle"));
        try (var loader = loader(jar); var context = container(loader, "External")) {
            assertThat(loader.getResource(SHARED.replace('.', '/'))).isNull();
            context.scanExternalComponents(loader.loadClass(FIRST).asSubclass(JavaPlugin.class), SHARED);
            context.refresh();

            assertStarted(context, loader);
        }
    }

    @ParameterizedTest(name = "module owner: {0}")
    @ValueSource(booleans = {true, false})
    void invalidCommandExecutorWarnsOnceAndRemainsABean(boolean module) throws Exception {
        String owner = module ? "ModuleProbe" : "ExternalProbe";
        var misplaced = source(SHARED + ".MisplacedCommand",
                "@com.ultikits.ultitools.annotations.command.CmdExecutor(alias = \"misplaced\")", "", "");
        var nativeCommand = source(SHARED + ".NativeCommand",
                "@com.ultikits.ultitools.annotations.command.CmdExecutor(alias = \"nativecmd\")",
                "implements com.ultikits.ultitools.command.BrigadierCommand", """
                public com.mojang.brigadier.tree.LiteralCommandNode<io.papermc.paper.command.brigadier.CommandSourceStack> node() {
                    return com.mojang.brigadier.builder.LiteralArgumentBuilder
                            .<io.papermc.paper.command.brigadier.CommandSourceStack>literal("nativecmd").build();
                }
                """);
        Path jar = jar("commands", false, annotationProbeMain(module), misplaced, nativeCommand);
        try (var loader = loader(jar); var context = container(loader, owner); var logs = new ScanLogs()) {
            scanAnnotationProbe(context, loader, module, owner);

            assertThat(context.getBean(loader.loadClass(misplaced.name()))).isNotNull();
            assertThat(context.getBean(loader.loadClass(nativeCommand.name()))).isNotNull();
            logs.assertOneLog(Level.WARNING, owner, misplaced.name(), "@CmdExecutor",
                    "will not be registered as a command", "extend BaseCommandExecutor");
        }
    }

    @ParameterizedTest(name = "module owner: {0}")
    @ValueSource(booleans = {true, false})
    void composedCommandExecutorWarnsForTheBeanButNotTheAnnotationType(boolean module) throws Exception {
        String owner = module ? "ModuleProbe" : "ExternalProbe";
        var composed = new Source(SHARED + ".ComposedCommand", """
                package %s;
                import java.lang.annotation.*;
                import com.ultikits.ultitools.annotations.command.CmdExecutor;
                @Retention(RetentionPolicy.RUNTIME)
                @Target(ElementType.TYPE)
                @CmdExecutor(alias = "composed")
                public @interface ComposedCommand {}
                """.formatted(SHARED));
        var misplaced = source(SHARED + ".MisplacedCommand", "@ComposedCommand", "", "");
        Path jar = jar("composed-commands", false, annotationProbeMain(module), misplaced, composed);
        try (var loader = loader(jar); var context = container(loader, owner); var logs = new ScanLogs()) {
            scanAnnotationProbe(context, loader, module, owner);

            assertThat(context.getBean(loader.loadClass(misplaced.name()))).isNotNull();
            logs.assertOneLog(Level.WARNING, owner, misplaced.name(), "@CmdExecutor",
                    "will not be registered as a command");
            assertThat(context.getBeanNamesForType(loader.loadClass(composed.name()))).isEmpty();
            context.refresh();
        }
    }

    @ParameterizedTest(name = "module owner: {0}")
    @ValueSource(booleans = {true, false})
    void warnsAboutAutowiredMethodsAndConstructorsDuringRegistration(boolean module) throws Exception {
        String owner = module ? "ModuleProbe" : "ExternalProbe";
        var methodOnly = source(SHARED + ".MethodOnly", "@Service", "", """
                public boolean invoked;
                @Autowired public void configure() { invoked = true; }
                """);
        var constructorOnly = source(SHARED + ".ConstructorOnly", "@Service", "", """
                public final boolean selectedNoArg;
                public ConstructorOnly() { selectedNoArg = true; }
                @Autowired public ConstructorOnly(java.util.concurrent.atomic.AtomicInteger dependency) { selectedNoArg = false; }
                """);
        var both = source(SHARED + ".Both", "@Service", "", """
                @Autowired public Both() {}
                @Autowired public void configure() {}
                """);
        var fieldOnly = source(SHARED + ".FieldOnly", "@Service", "", """
                @Autowired public java.util.concurrent.atomic.AtomicInteger dependency;
                """);
        var factoryProduct = source(SHARED + ".FactoryProduct", "", "", """
                @Autowired public FactoryProduct() {}
                @Autowired public void configure() {}
                """);
        var mockProduct = source(SHARED + ".MockProduct", "", "", "@Autowired public MockProduct() {}");
        var factory = source(SHARED + ".Factory", "@Configuration", "", """
                @Bean public FactoryProduct product() { return new FactoryProduct(); }
                @Bean public MockProduct mockProduct() {
                    return org.mockito.Mockito.mock(MockProduct.class,
                            org.mockito.Mockito.withSettings().mockMaker(org.mockito.MockMakers.SUBCLASS));
                }
                """);
        Path jar = jar("autowired", false, annotationProbeMain(module), methodOnly, constructorOnly, both, fieldOnly,
                factoryProduct, mockProduct, factory);
        try (var loader = loader(jar); var context = container(loader, owner); var logs = new ScanLogs()) {
            var dependency = new AtomicInteger();
            context.registerSingleton("dependency", dependency);
            scanAnnotationProbe(context, loader, module, owner);
            assertThat(mockingDetails(context.getBean("mockProduct")).isMock()).isTrue();

            String fieldAdvice = "Move @Autowired to a field.";
            String constructorAdvice = fieldAdvice + " For automatic constructor selection, the container uses the"
                    + " no-argument constructor if present, otherwise the constructor with the most parameters."
                    + " For constructor injection, remove @Autowired and keep only the intended parameterized constructor.";
            assertThat(logs.records).filteredOn(record -> record.getLevel() == Level.WARNING)
                    .extracting(LogRecord::getMessage).satisfiesExactlyInAnyOrder(
                            autowiredWarning(owner, "MethodOnly#configure()", fieldAdvice),
                            autowiredWarning(owner, "ConstructorOnly#ConstructorOnly(java.util.concurrent.atomic.AtomicInteger)",
                                    constructorAdvice),
                            autowiredWarning(owner, "Both#Both()", constructorAdvice),
                            autowiredWarning(owner, "Both#configure()", fieldAdvice),
                            autowiredWarning(owner, "FactoryProduct#configure()", fieldAdvice));

            Class<?> methodBean = loader.loadClass(methodOnly.name());
            Class<?> constructorBean = loader.loadClass(constructorOnly.name());
            Class<?> fieldBean = loader.loadClass(fieldOnly.name());
            assertThat(methodBean.getField("invoked").getBoolean(context.getBean(methodBean))).isFalse();
            assertThat(constructorBean.getField("selectedNoArg").getBoolean(context.getBean(constructorBean))).isTrue();
            assertThat(fieldBean.getField("dependency").get(context.getBean(fieldBean))).isSameAs(dependency);
        }
    }

    @Test
    void generatedInProcessReplacementDoesNotTriggerAConstructorWarning() throws Exception {
        var replaced = source(SHARED + ".Replaced", "@Service", "", "@Autowired public Replaced() {}");
        var ordinary = source(SHARED + ".Ordinary", "@Service", "", "@Autowired public Ordinary() {}");
        Path jar = jar("replacement", false, annotationProbeMain(true), replaced, ordinary);
        try (var loader = loader(jar); var context = container(loader, "ModuleProbe"); var logs = new ScanLogs()) {
            var module = loader.loadClass(FIRST).asSubclass(UltiToolsPlugin.class);
            Class<?> replacedType = loader.loadClass(replaced.name());
            Object standIn = mock(replacedType, withSettings().mockMaker(MockMakers.SUBCLASS));
            var testBoot = mock(BootstrapResult.class);
            when(testBoot.testBeanReplacements(module)).thenReturn(Map.of(replacedType, standIn));

            context.scanModuleComponents(module, testBoot, SHARED);
            context.refresh();

            assertThat(context.getBean(replacedType)).isSameAs(standIn);
            logs.assertOneLog(Level.WARNING, "ModuleProbe", ordinary.name() + "#Ordinary()", "@Autowired");
        }
    }

    private static Consumer<String> autowiredWarning(String owner, String member, String advice) {
        return message -> assertThat(message).contains(owner, SHARED + "." + member, "@Autowired",
                "only field injection is supported").endsWith(advice);
    }

    private static Source annotationProbeMain(boolean module) {
        return module ? module(FIRST, SHARED) : source(FIRST, "", "extends org.bukkit.plugin.java.JavaPlugin", "");
    }

    private static void scanAnnotationProbe(TestContainer context, ModuleClassLoader loader, boolean module, String owner)
            throws ClassNotFoundException {
        Class<?> main = loader.loadClass(FIRST);
        if (module) {
            context.scanModuleComponents(main.asSubclass(UltiToolsPlugin.class), null, SHARED, "sourcefixture");
        } else {
            var adapter = mock(ExternalPluginAdapter.class);
            when(adapter.getPluginName()).thenReturn(owner);
            context.bindConditionalConfigOwner(ConfigOwner.forExternal(adapter, null, null));
            context.scanExternalComponents(main.asSubclass(JavaPlugin.class), SHARED);
        }
    }

    @Test
    void configurationComponentScanDoesNotCrossItsDefiningJar() throws Exception {
        Path foreign = jar("foreign", true, service(SHARED + ".ForeignService"));
        var config = source("sourcefixture.config.Config", "@Configuration @ComponentScan(\"" + SHARED + "\")", "", "");
        Path own = jar("own", true, config, service(SHARED + ".OwnService"));
        try (var loader = loader(foreign, own); var context = container(loader, "Configured")) {
            context.processConfigurationClass(loader.loadClass(config.name()));
            context.refresh();

            assertThat(context.getBeanNamesForType(loader.loadClass(SHARED + ".OwnService"))).hasSize(1);
            assertThat(context.getBeanNamesForType(loader.loadClass(SHARED + ".ForeignService"))).isEmpty();
        }
    }

    @Test
    void moduleComponentAndEntityDiscoveryAgreeOnTheDefiningDirectory() throws Exception {
        var ownType = source(SHARED + ".OwnRow", "@Service @Table(\"own\")", "", "");
        var foreignType = source(FOREIGN + ".ForeignRow", "@Service @Table(\"foreign\")", "", "");
        Path own = compile("own", module(FIRST, SHARED, FOREIGN), ownType);
        Path foreign = compile("foreign", foreignType);
        try (var loader = loader(own, foreign); var context = container(loader, "First")) {
            var module = loader.loadClass(FIRST).asSubclass(UltiToolsPlugin.class);
            var owned = loader.loadClass(ownType.name());
            var unowned = loader.loadClass(foreignType.name());
            var entities = new PluginManager().scanPluginEntities("First", module).entities();
            assertThat(entities).containsExactly(owned);

            scanModule(context, loader, FIRST, SHARED, FOREIGN);

            assertThat(context.getBeanNamesForType(owned)).hasSize(1);
            assertThat(context.getBeanNamesForType(unowned)).isEmpty();
        }
    }

    @Test
    void warnsOnceWhenAJarComponentIsShadowed() throws Exception {
        var component = service(SHARED + ".Shadowed");
        assertShadowed(jar("first", true, component), jar("second", true, module(SECOND, SHARED), component), component);
    }

    @Test
    void warnsOnceWhenADirectoryComponentIsShadowed() throws Exception {
        var component = service(SHARED + ".Shadowed");
        assertShadowed(compile("first", component), compile("second", module(SECOND, SHARED), component), component);
    }

    @Test
    void warnsOnceForAMissingModulePackageWithoutFallingBack() throws Exception {
        Path foreign = jar("foreign", true, service(FOREIGN + ".ForeignService"));
        Path own = jar("own", true, module(FIRST, FOREIGN));
        try (var loader = loader(foreign, own); var context = container(loader, "First"); var logs = new ScanLogs()) {
            assertThat(loader.getResource(FOREIGN.replace('.', '/'))).isNotNull();
            scanModule(context, loader, FIRST, FOREIGN);

            logs.assertOneWarning("First", FOREIGN);
            assertThat(context.getBeanNamesForType(loader.loadClass(FOREIGN + ".ForeignService"))).isEmpty();
        }
    }

    private void assertShadowed(Path first, Path second, Source component) throws Exception {
        try (var loader = loader(first, second); var context = container(loader, "Second"); var logs = new ScanLogs()) {
            Class<?> selected = loader.loadClass(component.name());
            assertThat(selected.getProtectionDomain().getCodeSource().getLocation()).isEqualTo(first.toUri().toURL());
            scanModule(context, loader, SECOND, SHARED);

            logs.assertOneWarning("Second", component.name());
            assertThat(context.getBeanNamesForType(selected)).isEmpty();
        }
    }

    private static void assertStarted(SimpleContainer context, ClassLoader loader) throws Exception {
        var type = loader.loadClass(SHARED + ".Lifecycle");
        Object bean = context.getBean(type);
        assertThat(bean).isNotNull();
        assertThat(type.getField("started").getBoolean(bean)).isTrue();
    }

    private static void scanModule(SimpleContainer context, ClassLoader loader, String main, String... packages)
            throws ClassNotFoundException {
        context.scanModuleComponents(loader.loadClass(main).asSubclass(UltiToolsPlugin.class), null, packages);
        context.refresh();
    }

    private static TestContainer container(ClassLoader loader, String name) {
        var context = new TestContainer();
        context.setClassLoader(loader);
        context.setDisplayName(name);
        return context;
    }

    private ModuleClassLoader loader(Path... roots) throws IOException {
        URL[] urls = new URL[roots.length];
        for (int index = 0; index < roots.length; index++) {
            urls[index] = roots[index].toUri().toURL();
        }
        return ModuleClassLoader.create(urls, getClass().getClassLoader());
    }

    private Path jar(String name, boolean includeDirectories, Source... sources) throws IOException {
        Path classes = compile(name, sources);
        Path artifact = temp.resolve(name + ".jar");
        Set<String> directories = new LinkedHashSet<>();
        try (var output = new JarOutputStream(Files.newOutputStream(artifact))) {
            for (Source fixture : sources) {
                String entry = fixture.name().replace('.', '/') + ".class";
                if (includeDirectories) {
                    for (int slash = entry.indexOf('/'); slash >= 0; slash = entry.indexOf('/', slash + 1)) {
                        String directory = entry.substring(0, slash + 1);
                        if (directories.add(directory)) {
                            output.putNextEntry(new JarEntry(directory));
                            output.closeEntry();
                        }
                    }
                }
                output.putNextEntry(new JarEntry(entry));
                Files.copy(classes.resolve(entry), output);
                output.closeEntry();
            }
        }
        return artifact;
    }

    private Path compile(String name, Source... sources) throws IOException {
        Path classes = Files.createDirectory(temp.resolve(name));
        Path sourceRoot = Files.createDirectory(temp.resolve(name + "-src"));
        List<String> args = new ArrayList<>(List.of("-proc:none", "-classpath", System.getProperty("java.class.path"),
                "-d", classes.toString()));
        for (Source fixture : sources) {
            Path file = sourceRoot.resolve(fixture.name().replace('.', '/') + ".java");
            Files.createDirectories(file.getParent());
            Files.writeString(file, fixture.text());
            args.add(file.toString());
        }
        assertThat(ToolProvider.getSystemJavaCompiler().run(null, null, null, args.toArray(String[]::new))).isZero();
        return classes;
    }

    private static Source module(String name, String... packages) {
        return source(name, "@UltiToolsModule(scanBasePackages = {\"" + String.join("\", \"", packages) + "\"})",
                "extends com.ultikits.ultitools.abstracts.UltiToolsPlugin", """
                @Override public boolean registerSelf() { return true; }
                """);
    }

    private static Source configModule(String name) {
        String simple = name.substring(name.lastIndexOf('.') + 1);
        return source(name, "@UltiToolsModule", "extends com.ultikits.ultitools.abstracts.UltiToolsPlugin", """
                public %s(String folder) {
                    super("%s", "1", java.util.List.of(), java.util.List.of(), 0, "%s", folder);
                }
                @Override public boolean registerSelf() { return true; }
                """.formatted(simple, simple, name));
    }

    private static Source config(String simple, String path) {
        return source(SHARED + "." + simple, "@ConfigEntity(\"" + path + "\")",
                "extends com.ultikits.ultitools.abstracts.AbstractConfigEntity", """
                @ConfigEntry(path = "enabled") public boolean enabled = true;
                public %s(String path) { super(path); }
                """.formatted(simple));
    }

    private static Source converter(String simple, String type, String factory) {
        return converter(simple, type, factory, "");
    }

    private static Source converter(String simple, String type, String factory, String members) {
        return new Source(SHARED + "." + simple, """
                package %s;
                import com.ultikits.ultitools.config.convert.*;
                @ConfigConverterFor(%s.class)
                public class %s implements ConfigConverter<%s> {
                    %s
                    public Object toPlain(%s value, ConversionContext context) { return value.toString(); }
                    public %s fromPlain(Object plain, ConversionContext context) { return %s.%s(plain.toString()); }
                }
                """.formatted(SHARED, type, simple, type, members, type, type, type, factory));
    }

    private static Source service(String name) {
        return source(name, "@Service", "", """
                public boolean started;
                @PostConstruct public void start() { started = true; }
                """);
    }

    private static Source source(String name, String annotations, String parent, String body) {
        int separator = name.lastIndexOf('.');
        return new Source(name, """
                package %s;
                import com.ultikits.ultitools.annotations.*;
                %s public class %s %s { %s }
                """.formatted(name.substring(0, separator), annotations, name.substring(separator + 1), parent, body));
    }

    private record Source(String name, String text) {}

    private static final class TestContainer extends SimpleContainer implements AutoCloseable {}

    private static final class ScanLogs extends Handler implements AutoCloseable {
        private final Logger logger;
        private final Level previousLevel;
        private final List<LogRecord> records = new ArrayList<>();

        private ScanLogs() {
            this(Logger.getLogger(ComponentScanner.class.getName()));
        }

        private ScanLogs(Logger logger) {
            this.logger = logger;
            previousLevel = logger.getLevel();
            logger.addHandler(this);
        }

        private static ScanLogs atModuleDiagnostics() {
            return new ScanLogs(Logger.getLogger(ModuleScanDiagnostics.class.getName()));
        }

        private void assertOneWarning(String owner, String name) {
            assertOneLog(Level.WARNING, owner, name);
        }

        private void assertOneLog(Level level, String... fragments) {
            assertThat(records).filteredOn(record -> record.getLevel() == level)
                    .extracting(LogRecord::getMessage).singleElement().asString().contains(fragments);
        }

        @Override public void publish(LogRecord record) { records.add(record); }
        @Override public void flush() {
            // Records are added directly to the in-memory list, so there is nothing to flush.
        }
        @Override public void close() {
            logger.removeHandler(this);
            logger.setLevel(previousLevel);
        }
    }
}
