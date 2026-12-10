package com.ultikits.ultitools.bootstrap;

import static com.ultikits.testfixtures.AssemblyFixtureSupport.EVENTS;
import static com.ultikits.ultitools.context.ConditionalRegistrationAssertions.verifyDiscovery;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.testfixtures.AssemblyFixtureSupport.CacheProbe;
import com.ultikits.testfixtures.AssemblyFixtureSupport.Greeting;
import com.ultikits.testfixtures.AssemblyFixtureSupport.GreetingEvent;
import com.ultikits.testfixtures.AssemblyFixtureSupport.Phrase;
import com.ultikits.testfixtures.AssemblyFixtureSupport.TextProvider;
import com.ultikits.testfixtures.testassembly.AssemblyComponents;
import com.ultikits.testfixtures.testassembly.AssemblyComponents.ConcreteGreetingConsumer;
import com.ultikits.testfixtures.testassembly.AssemblyComponents.DefaultGreeting;
import com.ultikits.testfixtures.testassembly.AssemblyComponents.DisabledGreeting;
import com.ultikits.testfixtures.testassembly.AssemblyComponents.StandInGreeting;
import com.ultikits.testfixtures.testassembly.AssemblyModule;
import com.ultikits.testfixtures.testassembly.AssemblySibling;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.context.ConditionalRegistrationEvaluator;
import com.ultikits.ultitools.context.InvalidTestBeanReplacement;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.manager.PluginManager;
import com.ultikits.ultitools.text.internal.TextEngine;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.ModuleContentLedgers;
import com.ultikits.ultitools.utils.PanelReceiverStateExtension;
import com.ultikits.ultitools.utils.PluginYmlReader;
import com.ultikits.ultitools.utils.ServerRoot;

@ExtendWith({MockBukkitHelper.ServerStateExtension.class, PanelReceiverStateExtension.class})
class TestBeanReplacementBootTest {
    @TempDir private Path root;

    @AfterEach
    void clearEvents() {
        EVENTS.clear();
    }

    @Test
    void noReplacementsMatchesCapturedAssembly() throws Exception {
        String reply = exercise((data, fixtures) -> prepare(data, fixtures, Map.of()), (server, framework, fixtures) -> {
            var manager = framework.getPluginManager();
            assertThat(registerFixture(manager, fixtures.module())).isTrue();
            var instance = manager.getPluginList().getFirst();
            var context = instance.getContext();
            assertThat(context.getBeanDefinitionNames()).containsExactlyInAnyOrder(
                    "AssemblyModule", "assemblyCommand", "assemblyConfig", "assemblyService", "defaultGreeting",
                    "fixturePhrase", "fixturePhraseAlias", "com.ultikits.ultitools.text.Messages");
            assertThat(context.getBean("defaultGreeting").getClass().getProtectionDomain().getCodeSource())
                    .isEqualTo(fixtures.module().getProtectionDomain().getCodeSource());
            String message = commandReply(server);
            assertThat(EVENTS).containsExactly("construct greeting", "initialize greeting", "config: real", "run factory",
                    "service constructor: real", "service initialized: same:real:real:factory", "registerSelf", "dispatch");
            server.getScheduler().performTicks(2);
            framework.getEventBus().publish(new GreetingEvent());
            assertThat(cacheSurvivesPlayerQuit(manager, context.getBean("defaultGreeting"))).isFalse();
            return message;
        });
        assertThat(reply).isEqualTo("real|same:real:real:factory");
        assertThat(EVENTS).containsSequence("tick greeting", "event greeting", "destroy greeting");
    }

