package com.ultikits.ultitools;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;

import com.ultikits.ultitools.events.EventBus;
import com.ultikits.ultitools.manager.CommandManager;
import com.ultikits.ultitools.manager.ErrorReportCollector;
import com.ultikits.ultitools.manager.PluginManager;
import com.ultikits.ultitools.manager.UpdateManager;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.PanelReceiverStateExtension;
import com.ultikits.ultitools.utils.TestHelper;

import org.mockbukkit.mockbukkit.MockBukkit;

/**
 * {@code UltiTools#onDisable} stops the start-up update check (Phase 19, D19-032), before it shuts
 * anything down: a check still in flight must not look anything up or log anything once the
 * framework is disabling, and the classes it would need may already be unloadable.
 * <br>
 * {@code onDisable} 在关闭其他组件之前先停止启动时的更新检查。
 */
@DisplayName("D19-032: onDisable stops the start-up update check first")
@ExtendWith(PanelReceiverStateExtension.class)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class UltiToolsDisableStopsUpdateCheckTest {

    private UltiTools ultiTools;
    private UpdateManager updateManager;
    private CommandManager commandManager;

    @BeforeEach
    void setUp() throws Exception {
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        ultiTools = mock(UltiTools.class);
        doCallRealMethod().when(ultiTools).onDisable();
        when(ultiTools.getLogger()).thenReturn(Logger.getLogger("UltiToolsDisableStopsUpdateCheckTest"));
        commandManager = mock(CommandManager.class);
        when(ultiTools.getCommandManager()).thenReturn(commandManager);
        updateManager = mock(UpdateManager.class);
        setField("updateManager", updateManager);
    }

    @AfterEach
    void tearDown() {
        MockBukkitHelper.safeUnmock();
    }

    @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
    private void setField(String name, Object value) throws Exception {
        Field field = UltiTools.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(ultiTools, value);
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // the assertions are Mockito InOrder verifications
    @DisplayName("the update check is stopped, and before the command manager closes")
    void onDisableStopsTheUpdateCheckFirst() {
        ultiTools.onDisable();

        InOrder order = inOrder(updateManager, commandManager);
        order.verify(updateManager).stop();
        order.verify(commandManager).close();
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // the assertion is a Mockito verification
    @DisplayName("no update manager (disabled before the start-up task ran): onDisable completes")
    void onDisableWithoutUpdateManager() throws Exception {
        setField("updateManager", null);

        ultiTools.onDisable();

        org.mockito.Mockito.verify(commandManager).close();
    }

    @Test
    void onDisableRethrowsFirstVirtualMachineErrorAfterRemainingStepsAndReset() throws Exception {
        var logger = mock(Logger.class);
        var eventBus = mock(EventBus.class);
        var pluginManager = mock(PluginManager.class);
        var firstFailure = new OutOfMemoryError("sentinel update failure");
        var laterFailure = new StackOverflowError("sentinel event bus failure");
        when(ultiTools.getLogger()).thenReturn(logger);
        doThrow(firstFailure).when(updateManager).stop();
        doThrow(laterFailure).when(eventBus).shutdown();
        setField("eventBus", eventBus);
        setField("pluginManager", pluginManager);
        UltiTools previous = UltiTools.getInstance();
        setField("ultiTools", ultiTools);
        try {
            assertSame(firstFailure, assertThrows(VirtualMachineError.class, ultiTools::onDisable));

            InOrder order = inOrder(updateManager, eventBus, pluginManager, commandManager);
            order.verify(updateManager).stop();
            order.verify(eventBus).shutdown();
            order.verify(pluginManager).close();
            order.verify(commandManager).close();
            assertNull(UltiTools.getInstance());
            verify(logger).log(eq(Level.WARNING), contains("update"), same(firstFailure));
            verify(logger).log(eq(Level.WARNING), contains("event bus"), same(laterFailure));
        } finally {
            setField("ultiTools", previous);
        }
    }

    @Test
    void onDisableLogsFailuresAndContinuesThroughServiceShutdownAndReset() throws Exception {
        var logger = mock(Logger.class);
        var eventBus = mock(EventBus.class);
        var errorReportCollector = mock(ErrorReportCollector.class);
        var pluginManager = mock(PluginManager.class);
        var updateFailure = new IllegalStateException("update stop failed");
        var eventBusFailure = new AssertionError("event bus shutdown failed");
        when(ultiTools.getLogger()).thenReturn(logger);
        doThrow(updateFailure).when(updateManager).stop();
        doThrow(eventBusFailure).when(eventBus).shutdown();
        setField("eventBus", eventBus);
        setField("errorReportCollector", errorReportCollector);
        setField("pluginManager", pluginManager);
        UltiTools previous = UltiTools.getInstance();
        setField("ultiTools", ultiTools);
        try {
            assertDoesNotThrow(ultiTools::onDisable);

            InOrder order = inOrder(updateManager, eventBus, errorReportCollector, pluginManager, commandManager);
            order.verify(updateManager).stop();
            order.verify(eventBus).shutdown();
            order.verify(errorReportCollector).shutdown();
            order.verify(pluginManager).close();
            order.verify(commandManager).close();
            assertNull(UltiTools.getInstance());
            verify(logger).log(eq(Level.WARNING), contains("update"), same(updateFailure));
            verify(logger).log(eq(Level.WARNING), contains("event bus"), same(eventBusFailure));
        } finally {
            setField("ultiTools", previous);
        }
    }
}
