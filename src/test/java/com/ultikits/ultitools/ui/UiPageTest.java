package com.ultikits.ultitools.ui;

import com.ultikits.ultitools.ui.layout.Controls;
import com.ultikits.ultitools.ui.dialog.LayoutFallback;
import com.ultikits.ultitools.ui.layout.BuildScope;
import com.ultikits.ultitools.ui.layout.Node;
import com.ultikits.ultitools.ui.layout.FormPage;
import com.ultikits.ultitools.ui.layout.Theme;
import com.ultikits.ultitools.exceptions.Refusal;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.TaskContext;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.dialog.ButtonRole;
import com.ultikits.ultitools.ui.dialog.ClockedDialogs;
import com.ultikits.ultitools.ui.dialog.DialogBackend;
import com.ultikits.ultitools.ui.dialog.DialogModel;
import com.ultikits.ultitools.ui.dialog.DialogPresenter;
import com.ultikits.ultitools.ui.dialog.DialogTicket;
import com.ultikits.ultitools.ui.dialog.PaperDialogPresenter;
import com.ultikits.ultitools.ui.dialog.panel.PanelPresenter;
import com.ultikits.ultitools.ui.dialog.panel.PanelTheme;
import com.ultikits.ultitools.ui.runtime.UiRuntime;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.ShadowColor;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@Timeout(25)
class UiPageTest implements DialogPresenter {
    private final List<DialogTicket> tickets = new ArrayList<>();
    private final List<DialogModel> models = new ArrayList<>();
    private final List<Boolean> contexts = new ArrayList<>();
    private final CompletableFuture<Optional<Integer>> pending = new CompletableFuture<>();
    private final Messages messages = mock(Messages.class);
    private RuntimeFixture fixture;
    private UiService ui;
    private PlayerMock player;
    private DialogBackend backend;
    private long now;
    private DialogPresenter renderer;
    private int dismissals;
    private int views;
    private int actions;
    private UiPage.Context current;

    @BeforeEach void setup() {
        player = MockBukkit.mock().addPlayer("Viewer");
        fixture = new RuntimeFixture();
        ui = fixture.service("PageOwner");
        when(messages.render(any(Text.class), any(Audience.class))).thenAnswer(invocation -> {
            Text text = invocation.getArgument(0);
            return text instanceof Text.Literal literal ? literal.component()
                    : Component.text(((Text.Translated) text).key().translationKey());
        });
        backend = ClockedDialogs.create(messages, this, mock(Logger.class), ui.owner(), () -> now);
        fixture.register(backend);
    }

    @AfterEach void cleanup() {
        try { fixture.close(); } finally { MockBukkit.unmock(); }
    }

    @Override public void show(Player viewer, DialogModel model, DialogTicket ticket) {
        if (renderer != null) { renderer.show(viewer, model, ticket); }
        tickets.add(ticket);
        models.add(model);
        contexts.add(RecordingScheduler.inEntityTask(viewer));
    }

    @Override public void dismiss(Player viewer) { dismissals++; }

    private void tick() { fixture.advanceTicks(2); }
    private void click(ButtonRole role) { tickets.getLast().accept(role, null, player); }

    private CompletableFuture<UiResult<Ack>> start() {
        var result = UiPage.of(1).view(n -> {
            views++;
            contexts.add(RecordingScheduler.inEntityTask(player));
            return Confirm.builder(Text.plain("Step " + n)).build();
        }).onAsyncWithContext((n, yes, context) -> {
            current = context;
            actions++;
            contexts.add(RecordingScheduler.inEntityTask(player));
            return pending;
        }).show(ui, player);
        tick();
        return result.result().toCompletableFuture();
    }

    @Test void contextFollowsTheActionAcrossThreads() throws Exception {
        start();
        click(new ButtonRole.Yes());
        tick();
        try (var worker = Executors.newSingleThreadExecutor()) {
            assertThat(worker.submit(current::isCurrent).get()).isTrue();
            pending.complete(UiPage.next(2));
            tick();
            assertThat(worker.submit(current::isCurrent).get()).isFalse();
        }
    }

