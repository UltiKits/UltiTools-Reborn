package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.abstracts.ConfigFileStubs;
import com.ultikits.ultitools.abstracts.ReloadReport;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.annotations.OnConfigChange;
import com.ultikits.ultitools.annotations.OnReload;
import com.ultikits.ultitools.annotations.PreDestroy;
import com.ultikits.ultitools.annotations.config.Range;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.exceptions.ConfigurationException;
import com.ultikits.ultitools.exceptions.PluginModuleException;
import com.ultikits.ultitools.utils.TestHelper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** {@code @OnReload} and {@code @OnConfigChange} methods on a module's beans (#1856). */
@ExtendWith({TestHelper.UltiToolsStateExtension.class, FrameworkMessagesExtension.class})
class BeanReloadHooksTest {
    @TempDir Path folder;
    private final List<String> calls = new ArrayList<>();
    private final SimpleContainer context = new SimpleContainer();
    private final ConfigManager configs = new ConfigManager();
    private final First first = new First("first.yml");
    private final Second second = new Second("second.yml");
    private Module module;

    abstract static class Module extends UltiToolsPlugin {
        @Override
        public void onReload(ReloadReport report) {
            // Stubbed by the test.
        }
    }

    @ConfigEntity("first.yml")
    public static class First extends AbstractConfigEntity {
        @ConfigEntry @Range(min = 1, max = 10) public int value = 1;

        public First(String path) { super(path); }
    }

    @ConfigEntity("second.yml")
    public static class Second extends AbstractConfigEntity {
        @ConfigEntry @Range(min = 1, max = 10) public int value = 1;

        public Second(String path) { super(path); }
    }

    class Service {
        @OnConfigChange({First.class, Second.class})
        void both() { calls.add("config " + first.value + " " + second.value); }

        @OnReload
        @SuppressWarnings("PMD.UnusedPrivateMethod") // Called by the framework; private on purpose, to cover any visibility.
        private void restart() { calls.add("reload " + first.value + " " + second.value); }
    }

    class FirstOnly {
        @OnConfigChange(First.class)
        void rebuild() { calls.add("first"); }
    }

    class SecondOnly {
        @OnConfigChange(Second.class)
        void rebuild() { calls.add("second"); }
    }

    class Failing {
        @OnConfigChange(First.class)
        void rebuild() { throw new IllegalStateException("no scoreboard"); }

        @OnReload
        void restart() throws IOException { throw new IOException("port in use"); }
    }

    class Late {
        @OnReload
        void restart(ReloadReport report) {
            calls.add("late");
            report.partial("the late part did not reload");
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        module = mock(Module.class);
        when(module.getPluginName()).thenReturn("HookModule");
        when(module.getResourceFolderPath()).thenReturn(folder.toString());
        ConfigFileStubs.stubConfigFolder(module, folder.toFile());
        when(module.getContext()).thenReturn(context);
        when(module.reloadWithReport()).thenCallRealMethod();
        doCallRealMethod().when(module).reloadSelf();
        doAnswer(call -> calls.add("main")).when(module).onReload(any(ReloadReport.class));
        TestHelper.mockUltiToolsInstance((UltiTools tools) -> when(tools.getConfigManager()).thenReturn(configs));
        configs.register(module, first);
        configs.register(module, second);
    }

    private void write(String file, int value) throws IOException {
        Files.writeString(folder.resolve(file), "value: " + value + "\n");
    }

    @Test
    void moduleReloadRunsConfigHooksOnceWithEveryNewValueThenReloadHooksThenTheMainClass() throws Exception {
        context.registerSingleton("service", new Service());
        write("first.yml", 3);
        write("second.yml", 4);

        assertThat(module.reloadWithReport().isPartial()).isFalse();

        assertThat(calls).containsExactly("config 3 4", "reload 3 4", "main");
    }

    @Test
    void repeatedReloadsRunEachHookOncePerReload() {
        context.registerSingleton("service", new Service());

        module.reloadSelf();
        module.reloadSelf();

        assertThat(calls).containsExactly("config 1 1", "reload 1 1", "main", "config 1 1", "reload 1 1", "main");
    }

    @Test
    void failingHooksMakeTheReloadPartialAndTheOthersStillRun() {
        context.registerSingleton("failing", new Failing());
        context.registerSingleton("service", new Service());

        ReloadReport report = module.reloadWithReport();

        assertThat(report.getPartialReasons()).containsExactly(
                "Failing#rebuild failed: no scoreboard", "Failing#restart failed: port in use");
        assertThat(calls).containsExactly("config 1 1", "reload 1 1", "main");
    }

    @Test
    void reloadHooksFollowCreationOrderAndCanReportAPartialReload() {
        // More beans than a hash map would keep in order by accident.
        List<String> expected = new ArrayList<>();
        for (int index = 0; index < 20; index++) {
            String name = "bean" + index;
            expected.add(name);
            context.registerSingleton(name, new Object() {
                @OnReload
                void restart() { calls.add(name); }
            });
        }
        context.registerSingleton("a", new Late());
        expected.addAll(List.of("late", "main"));

        assertThat(module.reloadWithReport().getPartialReasons()).containsExactly("the late part did not reload");

        assertThat(calls).containsExactlyElementsOf(expected);
    }

