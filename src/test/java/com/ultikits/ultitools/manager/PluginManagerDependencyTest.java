package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.IntSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;

import javax.sql.DataSource;

import net.bytebuddy.jar.asm.ClassReader;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;

import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.ultikits.ultitools.abstracts.ReloadReport;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.api.ExternalPluginAdapter;
import com.ultikits.ultitools.config.ConfigOwner;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.interfaces.DataStore;

class PluginManagerDependencyTest {
    @ParameterizedTest
    @ValueSource(strings = {"moduleDiscovery", "moduleEntityDiscovery", "moduleLifecycle", "moduleRegistration",
            "moduleReload", "hostConfigBindings", "pluginHostWiring", "externalPluginLifecycle"})
    void factoryOnlyBindsDependenciesWithoutReadingThem(String factoryName) throws Throwable {
        var factory = PluginManager.class.getDeclaredMethod(factoryName);
        Class<?> helper = factory.getReturnType();
        assertOnlyConstructs(PluginManager.class, factoryName, helper);
        assertOnlyConstructs(helper, "<init>", Object.class);

        var lookup = MethodHandles.privateLookupIn(PluginManager.class, MethodHandles.lookup());
        assertThat(lookup.unreflect(factory).invoke()).isExactlyInstanceOf(helper);
    }