    @Test
    void replacementsReachEarlyConfigurationServiceAndCommandOnlyInSelectedModule() throws Exception {
        Greeting greeting = () -> "stand-in";
        Phrase phrase = () -> "replacement phrase";
        String reply = exercise((data, fixtures) -> {
            Map<Class<?>, Object> values = new HashMap<>(Map.of(Greeting.class, greeting, Phrase.class, phrase));
            Map<Class<? extends UltiToolsPlugin>, Map<Class<?>, Object>> requests = new HashMap<>();
            requests.put(fixtures.module(), values);
            BootstrapResult prepared = prepare(data, fixtures, requests);
            values.clear();
            requests.clear();
            return prepared;
        }, (server, framework, fixtures) -> {
            var manager = framework.getPluginManager();
            var moduleCandidate = fixtures.moduleType(DisabledGreeting.class);
            var testOnlyClass = fixtures.moduleType(StandInGreeting.class);
            try (var candidates = mockStatic(ConditionalRegistrationEvaluator.class, CALLS_REAL_METHODS)) {
                assertThat(registerFixture(manager, fixtures.module())).isTrue();
                // Count discovery, not constructions: a second pass could reuse the same singleton.
                verifyDiscovery(candidates, moduleCandidate, testOnlyClass);
            }
            String message = commandReply(server);
            assertThat(EVENTS).containsExactly("config: stand-in", "service constructor: stand-in",
                    "service initialized: same:stand-in:stand-in:replacement phrase", "registerSelf", "dispatch");
            var context = manager.getPluginList().getFirst().getContext();
            assertThat(context.getBean("fixturePhraseAlias")).isSameAs(phrase);
            assertThat(context.getBean(fixtures.moduleType(DefaultGreeting.class))).isNull();

            EVENTS.clear();
            assertThat(registerFixture(manager, fixtures.sibling())).isTrue();
            assertThat(EVENTS).containsExactly("construct greeting", "initialize greeting", "config: real", "run factory",
                    "service constructor: real", "service initialized: same:real:real:factory");
            return message;
        });
        assertThat(reply).isEqualTo("stand-in|same:stand-in:stand-in:replacement phrase");
    }

    @Test
    void replacingAnInterfaceFailsAtStartupForAConcreteInjectionSite() throws Exception {
        Greeting standIn = () -> "test greeting";
        var diagnostics = exercise((data, fixtures) -> prepare(data, fixtures,
                Map.of(fixtures.module(), Map.of(Greeting.class, standIn))), (server, framework, fixtures) -> {
            var manager = framework.getPluginManager();
            Logger logger = Logger.getLogger(SimpleContainer.class.getName());
            Handler observer = mock(Handler.class);
            var records = ArgumentCaptor.forClass(LogRecord.class);
            logger.addHandler(observer);
            try {
                assertThat(registerFixture(manager, fixtures.module())).isFalse();
                assertThat(manager.getPluginList()).isEmpty();
            } finally {
                logger.removeHandler(observer);
            }
            verify(observer, atLeastOnce()).publish(records.capture());
            long threadId = Thread.currentThread().threadId();
            return records.getAllValues().stream()
                    .filter(record -> Long.compare(record.getLongThreadID(), threadId) == 0)
                    .map(new SimpleFormatter()::format)
                    .toList();
        }, ConcreteGreetingConsumer.class);
        assertThat(diagnostics).anySatisfy(text -> assertThat(text).contains(
                ErrorCode.DEPENDENCY_INJECTION_FAILED.getFormattedCode(), "Cannot resolve constructor parameter",
                DefaultGreeting.class.getName(), ConcreteGreetingConsumer.class.getName()));
    }

    @Test
    void handWrittenConcreteStandInNeverRunsInheritedLifecycleOrRegistration() throws Exception {
        var observed = exercise((data, fixtures) -> prepare(data, fixtures, Map.of(fixtures.module(),
                Map.of(fixtures.moduleType(DefaultGreeting.class), fixtures.newModuleInstance(StandInGreeting.class)))),
                (server, framework, fixtures) -> {
                    var manager = framework.getPluginManager();
                    assertThat(registerFixture(manager, fixtures.module())).isTrue();
                    String reply = commandReply(server);
                    server.getScheduler().performTicks(2);
                    framework.getEventBus().publish(new GreetingEvent());
                    var context = manager.getPluginList().getFirst().getContext();
                    return new StandInObservation(reply, cacheSurvivesPlayerQuit(manager, context.getBean(Greeting.class)));
                });
        assertThat(EVENTS).doesNotContain("initialize greeting", "tick greeting", "event greeting", "destroy greeting");
        assertThat(observed).isEqualTo(new StandInObservation(
                "subclass stand-in|same:subclass stand-in:subclass stand-in:factory", true));
    }

