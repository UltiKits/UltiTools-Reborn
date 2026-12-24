package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import javax.tools.ToolProvider;

import net.bytebuddy.jar.asm.Attribute;
import net.bytebuddy.jar.asm.ByteVector;
import net.bytebuddy.jar.asm.ClassReader;
import net.bytebuddy.jar.asm.ClassWriter;
import org.bukkit.Bukkit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.config.convert.ConverterRegistry;
import com.ultikits.ultitools.context.ComponentScanner;
import com.ultikits.ultitools.context.PluginCodeSource;
import com.ultikits.ultitools.context.PluginConditions;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.ModuleScanDiagnostics;

/**
 * {@code @ConditionalOnPlugin} on classes compiled against a plugin API that the server does not have.
 * The fixtures are written as a third party writes them and are loaded from their own JAR or directory.
 */
class ConditionalOnPluginScanTest {
    private static final String PLUGIN = "DemoEconomy";
    private static final String ROOT = "conditionfixture";
    private static final String HOOK = ROOT + ".EconomyHook";
    private static final String CONDITION = "@ConditionalOnPlugin(\"" + PLUGIN + "\")";

    /** How the scan reaches the fixture. Each value is a separate class-loading path of the framework. */
    enum Route { MODULE_JAR, MODULE_DIRECTORY, EXTERNAL_JAR, CLASS_LOADER_JAR, CLASS_LOADER_DIRECTORY }

    @TempDir
    Path temp;

