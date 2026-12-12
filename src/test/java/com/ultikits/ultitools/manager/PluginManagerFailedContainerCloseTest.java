package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.PreDestroy;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import com.ultikits.ultitools.context.RegisteredContainerHook;
import com.ultikits.ultitools.context.SimpleContainer;

class PluginManagerFailedContainerCloseTest {
    private final PluginManager manager = new PluginManager();
    private final ConfigManager configs = mock(ConfigManager.class);
    private final Logger logger = Logger.getAnonymousLogger();
    private final List<Throwable> warnings = new ArrayList<>();
    private final IllegalStateException failure = new IllegalStateException("module failure");
    private final IllegalStateException closeFailure = new IllegalStateException("close failure");
    private final SavedBean bean = new SavedBean();
    private SimpleContainer context;
    private Thread hook;
    private MockedStatic<UltiTools> framework;
    private MockedStatic<Bukkit> bukkit;

    @BeforeEach
    void setUp(@TempDir File folder) {
        var host = mock(UltiTools.class);
        ModuleRegistrationFixture.framework(host, folder);
        when(host.getConfigManager()).thenReturn(configs);
        when(host.getDataFolder()).thenReturn(folder);
        framework = mockStatic(UltiTools.class);
        framework.when(UltiTools::getInstance).thenReturn(host);
        framework.when(UltiTools::getPluginVersion).thenReturn(Integer.MAX_VALUE);
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getLogger).thenReturn(logger);
        logger.addHandler(new Handler() {
            @Override public void publish(LogRecord record) {
                if (Level.WARNING.equals(record.getLevel()) && record.getThrown() != null) { warnings.add(record.getThrown()); }
            }
            @Override public void flush() {
                // This handler does not buffer records.
            }
            @Override public void close() {
                // This handler holds no resources.
            }
        });
    }

    @AfterEach
    void tearDown() {
        try {
            if (context instanceof ThrowingClose child) { child.armed = false; }
            if (context != null) { RegisteredContainerHook.closeAndRemove(context, hook); }
        } finally {
            try { bukkit.close(); } finally { framework.close(); }
        }
    }

    private static final class SavedBean {
        int destroyed;
        @PreDestroy void save() { destroyed++; }
    }

    @UltiToolsModule(scanBasePackages = "example.empty")
    public static final class Fixture extends UltiToolsPlugin {
        @Override public boolean registerSelf() { return true; }
    }

    private void failDuringAssembly(Fixture plugin) {
        when(plugin.getPluginName()).thenReturn("Fixture");
        doAnswer(inv -> { context = inv.getArgument(0); return inv.callRealMethod(); }).when(plugin).setContext(any());
        when(plugin.getContext()).thenCallRealMethod();
        doAnswer(inv -> {
            context.registerShutdownHook();
            hook = RegisteredContainerHook.capture(context);
            context.registerSingleton("saved", bean);
            throw failure;
        }).when(plugin).setDataScope(any());
    }

    private void assertReleased() {
        assertThat(hook).as("registration reached the live hook").isNotNull();
        assertThat(Runtime.getRuntime().removeShutdownHook(hook)).as("failed module still had a registered hook").isFalse();
        assertThat(bean.destroyed).as("created singleton released once").isOne();
    }

    @Test
    void classAssemblyFailureReleasesCreatedBeansAndReportsOriginalFailure() {
        try (var construction = mockConstruction(Fixture.class, (plugin, ignored) -> failDuringAssembly(plugin))) {
            assertThat(manager.register(Fixture.class)).isFalse();
            assertThat(warnings).anySatisfy(w -> assertThat(w).hasCause(failure));
            verify(configs).unregisterAll(construction.constructed().getFirst());
            assertReleased();
        }
    }

    @Test
    void instanceAssemblyFailureReleasesCreatedBeansAndReportsOriginalFailure() {
        Fixture plugin = mock(Fixture.class);
        failDuringAssembly(plugin);
        assertThat(manager.register(plugin)).isFalse();
        assertThat(warnings).contains(failure);
        verify(configs).unregisterAll(plugin);
        assertReleased();
    }

    /** The real first close runs its callbacks and removes the hook; an exception then reaches its caller. */
    private final class ThrowingClose extends SimpleContainer {
        int attempts;
        boolean armed = true;
        @Override public void close() {
            attempts++;
            super.close();
            if (armed && attempts == 1) { throw closeFailure; }
        }
    }

    private Fixture assembledModule(SimpleContainer child) {
        context = child;
        context.registerSingleton("saved", bean);
        context.registerShutdownHook();
        hook = RegisteredContainerHook.capture(context);
        Fixture plugin = mock(Fixture.class);
        when(plugin.getContext()).thenReturn(context);
        when(plugin.getPluginName()).thenReturn("Fixture");
        return plugin;
    }

    private HostAssembly assembly(Fixture plugin, SimpleContainer child) {
        return new HostAssembly(new ModuleHost(manager, plugin, Fixture.class, Fixture.class.getClassLoader()), child);
    }

    @Test
    void throwingRegisterSelfReleasesUnlistedModuleAndReportsOriginalFailure() throws Exception {
        Fixture plugin = mock(Fixture.class);
        when(plugin.getPluginName()).thenReturn("Fixture");
        ModuleRegistrationFixture.configureContainer(plugin, child -> context = child);
        when(plugin.registerSelf()).thenAnswer(call -> {
            context.registerShutdownHook();
            hook = RegisteredContainerHook.capture(context);
            context.registerSingleton("saved", bean);
            throw failure;
        });
        assertThat(manager.register(plugin)).isFalse();
        assertThat(warnings).contains(failure);
        verify(configs).unregisterAll(plugin);
        assertReleased();
    }

    @Test
    void failingRollbackCloseDoesNotHideRegisterSelfFailureOrSkipCleanup() throws Exception {
        var child = new ThrowingClose();
        Fixture plugin = assembledModule(child);
        when(plugin.registerSelf()).thenThrow(failure);
        assertThat(catchThrowable(assembly(plugin, child)::attach)).isSameAs(failure);
        assertThat(failure.getSuppressed()).containsExactly(closeFailure);
        assertThat(child.attempts).isOne();
        verify(configs).unregisterAll(plugin);
        assertReleased();
    }

    @Test
    void falseRegisterSelfDoesNotRetryAThrowingClose() throws Exception {
        var child = new ThrowingClose();
        Fixture plugin = assembledModule(child);
        when(plugin.registerSelf()).thenReturn(false);
        assertThat(catchThrowable(assembly(plugin, child)::attach)).hasMessage("registerSelf() returned false")
                .hasSuppressedException(closeFailure);
        assertThat(child.attempts).as("the refusal path already tried close").isOne();
        assertReleased();
    }
}