    @Test
    void reloadOfOneConfigurationRunsOnlyItsConfigHooks() throws Exception {
        context.registerSingleton("service", new Service());
        context.registerSingleton("second", new SecondOnly());
        write("first.yml", 5);

        first.reload();

        assertThat(calls).containsExactly("config 5 1");
    }

    @Test
    void failingConfigHookDoesNotFailTheConfigurationReload() {
        context.registerSingleton("failing", new Failing());
        context.registerSingleton("service", new Service());

        assertThatCode(first::reload).doesNotThrowAnyException();

        assertThat(calls).containsExactly("config 1 1");
    }

    @Test
    void refusedConfigurationRunsHooksOnlyForTheOnesThatReloaded() throws Exception {
        context.registerSingleton("firstOnly", new FirstOnly());
        context.registerSingleton("secondOnly", new SecondOnly());
        List<String> reloaded = new ArrayList<>();
        first.addChangeListener(changed -> reloaded.add("first"));
        second.addChangeListener(changed -> reloaded.add("second"));

        // Which file is read first is not specified. Refusing each in turn makes the other reload in one of the runs.
        write("second.yml", 99);
        assertThatThrownBy(module::reloadSelf).isInstanceOf(ConfigurationException.class);
        write("second.yml", 1);
        write("first.yml", 99);
        assertThatThrownBy(module::reloadSelf).isInstanceOf(ConfigurationException.class);

        assertThat(calls).hasSize(1).isEqualTo(reloaded);
    }

    @Test
    void closedContainerRunsNoHook() throws Exception {
        context.registerSingleton("service", new Service());
        context.close();

        first.reload();
        module.reloadSelf();

        assertThat(calls).containsExactly("main");
    }

    class Recursing {
        @OnReload
        void restart() { restart(); }
    }

    @Test
    void endlessRecursionInOneHookIsAnOrdinaryFailure() {
        context.registerSingleton("recursing", new Recursing());
        context.registerSingleton("service", new Service());

        assertThat(module.reloadWithReport().getPartialReasons()).singleElement().asString()
                .contains("Recursing#restart").contains(StackOverflowError.class.getName());

        assertThat(calls).containsExactly("config 1 1", "reload 1 1", "main");
    }

    class SelfReloading {
        @OnConfigChange(First.class)
        void rebuild() throws IOException {
            calls.add("self");
            first.reload();
        }
    }

    @Test
    void hookThatReloadsItsOwnConfigurationIsNotCalledByThatReload() throws Exception {
        context.registerSingleton("one", new SelfReloading());
        context.registerSingleton("two", new SelfReloading());

        first.reload();

        // Each of the two runs once by itself and once for the reload that the other one started.
        assertThat(calls).containsExactly("self", "self", "self", "self");
    }

    class ReloadsOnDestroy {
        @PreDestroy
        void stop() throws IOException {
            calls.add("stop");
            first.reload();
        }
    }

    class Destroyed {
        @PreDestroy
        void stop() { calls.add("destroyed"); }

        @OnConfigChange(First.class)
        void rebuild() { calls.add("rebuild"); }
    }

    @Test
    void closingContainerRunsNoHook() {
        context.registerSingleton("first", new ReloadsOnDestroy());
        context.registerSingleton("second", new Destroyed());

        context.close();

        assertThat(calls).containsExactly("destroyed", "stop");
    }

    class ReloadsAgain {
        @OnReload
        void restart() throws IOException { first.reload(); }
    }

    static class FailsLater {
        private int runs;

        @OnConfigChange(First.class)
        void rebuild() {
            if (++runs > 1) {
                throw new IllegalStateException("second run");
            }
        }
    }

    @Test
    void configurationReloadedAgainDuringTheReloadReportsIntoIt() throws Exception {
        context.registerSingleton("again", new ReloadsAgain());
        context.registerSingleton("failing", new FailsLater());
        doAnswer(call -> {
            first.reload();
            return null;
        }).when(module).onReload(any(ReloadReport.class));

        assertThat(module.reloadWithReport().getPartialReasons())
                .containsExactly("FailsLater#rebuild failed: second run");
    }

    static class StaticHook {
        @OnReload static void restart() { throw new AssertionError(); }
    }

    static class ReturningHook {
        @OnReload String restart() { throw new AssertionError(); }
    }

    static class ConfigHookWithParameter {
        @OnConfigChange(First.class) void rebuild(First config) { throw new AssertionError(config); }
    }

    static class ConfigHookWithoutClass {
        @OnConfigChange({}) void rebuild() { throw new AssertionError(); }
    }

    @ParameterizedTest
    @ValueSource(classes = {StaticHook.class, ReturningHook.class, ConfigHookWithParameter.class,
            ConfigHookWithoutClass.class})
    void unsupportedDeclarationIsRefusedNamingTheMethod(Class<?> type) throws Exception {
        var constructor = type.getDeclaredConstructor();
        Object bean = constructor.newInstance();

        assertThatThrownBy(() -> BeanReloadHooks.validate(bean)).isInstanceOf(PluginModuleException.class)
                .hasMessageContaining(type.getName()).hasMessageContaining("'re");

        // A bean registered after startup skips that check: its reload is partial instead.
        context.registerSingleton("late", bean);
        assertThat(module.reloadWithReport().getPartialReasons()).singleElement().asString()
                .startsWith(type.getSimpleName() + "#re");
    }
}