    private static void assertOnlyConstructs(Class<?> owner, String member, Class<?> constructed) throws IOException {
        var methods = new ArrayList<String>();
        var eagerAccesses = new ArrayList<String>();
        var calls = new MethodVisitor(Opcodes.ASM9) {
            @Override public void visitMethodInsn(int opcode, String type, String name, String descriptor, boolean ofInterface) {
                if (!name.equals("<init>") || !type.equals(constructed.getName().replace('.', '/'))) {
                    eagerAccesses.add(type + "." + name);
                }
            }
            @Override public void visitFieldInsn(int opcode, String type, String name, String descriptor) {
                if (opcode != Opcodes.PUTFIELD) {
                    eagerAccesses.add(type + "." + name);
                }
            }
        };
        try (var input = Objects.requireNonNull(owner.getResourceAsStream(owner.getSimpleName() + ".class"))) {
            new ClassReader(input).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override public MethodVisitor visitMethod(int access, String name, String descriptor, String signature,
                        String[] exceptions) {
                    if (!name.equals(member)) {
                        return null;
                    }
                    methods.add(descriptor);
                    return calls;
                }
            }, 0);
        }
        assertThat(methods).as("%s#%s", owner.getSimpleName(), member).hasSize(1);
        assertThat(eagerAccesses).as("eager dependency access in %s#%s", owner.getSimpleName(), member).isEmpty();
    }

    @Test
    void discoveryLogsThroughTheInjectedLogger() {
        Logger logger = mock(Logger.class);
        var discovery = new ModuleDiscovery(() -> logger, () -> null, () -> 0, name -> false,
                (key, args) -> key.toString());

        discovery.loadDiscoveredModules(new PluginManager());

        verify(logger).log(Level.INFO, "[UltiTools-API] No UltiTools plugin found.");
    }

    @Test
    void entityDiscoveryQueriesTheInjectedPluginRegistry() {
        var plugins = mock(org.bukkit.plugin.PluginManager.class);
        Plugin dependency = mock(Plugin.class);
        when(plugins.getPlugin("Dependency")).thenReturn(dependency);
        when(dependency.isEnabled()).thenReturn(true);
        var discovery = new ModuleEntityDiscovery(() -> null, () -> plugins,
                (owner, name, failure) -> { }, owner -> { });

        assertThat(discovery.isPluginAbsentOrDisabled("Dependency")).isFalse();
        verify(plugins).getPlugin("Dependency");
    }

    @Test
    void lifecycleLogsThroughTheInjectedLogger() {
        Logger logger = mock(Logger.class);
        var lifecycle = new ModuleLifecycle(() -> logger, () -> null, () -> null, () -> null,
                plugin -> false, plugin -> { });
        var failure = new IllegalStateException("failed");

        lifecycle.logPluginUnregistrationFailure("Module", failure);

        verify(logger).log(Level.WARNING, "[UltiTools-API] Failed to unregister plugin Module: failed", failure);
    }

    @Test
    void registrationUsesTheInjectedFrameworkVersion() {
        IntSupplier version = mock(IntSupplier.class);
        when(version.getAsInt()).thenReturn(Integer.MAX_VALUE);
        UltiToolsPlugin plugin = mock(UltiToolsPlugin.class);
        when(plugin.getMinUltiToolsVersion()).thenReturn(Integer.MAX_VALUE);
        var registration = new ModuleRegistration(() -> null, () -> null, () -> null, version,
                () -> null, () -> null, () -> null);

        assertThat(registration.isUltiToolsVersionCompatible(null, plugin)).isTrue();
        verify(version).getAsInt();
    }

    @Test
    void configBindingsUseTheInjectedThreadCheckAndReason() {
        Logger logger = mock(Logger.class);
        var bindings = new HostConfigBindings(() -> true, () -> "test thread", () -> logger,
                (key, args) -> key.toString(), (key, args) -> "injected reload reason");
        ConfigOwner owner = mock(ConfigOwner.class);
        when(owner.name()).thenReturn("Module");
        ReloadReport report = new ReloadReport();

        bindings.applyReloadedConfigBindings(new PluginManager(), owner, report);

        assertThat(report.getPartialReasons()).containsExactly("injected reload reason");
    }

    @Test
    void hostWiringUsesTheInjectedDataStore() {
        DataStore store = mock(DataStore.class);
        DataScope scope = mock(DataScope.class);
        when(store.getDataSource(scope)).thenReturn(mock(DataSource.class));
        var wiring = new PluginHostWiring(() -> store, () -> null);

        wiring.wireAop(mock(SimpleContainer.class), scope);

        verify(store).getDataSource(scope);
    }

    @Test
    void externalLifecycleUsesTheInjectedConnectionStatus() {
        PluginManager manager = new PluginManager();
        JavaPlugin plugin = mock(JavaPlugin.class);
        ExternalPluginAdapter adapter = mock(ExternalPluginAdapter.class);
        when(adapter.getJavaPlugin()).thenReturn(plugin);
        ExternalPluginLifecycle.rememberAssembly(manager,
                new HostAssembly(new ExternalHost(manager, adapter, new Class<?>[0]), null));
        var lifecycle = new ExternalPluginLifecycle(() -> null, plugin::equals, () -> null);

        assertThat(lifecycle.getConnectedExternalPlugins(manager)).containsExactly(plugin);
    }

    @Test
    void reloadResolvesEachLoggerAndExternalCallbackAtTheOriginalCallSite() {
        List<String> calls = new ArrayList<>();
        JavaPlugin external = mock(JavaPlugin.class);
        when(external.getName()).thenReturn("External");
        PluginManager manager = new PluginManager() {
            @Override
            List<JavaPlugin> getConnectedExternalPlugins() {
                calls.add("connected plugins");
                return List.of(external);
            }
        };
        ModuleReload reload = new ModuleReload(() -> {
            calls.add("logger lookup");
            return new Logger("test", null) {
                @Override
                public void log(Level level, String message) {
                    calls.add("log: " + level + " " + message);
                }
            };
        }, plugin -> {
            assertThat(plugin).isSameAs(external);
            calls.add("reload external");
            return new ReloadReport();
        }, (key, args) -> {
            calls.add("render summary");
            return key.toString();
        });

        assertThat(calls).isEmpty();

        List<String> summary = reload.reloadAllAndReport(manager);

        assertThat(summary).containsExactly(ManagerKeys.RELOAD_SUMMARY_ALL.toString(),
                ManagerKeys.RELOAD_EXTERNAL_SUMMARY_ALL.toString());
        assertThat(calls).containsExactly(
                "logger lookup", "log: INFO [UltiTools-API] Reloading all plugins...",
                "connected plugins", "reload external", "render summary", "render summary",
                "logger lookup", "log: INFO [UltiTools-API] " + summary.get(0),
                "logger lookup", "log: INFO [UltiTools-API] " + summary.get(1),
                "logger lookup", "log: WARNING [UltiTools-API] Reload only refreshes configuration and messages. "
                        + "Restart the server to install or uninstall plugins.");
    }
}
