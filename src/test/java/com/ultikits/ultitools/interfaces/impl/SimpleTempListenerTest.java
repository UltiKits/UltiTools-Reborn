package com.ultikits.ultitools.interfaces.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.function.Function;

import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.EventExecutor;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;

import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.interfaces.TempEventHandler;
import com.ultikits.ultitools.interfaces.TempListener;
import com.ultikits.ultitools.utils.TestHelper;

@ExtendWith(MockBukkitHelper.ServerStateExtension.class)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class SimpleTempListenerTest {

    private static UltiTools originalInstance;
    private static Server mockServer;
    private static PluginManager mockPluginManager;

    @BeforeAll
    @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
    static void setUpClass() throws Exception {
        // Mock Server and PluginManager
        if (Bukkit.getServer() == null) {
            mockServer = mock(Server.class);
            java.util.logging.Logger mockLogger = mock(java.util.logging.Logger.class);
            when(mockServer.getLogger()).thenReturn(mockLogger);
            org.mockito.Mockito.lenient().when(mockServer.getVersion()).thenReturn("MockBukkit (MC: 1.21.11)");
            org.mockito.Mockito.lenient().when(mockServer.getBukkitVersion()).thenReturn("1.21.11-R0.1-SNAPSHOT");
            Bukkit.setServer(mockServer);
        } else {
            mockServer = Bukkit.getServer();
        }
        
        mockPluginManager = mock(PluginManager.class);
        when(mockServer.getPluginManager()).thenReturn(mockPluginManager);

        // Mock UltiTools singleton
        Field instanceField = UltiTools.class.getDeclaredField("ultiTools");
        instanceField.setAccessible(true);
        originalInstance = (UltiTools) instanceField.get(null);
        
        UltiTools mockUltiTools = mock(UltiTools.class);
        instanceField.set(null, mockUltiTools);
    }

    @AfterAll
    static void tearDownClass() throws Exception {
        Field instanceField = UltiTools.class.getDeclaredField("ultiTools");
        instanceField.setAccessible(true);
        instanceField.set(null, originalInstance);
    }

    @BeforeEach
    void setUp() {
        reset(mockPluginManager);
    }

    @Test
    void testRegisterAndHandle() throws Exception {
        // Arrange
        TempEventHandler<PlayerJoinEvent> mockHandler = mock(TempEventHandler.class);
        when(mockHandler.handle(any())).thenReturn(true); // Return true to unregister
        
        SimpleTempListener<PlayerJoinEvent> listener = new SimpleTempListener<>(PlayerJoinEvent.class, EventPriority.NORMAL, mockHandler, e -> true);
        
        // Act
        listener.register();
        
        // Assert registration
        ArgumentCaptor<EventExecutor> executorCaptor = ArgumentCaptor.forClass(EventExecutor.class);
        verify(mockPluginManager).registerEvent(eq(PlayerJoinEvent.class), eq(listener), eq(EventPriority.NORMAL), executorCaptor.capture(), any(Plugin.class));
        
        // Simulate event execution
        PlayerJoinEvent mockEvent = mock(PlayerJoinEvent.class);
        executorCaptor.getValue().execute(listener, mockEvent);
        
        // Verify handler called
        verify(mockHandler).handle(mockEvent);
        
        reset(mockPluginManager);
        listener.register();
        verify(mockPluginManager).registerEvent(eq(PlayerJoinEvent.class), eq(listener), eq(EventPriority.NORMAL),
                any(EventExecutor.class), any(Plugin.class));
        listener.unregister();
    }

    @Test
    void testFilter() throws Exception {
        // Arrange
        TempEventHandler<PlayerJoinEvent> mockHandler = mock(TempEventHandler.class);
        Function<PlayerJoinEvent, Boolean> filter = event -> false; // Filter out everything
        
        SimpleTempListener<PlayerJoinEvent> listener = new SimpleTempListener<>(PlayerJoinEvent.class, EventPriority.NORMAL, mockHandler, filter);
        
        // Act
        listener.register();
        
        ArgumentCaptor<EventExecutor> executorCaptor = ArgumentCaptor.forClass(EventExecutor.class);
        verify(mockPluginManager).registerEvent(eq(PlayerJoinEvent.class), eq(listener), eq(EventPriority.NORMAL), executorCaptor.capture(), any(Plugin.class));
        
        PlayerJoinEvent mockEvent = mock(PlayerJoinEvent.class);
        executorCaptor.getValue().execute(listener, mockEvent);
        
        // Assert
        verify(mockHandler, never()).handle(any());
        listener.unregister();
    }

    @Test
    void failedBukkitRegistrationCanBeRetried() {
        var listener = TempListener.common(PlayerJoinEvent.class).eventHandler(event -> false).build();
        var failure = new IllegalStateException("plugin disabled");
        doThrow(failure).doNothing().when(mockPluginManager).registerEvent(eq(PlayerJoinEvent.class),
                eq(listener), eq(EventPriority.NORMAL), any(EventExecutor.class), any(Plugin.class));

        assertThatThrownBy(listener::register).isSameAs(failure);
        listener.register();
        listener.register();
        verify(mockPluginManager, times(2)).registerEvent(eq(PlayerJoinEvent.class),
                eq(listener), eq(EventPriority.NORMAL), any(EventExecutor.class), any(Plugin.class));
        listener.unregister();
    }
    
    @Test
    void builderPathShouldProduceListenerWithFilterPriorityAndHandler() {
        // Arrange
        Function<Event, Boolean> filter = e -> true;
        TempEventHandler<Event> handler = mock(TempEventHandler.class);

        // Act - pin the .common(...).filter(...).build() construction path specifically,
        // rather than duplicating the direct-constructor coverage above.
        TempListener listener = TempListener.common(Event.class)
                .priority(EventPriority.HIGH)
                .filter(filter)
                .eventHandler(handler)
                .build();

        // Assert
        assertThat(listener).isInstanceOf(SimpleTempListener.class);
        SimpleTempListener<?> simple = (SimpleTempListener<?>) listener;
        assertThat(simple.getFilter()).isEqualTo(filter);
        assertThat(simple.getPriority()).isEqualTo(EventPriority.HIGH);
        assertThat(simple.getEventHandler()).isEqualTo(handler);
    }

    @Test
    void registerWithoutEventHandlerShouldFailWithDescriptiveMessage() {
        // Arrange - direct construction, eventHandler intentionally left null
        SimpleTempListener<Event> listener = new SimpleTempListener<>(Event.class, EventPriority.NORMAL, null, e -> true);

        // Act + Assert
        assertThatThrownBy(listener::register)
                .isNotInstanceOf(NullPointerException.class)
                .hasMessageContaining("eventHandler");
    }

    @Test
    void registerWithoutEventClassShouldFailWithDescriptiveMessage() {
        // Arrange - direct construction, eventClass intentionally left null
        TempEventHandler<Event> handler = mock(TempEventHandler.class);
        SimpleTempListener<Event> listener = new SimpleTempListener<>(null, EventPriority.NORMAL, handler, e -> true);

        // Act + Assert
        assertThatThrownBy(listener::register)
                .isNotInstanceOf(NullPointerException.class)
                .hasMessageContaining("eventClass");
    }
}
