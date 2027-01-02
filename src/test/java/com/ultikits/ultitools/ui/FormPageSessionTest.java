package com.ultikits.ultitools.ui;

import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.dialog.*;
import com.ultikits.ultitools.ui.layout.Controls;
import com.ultikits.ultitools.ui.layout.FormPage;
import com.ultikits.ultitools.ui.layout.FormPart;
import com.ultikits.ultitools.ui.layout.Node;
import com.ultikits.ultitools.ui.layout.Theme;
import com.ultikits.ultitools.ui.dialog.panel.PanelDelivery;
import com.ultikits.ultitools.ui.dialog.panel.PanelMotion;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import static org.assertj.core.api.Assertions.atIndex;
import io.papermc.paper.dialog.DialogResponseView;
import java.util.*;
import java.util.logging.Logger;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class FormPageSessionTest implements DialogPresenter.Capture {
    private final List<DialogModel> frames = new ArrayList<>();
    private final List<String> actions = new ArrayList<>();
    private final Text title = Text.plain("Note");
    private TextInput note = TextInput.builder("note", title).build();
    private final ToggleInput gift = ToggleInput.of("gift", title, false);
    private Player viewer;
    private RuntimeFixture fixture;
    private DialogTicket ticket;
    private long now;
    private int mapped;
    private boolean full;
    private boolean repeat;

    @ParameterizedTest @ValueSource(booleans={true,false})
    void lineLimitAfterExtraButtonKeepsRows(boolean status) {
        var service = fixture.service("FormOwner");
        var messages = mock(Messages.class);
        when(messages.render(any(Text.class),any(Audience.class))).thenReturn(Component.text("Note"));
        fixture.register(ClockedDialogs.create(messages,this,mock(Logger.class),service.owner(),() -> now));
        var form = Form.builder(title).input(TextInput.builder("note",title).maxLines(2).build());
        if (status) form.status(title);
        var layout = FormPage.of(form.build(),r -> "submit").below("extra",Controls.button(title,"extra")).build();
        UiPage.of(0).view(i -> layout).on((i,a) -> { actions.add(a); return UiPage.next(i+1); }).show(service,viewer);
        fixture.advanceTicks(2);
        int rows = frames.getFirst().body().getFirst().children().size();
        var response = mock(DialogResponseView.class);
        when(response.getText("i0")).thenReturn("Hello");
        ticket.accept(frames.getLast().buttons().getLast().role(),response,viewer);
        fixture.advanceTicks(4);
        assertThat(((DialogModel.Text) frames.getLast().inputs().getFirst()).initial()).isEqualTo("Hello");
        assertThat(frames.getLast().body().getFirst().children()).hasSize(rows);
        submit("a\nb\nc");
        assertThat(actions).containsExactly("extra");
        var retry = frames.getLast();
        assertThat(((DialogModel.Text)retry.inputs().getFirst()).initial()).isEqualTo("a\nb\nc");
        assertThat(retry.buttons()).hasSize(2);
        assertThat(retry.body().getFirst().children()).hasSize(rows);
    }

    @ParameterizedTest @ValueSource(booleans={true,false})
    void multilineRetryKeepsLineBreaks(boolean packed) {
        note = TextInput.builder("note", title).maxLines(4).initial("公告\n" + "W".repeat(25)).build();
        open(packed,false);
        submit("a\nb\nc\nd\ne");
        assertThat(mapped).isZero();
        var retry = (DialogModel.Text) frames.getLast().inputs().getFirst();
        assertThat(retry.initial()).isEqualTo("a\nb\nc\nd\ne");
        assertThat(retry.maxLines()).isEqualTo(4);
        submit("first\nsecond");
        assertThat(actions).containsExactly("first\nsecondtrue");
    }

    @ParameterizedTest @ValueSource(booleans={true,false})
    void draftActionReceivesUnvalidatedEdits(boolean packed) {
        var service = fixture.service("FormOwner");
        var messages = mock(Messages.class);
        when(messages.render(any(Text.class),any(Audience.class))).thenReturn(Component.text("Note"));
        DialogPresenter plain = new DialogPresenter() {
            public void show(Player p, DialogModel m, DialogTicket t) { FormPageSessionTest.this.show(p,m,t); }
            public void dismiss(Player p) { ticket = null; }
        };
        fixture.register(ClockedDialogs.create(messages,packed ? this : plain,mock(Logger.class),service.owner(),() -> now));
        var form = Form.builder(title).input(note).check(note,ignored -> false,title).build();
        var layout = FormPage.of(form,r -> "submit")
                .below("check",com.ultikits.ultitools.ui.layout.Controls.button(title,"check"),r -> r.get(note)).build();
        UiPage.of(0).view(ignored -> layout).on((ignored,a) -> { actions.add(a); return UiPage.end(); }).show(service,viewer);
        fixture.advanceTicks(2);
        var response = mock(DialogResponseView.class);
        when(response.getText("i0")).thenReturn("Edited");
        ticket.accept(frames.getLast().buttons().getLast().role(),response,viewer);
        fixture.advanceTicks(4);
        assertThat(actions).containsExactly("Edited");
    }

    @ParameterizedTest @ValueSource(booleans={true,false})
    void unsafeHeadersBecomeTextAndWarnOnce(boolean packed) {
        var service = fixture.service("FormOwner");
        var messages = mock(Messages.class);
        var hint = Text.plain("Discard edits");
        var logger = mock(Logger.class);
        when(messages.render(any(Text.class),any(Audience.class))).thenReturn(Component.text("Note"));
        when(messages.render(eq(hint),any(Audience.class))).thenReturn(Component.text("Discard edits"));
        DialogPresenter plain = new DialogPresenter() {
            public void show(Player p, DialogModel m, DialogTicket t) { FormPageSessionTest.this.show(p,m,t); }
            public void dismiss(Player p) { ticket = null; }
        };
        fixture.register(ClockedDialogs.create(messages,packed ? this : plain,logger,service.owner(),() -> now));
        var form = Form.builder(title).input(note).build();
        UiPage.of(0).view(i -> {
            Node<String> header = i == 0 ? Controls.button(title,"go") : Node.target(title,"go",Node.text(title)).hint(hint);
            var builder = FormPage.of(form, r -> "submit").header(header,20);
            if (i == 2) builder.allowDiscardOnNavigation();
            return builder.build();
        }).on((i,a) -> UiPage.next(i+1)).show(service,viewer);
        fixture.advanceTicks(2);
        for (int i = 0; i < 2; i++) {
            assertThat(frames.getLast().body()).contains(Component.text("Note"));
            if (i == 1) assertThat(frames.getLast().body()).contains(Component.text("Discard edits"));
            assertThat(frames.getLast().buttons()).extracting(DialogModel.Button::role).containsExactly(new ButtonRole.Submit());
            var response = mock(DialogResponseView.class);
            when(response.getText("i0")).thenReturn("typed");
            now += 400_000_000L;
            ticket.accept(new ButtonRole.Submit(),response,viewer);
            fixture.advanceTicks(4);
            assertThat(frames).hasSize(i+2);
        }
        verify(logger,times(1)).warning(contains("allowDiscardOnNavigation"));
        if (!packed) assertThat(frames.getLast().buttons().getLast().role()).isInstanceOf(ButtonRole.Pick.class);
    }

    @ParameterizedTest @ValueSource(booleans={true,false})
    void queuedClicksSurviveSiblingStateChanges(boolean initiallyDisabled) {
        var service = fixture.service("FormOwner");
        var messages = mock(Messages.class);
        when(messages.render(any(Text.class),any(Audience.class))).thenReturn(Component.text("Note"));
        fixture.register(ClockedDialogs.create(messages,this,mock(Logger.class),service.owner(),() -> now));
        var form = Form.builder(title).input(note).build();
        UiPage.of(0).view(i -> FormPage.of(form,r -> "submit")
                .below("minus",Controls.button(title,(i == 0) == initiallyDisabled ? null : "minus"))
                .below("plus",Controls.button(title,"plus")).build())
                .on((i,a) -> { actions.add(a); return UiPage.next(a.equals("plus") ? i+1 : i-1); }).show(service,viewer);
        fixture.advanceTicks(2);
        var first = ticket;
        var plus = frames.getLast().buttons().get(2).role();
        var response = mock(DialogResponseView.class);
        when(response.getText("i0")).thenReturn("draft");
        for (int i=0;i<3;i++) first.accept(plus,response,viewer);
        fixture.advanceTicks(12);
        assertThat(actions).containsExactly("plus","plus","plus");
        // a fresh click on the redrawn row, 100 ms after it appeared
        now += 100_000_000L;
        ticket.accept(frames.getLast().buttons().get(2).role(),response,viewer);
        fixture.advanceTicks(6);
        assertThat(actions).containsExactly("plus","plus","plus","plus");
    }

    @Test void disabledRowKeepsPanelAndBreaksClickInheritance() {
        var service = fixture.service("FormOwner");
        var messages = mock(Messages.class);
        when(messages.render(any(Text.class),any(Audience.class))).thenReturn(Component.text("Note"));
        fixture.register(ClockedDialogs.create(messages,this,mock(Logger.class),service.owner(),() -> now));
        var form = Form.builder(title).input(note).build();
        UiPage.of(0).view(i -> FormPage.of(form,r -> "submit")
                .below("add",Controls.button(title,i == 1 ? null : "add"))
                .below("next",Controls.button(title,"next")).build())
                .on((i,a) -> { actions.add(a); return UiPage.next(i+1); }).show(service,viewer);
        fixture.advanceTicks(2);
        var first = ticket;
        var add = frames.getLast().buttons().get(1).role();
        var response = mock(DialogResponseView.class);
        when(response.getText("i0")).thenReturn("draft");
        first.accept(add,response,viewer);
        first.accept(add,response,viewer);
        fixture.advanceTicks(6);
        var disabled = frames.getLast();
        assertThat(disabled.buttons()).hasSize(3);
        assertThat(disabled.buttons().get(1).role()).isNotInstanceOf(ButtonRole.Control.class);
        now += 400_000_000L;
        ticket.accept(disabled.buttons().get(1).role(),null,viewer);
        fixture.advanceTicks(4);
        assertThat(frames).hasSize(2);
        assertThat(actions).containsExactly("add");
        ticket.accept(disabled.buttons().getLast().role(),response,viewer);
        fixture.advanceTicks(4);
        assertThat(((DialogModel.Text) frames.getLast().inputs().getFirst()).initial()).isEqualTo("draft");
        now += 400_000_000L;
        first.accept(add,response,viewer);
        fixture.advanceTicks(4);
        assertThat(actions).containsExactly("add","next");
        ticket.accept(frames.getLast().buttons().get(1).role(),response,viewer);
        fixture.advanceTicks(4);
        assertThat(actions).containsExactly("add","next","add");
    }

    @Test void plainControlsRetainDraftAndHeader() {
        repeat = true;
        open(false,false);
        var model = frames.getLast();
        assertThat(model.buttons()).hasSize(2);
        assertThat(model.body()).contains(Component.text("Note"));
        var response = mock(DialogResponseView.class);
        when(response.getText("i0")).thenReturn("draft");
        when(response.getBoolean("i1")).thenReturn(true);
        ticket.accept(model.buttons().getLast().role(),response,viewer);
        fixture.advanceTicks(4);
        assertThat(actions).containsExactly("0");
        assertThat(((DialogModel.Text) frames.getLast().inputs().getFirst()).initial()).isEqualTo("draft");
    }

    @ParameterizedTest @ValueSource(booleans={true,false})
    void pendingDraftActionDropsDoubleClicksUntilTheNextForm(boolean packed) {
        var service = fixture.service("FormOwner");
        var messages = mock(Messages.class);
        when(messages.render(any(Text.class),any(Audience.class))).thenReturn(Component.text("Note"));
        DialogPresenter plain = new DialogPresenter() {
            public void show(Player p, DialogModel m, DialogTicket t) { FormPageSessionTest.this.show(p,m,t); }
            public void dismiss(Player p) { ticket = null; }
        };
        fixture.register(ClockedDialogs.create(messages, packed ? this : plain, mock(Logger.class), service.owner(), () -> now));
        var waiting = new java.util.concurrent.CompletableFuture<Optional<Integer>>();
        var form = Form.builder(title).input(note).build();
        var layout = FormPage.of(form, r -> "submit")
                .below("buy", com.ultikits.ultitools.ui.layout.Controls.button(title, "buy"), r -> r.get(note)).build();
        UiPage.of(0).view(ignored -> layout).onAsync((i,a) -> {
            actions.add(i + ":" + a);
            return waiting;
        }).show(service,viewer);
        fixture.advanceTicks(2);
        var first = ticket;
        var buy = frames.getLast().buttons().getLast().role();
        var response = mock(DialogResponseView.class);
        when(response.getText("i0")).thenReturn("draft");
        first.accept(buy,response,viewer);
        first.accept(buy,response,viewer);
        fixture.advanceTicks(3);
        first.accept(buy,response,viewer);
        assertThat(actions).containsExactly("0:draft");
        waiting.complete(UiPage.next(1));
        fixture.advanceTicks(5);
        assertThat(ticket).isNotSameAs(first);
        assertThat(((DialogModel.Text) frames.getLast().inputs().getFirst()).initial()).isEqualTo("draft");
        assertThat(actions).containsExactly("0:draft");
        now += 400_000_000L;
        first.accept(buy,response,viewer);
        fixture.advanceTicks(3);
        assertThat(actions).containsExactly("0:draft");
        ticket.accept(frames.getLast().buttons().getLast().role(),response,viewer);
        fixture.advanceTicks(3);
        assertThat(actions).containsExactly("0:draft","1:draft");
    }

    @Test void redrawWithAnExplicitAlternativeUsesItWhenTheHeaderNoLongerFits() {
        var service = fixture.service("FormOwner");
        var messages = mock(Messages.class);
        when(messages.render(any(Text.class), any(Audience.class))).thenReturn(Component.text("Note"));
        fixture.register(ClockedDialogs.create(messages, this, mock(Logger.class), service.owner(), () -> now));
        var form = Form.builder(title).input(note).build();
        var alternative = Choice.<String>builder(title).option("other",title).build();
        UiPage.of(0).view(i -> FormPage.of(form,r -> r.get(note))
                .below("add",com.ultikits.ultitools.ui.layout.Controls.button(title,"add"))
                .header(Node.space(i == 0 ? 8 : 300,8),8).fallback(alternative).build())
                .on((i,a) -> { actions.add(a); return i == 0 ? UiPage.next(1) : UiPage.end(); }).show(service,viewer);
        fixture.advanceTicks(2);
        var response = mock(DialogResponseView.class);
        when(response.getText("i0")).thenReturn("draft");
        ticket.accept(frames.getLast().buttons().getLast().role(),response,viewer);
        fixture.advanceTicks(4);
        assertThat(frames.getLast().buttons().getFirst().role()).isInstanceOf(ButtonRole.Pick.class);
        now += 400_000_000L;
        ticket.accept(frames.getLast().buttons().getFirst().role(),null,viewer);
        fixture.advanceTicks(3);
        assertThat(actions).containsExactly("add","other");
    }

    @Test void olderFrameCanRepeatAnActionButCannotOverwriteNewerText() {
        repeat = true;
        open(true,false);
        var old = ticket;
        var role = frames.getLast().buttons().get(1).role();
        for (String value : List.of("first","newer","stale")) {
            var response = mock(DialogResponseView.class);
            when(response.getText("i0")).thenReturn(value);
            when(response.getText("i1")).thenReturn("false");
            (value.equals("stale") ? old : ticket).accept(role,response,viewer);
            fixture.advanceTicks(4);
        }
        assertThat(actions).containsExactly("0","1","2");
        assertThat(((DialogModel.Text) frames.getLast().inputs().getFirst()).initial()).isEqualTo("newer");
    }

    @Test void stableRowsReplayClicksOnCurrentStateAndPreserveLatestDraft() {
        repeat = true;
        open(true,false);
        var old = ticket;
        var role = frames.getLast().buttons().get(1).role();
        for (String value : List.of("ab","abc","abcd","abcde","")) {
            var response = mock(DialogResponseView.class);
            when(response.getText("i0")).thenReturn(value);
            when(response.getText("i1")).thenReturn("true");
            old.accept(role,response,viewer);
        }
        fixture.advanceTicks(30);
        assertThat(actions).containsExactly("0","1","2","3","4");
        assertThat(((DialogModel.Text) frames.getLast().inputs().getFirst()).initial()).isEmpty();
        old.accept(role,null,viewer);
        fixture.advanceTicks(3);
        assertThat(actions).hasSize(5);
        submit("done");
        assertThat(actions).endsWith("donetrue");
    }

    @BeforeEach void setup() {
        viewer = MockBukkit.mock().addPlayer("Reader");
        fixture = new RuntimeFixture();
    }

    private UiSession<Ack> open(boolean packed, boolean oversized) {
        var service = fixture.service("FormOwner");
        var messages = mock(Messages.class);
        when(messages.render(any(Text.class), any(Audience.class))).thenReturn(Component.text("Note"));
        DialogPresenter plain = new DialogPresenter() {
            public void show(Player p, DialogModel m, DialogTicket t) { FormPageSessionTest.this.show(p,m,t); }
            public void dismiss(Player p) { ticket = null; }
        };
        fixture.register(ClockedDialogs.create(messages, packed ? this : plain, mock(Logger.class), service.owner(), () -> now));
        var form = Form.builder(title).input(note).input(gift).check(note, s -> s.length() > 1, title).build();
        var builder = FormPage.of(form, r -> {
            mapped++;
            return r.get(note) + r.get(gift);
        });
        if (full) builder.appearance(Layout.Appearance.FULL);
        if (oversized) builder.header(Node.space(300, 8), 8);
        var session = UiPage.of(0).view(i -> repeat ? FormPage.of(form, r -> r.get(note) + r.get(gift))
                .header(Node.text(title),10).below(i < 5 ? "plus" : "different", com.ultikits.ultitools.ui.layout.Controls.toggle(title, i % 2 == 0, ignored -> i.toString())).build() : builder.build()).on((i, a) -> {
            actions.add(a);
            if (repeat && i < 5) return UiPage.next(i+1);
            return UiPage.end();
        }).show(service,viewer);
        fixture.advanceTicks(2);
        return session;
    }

    @AfterEach void cleanup() {
        try { fixture.close(); } finally { MockBukkit.unmock(); }
    }

    @Override public void present(Player p, DialogModel m, DialogTicket t, UiIntent<?> intent) { show(p,m,t); }
    @Override public void show(Player p, DialogModel model, DialogTicket current) { frames.add(model); ticket = current; }
    @Override public void dismiss(Player p) { ticket = null; }

    private void submit(String value) {
        var response = mock(DialogResponseView.class);
        when(response.getText("i0")).thenReturn(value);
        if (frames.getLast().inputs().getLast() instanceof DialogModel.Single)
            when(response.getText("i1")).thenReturn("true");
        else when(response.getBoolean("i1")).thenReturn(true);
        now += 400_000_000L;
        for (int i=0; i<2; i++) ticket.accept(frames.getLast().buttons().getFirst().role(),response,viewer);
        fixture.advanceTicks(3);
    }

    @ParameterizedTest @ValueSource(booleans={true,false})
    void invalidSubmissionRetainsBothValuesAndMapsOnlyTheCorrection(boolean packed) {
        var session = open(packed,false);
        assertThat(frames).hasSize(1);
        var first = frames.getFirst();
        assertThat(first.kind()).isEqualTo(DialogModel.Kind.MULTI_ACTION);
        assertThat(first.buttons().getFirst().role()).isInstanceOf(ButtonRole.Submit.class);
        submit("x");
        assertThat(mapped).isZero();
        assertThat(frames).hasSize(2);
        var retry = frames.getLast();
        assertThat(retry.kind()).isEqualTo(first.kind());
        assertThat(((DialogModel.Text) retry.inputs().getFirst()).initial()).isEqualTo("x");
        if (packed) {
            var toggle = (DialogModel.Single) retry.inputs().getLast();
            assertThat(toggle.options().stream().filter(DialogModel.Option::initial).map(DialogModel.Option::id)).containsExactly("true");
        } else assertThat(((DialogModel.Toggle) retry.inputs().getLast()).initial()).isTrue();
        assertThat(PlainTextComponentSerializer.plainText()
                .serialize(retry.inputs().getLast().label())).isEqualTo("Note");
        submit("ok");
        assertThat(mapped).isOne();
        assertThat(actions).containsExactly("oktrue");
        assertThat(session.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Completed<>(Ack.ACK));
    }

    @ParameterizedTest @ValueSource(booleans={true,false})
    void retryKeepsOriginalFieldsWhenDrawingBecomesUnavailable(boolean lostPack) {
        note = TextInput.builder("note",title).maxLines(4).maxLength(256).build();
        var service = fixture.service("RetryOwner");
        var messages = mock(Messages.class);
        var error = Text.plain("Error");
        var rendered = Component.text("Short").decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, !lostPack);
        when(messages.render(any(Text.class), any(Audience.class))).thenReturn(Component.text("Note"));
        when(messages.render(eq(error), any(Audience.class))).thenReturn(rendered);
        var delivery = mock(PanelDelivery.class);
        when(delivery.motion()).thenReturn(mock(PanelMotion.class));
        when(delivery.ready(viewer)).thenReturn(true);
        when(delivery.componentTheme()).thenReturn(Theme.LIGHT);
        doAnswer(call -> {
            show(viewer, call.getArgument(1), call.getArgument(2));
            return null;
        }).when(delivery).show(eq(viewer), any(), any());
        fixture.register(ClockedDialogs.create(messages, delivery, mock(Logger.class), service.owner(), () -> now));
        var original = Form.builder(title).input(note).input(gift).check(note, s -> s.equals("ok"), error).build();
        UiIntent<?> alternative = lostPack ? Form.builder(title).input(TextInput.builder("other", title).build()).build()
                : Choice.<String>builder(title).option("other", title).build();
        var layout = FormPage.<Object>of(original, r -> r.get(note) + r.get(gift)).style(note,FormPart.INPUT,(s,ignored) -> s.width(282)).fallback(alternative).build();
        try (var paper = mockConstruction(PaperDialogPresenter.class, withSettings().defaultAnswer(call -> {
            if (call.getMethod().getName().equals("showFormPage"))
                show(viewer, call.getArgument(1), call.getArgument(2));
            return null;
        }))) {
            UiPage.of(0).view(i -> layout).on((i, value) -> {
                actions.add(value.toString());
                return UiPage.end();
            }).show(service, viewer);
            fixture.advanceTicks(2);
            assertThat(paper.constructed()).hasSize(1);
            assertThat(frames.getFirst().kind()).isEqualTo(DialogModel.Kind.MULTI_ACTION);
            if (lostPack) when(delivery.ready(viewer)).thenReturn(false);
            String draft = "公告\n"+"W".repeat(202);
            submit(draft);
            assertThat(frames).hasSize(2);
            var retry = frames.getLast();
            assertThat(retry.status()).isEqualTo(rendered);
            assertThat(((DialogModel.Text) retry.inputs().getFirst()).initial()).isEqualTo(draft);
            assertThat(((DialogModel.Text) retry.inputs().getFirst()).panelWidth()).isEqualTo(282);
            assertThat(((DialogModel.Toggle) retry.inputs().getLast()).initial()).isTrue();
            assertThat(actions).isEmpty();
            submit("ok");
            assertThat(actions).containsExactly("oktrue");
        }
    }

    @Test void unsupportedSliderUsesExplicitAlternativeEvenWithPack() {
        var service = fixture.service("SliderOwner");
        var messages = mock(Messages.class);
        when(messages.render(any(Text.class), any(Audience.class))).thenReturn(Component.text("Note"));
        fixture.register(ClockedDialogs.create(messages, this, mock(Logger.class), service.owner(), () -> now));
        var slider = SliderInput.builder("n", title, 100000000, 100000010).build();
        var form = Form.builder(title).input(slider).build();
        var layout = FormPage.of(form, r -> "value").fallback(Choice.<String>builder(title)
                .option("other", title).build()).build();
        UiPage.of(0).view(i -> layout).on((i, value) -> UiPage.end()).show(service, viewer);
        fixture.advanceTicks(2);
        assertThat(frames.getFirst().buttons().getFirst().role()).isInstanceOf(ButtonRole.Pick.class);
    }

    @Test void firstValidSubmitIsClaimedOnce() {
        full = true;
        open(true,false);
        assertThat(frames.getFirst().body().getFirst().children())
                .hasSize(7).contains(Component.newline(), atIndex(1));
        assertThat(frames.getFirst().kind()).isEqualTo(DialogModel.Kind.MULTI_ACTION);
        submit("hello");
        assertThat(mapped).isOne();
        assertThat(actions).containsExactly("hellotrue");
    }

    @Test void oversizedPageUsesOriginalForm() {
        open(true,true);
        assertThat(frames.getFirst().kind()).isEqualTo(DialogModel.Kind.MULTI_ACTION);
        submit("ok");
        assertThat(actions).containsExactly("oktrue");
    }

    @Test void panelRetryRejectsOldAndEarlyClicksWithoutSpendingTheNewSubmit() {
        open(true,false);
        var old = ticket;
        var role = frames.getFirst().buttons().getFirst().role();
        submit("x");
        var answer = mock(DialogResponseView.class);
        when(answer.getText("i0")).thenReturn("valid");
        when(answer.getText("i1")).thenReturn("false");
        now += 299_000_000L;
        ticket.accept(role,answer,viewer);
        now += 1_000_000L;
        old.accept(role,answer,viewer);
        fixture.advanceTicks(2);
        assertThat(mapped).isZero();
        ticket.accept(role,answer,viewer);
        fixture.advanceTicks(2);
        assertThat(actions).containsExactly("validfalse");
    }

    @Test void panelExitIsAlsoTheVanillaEscapeAction() {
        var session = open(true,false);
        var model = frames.getFirst();
        assertThat(model.kind()).isEqualTo(DialogModel.Kind.MULTI_ACTION);
        assertThat(model.columns()).isOne();
        assertThat(model.buttons()).hasSize(1);
        assertThat(model.buttons().getFirst().role()).isInstanceOf(ButtonRole.Submit.class);
        assertThat(model.inputs()).hasSize(2);
        assertThat(model.escapeCloses()).isTrue();
        assertThat(model.exit().role()).isInstanceOf(ButtonRole.Cancel.class);
        ticket.accept(model.exit().role(),null,viewer);
        fixture.advanceTicks(2);
        assertThat(session.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Closed<>(CloseReason.PLAYER));
        assertThat(mapped).isZero();
        assertThat(actions).isEmpty();
    }
}
