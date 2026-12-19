package com.ultikits.ultitools.manager;

import static com.ultikits.ultitools.exceptions.DiagnosticAssertions.assertDiagnostic;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockito.Answers;
import org.mockito.MockedStatic;

import com.google.gson.JsonObject;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.ComponentScan;
import com.ultikits.ultitools.annotations.EnableAutoRegister;
import com.ultikits.ultitools.command.BrigadierCommand;
import com.ultikits.ultitools.commands.tabcomplete.TabCompletionManager;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.events.EventBus;
import com.ultikits.ultitools.events.EventPriority;
import com.ultikits.ultitools.events.ModuleEvent;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.websocket.PanelResponderRegistry;

import io.papermc.paper.plugin.lifecycle.event.LifecycleEventManager;

/**
 * UltiTools-Reborn#562 item 2, the tracer of follow-up 3 batch 5: when a newer copy of a loaded module
 * supersedes the older one through {@link PluginManager#register(UltiToolsPlugin)}, the framework
 * releases every registration recorded against the older copy -- panel responders, EventBus
 * subscriptions, tab completers -- before the newer copy's container refresh and {@code
 * registerSelf()}, so the newer copy can claim the panel message types the older copy held. The
 * older copy gets those registrations back only if loading fails before {@code registerSelf()}
 * returns true. A later command registration failure can leave both copies unloaded.
 * <p>
 * Before the fix the newer copy's {@code registerSelf()} ran while the older copy still held its
 * responder type, so the newer copy was refused with "already owned by module" and did not load; and
 * a newer copy that failed after registering a subscription or a completer left them registered,
 * answering from a closed container.
 */
@DisplayName("A newer copy takes over the older copy's registrations on successful activation (#562)")
@Timeout(value = 30, unit = TimeUnit.SECONDS)
class SupersedeRegistrationHandoverTracerTest {

    private static final int CURRENT_API_VERSION = 625;
    private static final String TYPE = "m.query";
    private static final String COMPLETER = "@m-handover";

    private PluginManager pluginManager;
    private EventBus eventBus;
    private PanelResponderRegistry responders;
    private MockedStatic<UltiTools> ultiToolsStatic;
    private final List<LogRecord> bukkitLogs = new ArrayList<>();
    private Handler captureHandler;

    /** The event both copies subscribe to. */
    public static class HandoverEvent extends ModuleEvent {
    }

    @BeforeEach
    void setUp() {
        com.ultikits.ultitools.utils.MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        MockBukkit.createMockPlugin();
        eventBus = new EventBus();
        responders = new PanelResponderRegistry();
        UltiTools ultiTools = mock(UltiTools.class);
        DependenceManagers dependenceManagers = mock(DependenceManagers.class);
        lenient().when(dependenceManagers.getContext()).thenReturn(new SimpleContainer());
        lenient().when(ultiTools.getDependenceManagers()).thenReturn(dependenceManagers);
        lenient().when(ultiTools.getLogger()).thenReturn(mock(Logger.class));
        lenient().when(ultiTools.getDataStore()).thenReturn(mock(DataStore.class, Answers.CALLS_REAL_METHODS));
        lenient().when(ultiTools.getConfigManager()).thenReturn(mock(ConfigManager.class));
        lenient().when(ultiTools.getEventBus()).thenReturn(eventBus);
        lenient().when(ultiTools.getPanelResponderRegistry()).thenReturn(responders);
        ultiToolsStatic = mockStatic(UltiTools.class);
        ultiToolsStatic.when(UltiTools::getInstance).thenReturn(ultiTools);
        ultiToolsStatic.when(UltiTools::getPluginVersion).thenReturn(CURRENT_API_VERSION);
        pluginManager = new PluginManager();
        lenient().when(ultiTools.getPluginManager()).thenReturn(pluginManager);

        captureHandler = new Handler() {
            @Override
            public void publish(LogRecord logRecord) {
                bukkitLogs.add(logRecord);
            }

            @Override
            public void flush() {
                // records are appended straight to the list
            }

            @Override
            public void close() {
                // nothing to release
            }
        };
        Bukkit.getLogger().addHandler(captureHandler);
    }

    @AfterEach
    void tearDown() {
        Bukkit.getLogger().removeHandler(captureHandler);
        TabCompletionManager.getInstance().unregister(COMPLETER);
        eventBus.shutdown();
        responders.shutdown();
        if (ultiToolsStatic != null) {
            ultiToolsStatic.close();
        }
        com.ultikits.ultitools.utils.MockBukkitHelper.safeUnmock();
    }

