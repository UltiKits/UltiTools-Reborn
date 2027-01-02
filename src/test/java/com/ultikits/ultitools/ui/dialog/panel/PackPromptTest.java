package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.scheduling.ManualScheduler;
import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.*;
import com.ultikits.ultitools.ui.dialog.*;
import com.ultikits.ultitools.ui.dialog.layout.LayoutHits;
import com.ultikits.ultitools.ui.runtime.NoContainerRuntime;
import com.ultikits.ultitools.ui.runtime.UiRuntime;
import io.papermc.paper.connection.PlayerGameConnection;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.event.player.PlayerClientLoadedWorldEvent;
import io.papermc.paper.event.player.PlayerCustomClickEvent;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.DialogInstancesProvider;
import io.papermc.paper.registry.data.dialog.body.PlainMessageDialogBody;
import io.papermc.paper.registry.data.dialog.type.MultiActionType;
import io.papermc.paper.threadedregions.scheduler.EntityScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.logging.Logger;
import net.kyori.adventure.nbt.api.BinaryTagHolder;
import net.kyori.adventure.text.Component;
import org.bukkit.Server;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status;
import org.bukkit.inventory.InventoryView;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class PackPromptTest {
    private final ManualScheduler.Engine clock = new ManualScheduler.Engine();
    private final List<String> warnings = new ArrayList<>();
    private final Logger logger = Logger.getAnonymousLogger();
    private final UiRuntime runtime = new UiRuntime(clock.scheduler("Test"), new NoContainerRuntime(), logger, Thread.currentThread());
    private final UiService ui = runtime.service("Harbor");
    private final DialogPresenter plain = mock(DialogPresenter.class);
    private final PanelPresenter panel = mock(PanelPresenter.class);
    private final YamlConfiguration config = new YamlConfiguration();
    private final Player viewer = mock(Player.class);
    private boolean removed;
    private final List<Runnable> deadlines = new ArrayList<>();
    private final Notice notice = Notice.builder(Text.plain("Welcome")).build();
    private PanelDelivery delivery;
    private DialogBackend dialogs;

    @BeforeEach void setUp(@TempDir Path dir) throws Exception {
        var server = mock(Server.class);
        when(server.getPluginManager()).thenReturn(mock(PluginManager.class));
        when(viewer.getServer()).thenReturn(server);
        when(viewer.getUniqueId()).thenReturn(UUID.randomUUID());
        when(viewer.getProtocolVersion()).thenReturn(777);
        when(viewer.isOnline()).thenReturn(true);
        when(viewer.getOpenInventory()).thenReturn(mock(InventoryView.class));
        when(viewer.locale()).thenReturn(Locale.US);
        var scheduler = mock(EntityScheduler.class);
        when(viewer.getScheduler()).thenReturn(scheduler);
        when(scheduler.runDelayed(any(), any(), any(), eq(200L))).thenAnswer(call -> {
            Consumer<ScheduledTask> task = call.getArgument(1);
            Runnable retired = call.getArgument(2);
            deadlines.add(() -> {
                // Paper 26.3 runs only the retirement callback when the entity has been removed.
                if (!removed) task.accept(null);
                else if (retired != null) retired.run();
            });
            return mock(ScheduledTask.class);
        });
        delivery = new PanelDelivery(dir, "7.15.2", warnings::add, plain, ignored -> panel, () -> {});
        delivery.controls.plugin = mock(Plugin.class);
        when(delivery.controls.plugin.getLogger()).thenReturn(mock(Logger.class));
        config.set("dialog-panel.self-host", false);
        delivery.reload(config);
        delivery.markUsed();
        var messages = mock(Messages.class);
        when(messages.render(any(Text.class), eq(viewer))).thenAnswer(call ->
                call.getArgument(0) instanceof Text.Literal literal ? literal.component() : Component.text("Action"));
        dialogs = new DialogBackend(messages, delivery, logger, runtime::ownerName);
        runtime.register(dialogs);
    }

    @AfterEach void close() {
        runtime.close();
        delivery.close();
        clock.close();
    }

    private void offer(UUID id) {
        delivery.join(new PlayerJoinEvent(viewer, Component.empty()));
        delivery.loaded(new PlayerClientLoadedWorldEvent(viewer, false));
        verify(viewer).addResourcePack(eq(id), anyString(), any(), isNull(String.class), eq(false));
    }

    private void answer(UUID id, Status status) {
        delivery.status(new PlayerResourcePackStatusEvent(viewer, id, status));
        clock.advanceTicks(1);
    }

    @ParameterizedTest @EnumSource(Status.class)
    void firstReplyReleasesFormWithoutWaitingForDownload(Status status) {
        offer(PanelPack.ID);
        var form = Form.builder(Text.plain("Login")).input(TextInput.builder("name", Text.plain("Name")).build()).build();
        var session = ui.show(viewer, form);
        clock.advanceTicks(1);
        assertThat(session.isOpen()).isTrue();
        assertThat(session.wasShown()).isFalse();
        verifyNoInteractions(plain, panel);
        answer(UUID.randomUUID(), Status.ACCEPTED);
        assertThat(session.wasShown()).isFalse();
        try (var packed = mockConstruction(PaperDialogPresenter.class)) {
            answer(PanelPack.ID, status);
            assertThat(session.wasShown()).isTrue();
            answer(PanelPack.ID, Status.DOWNLOADED);
            if (status == Status.SUCCESSFULLY_LOADED) assertThat(packed.constructed()).hasSize(1);
            else verify(plain).show(eq(viewer), any(), any());
        }
    }

    private void closed(UiSession<?> session, CloseReason reason) {
        assertThat(session.result().toCompletableFuture().getNow(null)).isEqualTo(new UiResult.Closed<>(reason));
    }

    @Test void deadlineAppliesOnceAndTimeoutStartsAtDisplay() {
        offer(PanelPack.ID);
        var options = ShowOptions.builder().timeout(Duration.ofMillis(150)).build();
        var session = ui.show(viewer, notice, options);
        clock.advanceTicks(199);
        assertThat(session.isOpen()).isTrue();
        assertThat(session.wasShown()).isFalse();
        assertThat(deadlines).hasSize(1);
        deadlines.getFirst().run();
        clock.advanceTicks(1);
        assertThat(session.wasShown()).isTrue();
        assertThat(session.isOpen()).isTrue();
        clock.advanceTicks(4);
        closed(session, CloseReason.TIMED_OUT);
        var next = ui.show(viewer, notice);
        clock.advanceTicks(1);
        assertThat(next.wasShown()).isTrue();
        answer(PanelPack.ID, Status.ACCEPTED);
        verify(plain, times(2)).show(eq(viewer), any(), any());
        verify(plain).dismiss(viewer);
    }

    @Test void deathAcrossDeadlineDoesNotBlockLaterDialogsOrPages() {
        offer(PanelPack.ID);
        var old = ui.show(viewer, notice);
        clock.advanceTicks(100);
        when(viewer.isDead()).thenReturn(true);
        dialogs.interrupt(viewer, CloseCause.DEATH);
        clock.advanceTicks(20);
        removed = true;
        clock.advanceTicks(80);
        deadlines.getFirst().run();
        clock.advanceTicks(40);
        closed(old, CloseReason.INTERRUPTED);
        assertThat(old.wasShown()).isFalse();
        var event = mock(org.bukkit.event.player.PlayerRespawnEvent.class);
        when(event.getPlayer()).thenReturn(viewer);
        delivery.respawn(event);
        removed = false;
        when(viewer.isDead()).thenReturn(false);
        var next = ui.show(viewer, notice);
        clock.advanceTicks(1);
        assertThat(next.wasShown()).isTrue();
        var page = UiPage.of(1).view(ignored -> notice).on((ignored, ignored2) -> UiPage.end()).show(ui, viewer);
        clock.advanceTicks(1);
        closed(next, CloseReason.REPLACED);
        assertThat(page.wasShown()).isTrue();
    }

    @Test void deadViewerIsRefusedWithoutWaitingForAnAnswer() {
        offer(PanelPack.ID);
        when(viewer.isDead()).thenReturn(true);
        var session = ui.show(viewer, notice);
        clock.advanceTicks(1);
        closed(session, CloseReason.INTERRUPTED);
        assertThat(session.closeCause()).contains(CloseCause.OPEN_REFUSED);
        verifyNoInteractions(plain, panel);
    }

    @Test void openingInventoryDiscardsPromptEvenWithoutAQueuedDialog() {
        offer(PanelPack.ID);
        dialogs.interrupt(viewer, CloseCause.OTHER_SCREEN);
        var next = ui.show(viewer, notice);
        clock.advanceTicks(1);
        assertThat(next.wasShown()).isTrue();
    }

    @ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void closedGridCannotFlashItsDeferredQuestion(boolean layout) {
        var chest = mock(UiBackend.class);
        when(chest.id()).thenReturn(net.kyori.adventure.key.Key.key("test", "chest"));
        when(chest.supports(any(Grid.class), eq(viewer))).thenReturn(true);
        runtime.register(chest);
        var grid = ui.show(viewer, Grid.builder(Text.plain("Grid"), 1).build());
        clock.advanceTicks(1);
        offer(PanelPack.ID);
        var title = Text.plain("Question");
        var question = grid.ask(layout ? Layout.<Ack>builder(title)
                .root(com.ultikits.ultitools.ui.layout.Node.text(title)).fallback(notice).build() : notice);
        clock.advanceTicks(1);
        assertThat(question.isOpen()).isTrue();
        delivery.status(new PlayerResourcePackStatusEvent(viewer, PanelPack.ID, Status.ACCEPTED));
        grid.close();
        clock.advanceTicks(2);
        closed(question, CloseReason.CLOSED_BY_CODE);
        assertThat(question.wasShown()).isFalse();
        verifyNoInteractions(plain, panel);
    }

    @ParameterizedTest @CsvSource({"true, false", "false, false", "false, true"})
    void dialogThatNoReplyCanShowLeavesTheGridOpen(boolean longText, boolean layout) {
        var chest = mock(UiBackend.class);
        when(chest.id()).thenReturn(net.kyori.adventure.key.Key.key("test", "chest"));
        when(chest.supports(any(Grid.class), eq(viewer))).thenReturn(true);
        runtime.register(chest);
        var grid = ui.show(viewer, Grid.builder(Text.plain("Grid"), 1).build());
        clock.advanceTicks(1);
        offer(PanelPack.ID);
        // Rules move the form to the page session, which waits for the pack before it opens anything.
        var form = Form.builder(Text.plain("Order")).input(longText
                ? TextInput.builder("name", Text.literal(Component.text("x".repeat(65_536)))).build()
                : SliderInput.builder("amount", Text.plain("Amount"), 16_777_216, 16_777_217).step(1).build())
                .check(ignored -> true, Text.plain("Invalid")).build();
        UiIntent<?> intent = layout ? com.ultikits.ultitools.ui.layout.FormPage.of(form, values -> values).build() : form;
        var session = ui.show(viewer, intent);
        clock.advanceTicks(1);
        closed(session, CloseReason.UNSUPPORTED);
        assertThat(grid.isOpen()).isTrue();
        verify(chest, never()).close(any());
        verifyNoInteractions(plain, panel);
    }

    @Test void mappedConfirmationUsesViewerScopeAndKeepsItsAnswerAcrossTurns() {
        offer(PanelPack.ID);
        answer(PanelPack.ID, Status.SUCCESSFULLY_LOADED);
        var question = Confirm.builder(Text.plain("Town")).addBody(Text.plain("row\n".repeat(17) + "end"))
                .build().mapAnswer(yes -> yes ? "enter" : "stay");
        var provider = messageProvider();
        var dialog = mock(Dialog.class);
        try (var factory = mockStatic(DialogInstancesProvider.class); var paper = mockStatic(Dialog.class)) {
            factory.when(DialogInstancesProvider::instance).thenReturn(provider);
            paper.when(() -> Dialog.create(any())).thenReturn(dialog);
            var session = ui.show(viewer, question);
            clock.advanceTicks(1);
            verify(panel).tryShow(eq(viewer), any(), any(), isNotNull());
            var payload = ArgumentCaptor.forClass(BinaryTagHolder.class);
            verify(provider, times(4)).customClick(eq(LayoutHits.KEY), payload.capture());
            click(payload.getAllValues().getLast());
            verify(viewer, times(2)).showDialog(dialog);
            assertThat(session.isOpen()).isTrue();
            click(payload.getAllValues().getFirst());
            clock.advanceTicks(1);
            assertThat(session.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Completed<>("enter"));
        }
    }

    private DialogInstancesProvider messageProvider() {
        var renderer = new PanelPresenter(PanelTheme.read(Map.of(), warnings::add));
        when(panel.tryShow(eq(viewer), any(), any(), any())).thenAnswer(call ->
                renderer.tryShow(viewer, call.getArgument(1), call.getArgument(2), call.getArgument(3)));
        var provider = mock(DialogInstancesProvider.class);
        when(provider.dialogBaseBuilder(any())).thenReturn(mock(DialogBase.Builder.class, RETURNS_SELF));
        when(provider.plainMessageDialogBody(any(), anyInt())).thenReturn(mock(PlainMessageDialogBody.class));
        when(provider.actionButtonBuilder(any())).thenReturn(mock(ActionButton.Builder.class, RETURNS_SELF));
        when(provider.multiAction(anyList())).thenReturn(mock(MultiActionType.Builder.class, RETURNS_SELF));
        return provider;
    }

    @ParameterizedTest
    @CsvSource({"false, PRIMARY, false", "false, DANGER, true", "true, PRIMARY, false", "true, DANGER, true"})
    void mappedEscapeAfterTurn(boolean page, Tone tone, boolean noFirst) {
        offer(PanelPack.ID);
        answer(PanelPack.ID, Status.SUCCESSFULLY_LOADED);
        var conversions = new ArrayList<Boolean>();
        var mapped = Confirm.builder(Text.plain("Town")).yesTone(tone).addBody(Text.plain("row\n".repeat(9) + "end"))
                .build().mapAnswer(yes -> {
                    conversions.add(yes);
                    return yes ? "enter" : "stay";
                });
        var provider = messageProvider();
        var type = mock(MultiActionType.Builder.class, RETURNS_SELF);
        when(provider.multiAction(anyList())).thenReturn(type);
        var buttons = new ArrayList<ActionButton>();
        when(provider.actionButtonBuilder(any())).thenAnswer(ignored -> {
            var builder = mock(ActionButton.Builder.class, RETURNS_SELF);
            var button = mock(ActionButton.class);
            when(builder.build()).thenReturn(button);
            buttons.add(button);
            return builder;
        });
        var dialog = mock(Dialog.class);
        try (var factory = mockStatic(DialogInstancesProvider.class); var paper = mockStatic(Dialog.class)) {
            factory.when(DialogInstancesProvider::instance).thenReturn(provider);
            paper.when(() -> Dialog.create(any())).thenReturn(dialog);
            UiSession<?> session = page ? UiPage.of(0).view(ignored -> mapped).on((ignored, ignored2) -> {
                throw new AssertionError("Escape must not submit an answer");
            }).show(ui, viewer) : ui.show(viewer, mapped);
            clock.advanceTicks(3);
            boolean leave = page || noFirst;
            verifyMappedOrder(noFirst);
            int exit = leave ? 2 : 1;
            var payload = ArgumentCaptor.forClass(BinaryTagHolder.class);
            verify(provider, times(exit + 3)).customClick(eq(LayoutHits.KEY), payload.capture());
            click(payload.getAllValues().getLast());
            verify(viewer, times(2)).showDialog(dialog);
            verify(type, times(2)).exitAction(buttons.get(exit));
            verify(provider, times(2)).multiAction(argThat(row -> row.size() == exit + 2 && !row.contains(buttons.get(exit))));
            assertThat(session.isOpen()).isTrue();
            assertThat(conversions).isEmpty();
            click(payload.getAllValues().get(exit));
            clock.advanceTicks(3);
            if (leave) {
                closed(session, CloseReason.PLAYER);
                assertThat(conversions).isEmpty();
            } else {
                assertThat(session.result().toCompletableFuture().getNow(null)).isEqualTo(new UiResult.Completed<>("stay"));
                assertThat(conversions).containsExactly(false);
            }
        }
    }

    private void verifyMappedOrder(boolean noFirst) {
        var model = ArgumentCaptor.forClass(DialogModel.class);
        verify(panel).tryShow(eq(viewer), model.capture(), any(), isNotNull());
        assertThat(model.getValue().buttons()).extracting(DialogModel.Button::role).containsExactly(
                noFirst ? new ButtonRole.No() : new ButtonRole.Yes(),
                noFirst ? new ButtonRole.Yes() : new ButtonRole.No());
        assertThat(model.getValue().escapeCloses()).isTrue();
        assertThat(model.getValue().columns()).isEqualTo(2);
    }

    private void click(BinaryTagHolder payload) {
        var connection = mock(PlayerGameConnection.class);
        when(viewer.getConnection()).thenReturn(connection);
        when(connection.getPlayer()).thenReturn(viewer);
        var event = mock(PlayerCustomClickEvent.class);
        var response = mock(DialogResponseView.class);
        when(event.getIdentifier()).thenReturn(LayoutHits.KEY);
        when(event.getCommonConnection()).thenReturn(connection);
        when(event.getDialogResponseView()).thenReturn(response);
        when(response.getText("u")).thenReturn(payload.string().split("\"")[1]);
        dialogs.click(event);
    }

    @Test void controlsCanBeTheFirstPromptInMergedMode() {
        config.set("dialog-panel.mode", "merged");
        delivery.reload(config);
        offer(ControlDelivery.ID);
        var session = ui.show(viewer, notice);
        clock.advanceTicks(1);
        answer(PanelPack.ID, Status.SUCCESSFULLY_LOADED);
        assertThat(session.wasShown()).isFalse();
        answer(ControlDelivery.ID, Status.DECLINED);
        assertThat(session.wasShown()).isTrue();
        verify(panel).tryShow(eq(viewer), any(), any(), any());
    }

    @Test void deferredLayoutWarningNamesTheOwnerOfTheReplacement() {
        when(panel.tryShow(eq(viewer), any(), any(), any())).thenReturn("title");
        offer(PanelPack.ID);
        var previous = ui.show(viewer, notice);
        clock.advanceTicks(1);
        var replacement = runtime.service("Marina").show(viewer, notice);
        clock.advanceTicks(1);
        closed(previous, CloseReason.REPLACED);
        assertThat(replacement.wasShown()).isFalse();
        assertThat(warnings).isEmpty();

        answer(PanelPack.ID, Status.SUCCESSFULLY_LOADED);
        assertThat(replacement.wasShown()).isTrue();
        assertThat(warnings).containsExactly(
                "Unsupported panel layout for Marina (title). Showing the original plain dialog.");
    }

    @Test void imageBatchAfterAcceptanceDoesNotDelayDialogs() {
        var image = new ImageRegistry.Entry("module:Harbor", (ignored, ignored2) -> {});
        image.uri = java.net.URI.create("https://example.org/images.zip");
        image.id = UUID.randomUUID();
        image.hash = "a".repeat(40);
        delivery.images.registry.entries.put(ui, image);
        offer(PanelPack.ID);
        answer(PanelPack.ID, Status.ACCEPTED);
        answer(PanelPack.ID, Status.SUCCESSFULLY_LOADED);
        verify(viewer).sendResourcePacks(any(net.kyori.adventure.resource.ResourcePackRequest.class));
        var next = ui.show(viewer, notice);
        clock.advanceTicks(1);
        assertThat(next.wasShown()).isTrue();
        verify(panel).tryShow(eq(viewer), any(), any(), any());
    }

    @Test void onlyLatestPageIsBuiltOnTheViewerLane() {
        offer(PanelPack.ID);
        var first = ui.show(viewer, notice);
        clock.advanceTicks(1);
        var title = new AtomicReference<>("old");
        var views = new ArrayList<String>();
        var next = UiPage.of(0).view(ignored -> {
            views.add(title.get());
            var text = Text.plain(title.get());
            return Layout.<Integer>builder(text).root(com.ultikits.ultitools.ui.layout.Node.text(text))
                    .fallback(Choice.<Integer>builder(text).option(1, text).build()).build();
        }).on((ignored, ignored2) -> UiPage.end()).show(ui, viewer);
        clock.advanceTicks(1);
        closed(first, CloseReason.REPLACED);
        assertThat(first.wasShown()).isFalse();
        assertThat(next.wasShown()).isFalse();
        verifyNoInteractions(plain, panel);
        title.set("updated");
        answer(PanelPack.ID, Status.DECLINED);
        assertThat(views).containsExactly("updated");
        assertThat(next.wasShown()).isTrue();
        verify(plain).show(eq(viewer), argThat(m -> m.title().equals(Component.text("updated"))), any());
    }

    @Test void answeredPageSupersedesQueuedWaitingNotice() {
        var stage = new CompletableFuture<Optional<Integer>>();
        var pages = new ArrayList<DialogModel>();
        var ticket = new AtomicReference<DialogTicket>();
        doAnswer(call -> {
            pages.add(call.getArgument(1));
            ticket.set(call.getArgument(2));
            return null;
        }).when(plain).show(eq(viewer), any(), any());
        var session = UiPage.of(1).view(n -> Notice.builder(Text.plain("Page " + n)).build())
                .onAsync((ignored, ignored2) -> stage).show(ui, viewer);
        clock.advanceTicks(1);
        assertThat(session.wasShown()).isTrue();
        ticket.get().accept(new ButtonRole.Ack(), null, viewer);
        clock.advanceTicks(2);
        offer(PanelPack.ID);
        clock.advanceTicks(25);
        stage.complete(Optional.of(2));
        clock.advanceTicks(3);
        assertThat(pages).hasSize(1);
        verify(plain, never()).dismiss(viewer);
        answer(PanelPack.ID, Status.DECLINED);
        assertThat(pages).extracting(DialogModel::title).containsExactly(Component.text("Page 1"), Component.text("Page 2"));
    }

    private enum End { CLOSE, REPLACE, QUIT, DEATH, RESPAWN, WORLD, INVENTORY, UNLOAD, RELOAD, AFTER_REPLY }

    @ParameterizedTest @EnumSource(End.class)
    void cancelledPageNeverReappears(End end) {
        offer(PanelPack.ID);
        var session = UiPage.of(1).view(ignored -> notice).on((ignored, ignored2) -> UiPage.end()).show(ui, viewer);
        var results = new ArrayList<UiResult<Ack>>();
        session.result().thenAccept(results::add);
        clock.advanceTicks(1);
        assertThat(session.isOpen()).isTrue();
        assertThat(session.wasShown()).isFalse();
        CloseReason reason = switch (end) {
            case CLOSE -> { session.close(); yield CloseReason.CLOSED_BY_CODE; }
            case REPLACE -> { ui.show(viewer, notice); yield CloseReason.REPLACED; }
            case QUIT -> {
                delivery.quit(new PlayerQuitEvent(viewer, Component.empty()));
                runtime.quit(viewer);
                yield CloseReason.DISCONNECTED;
            }
            case DEATH -> { dialogs.interrupt(viewer, CloseCause.DEATH); yield CloseReason.INTERRUPTED; }
            case RESPAWN -> {
                var event = mock(org.bukkit.event.player.PlayerRespawnEvent.class);
                when(event.getPlayer()).thenReturn(viewer);
                delivery.respawn(event);
                yield CloseReason.INTERRUPTED;
            }
            case INVENTORY -> { dialogs.interrupt(viewer, CloseCause.OTHER_SCREEN); yield CloseReason.INTERRUPTED; }
            case WORLD -> { dialogs.interrupt(viewer, CloseCause.WORLD_CHANGE); yield CloseReason.INTERRUPTED; }
            case UNLOAD -> { runtime.unload(ui); yield CloseReason.OWNER_UNLOADED; }
            case RELOAD, AFTER_REPLY -> {
                if (end == End.AFTER_REPLY) delivery.status(new PlayerResourcePackStatusEvent(viewer, PanelPack.ID, Status.ACCEPTED));
                delivery.reload(config);
                yield CloseReason.INTERRUPTED;
            }
        };
        clock.advanceTicks(3);
        closed(session, reason);
        verifyNoInteractions(plain, panel);
        answer(PanelPack.ID, Status.DECLINED);
        deadlines.getFirst().run();
        clock.advanceTicks(3);
        assertThat(results).containsExactly(new UiResult.Closed<>(reason));
        assertThat(session.wasShown()).isFalse();
        if (end == End.REPLACE) verify(plain).show(eq(viewer), any(), any());
        verifyNoMoreInteractions(plain, panel);
    }

    @Test void failedOrForeignOfferCannotDelayOpening() {
        doThrow(new IllegalStateException()).when(viewer).addResourcePack(any(), anyString(), any(), isNull(String.class), eq(false));
        offer(PanelPack.ID);
        answer(UUID.randomUUID(), Status.ACCEPTED);
        var session = ui.show(viewer, notice);
        clock.advanceTicks(1);
        assertThat(session.wasShown()).isTrue();
        assertThat(deadlines).isEmpty();
    }

    @Test void selfHostedAcceptanceReleasesEvenWhenTheRouteConsumesIt() throws Exception {
        config.set("dialog-panel.self-host", true);
        var server = viewer.getServer();
        when(delivery.controls.plugin.getServer()).thenReturn(server);
        when(server.getServerConfig()).thenReturn(mock(io.papermc.paper.configuration.ServerConfiguration.class));
        when(viewer.getVirtualHost()).thenReturn(java.net.InetSocketAddress.createUnresolved("example.org", 25565));
        var http = spy(delivery.routes.http);
        doReturn((Runnable) () -> {}).when(http).listen();
        delivery.routes.http = http;
        delivery.reload(config);
        offer(PanelPack.ID);
        verify(viewer).addResourcePack(eq(PanelPack.ID), startsWith("http://example.org:25565/"), any(), isNull(String.class), eq(false));
        var first = ui.show(viewer, notice);
        clock.advanceTicks(1);
        assertThat(first.wasShown()).isFalse();
        answer(PanelPack.ID, Status.ACCEPTED);
        assertThat(first.wasShown()).isTrue();
        assertThat(deadlines).hasSize(2); // Prompt deadline plus the independent GET watchdog.
        deadlines.forEach(Runnable::run);
        clock.advanceTicks(2);
        verify(plain).show(eq(viewer), any(), any());
    }

    @Test void autoReplyBeforeOpenAndAdditionalControlsKeepTheNormalTiming() {
        offer(PanelPack.ID);
        delivery.status(new PlayerResourcePackStatusEvent(viewer, PanelPack.ID, Status.ACCEPTED));
        var first = ui.show(viewer, notice);
        clock.advanceTicks(1);
        assertThat(first.wasShown()).isTrue();
        answer(PanelPack.ID, Status.SUCCESSFULLY_LOADED);
        verify(viewer).addResourcePack(eq(ControlDelivery.ID), anyString(), any(), isNull(String.class), eq(false));
        var second = ui.show(viewer, notice);
        clock.advanceTicks(1);
        assertThat(second.wasShown()).isTrue();
        closed(first, CloseReason.REPLACED);
        verify(plain).show(eq(viewer), any(), any());
        verify(panel).tryShow(eq(viewer), any(), any(), any());
    }

    @Test void oldConnectionCannotReleaseTheNewOne() {
        offer(PanelPack.ID);
        var other = mock(Player.class);
        var playerId = viewer.getUniqueId();
        when(other.getUniqueId()).thenReturn(playerId);
        var session = ui.show(viewer, notice);
        clock.advanceTicks(1);
        delivery.status(new PlayerResourcePackStatusEvent(other, PanelPack.ID, Status.ACCEPTED));
        clock.advanceTicks(2);
        assertThat(session.wasShown()).isFalse();
        answer(PanelPack.ID, Status.ACCEPTED);
        assertThat(session.wasShown()).isTrue();
    }

    @Test void noDeadlineMeansNoWait() {
        when(viewer.getScheduler().runDelayed(any(), any(), any(), eq(200L))).thenReturn(null);
        offer(PanelPack.ID);
        var session = ui.show(viewer, notice);
        clock.advanceTicks(1);
        assertThat(session.wasShown()).isTrue();
    }
}