    @Test
    void missingParentOnlyDefinitionFailsBeforeAnyComponentRuns() throws Exception {
        var standIn = mock(TextEngine.class);
        var failure = exercise((data, fixtures) -> prepare(data, fixtures, Map.of(fixtures.module(), Map.of(TextEngine.class, standIn))),
                (server, framework, fixtures) -> {
                    assertThat(framework.getDependenceManagers().getContext().getBean(TextEngine.class)).isNotNull();
                    return refuseRegistration(framework, fixtures);
                });
        assertThat(failure).hasMessageContainingAll(AssemblyModule.class.getName(), TextEngine.class.getName(),
                "no scanned component or @Bean definition");
    }

    @Test
    void conditionallyDisabledComponentIsNotAReplacementCandidate() throws Exception {
        var failure = exercise((data, fixtures) -> prepare(data, fixtures, Map.of(fixtures.module(),
                Map.of(fixtures.moduleType(DisabledGreeting.class), fixtures.newModuleInstance(DisabledGreeting.class)))),
                (server, framework, fixtures) -> refuseRegistration(framework, fixtures));
        assertThat(failure).hasMessageContainingAll(AssemblyModule.class.getName(), DisabledGreeting.class.getName(),
                "no scanned component or @Bean definition");
    }

    @Test
    void componentAndFactoryMatchIsAmbiguousBeforeEitherCanRun() throws Exception {
        TextProvider standIn = () -> "stand-in";
        var failure = exercise((data, fixtures) -> prepare(data, fixtures, Map.of(fixtures.module(), Map.of(TextProvider.class, standIn))),
                (server, framework, fixtures) -> refuseRegistration(framework, fixtures));
        assertThat(failure).hasMessageContainingAll(AssemblyModule.class.getName(), TextProvider.class.getName(),
                "ambiguous bean definitions [defaultGreeting, fixturePhrase]");
    }