    private static UltiToolsPlugin module(String version) {
        return module(UltiToolsPlugin.class, version);
    }

    private static UltiToolsPlugin module(Class<? extends UltiToolsPlugin> type, String version) {
        UltiToolsPlugin plugin = mock(type);
        lenient().when(plugin.getPluginName()).thenReturn("M");
        lenient().when(plugin.getMainClass()).thenReturn("com.example.M");
        lenient().when(plugin.getVersion()).thenReturn(version);
        lenient().when(plugin.getMinUltiToolsVersion()).thenReturn(CURRENT_API_VERSION);
        return plugin;
    }

    private static Function<JsonObject, CompletableFuture<JsonObject>> answering(String copy) {
        return data -> {
            JsonObject reply = new JsonObject();
            reply.addProperty("copy", copy);
            return CompletableFuture.completedFuture(reply);
        };
    }

    /** Registers, through the ordinary name-only APIs, what one copy of M registers while it loads. */
    private void registerAs(String copy, AtomicInteger calls) {
        eventBus.subscribe(HandoverEvent.class, EventPriority.NORMAL, false, "M",
                (HandoverEvent event) -> calls.incrementAndGet());
        TabCompletionManager.getInstance().register(COMPLETER, context -> Collections.singletonList(copy));
        responders.registerResponder(TYPE, answering(copy), "M");
    }

    private String answer() throws Exception {
        return responders.dispatch(TYPE, new JsonObject(), "r").get(5, TimeUnit.SECONDS).getAsJsonObject().get("copy").getAsString();
    }

    private String completion() {
        return TabCompletionManager.getInstance().getCompleter(COMPLETER).complete(null).get(0);
    }

    private List<String> warnings() {
        List<String> messages = new ArrayList<>();
        for (LogRecord logRecord : bukkitLogs) {
            if (logRecord.getLevel().intValue() >= Level.WARNING.intValue() && logRecord.getMessage() != null) {
                messages.add(logRecord.getMessage());
            }
        }
        return messages;
    }

    private UltiToolsPlugin loadOlderCopy(AtomicInteger olderCalls) throws Exception {
        UltiToolsPlugin older = module("1.0.0");
        when(older.registerSelf()).thenAnswer(invocation -> {
            registerAs("v1", olderCalls);
            return true;
        });
        assertThat(pluginManager.register(older)).isTrue();
        return older;
    }

    @Test
    @DisplayName("the newer copy claims the responder type, subscription and completer its older copy held")
    void newerCopyClaimsWhatTheOlderCopyHeld() throws Exception {
        AtomicInteger olderCalls = new AtomicInteger();
        AtomicInteger newerCalls = new AtomicInteger();
        UltiToolsPlugin older = loadOlderCopy(olderCalls);
        UltiToolsPlugin newer = module("2.0.0");
        when(newer.isNewerVersionThan(older)).thenReturn(true);
        AtomicBoolean typeFreeWhenNewerRegisters = new AtomicBoolean();
        AtomicBoolean completerFreeWhenNewerRegisters = new AtomicBoolean();
        AtomicInteger olderCallsSeenByNewer = new AtomicInteger(-1);
        when(newer.registerSelf()).thenAnswer(invocation -> {
            typeFreeWhenNewerRegisters.set(!responders.hasResponder(TYPE));
            completerFreeWhenNewerRegisters.set(TabCompletionManager.getInstance().getCompleter(COMPLETER) == null);
            eventBus.publish(new HandoverEvent());
            olderCallsSeenByNewer.set(olderCalls.get());
            registerAs("v2", newerCalls);
            return true;
        });

        boolean loaded = pluginManager.register(newer);

        assertThat(loaded).as("the newer copy is not refused for the type its older copy held").isTrue();
        assertThat(pluginManager.getPluginList()).containsExactly(newer);
        assertThat(typeFreeWhenNewerRegisters.get())
                .as("the older copy's responder type is released before the newer copy's registerSelf()").isTrue();
        assertThat(completerFreeWhenNewerRegisters.get())
                .as("the older copy's completer is released before the newer copy's registerSelf()").isTrue();
        assertThat(olderCallsSeenByNewer.get())
                .as("the older copy's subscription no longer receives events while the newer copy loads").isZero();
        assertThat(answer()).as("the panel type answers with the newer copy's responder").isEqualTo("v2");
        assertThat(completion()).isEqualTo("v2");
        eventBus.publish(new HandoverEvent());
        assertThat(olderCalls.get()).as("the older copy's subscription is gone").isZero();
        assertThat(newerCalls.get()).isEqualTo(1);
        assertThat(warnings()).noneSatisfy(message -> assertThat(message)
                .startsWith("[" + ErrorCode.PLUGIN_LOAD_FAILED.getFormattedCode() + "]"));
    }

