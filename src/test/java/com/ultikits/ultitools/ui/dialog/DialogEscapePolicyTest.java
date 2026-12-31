package com.ultikits.ultitools.ui.dialog;

import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.scheduling.ManualScheduler;
import com.ultikits.ultitools.ui.runtime.NoContainerRuntime;
import com.ultikits.ultitools.ui.runtime.UiRuntime;
import org.junit.jupiter.api.AfterEach;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Choice;
import com.ultikits.ultitools.ui.CloseReason;
import com.ultikits.ultitools.ui.Confirm;
import com.ultikits.ultitools.ui.Form;
import com.ultikits.ultitools.ui.FormResponse;
import com.ultikits.ultitools.ui.Notice;
import com.ultikits.ultitools.ui.TextInput;
import com.ultikits.ultitools.ui.UiBackend.BackendCallbacks;
import com.ultikits.ultitools.ui.Tone;
import com.ultikits.ultitools.ui.UiPage;
import com.ultikits.ultitools.ui.UiResult;
import com.ultikits.ultitools.ui.UiSession;
import java.util.ArrayList;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import java.util.UUID;
import java.util.logging.Logger;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.InventoryView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DialogEscapePolicyTest {
    private final Messages messages = mock(Messages.class);
    private final DialogPresenter presenter = mock(DialogPresenter.class);
    private final Player viewer = mock(Player.class);
    private final Logger logger = mock(Logger.class);
    private final ManualScheduler.Engine clock = new ManualScheduler.Engine();
    private final UiRuntime runtime = new UiRuntime(clock.scheduler("EscapePolicy"), new NoContainerRuntime(),
            logger, Thread.currentThread());
    private final DialogBackend backend = new DialogBackend(messages, presenter, logger, runtime::ownerName);

    @AfterEach
    void closeRuntime() {
        runtime.close();
        clock.close();
    }

    @BeforeEach
    void setUp() {
        when(viewer.isOnline()).thenReturn(true);
        when(viewer.getUniqueId()).thenReturn(UUID.randomUUID());
        InventoryView current = mock(InventoryView.class);
        when(current.getType()).thenReturn(InventoryType.CHEST);
        when(viewer.getOpenInventory()).thenReturn(current);
        when(messages.render(any(Text.class), any(Audience.class))).thenAnswer(invocation -> {
            Text text = invocation.getArgument(0);
            return text instanceof Text.Literal literal ? literal.component() : Component.text(((Text.Translated) text).key().translationKey());
        });
    }

    @Test
    void notice_cannotCloseWithEscape() {
        DialogMapper mapper = new DialogMapper(messages);
        assertThat(mapper.map(Notice.builder(Text.plain("t")).build(), viewer, DialogBackend.ESCAPE_CLOSES).escapeCloses()).isFalse();
        assertThat(new DialogBackend(messages, new PaperDialogPresenter(), logger, runtime::ownerName).priority())
                .isEqualTo(100);
    }

    @ParameterizedTest
    @CsvSource({
            "false, PRIMARY, , false", "false, DANGER, false, false",
            "false, DANGER, , true", "false, PRIMARY, true, true",
            "true, PRIMARY, , false", "true, DANGER, false, false",
            "true, DANGER, , true", "true, PRIMARY, true, true"
    })
    void escapeNeverConfirmsEvenIfYesArrivesNext(boolean page, Tone tone, Boolean override, boolean noFirst) {
        runtime.register(backend);
        var builder = Confirm.builder(Text.plain("Delete")).yesTone(tone);
        if (override != null) builder.cancelFirst(override);
        var confirm = builder.build();
        var service = runtime.service("EscapePolicy");
        var answers = new ArrayList<Boolean>();
        UiSession<?> session = page ? UiPage.of(0).<Boolean>view(i -> confirm).on((i, answer) -> {
            answers.add(answer);
            return UiPage.end();
        }).show(service, viewer) : service.show(viewer, confirm);
        clock.advanceTicks(3);
        var captured = ArgumentCaptor.forClass(DialogModel.class);
        var ticket = ArgumentCaptor.forClass(DialogTicket.class);
        verify(presenter).show(eq(viewer), captured.capture(), ticket.capture());
        var model = captured.getValue();
        assertThat(model.escapeCloses()).isTrue();
        assertThat(model.buttons()).extracting(DialogModel.Button::role).containsExactly(
                noFirst ? new ButtonRole.No() : new ButtonRole.Yes(),
                noFirst ? new ButtonRole.Yes() : new ButtonRole.No());
        boolean leave = page || noFirst;
        if (leave) {
            assertThat(model.kind()).isEqualTo(DialogModel.Kind.MULTI_ACTION);
            assertThat(model.exit().role()).isEqualTo(new ButtonRole.Cancel());
        } else {
            assertThat(model.kind()).isEqualTo(DialogModel.Kind.CONFIRMATION);
            assertThat(model.exit()).isNull();
        }
        // Vanilla binds Escape to the exit action or the second confirmation button.
        var escape = leave ? model.exit() : model.buttons().getLast();
        ticket.getValue().accept(escape.role(), null, viewer);
        ticket.getValue().accept(escape.role(), null, viewer);
        ticket.getValue().accept(new ButtonRole.Yes(), null, viewer);
        clock.advanceTicks(3);
        assertThat(answers).isEmpty();
        assertThat(session.result().toCompletableFuture().getNow(null)).isEqualTo(leave
                ? new UiResult.Closed<>(CloseReason.PLAYER) : new UiResult.Completed<>(false));
    }

    @Test
    void form_hasAnExplicitCancelButtonAndReportsPlayerClosed() {
        UiSession<FormResponse> session = runtime.service("EscapePolicy").show(viewer, Form.builder(Text.plain("t"))
                .input(TextInput.builder("name", Text.plain("Name")).build()).build());
        BackendCallbacks<FormResponse> callbacks = mock(BackendCallbacks.class);
        backend.open(session, callbacks);
        ArgumentCaptor<DialogModel> model = ArgumentCaptor.forClass(DialogModel.class);
        ArgumentCaptor<DialogTicket> ticket = ArgumentCaptor.forClass(DialogTicket.class);
        verify(presenter).show(eq(viewer), model.capture(), ticket.capture());
        assertThat(model.getValue().escapeCloses()).isFalse();
        assertThat(model.getValue().kind()).isEqualTo(DialogModel.Kind.CONFIRMATION);
        assertThat(model.getValue().buttons()).containsExactly(
                new DialogModel.Button(Component.text("ultitools:ui.submit"), null, new ButtonRole.Submit()),
                new DialogModel.Button(Component.text("ultitools:ui.cancel"), null, new ButtonRole.Cancel()));
        ticket.getValue().accept(model.getValue().buttons().get(1).role(), null, viewer);
        verify(callbacks).closed(CloseReason.PLAYER);
        verify(callbacks, never()).completed(any());
        backend.close(session);
        verify(presenter, never()).dismiss(any());
    }

    @Test
    void prefilledMultilineFormPreservesTheStandaloneConfirmation() {
        runtime.register(backend);
        var note = TextInput.builder("note", Text.plain("Note")).initial("Hello").maxLines(3).build();
        var session = runtime.service("EscapePolicy").show(viewer, Form.builder(Text.plain("Edit")).input(note).build());
        clock.advanceTicks(3);
        var captured = ArgumentCaptor.forClass(DialogModel.class);
        var ticket = ArgumentCaptor.forClass(DialogTicket.class);
        verify(presenter).show(eq(viewer), captured.capture(), ticket.capture());
        var model = captured.getValue();
        assertThat(model.escapeCloses()).isFalse();
        assertThat(model.kind()).isEqualTo(DialogModel.Kind.CONFIRMATION);
        assertThat(model.exit()).isNull();
        assertThat(model.buttons()).extracting(DialogModel.Button::role)
                .containsExactly(new ButtonRole.Submit(), new ButtonRole.Cancel());
        ticket.getValue().accept(model.buttons().getLast().role(), null, viewer);
        clock.advanceTicks(3);
        assertThat(session.result().toCompletableFuture())
                .isCompletedWithValue(new com.ultikits.ultitools.ui.UiResult.Closed<>(CloseReason.PLAYER));
    }

    @Test
    void lineLimitRetryKeepsTheDraftAndTheTwoButtons() {
        runtime.register(backend);
        var note = TextInput.builder("note", Text.plain("Note")).initial("Hello").maxLines(3).build();
        runtime.service("EscapePolicy").show(viewer, Form.builder(Text.plain("Edit")).input(note).build());
        clock.advanceTicks(3);
        var ticket = ArgumentCaptor.forClass(DialogTicket.class);
        verify(presenter).show(eq(viewer), any(), ticket.capture());
        var response = mock(io.papermc.paper.dialog.DialogResponseView.class);
        when(response.getText("i0")).thenReturn("a\nb\nc\nd");
        ticket.getValue().accept(new ButtonRole.Submit(), response, viewer);
        clock.advanceTicks(3);
        var frames = ArgumentCaptor.forClass(DialogModel.class);
        verify(presenter, org.mockito.Mockito.times(2)).show(eq(viewer), frames.capture(), any());
        var retry = frames.getValue();
        assertThat(retry.status()).isEqualTo(Component.text("ultitools:ui.max_lines"));
        assertThat(((DialogModel.Text) retry.inputs().getFirst()).initial()).isEqualTo("a\nb\nc\nd");
        assertThat(retry.buttons()).isEqualTo(frames.getAllValues().getFirst().buttons());
        assertThat(retry.kind()).isEqualTo(DialogModel.Kind.CONFIRMATION);
        assertThat(retry.escapeCloses()).isFalse();
    }

    @Test
    void choice_hasAnExplicitCancelExitAndReportsPlayerClosed() {
        UiSession<String> session = runtime.service("EscapePolicy").show(viewer,
                Choice.<String>builder(Text.plain("t")).option("value", Text.plain("Pick")).build());
        BackendCallbacks<String> callbacks = mock(BackendCallbacks.class);
        backend.open(session, callbacks);
        ArgumentCaptor<DialogModel> model = ArgumentCaptor.forClass(DialogModel.class);
        ArgumentCaptor<DialogTicket> ticket = ArgumentCaptor.forClass(DialogTicket.class);
        verify(presenter).show(eq(viewer), model.capture(), ticket.capture());
        assertThat(model.getValue().escapeCloses()).isFalse();
        assertThat(model.getValue().kind()).isEqualTo(DialogModel.Kind.MULTI_ACTION);
        assertThat(model.getValue().exit()).isEqualTo(
                new DialogModel.Button(Component.text("ultitools:ui.cancel"), null, new ButtonRole.Cancel()));
        ticket.getValue().accept(model.getValue().exit().role(), null, viewer);
        verify(callbacks).closed(CloseReason.PLAYER);
        verify(callbacks, never()).completed(any());
        backend.close(session);
        verify(presenter, never()).dismiss(any());
    }
}
