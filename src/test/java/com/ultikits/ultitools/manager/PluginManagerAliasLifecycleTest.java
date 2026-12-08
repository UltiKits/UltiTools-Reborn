package com.ultikits.ultitools.manager;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockbukkit.mockbukkit.MockBukkit;

import com.ultikits.testfixtures.beanalias.BeanAliasFixtures;
import com.ultikits.testfixtures.beanalias.BeanAliasFixtures.AliasedLifecycleBean;
import com.ultikits.testfixtures.beanalias.BeanAliasFixtures.FixtureModuleEvent;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import com.ultikits.ultitools.events.EventBus;
import com.ultikits.ultitools.events.EventPriority;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.TestHelper;

/**
 * C50 end to end: a module whose {@code @Configuration} binds one {@code @Bean} product under two
 * names through module registration. The aliased product is one object, so scheduling and event
 * registration must each happen once.
 */
@DisplayName("PluginManager registers an aliased @Bean's scheduled and event handlers once (C50)")
@SuppressWarnings("PMD.AvoidAccessibilityAlteration") // Installs the task manager on the fixture host.
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class PluginManagerAliasLifecycleTest {

    private static final String MODULE_NAME = "AliasModule";

    private PluginManager pluginManager;
    private TaskManager taskManager;
    private EventBus eventBus;

    @UltiToolsModule(scanBasePackages = "com.ultikits.testfixtures.beanalias")
    abstract static class AliasModule extends UltiToolsPlugin { /* Test module identity. */ }

    @BeforeEach
    void setUp() throws Exception {
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        AliasedLifecycleBean.resetCounters();

        eventBus = mock(EventBus.class);
        TestHelper.mockUltiToolsInstance(ultiTools -> {
            ModuleRegistrationFixture.framework(ultiTools, new java.io.File("."));
            when(ultiTools.getEventBus()).thenReturn(eventBus);
        });

        pluginManager = new PluginManager();
        taskManager = mock(TaskManager.class);
        when(taskManager.schedulerFor(any(), any())).thenReturn(mock(Scheduler.class));
        Field field = PluginManager.class.getDeclaredField("taskManager");
        field.setAccessible(true);
        field.set(pluginManager, taskManager);
    }

    @AfterEach
    void tearDown() {
        pluginManager.close();
        MockBukkitHelper.safeUnmock();
    }

    @Test
    @DisplayName("an aliased bean is scheduled once and its @ModuleEventHandler is registered once")
    void aliasedBeanIsScheduledAndEventRegisteredOnce() throws Exception {
        UltiToolsPlugin plugin = mock(AliasModule.class);
        ModuleRegistrationFixture.configureContainer(plugin, context -> { /* The fixture package supplies the bean. */ });
        when(plugin.getPluginName()).thenReturn(MODULE_NAME);
        when(plugin.getVersion()).thenReturn("1.0.0");
        when(plugin.registerSelf()).thenReturn(true);
        assertTrue(ModuleRegistrationFixture.register(pluginManager, plugin));
        var context = plugin.getContext();
        Object aliased = context.getBean(BeanAliasFixtures.PRIMARY_NAME);
        assertSame(aliased, context.getBean(BeanAliasFixtures.ALIAS_NAME),
                "precondition: both names bind the same object");

        // assertAll so a failure reports both halves -- scheduling and event registration -- at once.
        assertAll(
                () -> verify(taskManager, times(1)).registerScheduledMethods(same(plugin), same(aliased)),
                () -> verify(eventBus, times(1)).register(eq(FixtureModuleEvent.class),
                        any(EventPriority.class), anyBoolean(), eq(MODULE_NAME), same(plugin),
                        any(Method.class), same(aliased)));
    }
}
