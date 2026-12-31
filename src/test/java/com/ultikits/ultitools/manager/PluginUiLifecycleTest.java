package com.ultikits.ultitools.manager;

import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import com.ultikits.testfixtures.uiwiring.UiWiringBean;
import com.ultikits.testfixtures.uiwiring.UiWiringModule;
import com.ultikits.testfixtures.hostservices.async.AsyncHostServicesPlugin;
import com.ultikits.testfixtures.hostservices.required.RequiredUiPlugin;
import com.ultikits.testfixtures.hostservices.tasks.HostServicesPlugin;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.Scheduled;
import com.ultikits.ultitools.api.ExternalPluginAdapter;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.item.ItemRenderer;
import com.ultikits.ultitools.scheduling.ManualScheduler;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.TaskContext;
import com.ultikits.ultitools.scheduling.TaskState;
import com.ultikits.ultitools.scheduling.internal.PaperBackend;
import com.ultikits.ultitools.scheduling.internal.PaperSchedulerEngine;
import com.ultikits.ultitools.scheduling.Ticks;
import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Form;
import com.ultikits.ultitools.ui.TextInput;
import com.ultikits.ultitools.ui.layout.FormPage;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.UiPage;
import com.ultikits.ultitools.ui.dialog.ButtonRole;
import com.ultikits.ultitools.ui.dialog.DialogModel;
import com.ultikits.ultitools.ui.dialog.DialogTicket;
import com.ultikits.ultitools.ui.layout.Controls;
import com.ultikits.ultitools.ui.layout.Theme;
import com.ultikits.ultitools.ui.BindingMode;
import com.ultikits.ultitools.ui.CloseReason;
import com.ultikits.ultitools.ui.Confirm;
import com.ultikits.ultitools.ui.Tone;
import com.ultikits.ultitools.ui.ContainerSpec;
import com.ultikits.ultitools.ui.Disposition;
import com.ultikits.ultitools.ui.EndOutcome;
import com.ultikits.ultitools.ui.Grid;
import com.ultikits.ultitools.ui.GridSession;
import com.ultikits.ultitools.ui.RecordingScheduler;
import com.ultikits.ultitools.ui.SlotContainer;
import com.ultikits.ultitools.ui.StoreAnswer;
import com.ultikits.ultitools.ui.UiResult;
import com.ultikits.ultitools.ui.UiService;
import com.ultikits.ultitools.ui.layout.DialogImages;
import com.ultikits.ultitools.ui.UiSession;
import com.ultikits.ultitools.ui.container.UiUnloadTestAccess;
import com.ultikits.ultitools.ui.dialog.DialogPresenter;
import com.ultikits.ultitools.utils.ReflectionUtil;
import com.ultikits.ultitools.utils.FrameworkSchedulerTestSession;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.MockedStatic;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@Timeout(value = 25, unit = TimeUnit.SECONDS)
class PluginUiLifecycleTest {
    @TempDir Path temporary;
    private final DialogPresenter.Capture capture = mock(DialogPresenter.Capture.class);
    private ServerMock server;
    private ManualScheduler.Engine clock;
    private SimpleContainer parent;
    private UiManager ui;
    private PluginManager plugins;
    private TaskManager tasks;
    private FrameworkSchedulerTestSession rootScheduler;
    private MockedStatic<UltiTools> singleton;
    private final List<PluginManagerFirstAssemblyTest.FixtureJarClassLoader> loaders = new ArrayList<>();

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        clock = new ManualScheduler.Engine();
        parent = new SimpleContainer();
        rootScheduler = new FrameworkSchedulerTestSession();
        parent.registerType(Scheduler.class, rootScheduler.scheduler());
        UltiTools framework = mock(UltiTools.class);
        DependenceManagers dependencies = mock(DependenceManagers.class);
        Messages messages = mock(Messages.class);
        when(messages.render(any(Text.class), any(Audience.class))).thenReturn(Component.text("UI"));
        ui = spy(UiManager.create(new RecordingScheduler(clock.scheduler("FrameworkUi")), messages, mock(ItemRenderer.class),
                Logger.getAnonymousLogger(), Thread.currentThread(), capture));
        when(dependencies.getContext()).thenReturn(parent);
        when(dependencies.getUiManager()).thenReturn(ui);
        when(framework.getDependenceManagers()).thenReturn(dependencies);
        when(framework.getDataFolder()).thenReturn(temporary.toFile());
        when(framework.getLogger()).thenReturn(Logger.getAnonymousLogger());
        when(framework.getDataStore()).thenReturn(mock(DataStore.class, CALLS_REAL_METHODS));
        when(framework.getConfigManager()).thenReturn(mock(ConfigManager.class));
        when(framework.getCommandManager()).thenReturn(mock(CommandManager.class));
        when(framework.getListenerManager()).thenReturn(mock(ListenerManager.class));
        when(framework.getConfig()).thenReturn(new YamlConfiguration());
        singleton = mockStatic(UltiTools.class, CALLS_REAL_METHODS);
        singleton.when(UltiTools::getInstance).thenReturn(framework);
        singleton.when(UltiTools::getPluginVersion).thenReturn(700);
        plugins = new PluginManager();
        when(framework.getPluginManager()).thenReturn(plugins);
        tasks = spy(new TaskManager(MockBukkit.createMockPlugin()));
        ReflectionUtil.setFieldValue(plugins, "taskManager", tasks);
        ReflectionUtil.setFieldValue(plugins, "uiManager", ui);
    }

    @AfterEach
    void tearDown() throws Exception {
        try {
            ui.close();
            parent.close();
            rootScheduler.close();
            for (PluginManagerFirstAssemblyTest.FixtureJarClassLoader loader : loaders) { loader.close(); }
            clock.close();
        } finally {
            if (singleton != null) { singleton.close(); }
            MockBukkit.unmock();
        }
    }

    @Test
    void externalConstructorGetsItsOwnSchedulerInsteadOfTheRoots() {
        var plugin = connectExternal(HostServicesPlugin.class);
        try {
            assertThat(UltiToolsAPI.getBeanRegistry(plugin).getBean(DialogImages.class)).isNotNull();
            assertThat(plugin.probe.scheduler).isNotSameAs(parent.getBean(Scheduler.class));
            assertThat(plugin.probe.scheduler.owner()).isEqualTo(plugin.getName());
        } finally {
            UltiToolsAPI.disconnect(plugin);
        }
    }

    @Test
    void disconnectStopsBothKindsOfTasksAndRejectsFurtherSubmissions() {
        var plugin = connectExternal(HostServicesPlugin.class);
        var probe = plugin.probe;
        var injectedRuns = new AtomicInteger();
        var repeating = probe.scheduler.global().runRepeating(Ticks.of(1), Ticks.of(1), task -> injectedRuns.incrementAndGet());
        try {
            server.getScheduler().performTicks(3);
            assertThat(injectedRuns).hasValue(3);
            assertThat(probe.annotatedRuns).isEqualTo(3);
        } finally {
            UltiToolsAPI.disconnect(plugin);
        }
        server.getScheduler().performTicks(3);
        assertThat(injectedRuns).hasValue(3);
        assertThat(probe.annotatedRuns).isEqualTo(3);
        assertThat(repeating.state()).isEqualTo(TaskState.CANCELLED);
        assertRetired(probe.scheduler);
        assertThat(parent.getBean(Scheduler.class).global().run(injectedRuns::incrementAndGet).state())
                .isEqualTo(TaskState.SCHEDULED);
    }

    @Test
    void disconnectStopsAnnotatedAndInjectedAsyncTasks() throws Exception {
        var queued = new ArrayList<Runnable>();
        var backend = mock(PaperBackend.class);
        when(backend.async(any(), anyLong())).thenAnswer(invocation -> {
            Consumer<ScheduledTask> callback = invocation.getArgument(0);
            var backendTask = mock(ScheduledTask.class);
            queued.add(() -> callback.accept(backendTask));
            return backendTask;
        });
        var host = MockBukkit.createMockPlugin();
        ReflectionUtil.setFieldValue(plugins, "taskManager", new TaskManager(
                new PaperSchedulerEngine(host, host.getLogger(), backend)));
        var plugin = connectExternal(AsyncHostServicesPlugin.class);
        var injectedRuns = new AtomicInteger();
        var repeating = plugin.scheduler.async()
                .runRepeating(Ticks.TICK, Ticks.TICK, task -> injectedRuns.incrementAndGet());
        try {
            assertThat(queued).hasSize(2);
            List.copyOf(queued).forEach(Runnable::run);
            assertThat(injectedRuns).hasValue(1);
            assertThat(plugin.annotatedRuns).hasValue(1);
            assertThat(queued).hasSize(4);
        } finally {
            UltiToolsAPI.disconnect(plugin);
        }
        List.copyOf(queued.subList(2, 4)).forEach(Runnable::run);
        assertThat(injectedRuns).hasValue(1);
        assertThat(plugin.annotatedRuns).hasValue(1);
        assertThat(queued).hasSize(4);
        assertThat(repeating.state()).isEqualTo(TaskState.CANCELLED);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void directAndInheritedThemesReachBothConsumers(boolean moduleHost) throws Exception {
        List<DialogModel> models;
        if (moduleHost) {
            var module = load(null, false);
            try { models = exerciseLayout(injected(module)); }
            finally { plugins.unregister(module); }
        } else {
            var plugin = connectExternal(RequiredUiPlugin.class);
            try { models = exerciseLayout(plugin.ui); }
            finally { UltiToolsAPI.disconnect(plugin); }
        }
        assertThat(models).extracting(DialogModel::theme).containsExactly(Theme.LIGHT,Theme.DARK,null);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void sensitiveFieldsAndDiscardWorkForBothConsumers(boolean moduleHost) throws Exception {
        UiSession<String> session;
        if (moduleHost) {
            var module = load(null, false);
            try { session = exerciseDiscard(injected(module)); }
            finally { plugins.unregister(module); }
        } else {
            var plugin = connectExternal(RequiredUiPlugin.class);
            try { session = exerciseDiscard(plugin.ui); }
            finally { UltiToolsAPI.disconnect(plugin); }
        }
        assertThat(session.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Completed<>("back"));
    }

    private UiSession<String> exerciseDiscard(UiService service) {
        var viewer = server.addPlayer();
        var ticket = new AtomicReference<DialogTicket>();
        var model = new AtomicReference<DialogModel>();
        doAnswer(call -> {
            ticket.set(call.getArgument(2));
            model.set(call.getArgument(1));
            return null;
        }).when(capture).presentLayout(any(), any(), any(), any(), any(), any());
        var title = Text.plain("Entry");
        var field = TextInput.builder("code", title).sensitive().build();
        assertThat(field.sensitive()).isTrue();
        var form = Form.builder(title).input(field).build();
        var layout = FormPage.of(form, values -> values.get(field))
                .belowDiscarding("back", Controls.button(title, "back")).build();
        var session = service.show(viewer, layout);
        clock.advanceTicks(2);
        ticket.get().accept(model.get().buttons().getLast().role(), null, viewer);
        clock.advanceTicks(2);
        return session;
    }

    private List<DialogModel> exerciseLayout(UiService service) {
        var viewer = server.addPlayer();
        var ticket = new AtomicReference<DialogTicket>();
        var models = new ArrayList<DialogModel>();
        doAnswer(call -> { ticket.set(call.getArgument(2)); return null; })
                .when(capture).presentLayout(any(),any(),any(),any(),any(),any());
        doAnswer(call -> { models.add(call.getArgument(1)); ticket.set(call.getArgument(2)); return null; })
                .when(capture).present(any(),any(),any(),any());
        var title = Text.plain("Visit");
        var layout = Layout.<Boolean>builder(title).root(Controls.button(title,true)).build();
        var session = service.show(viewer,layout);
        clock.advanceTicks(2);
        assertThat(session.wasShown()).isTrue();
        ticket.get().accept(new ButtonRole.Pick(0),null,viewer);
        clock.advanceTicks(2);
        assertThat(session.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Completed<>(true));
        var field = TextInput.builder("name", title).build();
        var form = Form.builder(title).input(field).build();
        var packed = service.show(viewer, FormPage.of(form, values -> "Hello " + values.get(field)).build());
        clock.advanceTicks(2);
        assertThat(packed.wasShown()).isTrue();
        var response = mock(io.papermc.paper.dialog.DialogResponseView.class);
        when(response.getText("i0")).thenReturn("Sam");
        ticket.get().accept(new ButtonRole.Submit(), response, viewer);
        clock.advanceTicks(2);
        assertThat(packed.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Completed<>("Hello Sam"));
        for (var confirm : List.of(Confirm.builder(title).build(), Confirm.builder(title).theme(Theme.DARK).build())) {
            UiPage.of(false).<Boolean>view(next -> next ? confirm : layout)
                    .on((next,answer) -> UiPage.next(true)).show(service,viewer);
            clock.advanceTicks(2);
            ticket.get().accept(new ButtonRole.Pick(0),null,viewer);
            clock.advanceTicks(2);
        }
        service.show(viewer,Confirm.builder(title).build());
        clock.advanceTicks(2);
        return models;
    }

    @Test
    void externalConstructorCanRequireUiService() {
        var plugin = connectExternal(RequiredUiPlugin.class);
        try {
            assertThat(plugin.ui.owner()).isEqualTo(plugin.getName());
        } finally {
            UltiToolsAPI.disconnect(plugin);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void confirmationOrderPreservesAnswersForBothHosts(boolean moduleHost) throws Exception {
        var expected = List.of(new UiResult.Completed<>(false), new UiResult.Completed<>(true));
        if (moduleHost) {
            var module = load(null, false);
            try { assertThat(exerciseConfirmations(injected(module))).isEqualTo(expected); }
            finally { plugins.unregister(module); }
        } else {
            var plugin = connectExternal(RequiredUiPlugin.class);
            try { assertThat(exerciseConfirmations(plugin.ui)).isEqualTo(expected); }
            finally { UltiToolsAPI.disconnect(plugin); }
        }
    }

    private List<UiResult<Boolean>> exerciseConfirmations(UiService service) {
        var results = new ArrayList<UiResult<Boolean>>();
        var viewer = server.addPlayer();
        var ticket = new AtomicReference<DialogTicket>();
        var frame = new AtomicReference<DialogModel>();
        doAnswer(call -> {
            frame.set(call.getArgument(1));
            ticket.set(call.getArgument(2));
            return null;
        }).when(capture).present(any(), any(), any(), any());
        var title = Text.plain("Delete?");
        var safe = Confirm.builder(title).cancelFirst().build();
        var optOut = Confirm.builder(title).cancelFirst(false).yesTone(Tone.DANGER).build();
        assertThat(safe.cancelFirst()).isTrue();
        assertThat(optOut.cancelFirst()).isFalse();
        for (var confirm : List.of(safe, optOut)) {
            var session = service.show(viewer, confirm);
            clock.advanceTicks(2);
            ticket.get().accept(frame.get().buttons().getFirst().role(), null, viewer);
            clock.advanceTicks(2);
            results.add(session.result().toCompletableFuture().getNow(null));
        }
        return results;
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void hostEndsUiThenTasksBeforePreDestroy(boolean moduleHost) throws Exception {
        if (moduleHost) {
            var module = load(null, false);
            var order = new ArrayList<String>();
            module.getClass().getField("destroyObserver").set(module, (Runnable) () -> order.add("destroy"));
            assertTeardownOrder(module.getContext().getBean(Scheduler.class), injected(module), order,
                    () -> plugins.unregister(module));
        } else {
            var plugin = connectExternal(HostServicesPlugin.class);
            var order = new ArrayList<String>();
            plugin.onDestroy = () -> order.add("destroy");
            assertTeardownOrder(plugin.probe.scheduler, plugin.probe.ui, order, () -> UltiToolsAPI.disconnect(plugin));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void unloadFinishesOrderedWritesOfClosingScreensBeforePreDestroy(boolean moduleHost) throws Exception {
        List<String> order = new CopyOnWriteArrayList<>();
        Scheduler scheduler;
        UiService service;
        Runnable detach;
        if (moduleHost) {
            var module = load(null, false);
            module.getClass().getField("hookObserver").set(module, (Runnable) () -> order.add("before-destroy"));
            module.getClass().getField("destroyObserver").set(module, (Runnable) () -> order.add("destroy"));
            scheduler = module.getContext().getBean(Scheduler.class);
            service = injected(module);
            detach = () -> plugins.unregister(module);
        } else {
            var plugin = connectExternal(HostServicesPlugin.class);
            plugin.onDestroy = () -> { order.add("before-destroy"); order.add("destroy"); };
            scheduler = plugin.probe.scheduler;
            service = plugin.probe.ui;
            detach = () -> UltiToolsAPI.disconnect(plugin);
        }
        var viewer = server.addPlayer();
        TaskContext writes = scheduler.serial("writes");
        SlotContainer container = service.container(ContainerSpec.storage(1).disposition(Disposition.COMMIT)
                .store(snapshot -> writes.supply(() -> {
                    order.add("commit");
                    return StoreAnswer.written();
                })).undelivered((id, items) -> { })
                .initial(viewer.getUniqueId(), List.of(new ItemStack(Material.STONE, 8))).build());
        GridSession session = service.show(viewer, bound(container));
        session.result().thenAccept(result -> writes.run(() -> {
            LockSupport.parkNanos(Duration.ofMillis(200).toNanos());
            order.add("after-close");
        }));
        clock.advanceTicks(1);
        writes.run(() -> order.add("first"));
        detach.run();
        assertThat(order).containsExactly("first", "commit", "after-close", "before-destroy", "destroy");
        assertThat(container.end().toCompletableFuture()).isCompletedWithValue(EndOutcome.COMMITTED);
        assertThatThrownBy(() -> writes.run(() -> order.add("late"))).isInstanceOf(RejectedExecutionException.class);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void bothHostsOpenContainersByKeyAndReturnItemsDuringTheQuit(boolean moduleHost) throws Exception {
        ui.registerListeners(MockBukkit.createMockPlugin());
        if (moduleHost) {
            var module = load(null, false);
            try { assertKeyedQuitReturn(injected(module)); } finally { plugins.unregister(module); }
        } else {
            var plugin = connectExternal(HostServicesPlugin.class);
            try { assertKeyedQuitReturn(plugin.probe.ui); } finally { UltiToolsAPI.disconnect(plugin); }
        }
    }

    private void assertKeyedQuitReturn(UiService service) {
        var viewer = server.addPlayer();
        var spec = ContainerSpec.storage(1).disposition(Disposition.RETURN_TO_CONTRIBUTORS).returnDuringQuit(true)
                .undelivered((player, items) -> { throw new AssertionError("nothing may be undelivered"); })
                .initial(viewer.getUniqueId(), List.of(new ItemStack(Material.STONE, 8))).build();
        var box = service.container("box", () -> CompletableFuture.completedFuture(spec)).toCompletableFuture().join();
        assertThat(service.findContainer("box")).containsSame(box);
        service.show(viewer, Grid.builder(Text.plain("Box"), 1).bindRange(0, 0, 1, box, 0, BindingMode.EDITABLE).build());
        clock.advanceTicks(1);
        viewer.closeInventory(InventoryCloseEvent.Reason.DISCONNECT);
        server.getPluginManager().callEvent(new PlayerQuitEvent(viewer, Component.empty()));
        assertThat(viewer.getInventory().contains(Material.STONE, 8)).isTrue();
        assertThat(service.findContainer("box")).isEmpty();
    }

    private void assertTeardownOrder(Scheduler scheduler, UiService service, List<String> order, Runnable detach) {
        var viewer = server.addPlayer();
        var screen = Grid.builder(Text.plain("Host screen"), 1).build();
        GridSession session;
        try {
            assertThat(service).isNotNull();
            session = service.show(viewer, screen);
            clock.advanceTicks(1);
            assertThat(session.isOpen()).isTrue();
            session.result().thenAccept(result -> order.add("ui"));
            scheduler.global().runRepeating(Ticks.of(1), Ticks.of(1), task -> order.add("ran"))
                    .completion().whenComplete((value, failure) -> order.add("tasks"));
        } finally {
            detach.run();
        }
        assertThat(session.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Closed<>(CloseReason.OWNER_UNLOADED));
        assertThat(order).containsExactly("ui", "tasks", "destroy");
        assertClosedAfterUnload(service.show(viewer, screen));
    }

    @Test
    void externalAnnotationAndInjectionShareTheOwnerAddressedByTheLegacyNameApi() {
        var plugin = connectExternal(HostServicesPlugin.class);
        try {
            var probe = plugin.probe;
            var scheduled = new AtomicInteger();
            tasks.registerScheduledMethodsExternal(plugin.getName(), new AdditionalTask(scheduled));
            assertThat(tasks.getExternalTaskCount(plugin.getName())).isEqualTo(2);
            server.getScheduler().performOneTick();
            assertThat(probe.annotatedRuns).isEqualTo(1);
            assertThat(scheduled).hasValue(1);
            tasks.cancelAllExternal(plugin.getName());
            assertRetired(probe.scheduler);
            server.getScheduler().performTicks(2);
            assertThat(probe.annotatedRuns).isEqualTo(1);
            assertThat(scheduled).hasValue(1);
        } finally {
            UltiToolsAPI.disconnect(plugin);
        }
    }

    private record AdditionalTask(AtomicInteger runs) {
        @Scheduled(delay = 1, period = 1)
        public void tick() {
            runs.incrementAndGet();
        }
    }

    @Test
    void reconnectGetsFreshServicesAndCannotReviveTheOldOnes() {
        var plugin = connectExternal(HostServicesPlugin.class);
        var old = plugin.probe;
        UltiToolsAPI.disconnect(plugin);
        UltiToolsAPI.connect(plugin);
        try {
            var replacement = plugin.probe;
            assertThat(replacement.scheduler).isNotSameAs(old.scheduler);
            assertThat(replacement.ui).isNotNull().isNotSameAs(old.ui);
            assertRetired(old.scheduler);
            assertClosedAfterUnload(old.ui.show(server.addPlayer(), Grid.builder(Text.plain("Old host"), 1).build()));
            assertThat(replacement.scheduler.global().run(() -> { /* Queued test work. */ }).state())
                    .isEqualTo(TaskState.SCHEDULED);
        } finally {
            UltiToolsAPI.disconnect(plugin);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void rejectsPreviouslyUsedAdapterBeforeVisitingHostServices(boolean failedFirstRegistration) {
        var plugin = MockBukkit.loadSimple(HostServicesPlugin.class);
        var adapter = spy(new ExternalPluginAdapter(plugin));
        if (failedFirstRegistration) {
            var failure = new IllegalArgumentException("injected scan failure");
            doThrow(failure).doCallRealMethod().when(adapter).getScanPackage();
            assertThatThrownBy(() -> plugins.registerExternal(adapter)).isSameAs(failure);
        } else {
            plugins.registerExternal(adapter);
            plugins.unregisterExternal(adapter);
        }
        clearInvocations(tasks);
        assertThatThrownBy(() -> plugins.registerExternal(adapter))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already used")
                .hasMessageContaining("new ExternalPluginAdapter");
        verifyNoInteractions(tasks);
    }

    @ParameterizedTest
    @EnumSource(value = HostAssembly.Step.class, mode = EnumSource.Mode.EXCLUDE, names = {"CONTAINER", "SELF_BINDINGS"})
    void externalRollbackRetiresServicesAtEveryCheckpointAfterBinding(HostAssembly.Step checkpoint) {
        var plugin = MockBukkit.loadSimple(HostServicesPlugin.class);
        var adapter = new ExternalPluginAdapter(plugin);
        var context = spy(new SimpleContainer());
        var scheduler = new AtomicReference<Scheduler>();
        var service = new AtomicReference<UiService>();
        var failure = new IllegalStateException("injected after " + checkpoint);
        Consumer<HostAssembly.Step> refuse = step -> {
            if (step == HostAssembly.Step.HOST_SERVICES) {
                scheduler.set(context.getBean(Scheduler.class));
                service.set(context.getBean(UiService.class));
            }
            if (step == checkpoint) {
                throw failure;
            }
        };
        var assembly = new HostAssembly(new ExternalHost(plugins, adapter, new Class<?>[0]), context, refuse);
        assertThatThrownBy(assembly::attach).isSameAs(failure);
        verify(context).close();
        assertThat(adapter.getContext()).isNull();
        assertRetired(scheduler.get());
        assertThat(service.get()).isNotNull();
        assertClosedAfterUnload(service.get().show(server.addPlayer(), Grid.builder(Text.plain("Refused host"), 1).build()));
        var services = (Map<?, ?>) ReflectionUtil.getFieldValue(ui, "services");
        var schedulers = (Map<?, ?>) ReflectionUtil.getFieldValue(tasks, "hostSchedulers");
        var externalOwners = (Map<?, ?>) ReflectionUtil.getFieldValue(tasks, "externalOwners");
        assertThat(services).isEmpty();
        assertThat(schedulers).isEmpty();
        assertThat(externalOwners).isEmpty();
        assertThat(tasks.getExternalTaskCount(plugin.getName())).isZero();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void bothHostContainersBindSchedulerAndUiLocally(boolean moduleHost) throws Exception {
        if (moduleHost) {
            var module = load(null, false);
            try {
                assertLocalServices(module.getContext(), tasks.schedulerFor(module), injected(module));
            } finally {
                plugins.unregister(module);
            }
        } else {
            var plugin = MockBukkit.loadSimple(HostServicesPlugin.class);
            var adapter = new ExternalPluginAdapter(plugin);
            plugins.registerExternal(adapter);
            try {
                assertLocalServices(adapter.getContext(), plugin.probe.scheduler, plugin.probe.ui);
            } finally {
                plugins.unregisterExternal(adapter);
            }
        }
    }

    private static void assertLocalServices(SimpleContainer context, Scheduler scheduler, UiService service) {
        var mappings = (Map<?, ?>) ReflectionUtil.getFieldValue(context, "typeMappings");
        assertThat(mappings.get(Scheduler.class)).isNotNull().isSameAs(scheduler);
        assertThat(mappings.get(UiService.class)).isNotNull().isSameAs(service);
    }

    private static void assertRetired(Scheduler scheduler) {
        assertThatThrownBy(() -> scheduler.global().run(() -> { /* Must not execute. */ }))
                .isInstanceOf(RejectedExecutionException.class);
    }

    private static void assertClosedAfterUnload(UiSession<?> session) {
        assertThat(session.isOpen()).isFalse();
        assertThat(session.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Closed<>(CloseReason.OWNER_UNLOADED));
    }

    private static <T extends JavaPlugin> T connectExternal(Class<T> type) {
        T plugin = MockBukkit.loadSimple(type);
        UltiToolsAPI.connect(plugin);
        return plugin;
    }

    @Test
    void realAssemblyInjectsBeforePostConstructIntoModuleAndScannedBean() throws Exception {
        UltiToolsPlugin module = load(null, false);
        UiService service = injected(module);
        assertThat(module.getBeanRegistry().getBean(DialogImages.class)).isNotNull();
        assertThat(service.owner()).isEqualTo("UiWiring");
        assertThat(ui.serviceFor(module)).isSameAs(service);
        Object bean = module.getContext().getBean(module.getClass().getClassLoader().loadClass(UiWiringBean.class.getName()));
        assertThat(bean.getClass().getField("ui").get(bean)).isSameAs(service);
        assertThat(bean.getClass().getField("ownerAtConstruction").get(bean)).isEqualTo("UiWiring");
        assertThat((List<?>) module.getClass().getField("events").get(module))
                .extracting(Object::toString).containsExactly("injected:UiWiring");
        plugins.unregister(module);
    }

    @Test
    void unregisterEndsBothScreensAndCommitBeforeTasksHookAndPreDestroyWithoutTouchingOtherCopies() throws Exception {
        UltiToolsPlugin alpha = load(null, false);
        UiService service = injected(alpha);
        PlayerMock alice = server.addPlayer("Alice");
        PlayerMock bob = server.addPlayer("Bob");
        List<String> order = new ArrayList<>();
        UiSession<?> dialog = service.show(alice, Confirm.builder(Text.plain("Dialog")).build());
        SlotContainer container = committed(service, bob, CompletableFuture.completedFuture(StoreAnswer.written()));
        GridSession grid = service.show(bob, bound(container));
        dialog.result().thenAccept(result -> order.add("dialog"));
        grid.result().thenAccept(result -> {
            assertThat(container.end().toCompletableFuture()).isCompletedWithValue(EndOutcome.COMMITTED);
            order.add("grid");
        });
        UiSession<?> beta = copySession("beta", "Charlie");
        UiSession<?> sameName = copySession("UiWiring", "Dave");
        alpha.getClass().getField("hookObserver").set(alpha, (Runnable) () -> order.add("hook"));
        alpha.getClass().getField("destroyObserver").set(alpha, (Runnable) () -> order.add("destroy"));
        doAnswer(call -> { order.add("tasks"); return call.callRealMethod(); }).when(tasks).cancelAll((Object) alpha);
        clock.advanceTicks(1);
        plugins.unregister(alpha);
        assertThat(dialog.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Closed<>(CloseReason.OWNER_UNLOADED));
        assertThat(grid.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Closed<>(CloseReason.OWNER_UNLOADED));
        assertThat(order).containsExactly("dialog", "grid", "tasks", "hook", "destroy");
        assertThat(beta.isOpen()).isTrue();
        assertThat(sameName.isOpen()).isTrue();
    }

    @Test
    void unregisterAwaitsAnUnansweredStoreOnlyUntilItsBoundAndNeverReturnsItsItems() throws Exception {
        UltiToolsPlugin module = load(null, false);
        PlayerMock viewer = server.addPlayer("Alice");
        UiUnloadTestAccess.shortenWait(ui.runtime(), Duration.ofMillis(100));
        SlotContainer container = committed(injected(module), viewer, new CompletableFuture<>());
        injected(module).show(viewer, bound(container));
        clock.advanceTicks(1);
        long start = System.nanoTime();
        plugins.unregister(module);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
        assertThat(container.end().toCompletableFuture()).isCompletedWithValue(EndOutcome.UNKNOWN_KEPT_BY_STORE);
        assertThat(viewer.getInventory().isEmpty()).isTrue();
    }

    @ParameterizedTest
    @CsvSource({"assembly,true", "assembly,false", "activation,false", "refused,false"})
    void everyPreListingRollbackUnloadsTheAlreadyIssuedUiService(String failure, boolean instance) throws Exception {
        UltiToolsPlugin module = load(failure, instance);
        UiService issued = injected(module);
        assertThat(issued).isNotNull();
        UiSession<?> rejected = issued.show(server.addPlayer(), Confirm.builder(Text.plain("Late")).build());
        assertThat(rejected.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Closed<>(CloseReason.OWNER_UNLOADED));
        assertThat(plugins.getPluginList()).doesNotContain(module);
        InOrder order = inOrder(ui, tasks);
        order.verify(ui).unload((Object) module);
        order.verify(tasks).cancelAll((Object) module);
    }

    @Test
    void frameworkStopStartsTheCommonDeadlineBeforeUnloadingAnyModule() throws Exception {
        UltiToolsPlugin module = load(null, false);
        plugins.close();
        InOrder order = inOrder(ui);
        order.verify(ui).beginShutdown();
        order.verify(ui).unload((Object) module);
        assertThat(plugins.getPluginList()).isEmpty();
    }

    @Test
    void hostCleanupHasOneUiAndTaskCancellationImplementationEach() throws Exception {
        Path managers = Path.of("src/main/java/com/ultikits/ultitools/manager");
        String source = Files.readString(managers.resolve("PluginManager.java"))
                + Files.readString(managers.resolve("PluginHostWiring.java"));
        String tasks = "taskManager.cancelAll(ownerToken)";
        String unload = "uiManager.unload(ownerToken)";
        assertThat(source.split(Pattern.quote(tasks), -1)).hasSize(2);
        assertThat(source.split(Pattern.quote(unload), -1)).hasSize(2);
    }

    private UiSession<?> copySession(String name, String viewer) {
        UltiToolsPlugin copy = mock(UltiToolsPlugin.class);
        when(copy.getPluginName()).thenReturn(name);
        return ui.serviceFor(copy).show(server.addPlayer(viewer), Confirm.builder(Text.plain(name)).build());
    }

    private static UiService injected(UltiToolsPlugin module) throws Exception {
        return (UiService) module.getClass().getField("ui").get(module);
    }

    private static SlotContainer committed(UiService service, PlayerMock viewer, CompletableFuture<StoreAnswer> answer) {
        return service.container(ContainerSpec.storage(1).disposition(Disposition.COMMIT)
                .store(snapshot -> answer).undelivered((id, items) -> { })
                .initial(viewer.getUniqueId(), List.of(new ItemStack(Material.STONE, 8))).build());
    }

    private static Grid bound(SlotContainer container) {
        return Grid.builder(Text.plain("Storage"), 1).bindRange(0, 0, 1, container, 0, BindingMode.EDITABLE).build();
    }

    private UltiToolsPlugin load(String failure, boolean instance) throws Exception {
        PluginManagerFirstAssemblyTest.FixtureJarClassLoader loader = new PluginManagerFirstAssemblyTest.FixtureJarClassLoader(
                buildJar().toFile(), getClass().getClassLoader(), "com.ultikits.testfixtures.uiwiring.");
        loaders.add(loader);
        Class<? extends UltiToolsPlugin> entry = loader.loadClass(UiWiringModule.class.getName()).asSubclass(UltiToolsPlugin.class);
        entry.getField("failurePoint").set(null, failure);
        ReflectionUtil.setFieldValue(plugins, "classLoader", loader);
        boolean registered = instance ? plugins.register(entry.getDeclaredConstructor().newInstance()) : plugins.register(entry);
        assertThat(registered).isEqualTo(failure == null);
        UltiToolsPlugin module = (UltiToolsPlugin) entry.getField("constructed").get(null);
        assertThat(module).isNotNull();
        return module;
    }

    private Path buildJar() throws Exception {
        Path jar = temporary.resolve("ui-wiring-" + loaders.size() + ".jar");
        try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(jar))) {
            for (Class<?> type : List.of(UiWiringModule.class, UiWiringBean.class)) {
                String resource = type.getName().replace('.', '/') + ".class";
                output.putNextEntry(new JarEntry(resource));
                try (InputStream input = type.getResourceAsStream("/" + resource)) {
                    assertThat(input).isNotNull();
                    input.transferTo(output);
                }
                output.closeEntry();
            }
            output.putNextEntry(new JarEntry("plugin.yml"));
            output.write(("name: UiWiring\nversion: 1.0.0\napi-version: 700\nmain: "
                    + UiWiringModule.class.getName() + "\n").getBytes(StandardCharsets.UTF_8));
            output.closeEntry();
        }
        return jar;
    }
}