    @Test void contextExpiresOnEscapeWhileWaiting() {
        start();
        click(new ButtonRole.No());
        fixture.advanceTicks(24);
        assertThat(current.isCurrent()).isTrue();
        click(new ButtonRole.Cancel());
        assertThat(current.isCurrent()).isFalse();
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void mapperFailureInterruptsWithoutCallingAction(boolean throwsError) {
        var mapped = Confirm.builder(Text.plain("Sure?")).build().<Integer>mapAnswer(yes -> {
            if (throwsError) throw new IllegalArgumentException("bad mapping");
            return null;
        });
        var session = UiPage.of(1).view(n -> mapped).on((n, answer) -> {
            actions++;
            return UiPage.end();
        }).show(ui, player);
        tick();
        assertThat(models.getLast().columns()).isEqualTo(2);
        click(new ButtonRole.Yes());
        tick();
        assertThat(actions).isZero();
        assertThat(session.result().toCompletableFuture())
                .isCompletedWithValue(new UiResult.Closed<>(CloseReason.INTERRUPTED));
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void fatalMapperClosesBeforeRethrow(boolean inPage) {
        var fatal = new StackOverflowError();
        var mapped = Confirm.builder(Text.plain("Sure?")).build().<Ack>mapAnswer(yes -> { throw fatal; });
        var session = inPage ? UiPage.of(1).view(n -> mapped).on((n, answer) -> {
            actions++;
            return UiPage.end();
        }).show(ui, player) : ui.show(player, mapped);
        tick();
        assertThat(assertThrows(StackOverflowError.class, () -> click(new ButtonRole.No()))).isSameAs(fatal);
        assertThat(session.isOpen()).isFalse();
        tick();
        assertThat(actions).isZero();
        assertThat(session.result().toCompletableFuture())
                .isCompletedWithValue(new UiResult.Closed<>(CloseReason.INTERRUPTED));
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void failedMapperSendsOnlyTheConfiguredError(boolean inPage) {
        var mapped = Confirm.builder(Text.plain("Sure?")).build().<Ack>mapAnswer(yes -> null);
        var error = Text.plain("Could not save");
        var session = inPage ? UiPage.of(1).view(n -> mapped).on((n, answer) -> UiPage.end())
                .labels(UiPage.Labels.DEFAULT.withError(error)).show(ui, player) : ui.show(player, mapped);
        tick();
        click(new ButtonRole.Yes());
        tick();
        assertThat(session.isOpen()).isFalse();
        verify(messages).send(player, inPage ? error : UiPage.Labels.DEFAULT.error());
    }

    @Test void lateTypedAnswerCannotOverrideClose() {
        var step = new CompletableFuture<UiPage.Step<Integer, String>>();
        var session = UiPage.of(1).view(i -> Confirm.builder(Text.plain("Sure?")).build())
                .onResultAsync((state, yes, context) -> step).show(ui, player);
        tick();
        click(new ButtonRole.Yes());
        tick();
        session.session().close();
        step.complete(UiPage.end("late"));
        tick();
        assertThat(session.result().toCompletableFuture())
                .isCompletedWithValue(new UiResult.Closed<>(CloseReason.CLOSED_BY_CODE));
    }

    @Test void customizedWaitingScreenRetainsEscape() {
        var page = UiPage.of(1).view(i -> Choice.<Integer>builder(Text.plain("Start"))
                .option(7, Text.plain("Go")).build()).onAsync((i, answer) -> pending);
        var session = page.labels(UiPage.Labels.DEFAULT.withCancel(Text.plain("Back")).withLeave(Text.plain("Quit"))
                .withProcessing(Text.plain("Busy")).withPending(Text.plain("Later")).withError(Text.plain("Failed"))).show(ui, player);
        assertThat(page.labels()).isEqualTo(UiPage.Labels.DEFAULT);
        tick();
        assertThat(models.getLast().exit().label()).isEqualTo(Component.text("Back"));
        click(new ButtonRole.Pick(0));
        fixture.advanceTicks(24);
        assertThat(models.getLast().title()).isEqualTo(Component.text("Busy"));
        var button = models.getLast().buttons().getFirst();
        assertThat(button.label()).isEqualTo(Component.text("Quit"));
        click(button.role());
        tick();
        assertThat(session.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Closed<>(CloseReason.PLAYER));
    }

    @Test void callerCanCloseAPendingAction() {
        UiSession<Ack> session = UiPage.of(1).view(n -> Notice.builder(Text.plain("Open")).build())
                .onAsync((n, ack) -> pending).show(ui, player);
        tick();
        click(new ButtonRole.Ack());
        tick();
        assertThat(session.wasShown()).isTrue();
        session.close();
        pending.complete(UiPage.next(2));
        tick();
        assertThat(session.result().toCompletableFuture())
                .isCompletedWithValue(new UiResult.Closed<>(CloseReason.CLOSED_BY_CODE));
        assertThat(tickets).hasSize(1);
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void onlyTheFirstValidAnswerAfterEachTransitionCounts(boolean slow) {
        var result = start();
        click(new ButtonRole.Yes());
        tick();
        assertThat(actions).isOne();
        if (slow) {
            fixture.advanceTicks(22);
            now += Duration.ofSeconds(2).toNanos();
            assertThat(tickets).hasSize(2);
        }
        pending.complete(UiPage.next(2));
        tick();
        assertThat(models.getLast().title()).isEqualTo(Component.text("Step 2"));
        int frames = tickets.size();
        now += Duration.ofMillis(299).toNanos();
        click(new ButtonRole.Yes());
        click(new ButtonRole.Yes());
        tick();
        assertThat(actions).isOne();
        assertThat(result).isNotDone();
        assertThat(dismissals).isZero();
        assertThat(tickets).hasSize(frames);
        now += Duration.ofMillis(1).toNanos();
        click(new ButtonRole.Yes());
        click(new ButtonRole.No());
        tick();
        assertThat(actions).isEqualTo(2);
        assertThat(tickets).hasSize(frames + 1);
        click(new ButtonRole.Yes());
        tick();
        assertThat(actions).isEqualTo(2);
        click(new ButtonRole.Cancel());
        tick();
        assertThat(actions).isEqualTo(2);
        assertThat(result).isCompletedWithValue(new UiResult.Closed<>(CloseReason.PLAYER));
    }

    @Test void synchronousExample() {
        UiPage.of(1)
            .view(n -> Choice.<Integer>builder(Text.plain("Page " + n))
                .option(1, Text.plain("Next")).option(0, Text.plain("Done")).build())
            .on((n, delta) -> delta == 0 ? UiPage.end() : UiPage.next(n + delta))
            .show(ui, player);
        tick();
        assertThat(models.getFirst().exit().label()).isEqualTo(Component.text("ultitools:ui.cancel"));
        click(new ButtonRole.Pick(0));
        tick();
        assertThat(models.getLast().title()).isEqualTo(Component.text("Page 2"));
        assertThat(dismissals).isZero();
        now += Duration.ofMillis(300).toNanos();
        click(new ButtonRole.Pick(1));
        tick();
        assertThat(dismissals).isOne();
    }

    private CompletionStage<String> refresh(UUID id) {
        assertThat(id).isEqualTo(player.getUniqueId());
        return CompletableFuture.completedFuture("42");
    }

    @Test void asynchronousExample() {
        UUID id = player.getUniqueId();
        UiPage.of("Refresh?")
            .view(title -> Confirm.builder(Text.plain(title)).build())
            .onAsync((title, yes) -> yes
                ? refresh(id).thenApply(value -> UiPage.next("Balance " + value + ". Refresh?"))
                : CompletableFuture.completedFuture(UiPage.<String>end()))
            .show(ui, player);
        tick();
        click(new ButtonRole.Yes());
        tick();
        assertThat(models.getLast().title()).isEqualTo(Component.text("Balance 42. Refresh?"));
        now += Duration.ofMillis(300).toNanos();
        click(new ButtonRole.No());
        tick();
        assertThat(dismissals).isOne();
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void concurrentClicksClaimOnlyOneAnswerPerFrame(boolean same) throws Exception {
        var result = start();
        DialogTicket first = tickets.getFirst();
        first.accept(new ButtonRole.No(), null, MockBukkit.getMock().addPlayer("Other"));
        raceClicks(same);
        assertThat(actions).isZero();
        tick();
        assertThat(actions).isOne();
        assertThat(tickets).hasSize(1);
        CompletableFuture.runAsync(() -> pending.complete(UiPage.next(2))).join();
        assertThat(views).isOne();
        tick();
        assertThat(views).isEqualTo(2);
        first.accept(new ButtonRole.Yes(), null, player);
        tick();
        assertThat(actions).isOne();
        assertThat(dismissals).isZero();
        assertThat(result).isNotDone();
        now += Duration.ofMillis(300).toNanos();
        assertThat(contexts).containsOnly(true);
        click(new ButtonRole.Yes());
        tick();
        assertThat(actions).isEqualTo(2);
    }

    @Test void ticketClaimsBeforeDispatchEvenWithoutTheSessionGuard() throws Exception {
        UiSession<?> session = mock(UiSession.class);
        when(session.viewer()).thenReturn(player);
        when(session.isOpen()).thenReturn(true);
        var submitted = new AtomicInteger();
        backend.page(session, Confirm.builder(Text.plain("Test")).build(), new AtomicReference<>(),
                ignored -> submitted.incrementAndGet(), mock(UiBackend.BackendCallbacks.class), null);
        raceClicks(false);
        assertThat(submitted.get()).isOne();
        backend.close(session);
    }

    private void raceClicks(boolean same) throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> { barrier.await(); click(new ButtonRole.Yes()); return true; });
            var b = pool.submit(() -> { barrier.await(); click(same ? new ButtonRole.Yes() : new ButtonRole.No()); return true; });
            a.get();
            b.get();
        }
    }

    private void submit(String text) {
        var response = mock(io.papermc.paper.dialog.DialogResponseView.class);
        when(response.getText("i0")).thenReturn(text);
        tickets.getLast().accept(new ButtonRole.Submit(), response, player);
        tick();
    }

    @Test void singleWithoutRulesKeepsOriginalExitAndCompletion() {
        var name = TextInput.builder("name", Text.plain("Name")).build();
        var form = Form.builder(Text.plain("Title")).input(name).build();
        var session = ui.show(player, form);
        tick();
        var model = models.getFirst();
        assertThat(model.kind()).isEqualTo(DialogModel.Kind.CONFIRMATION);
        assertThat(model.escapeCloses()).isFalse();
        assertThat(model.buttons().getLast().role()).isInstanceOf(ButtonRole.Cancel.class);
        submit("");
        assertThat(session.result().toCompletableFuture().getNow(null).value().get(name)).isEmpty();
        assertThat(models).hasSize(1);
        assertThat(dismissals).isZero();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void invalidDoubleSubmitRendersOneNativeRetry(boolean decorated) {
        try (var papers = mockConstruction(PaperDialogPresenter.class, (paper, context) ->
                doCallRealMethod().when(paper).show(any(), any(), any()))) {
            if (decorated) {
                var panel = new PanelPresenter(PanelTheme.read(java.util.Map.of(), warning -> { throw new AssertionError(warning); }));
                renderer = mock(DialogPresenter.class);
                doAnswer(call -> {
                    assertThat(panel.tryShow(call.getArgument(0), call.getArgument(1), call.getArgument(2))).isNull();
                    return null;
                }).when(renderer).show(any(), any(), any());
            } else { renderer = new PaperDialogPresenter(); }
            var name = TextInput.builder("name", Text.plain("Name")).build();
            var form = Form.builder(Text.plain("Title")).input(name)
                    .check(name, v -> v.length() > 2, Text.plain("Short")).build();
            var session = ui.show(player, form);
            tick();
            var first = tickets.getFirst();
            var response = mock(io.papermc.paper.dialog.DialogResponseView.class);
            when(response.getText("i0")).thenReturn("Al");
            first.accept(new ButtonRole.Submit(), response, player);
            first.accept(new ButtonRole.Submit(), response, player);
            tick();
            assertThat(session.isOpen()).isTrue();
            assertThat(tickets).hasSize(2);
            var retry = models.getLast();
            assertThat(((DialogModel.Text) retry.inputs().getFirst()).initial()).isEqualTo("Al");
            assertThat(PaperDialogPresenter.body(retry)).startsWith(Component.text("Short"));
            var paper = papers.constructed().getFirst();
            verify(paper, times(2)).showNative(eq(player), any(), any(), any());
            if (decorated) {
                var field = new DialogModel.Text("i0", Component.text("Name").shadowColor(ShadowColor.none()),
                        "Al", 32, 1, 278);
                var expected = new DialogModel(retry.title(), retry.body(), List.of(field), retry.buttons(),
                        retry.exit(), retry.kind(), retry.escapeCloses(), retry.icon(), retry.summary(),
                        Component.text("Short").shadowColor(ShadowColor.none()), retry.columns(), retry.theme());
                verify(paper).showNative(eq(player), eq(expected), same(tickets.getLast()),
                        argThat(title -> !title.equals(retry.title())));
            } else {
                verify(paper).showNative(eq(player), same(retry), same(tickets.getLast()), eq(retry.title()));
            }
        }
    }

    @Test void pageRetriesWithoutCallingViewOrActionAndIgnoresOldSubmit() {
        var name = TextInput.builder("name", Text.plain("Name")).build();
        var form = Form.builder(Text.plain("Title")).input(name).required(name, Text.plain("Required"))
                .check(name, s -> s.length() > 2, Text.plain("Short"))
                .check(r -> r.get(name).startsWith("A"), Text.plain("Start with A")).build();
        var session = UiPage.of(1).view(n -> { views++; return form; })
                .on((n, answer) -> { actions++; return UiPage.end(); }).show(ui, player);
        tick();
        var old = tickets.getFirst();
        submit(" ");
        assertThat(models.getLast().status()).isEqualTo(Component.text("Required"));
        old.accept(new ButtonRole.Submit(), null, player);
        now += Duration.ofMillis(299).toNanos();
        submit("Ann");
        assertThat(actions).isZero();
        assertThat(tickets).hasSize(2);
        now += Duration.ofMillis(1).toNanos();
        submit("A");
        assertThat(models.getLast().status()).isEqualTo(Component.text("Short"));
        now += Duration.ofMillis(300).toNanos();
        submit("bob");
        assertThat(models.getLast().status()).isEqualTo(Component.text("Start with A"));
        assertThat(actions).isZero();
        assertThat(views).isOne();
        assertThat(dismissals).isZero();
        now += Duration.ofMillis(300).toNanos();
        submit("Ann");
        assertThat(actions).isOne();
        assertThat(session.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Completed<>(Ack.ACK));
    }

    @Test void retryRestartsIdleAndThenExpires() {
        var input = TextInput.builder("name", Text.plain("Name")).build();
        var form = Form.builder(Text.plain("Title")).input(input).required(input, Text.plain("Required")).build();
        var session = ui.show(player, form, ShowOptions.builder().timeout(Duration.ofSeconds(1)).build());
        fixture.advanceTicks(15);
        submit("");
        fixture.advanceTicks(10);
        assertThat(session.isOpen()).isTrue();
        fixture.advanceTicks(15);
        assertThat(session.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Closed<>(CloseReason.TIMED_OUT));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void failedFormLeavesAskingGridOpen(boolean renderFailure) {
        var chest = mock(UiBackend.class);
        when(chest.id()).thenReturn(net.kyori.adventure.key.Key.key("test", "chest"));
        when(chest.supports(any(), any())).thenAnswer(i -> i.getArgument(0) instanceof Grid);
        doAnswer(i -> {
            ((UiBackend.BackendCallbacks<?>) i.getArgument(1)).shown();
            return null;
        }).when(chest).open(any(), any());
        fixture.register(chest);
        var grid = ui.show(player, Grid.builder(Text.plain("Grid"), 1).build());
        tick();
        var title = Text.plain("Question");
        if (renderFailure) { doThrow(new IllegalStateException()).when(messages).render(eq(title), any(Audience.class)); }
        var name = TextInput.builder("name", Text.plain("Name")).build();
        var question = grid.ask(Form.builder(title).input(name)
                .check(r -> { throw new IllegalArgumentException(); }, Text.plain("Invalid")).build());
        tick();
        if (!renderFailure) { submit("bad"); }
        tick();
        assertThat(question.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Closed<>(CloseReason.UNSUPPORTED));
        assertThat(question.closeCause()).isEmpty();
        assertThat(grid.isOpen()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void validatorFailureReportsOwnerTypeAndSource(boolean onPage) {
        var name = TextInput.builder("name", Text.plain("Name")).build();
        var form = Form.builder(Text.plain("Title")).input(name).check(name, value -> {
            contexts.add(RecordingScheduler.inEntityTask(player));
            throw new IllegalArgumentException(value);
        }, Text.plain("Invalid")).build();
        var session = onPage ? UiPage.of(1).view(n -> form).on((n, answer) -> UiPage.end()).show(ui, player)
                : ui.show(player, form);
        tick();
        submit("private");
        assertThat(contexts).containsExactly(true, true);
        var expected = onPage ? CloseReason.INTERRUPTED : CloseReason.UNSUPPORTED;
        assertThat(session.result().toCompletableFuture().getNow(null)).isEqualTo(new UiResult.Closed<>(expected));
        var warning = fixture.warnings().getLast();
        assertThat(warning.getMessage()).contains("PageOwner");
        assertThat(warning.getThrown()).hasMessage("java.lang.IllegalArgumentException").hasNoCause();
        assertThat(warning.getThrown().getStackTrace()[0].getFileName()).isEqualTo("UiPageTest.java");
        verify(messages).send(eq(player), any(Text.class));
    }

    @Test void rejectsForeignHandlesAndInvalidRanges() {
        var title = Text.plain("Test");
        var name = TextInput.builder("name", title).build();
        var builder = Form.builder(title).input(name);
        assertThrows(IllegalArgumentException.class,
                () -> builder.required(TextInput.builder("name", title).build(), title).build());
        assertThrows(IllegalArgumentException.class,
                () -> builder.range(SliderInput.builder("count", title, 1, 10).build(), 3, 2, title));
    }

    @Test void formPageAcceptsResponse() {
        var input = ToggleInput.of("key", Text.plain("Toggle"), false);
        var form = Form.builder(Text.plain("Form")).input(input).build();
        UiPage.of(1).view(n -> form).on((n, answer) -> {
            if (answer.get(input)) { actions++; }
            return UiPage.end();
        }).show(ui, player);
        tick();
        assertThat(tickets).hasSize(1);
        var response = mock(io.papermc.paper.dialog.DialogResponseView.class);
        when(response.getBoolean("i0")).thenReturn(true);
        tickets.getLast().accept(new ButtonRole.Submit(), response, player);
        tick();
        assertThat(actions).isOne();
    }

    @Test void unsupportedPageLeavesExistingDialogOpen() {
        var old = ui.show(player, Notice.builder(Text.plain("Existing")).build());
        tick();
        var form = Form.builder(Text.plain("Form")).input(SliderInput.builder("key", Text.plain("Range"), 100000000, 100000010).build()).build();
        var result = UiPage.of(1).view(n -> form).on((n, answer) -> UiPage.end()).show(ui, player);
        tick();
        assertThat(result.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Closed<>(CloseReason.UNSUPPORTED));
        assertThat(old.isOpen()).isTrue();
        assertThat(tickets).hasSize(1);
        assertThat(dismissals).isZero();
    }

    @Test void ownerUnloadingInsideActionCannotReopen() {
        var result = UiPage.of(1).view(n -> {
            views++;
            return Notice.builder(Text.plain("Test")).build();
        }).on((n, answer) -> {
            fixture.unload("PageOwner");
            return UiPage.next(2);
        }).show(ui, player);
        tick();
        click(new ButtonRole.Ack());
        tick();
        assertThat(result.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Closed<>(CloseReason.OWNER_UNLOADED));
        assertThat(views).isOne();
        assertThat(dismissals).isOne();
    }

    @Test void exitAfterBackgroundCompletionButBeforeViewerTaskWins() {
        var result = start();
        click(new ButtonRole.Yes());
        tick();
        pending.completeExceptionally(new IllegalStateException("late"));
        click(new ButtonRole.Cancel());
        tick();
        assertThat(result).isCompletedWithValue(new UiResult.Closed<>(CloseReason.PLAYER));
        assertThat(fixture.warnings()).isEmpty();
        verify(messages, never()).send(eq(player), any(Text.class));
    }

    @ParameterizedTest @ValueSource(strings = {"queued", "old", "transition", "waiting", "next"})
    void exitRemainsLiveAcrossFrames(String when) {
        var result = start();
        DialogTicket first = tickets.getFirst();
        assertThat(models.getFirst().escapeCloses()).isTrue();
        assertThat(models.getFirst().kind()).isEqualTo(DialogModel.Kind.MULTI_ACTION);
        assertThat(models.getFirst().exit().label()).isEqualTo(Component.text("ultitools:ui.leave"));
        click(new ButtonRole.Yes());
        if (!when.equals("queued")) { tick(); }
        if (when.equals("transition") || when.equals("waiting")) {
            fixture.advanceTicks(22);
            assertThat(models.getLast().title()).isEqualTo(Component.text("ultitools:ui.processing"));
            assertThat(models.getLast().buttons().getFirst().role()).isInstanceOf(ButtonRole.Cancel.class);
        }
        if (when.equals("next")) { pending.complete(UiPage.next(2)); tick(); }
        var exit = when.equals("waiting") ? tickets.getLast() : first;
        int shown = tickets.size();
        exit.accept(new ButtonRole.Cancel(), null, player);
        pending.complete(UiPage.next(3));
        tick();
        assertThat(result).isCompletedWithValue(new UiResult.Closed<>(CloseReason.PLAYER));
        assertThat(views).isEqualTo(when.equals("next") ? 2 : 1);
        assertThat(tickets).hasSize(shown);
        assertThat(actions).isEqualTo(when.equals("queued") ? 0 : 1);
        assertThat(dismissals).isOne();
    }

    @Test void pendingOperationTimesOutWithoutCancellingOrReopening() {
        var result = start();
        click(new ButtonRole.No());
        fixture.advanceTicks(19);
        assertThat(tickets).hasSize(1);
        fixture.advanceTicks(5);
        assertThat(tickets).hasSize(2);
        assertThat(result).isNotDone();
        fixture.advanceTicks(180);
        assertThat(result).isCompletedWithValue(new UiResult.Closed<>(CloseReason.TIMED_OUT));
        verify(messages).send(player, Text.of(MessageKey.of("ultitools", "ui.pending")));
        assertThat(pending.complete(UiPage.next(2))).isTrue();
        tick();
        assertThat(tickets).hasSize(2);
        assertThat(views).isOne();
        assertThat(dismissals).isOne();
    }

    @Test void everyBusinessPageGetsTenMinutesAndALateOldTimerCannotCloseIt() {
        var scheduler = mock(Scheduler.class, delegatesTo(fixture.scheduler()));
        var delegate = fixture.scheduler().global();
        var global = mock(TaskContext.class, delegatesTo(delegate));
        doReturn(global).when(scheduler).global();
        List<Runnable> expiries = new ArrayList<>();
        Duration idle = Duration.ofMinutes(10);
        doAnswer(call -> {
            Runnable task = call.getArgument(1);
            expiries.add(task);
            return delegate.runLater(idle, task);
        }).when(global).runLater(eq(idle), any(Runnable.class));
        try (var runtime = new UiRuntime(scheduler, new InMemoryContainerRuntime(), mock(Logger.class),
                Thread.currentThread())) {
            runtime.register(backend);
            ui = runtime.service("PageOwner");
            var result = start();
            click(new ButtonRole.Yes());
            fixture.advanceTicks(24);
            assertThat(expiries).hasSize(1);
            assertThat(tickets).hasSize(2);
            pending.complete(UiPage.next(2));
            tick();
            assertThat(expiries).hasSize(2);
            assertThat(models.getLast().title()).isEqualTo(Component.text("Step 2"));
            expiries.getFirst().run(); // Replay an already queued callback despite cancellation.
            tick();
            assertThat(result).isNotDone();
            assertThat(dismissals).isZero();
            expiries.getLast().run();
            tick();
            assertThat(result).isCompletedWithValue(new UiResult.Closed<>(CloseReason.TIMED_OUT));
            assertThat(dismissals).isOne();
            verify(messages, never()).send(eq(player), any(Text.class));
        }
    }

    @ParameterizedTest @ValueSource(strings = {"DEATH", "WORLD_CHANGE", "OTHER_SCREEN", "quit", "unload", "replace"})
    void interruptionDuringWaitDiscardsLateResults(String event) {
        var result = start();
        click(new ButtonRole.Yes());
        fixture.advanceTicks(24);
        assertThat(tickets).hasSize(2);
        assertThat(current.isCurrent()).isTrue();
        CloseReason reason = switch (event) {
            case "quit" -> { fixture.disconnect(player); yield CloseReason.DISCONNECTED; }
            case "unload" -> { fixture.unload("PageOwner"); yield CloseReason.OWNER_UNLOADED; }
            case "replace" -> {
                ui.show(player, Notice.builder(Text.plain("Replacement")).build());
                yield CloseReason.REPLACED;
            }
            default -> { backend.interrupt(player, CloseCause.valueOf(event)); yield CloseReason.INTERRUPTED; }
        };
        tick();
        assertThat(current.isCurrent()).isFalse();
        assertThat(result).isCompletedWithValue(new UiResult.Closed<>(reason));
        if (reason == CloseReason.INTERRUPTED) { assertThat(dismissals).isZero(); }
        if (reason == CloseReason.REPLACED) {
            assertThat(models.getLast().title()).isEqualTo(Component.text("Replacement"));
        }
        int closed = dismissals;
        tickets.getFirst().accept(new ButtonRole.Cancel(), null, player);
        assertThat(pending.complete(UiPage.next(2))).isTrue();
        fixture.advanceTicks(210);
        assertThat(views).isOne();
        assertThat(tickets).hasSize(reason == CloseReason.REPLACED ? 3 : 2);
        assertThat(dismissals).isEqualTo(closed);
        verify(messages, never()).send(eq(player), any(Text.class));
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void synchronousAndWrappedAsyncRefusalsOnlySendTheOriginalText(boolean async) {
        var reason = Text.plain("Not enough money");
        var page = UiPage.of(1).view(n -> Notice.builder(Text.plain("Buy")).build());
        var refusal = Refusal.of(reason);
        var result = (async
                ? page.onAsync((n, ack) -> CompletableFuture.failedFuture(new java.util.concurrent.CompletionException(refusal)))
                : page.on((n, ack) -> { throw refusal; })).show(ui, player);
        tick();
        click(new ButtonRole.Ack());
        tick();
        assertThat(result.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Closed<>(CloseReason.INTERRUPTED));
        verify(messages).send(player, reason);
        verify(messages, times(1)).send(eq(player), any(Text.class));
        assertThat(fixture.warnings()).isEmpty();
        assertThat(dismissals).isOne();
    }

    @ParameterizedTest @ValueSource(strings = {"throw", "failed", "cancel", "nullStage", "nullValue", "view"})
    void errorsWarnTheOwnerAndCloseWithADistinctMessage(String fault) {
        var result = UiPage.of(1).view(n -> {
            if (n == 2) { throw new IllegalStateException("bad view"); }
            return Notice.builder(Text.plain("Notice")).build();
        }).onAsync((n, ack) -> switch (fault) {
            case "throw" -> throw new IllegalStateException("bad action");
            case "nullStage" -> null;
            default -> pending;
        }).show(ui, player);
        tick();
        assertThat(models.getFirst().exit().label()).isEqualTo(Component.text("ultitools:ui.leave"));
        click(new ButtonRole.Ack());
        tick();
        switch (fault) {
            case "view" -> pending.complete(UiPage.next(2));
            case "failed" -> pending.completeExceptionally(new IllegalStateException("bad stage"));
            case "cancel" -> pending.cancel(false);
            case "nullValue" -> pending.complete(null);
            default -> { /* already thrown */ }
        }
        tick();
        assertThat(result.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Closed<>(CloseReason.INTERRUPTED));
        assertThat(fixture.warnings()).singleElement().satisfies(w -> {
            assertThat(w.getMessage()).contains("PageOwner");
            assertThat(w.getThrown()).isNotNull();
        });
        verify(messages).send(player, Text.of(MessageKey.of("ultitools", "ui.error")));
        assertThat(dismissals).isOne();
        assertThat(tickets).hasSize(1);
    }

    @Test void choicePreservesCustomExitAndNoticeAcknowledgesOnlyOnExplicitClick() {
        var choice = UiPage.of(1).view(n -> Choice.<Integer>builder(Text.plain("Pick"))
                .option(1, Text.plain("One")).cancel(Text.plain("Back")).build())
                .on((n, answer) -> UiPage.end()).show(ui, player);
        tick();
        assertThat(models.getFirst().exit().label()).isEqualTo(Component.text("Back"));
        click(new ButtonRole.Cancel());
        tick();
        assertThat(choice.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Closed<>(CloseReason.PLAYER));
        var notice = UiPage.of(1).view(n -> Notice.builder(Text.plain("Notice")).build())
                .on((n, ack) -> { actions++; return UiPage.end(); }).show(ui, player);
        tick();
        click(new ButtonRole.Ack());
        tick();
        assertThat(actions).isOne();
        assertThat(notice.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Completed<>(Ack.ACK));
    }

    @ParameterizedTest @ValueSource(booleans = {false,true})
    void packedMessagesKeepTheirSessionAcrossDoubleClicksAndDisconnect(boolean flow) {
        try (var papers = mockConstruction(PaperDialogPresenter.class)) {
            var panel = new PanelPresenter(PanelTheme.read(java.util.Map.of(),ignored -> {}));
            renderer = mock(DialogPresenter.class);
            doAnswer(call -> {
                assertThat(panel.tryShow(call.getArgument(0),call.getArgument(1),call.getArgument(2))).isNull();
                return null;
            }).when(renderer).show(any(),any(),any());
            var question = Confirm.builder(Text.plain("Erase?")).addBody(Text.plain("line\n".repeat(12))).build();
            var first = flow ? UiPage.of(1).view(n -> question).on((n,answer) -> {
                assertThat(answer).isTrue();
                actions++;
                return UiPage.end();
            }).show(ui,player) : ui.show(player,question);
            tick();
            now += Duration.ofMillis(300).toNanos();
            click(new ButtonRole.Yes());
            click(new ButtonRole.No());
            tick();
            assertThat(first.result().toCompletableFuture().join().value()).isEqualTo(flow ? Ack.ACK : Boolean.TRUE);
            assertThat(actions).isEqualTo(flow ? 1 : 0);
            var notice = Notice.builder(Text.plain("Done")).build();
            var second = flow ? UiPage.of(1).view(n -> notice).on((n,answer) -> {
                actions++;
                return UiPage.end();
            }).show(ui,player) : ui.show(player,notice);
            tick();
            tickets.getFirst().accept(new ButtonRole.Yes(),null,player);
            assertThat(second.isOpen()).isTrue();
            fixture.disconnect(player);
            tick();
            click(new ButtonRole.Ack());
            tick();
            assertThat(second.result().toCompletableFuture().join()).isEqualTo(new UiResult.Closed<>(CloseReason.DISCONNECTED));
            assertThat(actions).isEqualTo(flow ? 1 : 0);
            verify(papers.constructed().getFirst()).showPages(same(player),any(),same(tickets.getFirst()));
            verify(papers.constructed().getFirst()).showPanel(same(player),any(),same(tickets.getLast()));
        }
    }

    @Test void implicitDialogBeforeFirstLayoutKeepsDarkDialogColors() {
        var title = Text.plain("First");
        UiPage.of(1).view(n -> Choice.<Integer>builder(title).option(1,title).build())
                .on((n,answer) -> UiPage.end()).show(ui,player);
        tick();
        var model = models.getFirst();
        assertThat(model.theme()).isNull();
        var colors = PanelTheme.read(java.util.Map.of(),ignored -> {});
        assertThat(colors.colors().get("panel").value()).isEqualTo(0x10141c);
    }

    @Test void themeSurvivesWaitingAndAnExplicitDialogUntilAnotherLayout() {
        var title = Text.plain("Visit");
        var page = Layout.<Boolean>builder(title).root(Controls.button(title, true)).theme(Theme.DARK).build();
        UiPage.of(0).<Boolean>view(n -> switch (n) {
            case 0 -> page;
            case 1 -> Confirm.builder(title).theme(Theme.LIGHT).build();
            default -> Confirm.builder(title).build();
        }).onAsync((n, answer) -> n == 0 ? pending : CompletableFuture.completedFuture(UiPage.next(n + 1)))
                .show(ui, player);
        tick();
        assertThat(models.getFirst().theme()).isSameAs(Theme.DARK);
        click(new ButtonRole.Pick(0));
        fixture.advanceTicks(24);
        assertThat(models.getLast().theme()).isSameAs(Theme.DARK);
        pending.complete(UiPage.next(1));
        tick();
        assertThat(models.getLast().theme()).isSameAs(Theme.LIGHT);
        now += Duration.ofSeconds(1).toNanos();
        click(new ButtonRole.Yes());
        tick();
        assertThat(models.getLast().theme()).isSameAs(Theme.DARK);
    }

    @Test void directLayoutCompletesWithOnePlainAction() {
        var layout = Layout.<Integer>builder(Text.plain("Visit")).root(Controls.button(Text.plain("Go"), 7)).build();
        var session = ui.show(player, layout);
        tick();
        assertThat(session.wasShown()).isTrue();
        click(new ButtonRole.Pick(0));
        tick();
        assertThat(session.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Completed<>(7));
        assertThat(session.isOpen()).isFalse();
    }

    @Test void directFormPageValidatesAndMapsThePlainSubmit() {
        var name = TextInput.builder("name", Text.plain("Name")).build();
        var form = Form.builder(Text.plain("Visit")).input(name).required(name, Text.plain("Required")).build();
        var layout = FormPage.of(form, r -> "Hello " + r.get(name)).build();
        var session = ui.show(player, layout);
        tick();
        assertThat(session.wasShown()).isTrue();
        submit("");
        assertThat(session.isOpen()).isTrue();
        assertThat(models.getLast().status()).isEqualTo(Component.text("Required"));
        now += Duration.ofSeconds(1).toNanos();
        submit("Sam");
        assertThat(session.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Completed<>("Hello Sam"));
    }

    @Test void plainLayoutUsesButtonAndExit() {
        var layout = Layout.<Integer>builder(Text.plain("Title"))
                .root(Controls.button(Text.plain("Go"), 7)).build();
        var session = UiPage.of(1).view(n -> layout).on((n, value) -> {
            actions = value;
            return UiPage.end();
        }).show(ui, player);
        tick();
        assertThat(models).hasSize(1);
        assertThat(models.getFirst().exit().role()).isInstanceOf(ButtonRole.Cancel.class);
        click(models.getFirst().buttons().getFirst().role());
        tick();
        assertThat(actions).isEqualTo(7);
        assertThat(session.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Completed<>(Ack.ACK));
    }

    @Test void failedPlainNavigationUsesPageFailureHandling() {
        var title = Text.plain("Title");
        var session = UiPage.of(1).view(i -> Confirm.builder(title).build()).onAsync((i, yes) -> pending).show(ui, player);
        tick();
        var layout = Layout.<String>builder(title).root(Node.column(0, java.util.Collections.nCopies(9, Node.text(title)))).build();
        var scope = BuildScope.of(Theme.LIGHT, 288, java.util.Locale.US, (runs, size) -> runs.stream().mapToInt(run -> run.text().length()).sum(), text -> ((Text.Literal) text).component());
        LayoutFallback.show(backend, session, layout, new AtomicReference<>(() -> {}), ignored -> {},
                mock(UiBackend.BackendCallbacks.class), null, scope, UiPage.Labels.DEFAULT);
        renderer = mock(DialogPresenter.class);
        doThrow(new IllegalStateException("render")).when(renderer).show(any(), any(), any());
        now = 500_000_000;
        click(new ButtonRole.Pick(0));
        tick();
        assertThat(session.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Closed<>(CloseReason.INTERRUPTED));
        verify(messages).send(player, Text.of(MessageKey.of("ultitools", "ui.error")));
    }
}