    private final Logs logs = new Logs();

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        logs.attach();
    }

    @AfterEach
    void tearDown() {
        logs.detach();
        MockBukkitHelper.safeUnmock();
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    void aConditionalClassIsNotLoadedWithoutItsPlugin(Route route) throws Exception {
        try (var fixture = fixture(route, false, economyHook(), shop())) {
            fixture.scan();

            assertThat(fixture.loader.loaded(ROOT + ".Shop")).isTrue();
            assertThat(fixture.loader.loaded(HOOK)).isFalse();
            assertThat(fixture.loader.loaded(HOOK + "$1")).as("its anonymous class").isFalse();
            assertThat(fixture.loader.loaded(HOOK + "$Helper")).as("its member class").isFalse();
            assertThat(fixture.context.getBeanDefinitionNames()).contains("shop").doesNotContain("economyHook");
            assertThat(logs.atOrAbove(Level.WARNING)).isEmpty();
            assertThat(logs.atOrAbove(Level.INFO)).singleElement().asString()
                    .isEqualTo("Module 'Shop': skipped classes whose @ConditionalOnPlugin plugins are not installed: "
                            + HOOK + " (" + PLUGIN + ").");

            fixture.context.refresh();
            Object shop = fixture.context.getBean("shop");
            assertThat(shop.getClass().getField("economy").get(shop)).isNull();
        }
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    void aConditionalClassIsAComponentWithItsPlugin(Route route) throws Exception {
        MockBukkit.createMockPlugin(PLUGIN);
        try (var fixture = fixture(route, true, economyHook(), shop())) {
            fixture.scan();
            fixture.context.refresh();

            Object shop = fixture.context.getBean("shop");
            assertThat(shop.getClass().getField("economy").get(shop))
                    .isNotNull().isSameAs(fixture.context.getBean("economyHook"));
            assertThat(logs.atOrAbove(Level.INFO)).isEmpty();
        }
    }

    @Test
    void anInstalledPluginThatIsNotEnabledSatisfiesTheCondition() throws Exception {
        var plugin = MockBukkit.createMockPlugin(PLUGIN);
        Bukkit.getPluginManager().disablePlugin(plugin);
        assertThat(plugin.isEnabled()).isFalse();
        try (var fixture = fixture(Route.MODULE_JAR, true, economyHook())) {
            fixture.scan();

            assertThat(fixture.context.getBeanDefinitionNames()).contains("economyHook");
        }
    }

    @Test
    void everyNamedPluginIsRequired() throws Exception {
        MockBukkit.createMockPlugin(PLUGIN);
        var both = source("Both", "@Service @ConditionalOnPlugin({\"" + PLUGIN + "\", \"DemoRegions\"})", "", "");
        try (var fixture = fixture(Route.MODULE_JAR, true, both)) {
            fixture.scan();

            assertThat(fixture.loader.loaded(ROOT + ".Both")).isFalse();
            assertThat(logs.atOrAbove(Level.INFO)).singleElement().asString()
                    .endsWith(ROOT + ".Both (DemoRegions).");
        }
    }

    @Test
    void subclassesAndNestedClassesNeedThePluginsOfTheirParentsToo() throws Exception {
        MockBukkit.createMockPlugin("DemoRegions");
        var child = source("Child", "@Service @ConditionalOnPlugin(\"DemoRegions\")", "extends EconomyHook", "");
        var inherited = source("Inherited", "", "extends EconomyHook", "");
        var outer = source("Outer", CONDITION, "", "@Service public static class Inner {}");
        try (var fixture = fixture(Route.MODULE_JAR, false, economyHook(), child, inherited, outer)) {
            fixture.scan();

            assertThat(fixture.context.getBeanDefinitionNames()).isEmpty();
            assertThat(logs.atOrAbove(Level.WARNING)).isEmpty();
            assertThat(logs.atOrAbove(Level.INFO)).singleElement().asString()
                    .contains(ROOT + ".Child (" + PLUGIN + ")", ROOT + ".Inherited (" + PLUGIN + ")",
                            ROOT + ".Outer (" + PLUGIN + ")")
                    .doesNotContain("Inner", "$");
        }
    }

    @Test
    void aClassWithoutTheConditionIsStillReportedWhenItCannotLoad() throws Exception {
        var unguarded = source("Unguarded", "@Service", "extends demoeconomy.api.Provider", "");
        try (var fixture = fixture(Route.MODULE_JAR, false, unguarded)) {
            fixture.scan();

            assertThat(logs.atOrAbove(Level.WARNING)).anyMatch(line -> line.contains(ROOT + ".Unguarded"));
        }
    }

    @Test
    void anUnreadableClassFileIsStillReportedByLoadingIt() throws Exception {
        try (var fixture = fixture(Route.MODULE_DIRECTORY, false, shop())) {
            Files.writeString(fixture.location.resolve(ROOT + "/Broken.class"), "not a class file");
            fixture.scan();

            assertThat(fixture.context.getBeanDefinitionNames()).contains("shop");
            assertThat(logs.atOrAbove(Level.WARNING)).anyMatch(line -> line.contains(ROOT + ".Broken"));
        }
    }

    /** The JVM ignores these names at class level, so the class loads; the class file API throws ClassCastException. */
    @ParameterizedTest
    @ValueSource(strings = {"Code", "StackMapTable"})
    void aLoadableClassWithAMisplacedAttributeRemainsAComponent(String attribute) throws Exception {
        try (var fixture = fixture(Route.MODULE_DIRECTORY, false, shop())) {
            Path shop = fixture.location.resolve(ROOT + "/Shop.class");
            var writer = new ClassWriter(0);
            new ClassReader(Files.readAllBytes(shop)).accept(writer, 0);
            writer.visitAttribute(new Attribute(attribute) {
                @Override
                protected ByteVector write(ClassWriter target, byte[] code, int length, int maxStack, int maxLocals) {
                    return new ByteVector().putByteArray(new byte[12], 0, 12);
                }
            });
            Files.write(shop, writer.toByteArray());

            fixture.scan();

            assertThat(fixture.context.getBeanDefinitionNames()).contains("shop");
            assertThat(logs.atOrAbove(Level.WARNING)).isEmpty();
        }
    }

    /** A signed JAR with a changed entry throws SecurityException while the entry is read. */
    @Test
    void aClassWhoseBytesAreRefusedIsLeftToTheScan() {
        var loader = new ClassLoader(null) {
            @Override
            public InputStream getResourceAsStream(String name) {
                return new InputStream() {
                    @Override
                    public int read() {
                        throw new SecurityException("digest error for " + name);
                    }
                };
            }
        };

        assertThat(new PluginConditions(loader).missingPlugins(ROOT + ".Changed")).isEmpty();
    }

    @Test
    void configurationScansSkipConditionalClassesWithoutLoadingThem() throws Exception {
        try (var fixture = fixture(Route.MODULE_JAR, false, economyHook(), config("PlainConfig", "", "plain.yml"),
                config("EconomyConfig", CONDITION, "economy.yml"), converter())) {
            var configs = new ConfigManager();
            var module = fixture.instantiateModule(configs, temp.resolve("configs"));

            assertThat(configs.getAllConfigEntities(module)).containsOnlyKeys("plain.yml");
            assertThat(temp.resolve("configs/economy.yml")).doesNotExist();
            assertThat(ConverterRegistry.forModule(module).registeredTypes()).doesNotContain(java.net.URI.class);
            assertThat(fixture.loader.loaded(HOOK)).isFalse();
            assertThat(fixture.loader.loaded(ROOT + ".EconomyConfig")).isFalse();
            assertThat(fixture.loader.loaded(ROOT + ".UriConverter")).isFalse();
            assertThat(logs.atOrAbove(Level.WARNING)).isEmpty();
        }
    }

    @Test
    void configurationScansUseConditionalClassesWithTheirPlugin() throws Exception {
        MockBukkit.createMockPlugin(PLUGIN);
        try (var fixture = fixture(Route.MODULE_JAR, true, config("EconomyConfig", CONDITION, "economy.yml"),
                converter())) {
            var configs = new ConfigManager();
            var module = fixture.instantiateModule(configs, temp.resolve("configs"));

            assertThat(configs.getAllConfigEntities(module)).containsOnlyKeys("economy.yml");
            assertThat(ConverterRegistry.forModule(module).registeredTypes()).contains(java.net.URI.class);
        }
    }

    @Test
    void entityScansSkipConditionalEntitiesWithoutLoadingThem() throws Exception {
        var plain = source("PlainRow", "@Table(\"plain\")", "", "");
        var account = source("AccountRow", "@Table(\"account\") " + CONDITION, "extends demoeconomy.api.Provider", "");
        try (var fixture = fixture(Route.MODULE_JAR, false, plain, account)) {
            var source = PluginCodeSource.fromPath(fixture.location);

            var entities = PluginManager.moduleEntityDiscovery().scanEntitiesInJar(source, fixture.loader);

            assertThat(entities).extracting(Class::getName).containsExactly(ROOT + ".PlainRow");
            assertThat(fixture.loader.loaded(ROOT + ".AccountRow")).isFalse();
            assertThat(logs.atOrAbove(Level.WARNING)).isEmpty();
        }
    }

    private static Source economyHook() {
        return source("EconomyHook", "@Service " + CONDITION, "extends demoeconomy.api.Provider implements Economy", """
                private demoeconomy.api.Provider delegate = new demoeconomy.api.Provider() {};
                public demoeconomy.api.Provider delegate(demoeconomy.api.Provider other) { return delegate; }
                static class Helper extends demoeconomy.api.Provider {}
                """);
    }

    private static Source shop() {
        return source("Shop", "@Service", "", "@Autowired(required = false) public Economy economy;");
    }

    private static Source config(String name, String condition, String path) {
        return source(name, "@ConfigEntity(\"" + path + "\") " + condition,
                "extends com.ultikits.ultitools.abstracts.AbstractConfigEntity", """
                @ConfigEntry(path = "enabled") public boolean enabled = true;
                public %s(String path) { super(path); }
                """.formatted(name));
    }

    private static Source converter() {
        return source("UriConverter", "@com.ultikits.ultitools.config.convert.ConfigConverterFor(java.net.URI.class) "
                + CONDITION, "implements com.ultikits.ultitools.config.convert.ConfigConverter<java.net.URI>", """
                public Object toPlain(java.net.URI value,
                        com.ultikits.ultitools.config.convert.ConversionContext context) { return value.toString(); }
                public java.net.URI fromPlain(Object plain,
                        com.ultikits.ultitools.config.convert.ConversionContext context) {
                    return java.net.URI.create(plain.toString());
                }
                """);
    }

    private static Source source(String name, String annotations, String parents, String body) {
        return new Source(ROOT + "." + name, """
                package %s;
                import com.ultikits.ultitools.annotations.*;
                %s public class %s %s { %s }
                """.formatted(ROOT, annotations, name, parents, body));
    }

    private Fixture fixture(Route route, boolean pluginApiPresent, Source... components) throws Exception {
        Path api = compile(temp.resolve("api"), null, new Source("demoeconomy.api.Provider",
                "package demoeconomy.api; public abstract class Provider {}"));
        List<Source> sources = new ArrayList<>(List.of(components));
        sources.add(new Source(ROOT + ".Economy", "package " + ROOT + "; public interface Economy {}"));
        sources.add(route == Route.EXTERNAL_JAR
                ? source("Main", "", "extends org.bukkit.plugin.java.JavaPlugin", "")
                : source("Main", "@UltiToolsModule", "extends com.ultikits.ultitools.abstracts.UltiToolsPlugin", """
                        public Main(String folder) {
                            super("Shop", "1", java.util.List.of(), java.util.List.of(), 0, "conditionfixture.Main", folder);
                        }
                        @Override public boolean registerSelf() { return true; }
                        """));
        Path classes = compile(temp.resolve("classes"), api, sources.toArray(Source[]::new));
        boolean directory = route == Route.MODULE_DIRECTORY || route == Route.CLASS_LOADER_DIRECTORY;
        Path location = directory ? classes : jar(classes);
        List<URL> urls = new ArrayList<>(List.of(location.toUri().toURL()));
        if (pluginApiPresent) {
            urls.add(api.toUri().toURL());
        }
        return new Fixture(route, location, new RecordingLoader(urls.toArray(URL[]::new), getClass().getClassLoader()));
    }

    private Path jar(Path classes) throws IOException {
        Path jar = temp.resolve("fixture.jar");
        try (var output = new JarOutputStream(Files.newOutputStream(jar)); var files = Files.walk(classes)) {
            for (Path file : files.filter(path -> !path.equals(classes)).toList()) {
                String name = classes.relativize(file).toString().replace('\\', '/');
                output.putNextEntry(new JarEntry(Files.isDirectory(file) ? name + "/" : name));
                if (Files.isRegularFile(file)) {
                    Files.copy(file, output);
                }
                output.closeEntry();
            }
        }
        return jar;
    }

    private Path compile(Path output, Path library, Source... sources) throws IOException {
        Files.createDirectories(output);
        String classPath = System.getProperty("java.class.path")
                + (library == null ? "" : java.io.File.pathSeparator + library);
        List<String> arguments = new ArrayList<>(List.of("-proc:none", "-d", output.toString(), "-cp", classPath));
        for (Source source : sources) {
            Path file = temp.resolve("src").resolve(source.name().replace('.', '/') + ".java");
            Files.createDirectories(file.getParent());
            Files.writeString(file, source.text());
            arguments.add(file.toString());
        }
        assertThat(ToolProvider.getSystemJavaCompiler().run(null, null, null, arguments.toArray(String[]::new)))
                .as("fixture compilation").isZero();
        return output;
    }

    private record Source(String name, String text) { }

    private static final class RecordingLoader extends URLClassLoader {
        private RecordingLoader(URL[] urls, ClassLoader parent) {
            super(urls, parent);
        }

        private boolean loaded(String name) {
            return findLoadedClass(name) != null;
        }
    }

    private static final class Fixture implements AutoCloseable {
        private final Route route;
        private final Path location;
        private final RecordingLoader loader;
        private final SimpleContainer context = new SimpleContainer();

        private Fixture(Route route, Path location, RecordingLoader loader) {
            this.route = route;
            this.location = location;
            this.loader = loader;
            context.setClassLoader(loader);
            context.setDisplayName("Shop");
        }

        private void scan() throws ClassNotFoundException {
            switch (route) {
                case MODULE_JAR, MODULE_DIRECTORY -> context.scanModuleComponents(
                        loader.loadClass(ROOT + ".Main").asSubclass(UltiToolsPlugin.class), null, ROOT);
                case EXTERNAL_JAR -> context.scanExternalComponents(loader.loadClass(ROOT + ".Main"), ROOT);
                case CLASS_LOADER_JAR, CLASS_LOADER_DIRECTORY -> context.scanComponents(ROOT);
                default -> throw new IllegalArgumentException("Unknown route " + route);
            }
        }

        private UltiToolsPlugin instantiateModule(ConfigManager configs, Path folder) throws Exception {
            var framework = mock(UltiTools.class);
            when(framework.getConfigManager()).thenReturn(configs);
            try (var singleton = mockStatic(UltiTools.class)) {
                singleton.when(UltiTools::getInstance).thenReturn(framework);
                singleton.when(UltiTools::getJavaPluginClassLoader).thenReturn(loader);
                return loader.loadClass(ROOT + ".Main").asSubclass(UltiToolsPlugin.class)
                        .getConstructor(String.class).newInstance(folder.toString());
            }
        }

        @Override
        public void close() throws IOException {
            context.close();
            loader.close();
        }
    }

    /** Captures the scan loggers, including the summary logger, which does not use its parent handlers. */
    private static final class Logs extends Handler {
        private final List<LogRecord> records = new ArrayList<>();
        private final Map<Logger, Level> levels = new LinkedHashMap<>();

        private void attach() {
            for (String name : List.of(ComponentScanner.class.getName(), ModuleScanDiagnostics.class.getName(),
                    "com.ultikits.ultitools.config.convert.ConfigSourceScan", Bukkit.getLogger().getName())) {
                Logger logger = Logger.getLogger(name);
                levels.put(logger, logger.getLevel());
                logger.addHandler(this);
            }
            Logger bukkit = Bukkit.getLogger();
            if (levels.putIfAbsent(bukkit, bukkit.getLevel()) == null && !List.of(bukkit.getHandlers()).contains(this)) {
                bukkit.addHandler(this);
            }
        }

        private void detach() {
            levels.keySet().forEach(logger -> logger.removeHandler(this));
        }

        private List<String> atOrAbove(Level level) {
            return records.stream().filter(record -> record.getLevel().intValue() >= level.intValue())
                    .map(LogRecord::getMessage).toList();
        }

        @Override public void publish(LogRecord record) { records.add(record); }

        @Override public void flush() {
            // Records go straight to the list.
        }

        @Override public void close() {
            // The handler owns no resource.
        }
    }
}
