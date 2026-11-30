package com.ultikits.ultitools.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.mock;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.logging.Logger;

import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.testfixtures.testassembly.AssemblyComponents;
import com.ultikits.testfixtures.testassembly.AssemblyComponents.DefaultGreeting;
import com.ultikits.testfixtures.testassembly.AssemblyComponents.DisabledGreeting;
import com.ultikits.testfixtures.testassembly.AssemblyComponents.Greeting;
import com.ultikits.testfixtures.testassembly.AssemblyComponents.Phrase;
import com.ultikits.testfixtures.testassembly.AssemblyComponents.TextProvider;
import com.ultikits.testfixtures.testassembly.AssemblyModule;
import com.ultikits.testfixtures.testassembly.AssemblySibling;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.context.InvalidTestBeanReplacement;
import com.ultikits.ultitools.text.internal.TextEngine;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.ModuleContentLedgers;
import com.ultikits.ultitools.utils.PanelReceiverStateExtension;
import com.ultikits.ultitools.utils.PluginYmlReader;
import com.ultikits.ultitools.utils.ServerRoot;

@ExtendWith({MockBukkitHelper.ServerStateExtension.class, PanelReceiverStateExtension.class})
class TestBeanReplacementBootTest {
    @TempDir private Path root;

    @Test
    void noReplacementsMatchesCapturedAssembly() throws Exception {
        exercise((data, fixtures) -> prepare(data, fixtures, Map.of()), (server, framework, fixtures) -> {
            assertThat(framework.getPluginManager().register(fixtures.module())).isTrue();
            var instance = framework.getPluginManager().getPluginList().getFirst();
            assertThat(instance.getContext().getBeanDefinitionNames()).containsExactlyInAnyOrder(
                    "AssemblyModule", "assemblyCommand", "assemblyConfig", "assemblyService", "defaultGreeting",
                    "fixturePhrase", "fixturePhraseAlias", "com.ultikits.ultitools.text.Messages");
            assertThat(commandReply(server)).isEqualTo("real|same:real:real:factory");
            assertThat(AssemblyComponents.EVENTS).containsExactly("construct greeting", "config: real", "run factory",
                    "service constructor: real", "service initialized: same:real:real:factory", "registerSelf", "dispatch");
        });
    }

    @Test
    void replacementsReachEarlyConfigurationServiceAndCommandOnlyInSelectedModule() throws Exception {
        Greeting greeting = () -> "stand-in";
        Phrase phrase = () -> "replacement phrase";
        exercise((data, fixtures) -> {
            Map<Class<?>, Object> values = new HashMap<>(Map.of(Greeting.class, greeting, Phrase.class, phrase));
            Map<Class<? extends UltiToolsPlugin>, Map<Class<?>, Object>> requests = new HashMap<>();
            requests.put(fixtures.module(), values);
            BootstrapResult prepared = prepare(data, fixtures, requests);
            values.clear();
            requests.clear();
            return prepared;
        }, (server, framework, fixtures) -> {
            var manager = framework.getPluginManager();
            assertThat(manager.register(fixtures.module())).isTrue();
            assertThat(commandReply(server)).isEqualTo("stand-in|same:stand-in:stand-in:replacement phrase");
            assertThat(AssemblyComponents.EVENTS).containsExactly("config: stand-in", "service constructor: stand-in",
                    "service initialized: same:stand-in:stand-in:replacement phrase", "registerSelf", "dispatch");
            var context = manager.getPluginList().getFirst().getContext();
            assertThat(context.getBean("fixturePhraseAlias")).isSameAs(phrase);
            assertThat(context.getBean(DefaultGreeting.class)).isNull();

            AssemblyComponents.EVENTS.clear();
            assertThat(manager.register(fixtures.sibling())).isTrue();
            assertThat(AssemblyComponents.EVENTS).containsExactly("construct greeting", "config: real", "run factory",
                    "service constructor: real", "service initialized: same:real:real:factory");
        });
    }

    @Test
    void missingParentOnlyDefinitionFailsBeforeAnyComponentRuns() throws Exception {
        var standIn = mock(TextEngine.class);
        exercise((data, fixtures) -> prepare(data, fixtures, Map.of(fixtures.module(), Map.of(TextEngine.class, standIn))),
                (server, framework, fixtures) -> {
                    assertThat(framework.getDependenceManagers().getContext().getBean(TextEngine.class)).isNotNull();
                    assertRefused(framework, fixtures, TextEngine.class, "no scanned component or @Bean definition");
                });
    }