    @Test
    void wrongTypeIsRefusedBeforeBoot() {
        var source = validationSource();
        assertThatThrownBy(() -> prepareInput(source, Map.of(AssemblyModule.class, Map.of(Greeting.class, "not a greeting"))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContainingAll(AssemblyModule.class.getName(), "needs an instance of " + Greeting.class.getName(),
                        "not " + String.class.getName());
    }

    @Test
    void replacementForAnUnsuppliedModuleIsRefusedBeforeBoot() {
        var source = validationSource();
        Greeting greeting = () -> "stand-in";
        assertThatThrownBy(() -> prepareInput(source, Map.of(AssemblySibling.class, Map.of(Greeting.class, greeting))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("No class-path module " + AssemblySibling.class.getName() + " was supplied");
    }

    @Test
    void nullStandInNamesItsModuleAndDependency() {
        var source = validationSource();
        Map<Class<?>, Object> requests = new HashMap<>();
        requests.put(Greeting.class, null);
        assertThatThrownBy(() -> prepareInput(source, Map.of(AssemblyModule.class, requests)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContainingAll(AssemblyModule.class.getName(), Greeting.class.getName(), "must not be null");
    }

    @Test
    void nullReplacementMapNamesItsModule() {
        var source = validationSource();
        Map<Class<? extends UltiToolsPlugin>, Map<Class<?>, Object>> requests = new HashMap<>();
        requests.put(AssemblyModule.class, null);
        assertThatThrownBy(() -> prepareInput(source, requests)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContainingAll(AssemblyModule.class.getName(), "must not be null");
    }

    @Test
    void additionalCodeRootThatIsNotADirectoryIsRefusedBeforeBoot() throws IOException {
        var source = validationSource();
        Path file = Files.createFile(root.resolve("additional.jar"));
        assertThatThrownBy(() -> UltiToolsBootstrap.prepareWithoutPaperContext(root.resolve("plugins/UltiTools").toFile(),
                Logger.getAnonymousLogger(), List.of(source), Map.of(), Map.of(AssemblyModule.class, List.of(file))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Additional test code root for " + AssemblyModule.class.getName()
                        + " is not a directory: " + file.toAbsolutePath().normalize());
    }

    @Test
    void additionalCodeRootForAnUnsuppliedModuleIsRefusedBeforeBoot() {
        var source = validationSource();
        assertThatThrownBy(() -> UltiToolsBootstrap.prepareWithoutPaperContext(root.resolve("plugins/UltiTools").toFile(),
                Logger.getAnonymousLogger(), List.of(source), Map.of(), Map.of(AssemblySibling.class, List.of(root))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("No class-path module " + AssemblySibling.class.getName() + " was supplied for this test boot");
    }

    private ModuleSource validationSource() {
        var descriptor = mock(PluginYmlReader.PluginYmlInfo.class);
        when(descriptor.getMain()).thenReturn(AssemblyModule.class.getName());
        return new ModuleSource(descriptor, root);
    }

    private void prepareInput(ModuleSource source, Map<Class<? extends UltiToolsPlugin>, Map<Class<?>, Object>> replacements) {
        UltiToolsBootstrap.prepareWithoutPaperContext(root.resolve("plugins/UltiTools").toFile(),
                Logger.getAnonymousLogger(), List.of(source), replacements);
    }

    @SuppressWarnings("PMD.AvoidAccessibilityAlteration") // The boot manager normally uses a shared JAR class loader.
    private static boolean registerFixture(PluginManager manager, Class<? extends UltiToolsPlugin> module)
            throws ReflectiveOperationException {
        var loader = PluginManager.class.getDeclaredField("classLoader");
        loader.setAccessible(true);
        loader.set(manager, module.getClassLoader());
        return manager.register(module);
    }

    private static InvalidTestBeanReplacement refuseRegistration(UltiTools framework, Fixtures fixtures) {
        var manager = framework.getPluginManager();
        var failure = assertThrows(InvalidTestBeanReplacement.class, () -> registerFixture(manager, fixtures.module()));
        assertThat(manager.getPluginList()).isEmpty();
        assertThat(EVENTS).isEmpty();
        return failure;
    }

    private static BootstrapResult prepare(Path data, Fixtures fixtures,
            Map<Class<? extends UltiToolsPlugin>, Map<Class<?>, Object>> replacements) {
        return UltiToolsBootstrap.prepareWithoutPaperContext(data.toFile(), Logger.getAnonymousLogger(), fixtures.sources(), replacements);
    }

    private static boolean cacheSurvivesPlayerQuit(PluginManager manager, Object bean) {
        var cachedPlayers = ((CacheProbe) bean).cachedPlayers();
        UUID playerId = UUID.randomUUID();
        cachedPlayers.add(playerId);
        manager.getPlayerCacheManager().onPlayerQuit(playerId);
        return cachedPlayers.contains(playerId);
    }

    private static String commandReply(ServerMock server) {
        var player = server.addPlayer("Alex");
        while (player.nextMessage() != null) {
            // Discard join messages; the next response must come from the framework's command tree.
        }
        assertThat(player.performCommand("assemblyfixture show")).isTrue();
        return player.nextMessage();
    }

    private <T> T exercise(Preparation preparation, BootProbe<T> probe, Class<?>... extraComponents) throws Exception {
        var previousLedger = ModuleContentLedgers.current();
        MockBukkitHelper.ensureCleanState();
        EVENTS.clear();
        Path classes = Files.createDirectory(root.resolve("fixture"));
        Path siblingClasses = Files.createDirectory(root.resolve("sibling"));
        Path testClasses = Files.createDirectory(root.resolve("test-classes"));
        writeModule(classes, AssemblyModule.class);
        for (Class<?> component : extraComponents) {
            copyClass(classes, component);
        }
        writeModule(siblingClasses, AssemblySibling.class);
        copyClass(testClasses, StandInGreeting.class);
        try (var scope = ServerRoot.overrideForTestBoot(root.toFile());
             var loader = new ModuleFixtureLoader(classes, testClasses);
             var siblingLoader = new ModuleFixtureLoader(siblingClasses, testClasses)) {
            ServerMock server = assertDoesNotThrow(() -> MockBukkit.mock());
            BootstrapResult prepared = null;
            try {
                var module = loader.loadClass(AssemblyModule.class.getName()).asSubclass(UltiToolsPlugin.class);
                var sibling = siblingLoader.loadClass(AssemblySibling.class.getName()).asSubclass(UltiToolsPlugin.class);
                var fixtures = new Fixtures(module, sibling, List.of(new ModuleSource(PluginYmlReader.read(module), classes),
                        new ModuleSource(PluginYmlReader.read(sibling), siblingClasses)));
                PluginDescriptionFile description;
                try (var input = Objects.requireNonNull(UltiTools.class.getResourceAsStream("/paper-plugin.yml"))) {
                    description = new PluginDescriptionFile(input);
                }
                Path data = server.getPluginManager().getParentTemporaryDirectory().toPath()
                        .resolve(description.getName() + "-" + description.getVersion());
                Files.createDirectories(data);
                Files.writeString(data.resolve("config.yml"), "ultipanel:\n  capabilities:\n    logs: false\n");
                BootstrapResult handover = preparation.prepare(data, fixtures);
                prepared = handover;
                assertThat(handover.classPathFailure()).isNull();
                assertThat(handover.modulesRequiringRealServer()).isEmpty();
                UltiTools framework = assertDoesNotThrow(() -> MockBukkit.loadWith(UltiTools.class, description, handover));
                assertThat(framework.isEnabled()).isTrue();
                return probe.observe(server, framework, fixtures);
            } finally {
                try {
                    assertDoesNotThrow(MockBukkit::unmock);
                } finally {
                    if (prepared != null) {
                        prepared.classLoader().close();
                    }
                }
            }
        } finally {
            MockBukkitHelper.safeUnmock();
            ModuleContentLedgers.install(previousLedger);
        }
    }

    private static void writeModule(Path classes, Class<? extends UltiToolsPlugin> template) throws IOException {
        copyClass(classes, template);
        for (Class<?> component : AssemblyComponents.moduleClasses()) {
            copyClass(classes, component);
        }
        Files.writeString(classes.resolve("plugin.yml"), """
                name: %s
                main: %s
                version: '1.0.0'
                api-version: 700
                """.formatted(template.getSimpleName(), template.getName()));
    }

    private static void copyClass(Path classes, Class<?> type) throws IOException {
        String entry = type.getName().replace('.', '/') + ".class";
        Path output = classes.resolve(entry);
        Files.createDirectories(output.getParent());
        try (var bytes = Objects.requireNonNull(type.getResourceAsStream("/" + entry))) {
            Files.copy(bytes, output);
        }
    }

    private record Fixtures(Class<? extends UltiToolsPlugin> module, Class<? extends UltiToolsPlugin> sibling,
                            List<ModuleSource> sources) {
        Class<?> moduleType(Class<?> template) throws ClassNotFoundException {
            return module.getClassLoader().loadClass(template.getName());
        }

        Object newModuleInstance(Class<?> template) throws ReflectiveOperationException {
            return moduleType(template).getConstructor().newInstance();
        }
    }

    private record StandInObservation(String reply, boolean cacheSurvivesPlayerQuit) {}

    @FunctionalInterface
    private interface Preparation {
        BootstrapResult prepare(Path data, Fixtures fixtures) throws ReflectiveOperationException;
    }

    @FunctionalInterface
    private interface BootProbe<T> {
        T observe(ServerMock server, UltiTools framework, Fixtures fixtures) throws ReflectiveOperationException;
    }

    /** Defines the module's own package from its compiled root; the shared contracts delegate to the parent. */
    private static final class ModuleFixtureLoader extends URLClassLoader {
        private static final String FIXTURE_PACKAGE = AssemblyComponents.class.getPackageName();

        private ModuleFixtureLoader(Path classes, Path testClasses) throws IOException {
            // Test output shadows the package resource, but the entry point is defined by module output.
            super(new URL[]{testClasses.toUri().toURL(), classes.toUri().toURL()}, AssemblyComponents.class.getClassLoader());
        }

        @Override
        public URL getResource(String name) {
            return name.equals(FIXTURE_PACKAGE.replace('.', '/')) ? findResource(name) : super.getResource(name);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.startsWith(FIXTURE_PACKAGE + ".")) {
                return super.loadClass(name, resolve);
            }
            synchronized (getClassLoadingLock(name)) {
                Class<?> type = findLoadedClass(name);
                if (type == null) {
                    type = findClass(name);
                }
                if (resolve) {
                    resolveClass(type);
                }
                return type;
            }
        }
    }
}