    @EnableAutoRegister(eventListener = false)
    @ComponentScan(basePackages = "com.ultikits.testfixtures.handoverempty")
    static final class CommandModule extends UltiToolsPlugin {
    }

    @Test
    @DisplayName("a command failure after successful activation leaves both copies unloaded (#1483)")
    @SuppressWarnings("removal")
    void commandFailureAfterActivationLeavesBothCopiesUnloaded() throws Exception {
        AtomicInteger olderCalls = new AtomicInteger();
        AtomicInteger newerCalls = new AtomicInteger();
        UltiToolsPlugin older = loadOlderCopy(olderCalls);
        UltiToolsPlugin newer = module(CommandModule.class, "2.0.0");
        when(newer.isNewerVersionThan(older)).thenReturn(true);
        doCallRealMethod().when(newer).setContext(any());
        when(newer.getContext()).thenCallRealMethod();
        when(newer.getBeanRegistry()).thenCallRealMethod();

        var framework = UltiTools.getInstance();
        when(framework.getCommandManager()).thenReturn(new CommandManager());
        doReturn(mock(LifecycleEventManager.class)).when(framework).getLifecycleManager();
        BrigadierCommand broken = mock(BrigadierCommand.class);
        when(broken.node()).thenThrow(new IllegalStateException("command tree failed"));
        when(newer.registerSelf()).thenAnswer(invocation -> {
            registerAs("v2", newerCalls);
            newer.getBeanRegistry().registerSingleton("broken", broken);
            return true;
        });

        assertThat(pluginManager.register(newer)).isFalse();

        var order = inOrder(older, newer, broken);
        order.verify(newer).registerSelf();
        order.verify(older).unregisterSelf();
        order.verify(broken).node();
        order.verify(newer).unregisterSelf();
        assertThat(pluginManager.getPluginList()).isEmpty();
        assertThat(responders.hasResponder(TYPE)).isFalse();
        assertThat(TabCompletionManager.getInstance().getCompleter(COMPLETER)).isNull();
        eventBus.publish(new HandoverEvent());
        assertThat(olderCalls.get()).isZero();
        assertThat(newerCalls.get()).isZero();
    }

    @Test
    @DisplayName("a newer copy whose registerSelf() returns false gives every registration back to the older copy")
    void newerCopyReturningFalseGivesTheRegistrationsBack() throws Exception {
        AtomicInteger olderCalls = new AtomicInteger();
        AtomicInteger newerCalls = new AtomicInteger();
        UltiToolsPlugin older = loadOlderCopy(olderCalls);
        UltiToolsPlugin newer = module("2.0.0");
        when(newer.isNewerVersionThan(older)).thenReturn(true);
        when(newer.getContext()).thenReturn(new SimpleContainer());
        when(newer.registerSelf()).thenAnswer(invocation -> {
            registerAs("v2", newerCalls);
            return false;
        });

        boolean loaded = pluginManager.register(newer);

        assertOlderCopyWhole(loaded, older, olderCalls, newerCalls);
        assertThat(warnings()).anySatisfy(message -> assertDiagnostic(message, ErrorCode.PLUGIN_LOAD_FAILED,
                "Module 'M' (version 2.0.0)", "registerSelf() returned false"));
    }

    @Test
    @DisplayName("a newer copy whose registerSelf() throws gives every registration back to the older copy")
    void newerCopyThrowingGivesTheRegistrationsBack() throws Exception {
        AtomicInteger olderCalls = new AtomicInteger();
        AtomicInteger newerCalls = new AtomicInteger();
        UltiToolsPlugin older = loadOlderCopy(olderCalls);
        UltiToolsPlugin newer = module("2.0.0");
        when(newer.isNewerVersionThan(older)).thenReturn(true);
        when(newer.registerSelf()).thenAnswer(invocation -> {
            registerAs("v2", newerCalls);
            throw new IllegalStateException("newer copy failed to start");
        });

        boolean loaded = pluginManager.register(newer);

        assertOlderCopyWhole(loaded, older, olderCalls, newerCalls);
        assertThat(warnings()).anySatisfy(message -> assertDiagnostic(message, ErrorCode.PLUGIN_LOAD_FAILED,
                "Module 'M' failed during registration", "newer copy failed to start"));
    }