    @Test
    void conditionallyDisabledComponentIsNotAReplacementCandidate() throws Exception {
        exercise((data, fixtures) -> prepare(data, fixtures,
                Map.of(fixtures.module(), Map.of(DisabledGreeting.class, new DisabledGreeting()))),
                (server, framework, fixtures) -> assertRefused(framework, fixtures, DisabledGreeting.class,
                        "no scanned component or @Bean definition"));
    }

    @Test
    void componentAndFactoryMatchIsAmbiguousBeforeEitherCanRun() throws Exception {
        TextProvider standIn = () -> "stand-in";
        exercise((data, fixtures) -> prepare(data, fixtures, Map.of(fixtures.module(), Map.of(TextProvider.class, standIn))),
                (server, framework, fixtures) -> assertRefused(framework, fixtures, TextProvider.class,
                        "ambiguous bean definitions [defaultGreeting, fixturePhrase]"));
    }

    private static void assertRefused(UltiTools framework, Fixtures fixtures, Class<?> type, String message) {
        var manager = framework.getPluginManager();
        assertThatThrownBy(() -> manager.register(fixtures.module())).isInstanceOf(InvalidTestBeanReplacement.class)
                .hasMessageContaining(fixtures.module().getName()).hasMessageContaining(type.getName())
                .hasMessageContaining(message);
        assertThat(manager.getPluginList()).isEmpty();
        assertThat(AssemblyComponents.EVENTS).isEmpty();
    }

    private static BootstrapResult prepare(Path data, Fixtures fixtures,
            Map<Class<? extends UltiToolsPlugin>, Map<Class<?>, Object>> replacements) {
        return UltiToolsBootstrap.prepareWithoutPaperContext(data.toFile(), Logger.getAnonymousLogger(), fixtures.sources(), replacements);
    }

    private static String commandReply(ServerMock server) {
        var player = server.addPlayer("Alex");
        while (player.nextMessage() != null) {
            // Discard join messages; the next response must come from the framework's command tree.
        }
        assertThat(player.performCommand("assemblyfixture show")).isTrue();
        return player.nextMessage();
    }

    private void exercise(Preparation preparation, BootAssertion assertions) throws Exception {
        var previousLedger = ModuleContentLedgers.current();
        MockBukkitHelper.ensureCleanState();
        AssemblyComponents.EVENTS.clear();
        Path classes = Files.createDirectory(root.resolve("fixture"));
        Path siblingClasses = Files.createDirectory(root.resolve("sibling"));
        writeModule(classes, AssemblyModule.class);
        writeModule(siblingClasses, AssemblySibling.class);
        try (var scope = ServerRoot.overrideForTestBoot(root.toFile());
             var loader = new ModuleMainLoader(classes, AssemblyModule.class);
             var siblingLoader = new ModuleMainLoader(siblingClasses, AssemblySibling.class)) {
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
                assertions.check(server, framework, fixtures);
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
            AssemblyComponents.EVENTS.clear();
        }
    }

    private static void writeModule(Path classes, Class<? extends UltiToolsPlugin> template) throws IOException {
        String className = template.getName();
        String entry = className.replace('.', '/') + ".class";
        Path output = classes.resolve(entry);
        Files.createDirectories(output.getParent());
        try (var bytes = Objects.requireNonNull(template.getResourceAsStream("/" + entry))) {
            Files.copy(bytes, output);
        }
        Files.writeString(classes.resolve("plugin.yml"), """
                name: %s
                main: %s
                version: '1.0.0'
                api-version: 700
                """.formatted(template.getSimpleName(), className));
    }

    private record Fixtures(Class<? extends UltiToolsPlugin> module, Class<? extends UltiToolsPlugin> sibling,
                            List<ModuleSource> sources) {}

    @FunctionalInterface
    private interface Preparation {
        BootstrapResult prepare(Path data, Fixtures fixtures);
    }

    @FunctionalInterface
    private interface BootAssertion {
        void check(ServerMock server, UltiTools framework, Fixtures fixtures);
    }

    /** Give only the module entry class its own descriptor; components are on the test class path. */
    private static final class ModuleMainLoader extends URLClassLoader {
        private final String moduleClassName;

        private ModuleMainLoader(Path classes, Class<?> template) throws IOException {
            super(new URL[]{classes.toUri().toURL()}, template.getClassLoader());
            this.moduleClassName = template.getName();
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.equals(moduleClassName)) {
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
