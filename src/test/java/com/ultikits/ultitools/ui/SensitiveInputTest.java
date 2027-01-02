package com.ultikits.ultitools.ui;

import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.dialog.*;
import com.ultikits.ultitools.ui.layout.Controls;
import com.ultikits.ultitools.ui.layout.FormPage;
import io.papermc.paper.dialog.DialogResponseView;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class SensitiveInputTest implements DialogPresenter.Capture {
    private static final String SAMPLE = "Sample73";
    private final Text title = Text.plain("Entry");
    private final TextInput field = TextInput.builder("code", title).sensitive().build();
    private final TextInput note = TextInput.builder("note", title).build();
    private final Form form = Form.builder(title).input(field).input(note).required(field, title)
            .check(note, "ok"::equals, title).build();
    private final List<String> actions = new ArrayList<>();
    private final List<DialogModel> frames = new ArrayList<>();
    private final Logger log = mock(Logger.class);
    private final Messages messages = mock(Messages.class);
    private DialogBackend backend;
    private DialogTicket ticket;
    private RuntimeFixture fixture;
    private Player viewer;
    private long now;

    @BeforeEach void setup() {
        viewer = MockBukkit.mock().addPlayer("Reader");
        fixture = new RuntimeFixture();
    }

    @AfterEach void cleanup() {
        try { fixture.close(); } finally { MockBukkit.unmock(); }
    }

    @Override public void present(Player p, DialogModel model, DialogTicket t, UiIntent<?> i) { show(p, model, t); }
    @Override public void show(Player p, DialogModel model, DialogTicket t) { frames.add(model); ticket = t; }
    @Override public void dismiss(Player p) { ticket = null; }

    private UiService service(boolean packed) {
        var service = fixture.service("Editor");
        when(messages.render(any(Text.class), any(Audience.class))).thenReturn(Component.text("Entry"));
        DialogPresenter plain = new DialogPresenter() {
            @Override public void show(Player p, DialogModel model, DialogTicket t) { SensitiveInputTest.this.show(p, model, t); }
            @Override public void dismiss(Player p) { ticket = null; }
        };
        backend = spy(ClockedDialogs.create(messages, packed ? this : plain, log, service.owner(), () -> now));
        fixture.register(backend);
        return service;
    }

    private DialogResponseView response(String text) {
        var response = mock(DialogResponseView.class);
        when(response.getText("i0")).thenReturn(SAMPLE);
        when(response.getText("i1")).thenReturn(text);
        return response;
    }

    private void press(int index, DialogResponseView values) {
        now += 400_000_000L;
        ticket.accept(frames.getLast().buttons().get(index).role(), values, viewer);
        fixture.advanceTicks(4);
    }

    private void checkFrame(int count, String retained) {
        assertThat(frames).hasSize(count);
        var inputs = frames.getLast().inputs();
        assertThat(((DialogModel.Text) inputs.getFirst()).initial()).isEmpty();
        assertThat(((DialogModel.Text) inputs.getLast()).initial()).isEqualTo(retained);
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void onlySubmitReadsSensitiveText(boolean packed) {
        var layout = FormPage.of(form, values -> values.get(field))
                .below("next", Controls.button(title, "next"), v -> v.get(field) + "/" + v.get(note)).build();
        UiPage.of(0).view(ignored -> layout).on((i, action) -> {
            actions.add(action);
            return UiPage.next(i + 1);
        }).show(service(packed), viewer);
        fixture.advanceTicks(2);
        var draft = response(SAMPLE);
        var next = frames.getFirst().buttons().getLast().role();
        ticket.accept(next, draft, viewer);
        ticket.accept(next, draft, viewer);
        fixture.advanceTicks(6);
        verify(draft, never()).getText("i0");
        checkFrame(3, SAMPLE);
        press(0, response("retry"));
        checkFrame(4, "retry");
        press(0, response("ok"));
        checkFrame(5, "");
        assertThat(actions).containsExactly("/" + SAMPLE, "/" + SAMPLE, SAMPLE);
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void discardNavigatesWithoutReadingFields(boolean packed) {
        var layout = FormPage.of(form, v -> "submit")
                .belowDiscarding("back", Controls.button(title, "back")).build();
        UiPage.of(0).view(ignored -> layout).on((i, action) -> {
            actions.add(action);
            return UiPage.next(i + 1);
        }).show(service(packed), viewer);
        fixture.advanceTicks(2);
        press(0, response("retry"));
        var draft = response("ok");
        press(1, draft);
        verify(draft, never()).getText("i0");
        verify(draft, never()).getText("i1");
        checkFrame(3, "");
        assertThat(actions).containsExactly("back");
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void leavingAndReturningStartsWithEmptyFields(boolean packed) {
        var layout = FormPage.of(form, v -> "submit").below("next", Controls.button(title, "next")).build();
        var away = Choice.<String>builder(title).option("return", title).build();
        UiPage.of(false).<String>view(other -> other ? away : layout).on((other, action) -> {
            actions.add(action);
            return UiPage.next(!other);
        }).show(service(packed), viewer);
        fixture.advanceTicks(2);
        var draft = response(SAMPLE);
        press(1, draft);
        verify(draft, never()).getText("i0");
        assertThat(frames.getLast().buttons().getFirst().role()).isInstanceOf(ButtonRole.Pick.class);
        press(0, null);
        checkFrame(3, "");
        assertThat(actions).containsExactly("next", "return");
    }

    @Test void standaloneRetry() {
        var session = service(false).show(viewer, form);
        fixture.advanceTicks(2);
        press(0, response(SAMPLE));
        checkFrame(2, SAMPLE);
        var retry = org.mockito.ArgumentCaptor.forClass(DialogMapper.Retry.class);
        verify(backend, times(2)).showPage(any(), any(), any(), any(), any(), retry.capture(), any(), any());
        assertThat(retry.getValue().values().get(field)).isEmpty();
        assertThat(retry.getValue().values().get(note)).isEqualTo(SAMPLE);
        assertThat(session.isOpen()).isTrue();
        press(0, response("ok"));
        var result = session.result().toCompletableFuture().join();
        assertThat(result.value().get(field)).isEqualTo(SAMPLE);
        assertThat(result.toString()).doesNotContain(SAMPLE);
    }

    @Test void conflictingSettings() {
        assertThat(field.sensitive()).isTrue();
        assertThat(field).isNotEqualTo(TextInput.builder("code", title).build());
        assertThatIllegalArgumentException().isThrownBy(() -> TextInput.builder("x", title)
                .initial(SAMPLE).sensitive().build()).withMessageContaining("initial").withMessageContaining("sensitive")
                .withMessageNotContaining(SAMPLE);
        assertThatIllegalArgumentException().isThrownBy(() -> TextInput.builder("x", title).sensitive().initial("").build());
    }

    @Test void rejectedAnswersAndSummaries() {
        assertThatIllegalArgumentException().isThrownBy(() ->
                FormResponse.of(form, Map.of(field, SAMPLE.repeat(10), note, "ok"))).withMessageNotContaining(SAMPLE);
        var logger = mock(Logger.class);
        var invalid = response("ok");
        when(invalid.getText("i0")).thenThrow(new IllegalArgumentException(SAMPLE));
        var result = new DialogAnswers(logger).read(form, new ButtonRole.Submit(), invalid, "Editor");
        assertThat(result).isEqualTo(new UiResult.Closed<>(CloseReason.PLAYER));
        verify(logger).log(eq(java.util.logging.Level.WARNING), contains("Editor"),
                org.mockito.ArgumentMatchers.<Throwable>argThat(e -> !e.toString().contains(SAMPLE) && e.getCause() == null));
        assertThat(form.toString()).doesNotContain(SAMPLE);
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void refusalPreservesReplyAndDiagnosticTypes(boolean available) {
        var logger = Logger.getLogger(com.ultikits.ultitools.text.internal.Refusals.class.getName());
        var capture = mock(java.util.logging.Handler.class);
        var refusal = com.ultikits.ultitools.exceptions.Refusal.of(title);
        var wrapped = new java.util.concurrent.CompletionException(refusal);
        UiPage.of(0).view(ignored -> form).on((i, values) -> {
            wrapped.addSuppressed(new IllegalArgumentException(values.get(field)));
            throw wrapped;
        }).show(service(false), viewer);
        fixture.advanceTicks(2);
        if (!available) doThrow(new IllegalStateException(SAMPLE)).when(messages).send(viewer, title);
        logger.addHandler(capture);
        try { press(0, response("ok")); }
        finally { logger.removeHandler(capture); }
        verify(messages).send(viewer, title);
        var record = org.mockito.ArgumentCaptor.forClass(java.util.logging.LogRecord.class);
        verify(capture, times(available ? 1 : 2)).publish(record.capture());
        for (var entry : record.getAllValues()) {
            assertThat(entry.getMessage()).doesNotContain(SAMPLE);
            assertThat(org.assertj.core.util.Throwables.getStackTrace(entry.getThrown())).doesNotContain(SAMPLE);
        }
        var logged = record.getAllValues().getFirst().getThrown();
        assertThat(logged).hasStackTraceContaining(IllegalArgumentException.class.getName())
                .hasStackTraceContaining(refusal.getClass().getName());
    }

    @Test void asyncDiagnosticRetainsCauseAndBoundsCycles() {
        var cause = new IllegalArgumentException(SAMPLE);
        var wrapper = new java.util.concurrent.CompletionException(cause);
        cause.addSuppressed(wrapper);
        UiPage.of(0).view(ignored -> form).onAsync((i, values) ->
                java.util.concurrent.CompletableFuture.failedFuture(wrapper)).show(service(false), viewer);
        fixture.advanceTicks(2);
        press(0, response("ok"));
        var logged = fixture.warnings().getFirst().getThrown();
        assertThat(logged.getCause()).hasMessage(IllegalArgumentException.class.getName());
        assertThat(logged.getCause().getStackTrace()).isEqualTo(cause.getStackTrace());
        assertThat(org.assertj.core.util.Throwables.getStackTrace(logged)).doesNotContain(SAMPLE);
    }

    @Test void queuedDraftRejectionWarnsOnceOnDelivery() {
        var ordinary = Form.builder(title).input(note).build();
        var layout = FormPage.of(ordinary, v -> "s").below("next", Controls.button(title, "next")).build();
        var session = UiPage.of(0).view(ignored -> layout).on((i, a) -> UiPage.next(i + 1)).show(service(false), viewer);
        fixture.advanceTicks(2);
        var next = frames.getFirst().buttons().getLast().role();
        ticket.accept(next, response("ok"), viewer);
        var bad = mock(DialogResponseView.class);
        for (int i = 0; i < 64; i++) ticket.accept(next, bad, viewer);
        verifyNoInteractions(log);
        fixture.advanceTicks(6);
        verify(log).log(eq(java.util.logging.Level.WARNING), contains("Editor"), any(Throwable.class));
        assertThat(session.isOpen()).isFalse();
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void diagnosticsIdentifyTheInvalidField(boolean missing) {
        var invalid = response("ok");
        when(invalid.getText("i0")).thenReturn(missing ? null : SAMPLE.repeat(10));
        assertThat(new DialogAnswers(log).read(form, new ButtonRole.Submit(), invalid, "Editor"))
                .isInstanceOf(UiResult.Closed.class);
        verify(log).log(eq(java.util.logging.Level.WARNING), contains("Editor"),
                org.mockito.ArgumentMatchers.<Throwable>argThat(e -> e.getMessage().contains("code") && !e.toString().contains(SAMPLE)));
    }

    @Test void mappedConfirmationRetainsOnlyDiagnosticStructureAfterSubmission() {
        var entry = FormPage.of(form, values -> values.get(field)).build();
        var session = UiPage.of("").view(value -> value.isEmpty() ? entry
                : Confirm.builder(title).build().<String>mapAnswer(ignored -> {
                    var failure = new IllegalStateException(value, new IllegalArgumentException(value));
                    failure.addSuppressed(new UnsupportedOperationException(value));
                    throw failure;
                })).on((ignored, answer) -> UiPage.next(answer)).show(service(false), viewer);
        fixture.advanceTicks(2);
        press(0, response("ok"));
        press(0, null);
        assertThat(session.result().toCompletableFuture())
                .isCompletedWithValue(new UiResult.Closed<>(CloseReason.INTERRUPTED));
        var logged = org.mockito.ArgumentCaptor.forClass(Throwable.class);
        verify(log).log(eq(java.util.logging.Level.WARNING), eq("Confirm.mapAnswer failed for owner Editor"), logged.capture());
        assertThat(org.assertj.core.util.Throwables.getStackTrace(logged.getValue())).doesNotContain(SAMPLE);
        assertThat(logged.getValue().getCause()).hasMessage(IllegalArgumentException.class.getName());
        assertThat(logged.getValue().getSuppressed()).singleElement()
                .satisfies(other -> assertThat(other).hasMessage(UnsupportedOperationException.class.getName()));
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void unusablePageAfterSubmissionLogsOnlyTheByteCount(boolean tooLong) {
        var body = Text.plain("body");
        var session = UiPage.of("").view(value -> value.isEmpty() ? form : Notice.builder(title).addBody(body).build())
                .on((ignored, answer) -> UiPage.next(((FormResponse) answer).get(field))).show(service(false), viewer);
        if (tooLong) when(messages.render(eq(body), any(Audience.class))).thenReturn(Component.text(SAMPLE.repeat(8_192)));
        else when(messages.render(eq(body), any(Audience.class))).thenThrow(new IllegalStateException(SAMPLE));
        fixture.advanceTicks(2);
        press(0, response("ok"));
        assertThat(session.result().toCompletableFuture())
                .isCompletedWithValue(new UiResult.Closed<>(CloseReason.INTERRUPTED));
        assertThat(fixture.warnings()).singleElement().satisfies(entry -> {
            assertThat(entry.getMessage()).contains("Editor").doesNotContain(SAMPLE);
            assertThat(org.assertj.core.util.Throwables.getStackTrace(entry.getThrown())).doesNotContain(SAMPLE);
            if (tooLong) assertThat(entry.getThrown()).hasMessageContaining("65536 modified UTF-8 bytes");
            else assertThat(entry.getThrown()).hasMessage(IllegalStateException.class.getName());
        });
    }

    @Test void submissionFailure() {
        var layout = FormPage.<String>of(form, v -> { throw new IllegalStateException(v.get(field)); }).build();
        var session = service(false).show(viewer, layout);
        fixture.advanceTicks(2);
        press(0, response("ok"));
        assertThat(session.isOpen()).isFalse();
        assertThat(fixture.warnings()).singleElement().satisfies(log -> {
            assertThat(log.getThrown()).hasNoCause().hasMessageNotContaining(SAMPLE);
            assertThat(log.getMessage()).contains("Editor").doesNotContain(SAMPLE);
        });
    }
}