    @Test
    @DisplayName("a newer copy whose container cannot be built gives every registration back to the older copy")
    void newerCopyFailingInAssemblyGivesTheRegistrationsBack() throws Exception {
        // Gate-1 probe of 17-79 (G1-03): the assembly catch of register(UltiToolsPlugin).
        AtomicInteger olderCalls = new AtomicInteger();
        UltiToolsPlugin older = loadOlderCopy(olderCalls);
        UltiToolsPlugin newer = module("2.0.0");
        when(newer.isNewerVersionThan(older)).thenReturn(true);
        doThrow(new IllegalStateException("container assembly failed")).when(newer).setContext(any());

        boolean loaded = pluginManager.register(newer);

        assertThat(loaded).isFalse();
        assertThat(pluginManager.getPluginList()).containsExactly(older);
        assertThat(answer()).isEqualTo("v1");
        assertThat(completion()).isEqualTo("v1");
        eventBus.publish(new HandoverEvent());
        assertThat(olderCalls.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("restored EventBus handlers keep their dispatch order among other modules' handlers, without duplicates")
    void restoredHandlersKeepTheirOrder() throws Exception {
        // Gate-1 probe of 17-79 (G1-03): the older copy's handlers A1 and A2 interleaved with another
        // module's B and C (C at a higher priority).
        List<String> order = Collections.synchronizedList(new ArrayList<>());
        UltiToolsPlugin older = module("1.0.0");
        when(older.registerSelf()).thenAnswer(invocation -> {
            eventBus.subscribe(HandoverEvent.class, EventPriority.NORMAL, false, "M",
                    (HandoverEvent event) -> order.add("A1"));
            return true;
        });
        assertThat(pluginManager.register(older)).isTrue();
        eventBus.subscribe(HandoverEvent.class, EventPriority.NORMAL, false, "Other",
                (HandoverEvent event) -> order.add("B"));
        eventBus.subscribe(HandoverEvent.class, EventPriority.NORMAL, false, "M", older,
                (HandoverEvent event) -> order.add("A2"));
        eventBus.subscribe(HandoverEvent.class, EventPriority.HIGH, false, "Other",
                (HandoverEvent event) -> order.add("C"));
        eventBus.publish(new HandoverEvent());
        List<String> before = new ArrayList<>(order);
        order.clear();
        UltiToolsPlugin newer = module("2.0.0");
        when(newer.isNewerVersionThan(older)).thenReturn(true);
        when(newer.registerSelf()).thenAnswer(invocation -> {
            eventBus.subscribe(HandoverEvent.class, EventPriority.NORMAL, false, "M",
                    (HandoverEvent event) -> order.add("N"));
            return false;
        });

        assertThat(pluginManager.register(newer)).isFalse();
        eventBus.publish(new HandoverEvent());

        assertThat(before).containsExactly("A1", "B", "A2", "C");
        assertThat(order).as("same handlers, same order, nothing of the failed copy").isEqualTo(before);
    }

    private void assertOlderCopyWhole(boolean loaded, UltiToolsPlugin older, AtomicInteger olderCalls,
            AtomicInteger newerCalls) throws Exception {
        assertThat(loaded).isFalse();
        assertThat(pluginManager.getPluginList()).as("the older copy stays loaded").containsExactly(older);
        assertThat(answer()).as("the panel type answers with the older copy's responder, as before").isEqualTo("v1");
        assertThat(completion()).as("the completer is the older copy's again").isEqualTo("v1");
        eventBus.publish(new HandoverEvent());
        assertThat(olderCalls.get()).as("the older copy's subscription receives events again").isEqualTo(1);
        assertThat(newerCalls.get()).as("nothing the failed newer copy subscribed stays behind").isZero();

        pluginManager.unregister(older);
        assertThat(responders.hasResponder(TYPE)).as("the restored registrations still belong to the older copy")
                .isFalse();
        assertThat(TabCompletionManager.getInstance().getCompleter(COMPLETER)).isNull();
    }
}
