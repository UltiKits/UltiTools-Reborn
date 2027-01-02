package com.ultikits.ultitools.ui;

import com.ultikits.ultitools.compat.NeedsSprites;
import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.dialog.*;
import com.ultikits.ultitools.ui.dialog.panel.PanelDelivery;
import com.ultikits.ultitools.ui.layout.Theme;
import com.ultikits.ultitools.ui.layout.Controls;
import com.ultikits.ultitools.ui.layout.FormPart;
import com.ultikits.ultitools.ui.layout.Shape;
import com.ultikits.ultitools.ui.layout.TextMeasure;
import net.kyori.adventure.text.format.TextDecoration;
import io.papermc.paper.dialog.DialogResponseView;
import java.util.List;
import java.util.Map;
import com.ultikits.ultitools.ui.dialog.panel.PanelTheme;
import com.ultikits.ultitools.ui.dialog.panel.PanelPresenter;
import net.kyori.adventure.text.format.TextColor;
import java.util.UUID;
import java.util.logging.Logger;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedConstruction;
import org.mockbukkit.mockbukkit.MockBukkit;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class SimpleFormPanelTest {
    private final Text title = Text.plain("Send");
    private final TextInput note = TextInput.builder("id", Text.plain("Note")).initial("Ada").maxLength(32).build();
    private final ToggleInput gift = ToggleInput.of("gift", Text.plain("Gift"), true);
    private final PanelDelivery delivery = mock(PanelDelivery.class);
    private final Messages messages = mock(Messages.class);
    private final RuntimeFixture fixture = new RuntimeFixture();
    private final UiService service = fixture.service("Forms");
    private final Logger logger = mock(Logger.class);
    private Player viewer;
    private DialogModel shown;
    private DialogTicket ticket;
    private MockedConstruction<PaperDialogPresenter> paper;
    private boolean packed;
    private long now;

    @BeforeEach void setup() {
        viewer = MockBukkit.mock().addPlayer("Reader");
        when(messages.render(any(Text.class), any(Audience.class))).thenAnswer(call ->
                call.getArgument(0) instanceof Text.Literal literal ? literal.component() : Component.text("Default"));
        when(delivery.ready(viewer)).thenReturn(true);
        when(delivery.formTheme()).thenReturn(PanelTheme.read(Map.of(), ignored -> {}).formTheme());
        // Resolve explicit themes and validation retries as a server without theme settings would.
        when(delivery.resolve(any(Theme.class))).thenCallRealMethod();
        org.mockito.stubbing.Answer<Void> nativeView = call -> {
            capture(call.getArgument(1),call.getArgument(2),false);
            return null;
        };
        doAnswer(nativeView).when(delivery).show(eq(viewer), any(), any());
        doAnswer(nativeView).when(delivery).show(eq(viewer), any(), any(), any());
        paper = mockConstruction(PaperDialogPresenter.class, withSettings().defaultAnswer(call -> {
            if (call.getMethod().getName().equals("showFormPage"))
                capture(call.getArgument(1),call.getArgument(2),true);
            if (call.getMethod().getName().equals("showNative"))
                capture(call.getArgument(1),call.getArgument(2),false);
            return null;
        }));
        fixture.register(ClockedDialogs.create(messages, delivery, logger, service.owner(), () -> now));
    }

    private void capture(DialogModel model, DialogTicket current, boolean panel) {
        shown = model;
        ticket = current;
        packed = panel;
    }

    @AfterEach void cleanup() {
        try { fixture.close(); } finally { paper.close(); MockBukkit.unmock(); }
    }

    private UiSession<FormResponse> open(Form form) {
        var session = service.show(viewer, form);
        fixture.advanceTicks(2);
        assertThat(shown).isNotNull();
        return session;
    }

    private void submit(String value) {
        var response = mock(DialogResponseView.class);
        when(response.getText("i0")).thenReturn(value);
        when(response.getText("i1")).thenReturn("false");
        when(response.getBoolean("i1")).thenReturn(false);
        now += 400_000_000L;
        ticket.accept(shown.buttons().getFirst().role(),response,viewer);
        fixture.advanceTicks(3);
    }

    private String body() { return GsonComponentSerializer.gson().serialize(shown.body().getFirst()); }

    @ParameterizedTest @ValueSource(booleans={false,true})
    void tallFormKeepsItsPanelAndDraftOnRetry(boolean smooth) {
        when(delivery.curves(viewer)).thenReturn(smooth);
        var field = TextInput.builder("name",title).maxLines(2).build();
        var form = Form.builder(title).status(Text.plain("Ready")).summary(Text.plain("Order"))
                .input(field).check(field,s -> s.equals("ok"),Text.plain("Try again"));
        form.input(gift).input(ChoiceInput.of("size",title,List.of(ChoiceOption.of(1,title),ChoiceOption.of(2,title))))
                .input(SliderInput.builder("qty",title,1,10).build())
                .input(ToggleInput.of("wrap",title,true)).input(ToggleInput.of("card",title,false));
        var session = open(form.build());
        assertThat(packed).isTrue();
        assertThat(body()).contains("Ready","Order");
        assertThat(body().contains("/rim")).isEqualTo(smooth);
        var response = mock(DialogResponseView.class);
        when(response.getText("i0")).thenReturn("Ada");
        for (int i : List.of(1,4,5)) when(response.getText("i"+i)).thenReturn("false");
        when(response.getText("i2")).thenReturn("1");
        when(response.getFloat("i3")).thenReturn(8f);
        ticket.accept(shown.buttons().getFirst().role(),response,viewer);
        fixture.advanceTicks(3);
        assertThat(session.isOpen()).isTrue();
        assertThat(packed).isTrue();
        assertThat(body()).contains("Try again","Order");
        assertThat(body().contains("/rim")).isEqualTo(smooth);
        assertThat(((DialogModel.Text)shown.inputs().getFirst()).initial()).isEqualTo("Ada");
    }

    @ParameterizedTest @ValueSource(ints={1,60,180})
    void standaloneRetryKeepsNativeRows(int length) {
        open(Form.builder(title).status(Text.plain("Ready")).summary(Text.plain("Order"))
                .input(note).input(gift).required(note,Text.plain("E".repeat(length))).build());
        assertThat(packed).isTrue();
        int rows = body().split("\\\\n").length;
        assertThat(rows).isGreaterThan(1);
        submit("");
        assertThat(packed).isTrue();
        assertThat(body().split("\\\\n")).hasSize(rows);
        assertThat(body()).doesNotContain("Ready").containsSubsequence("E".repeat(Math.min(8,length)), "Order");
        if (length == 180) assertThat(shown.exit().tooltip()).isNotNull();
    }

    @Test void scrollingPanelFitsSixMaximumHeightTextBoxes() {
        var builder = Form.builder(title).status(title).summary(title);
        for (int i=0;i<6;i++) {
            var field = TextInput.builder("t"+i,title).maxLines(6).build();
            builder.input(field);
            if (i==0) builder.required(field,title);
        }
        open(builder.build());
        assertThat(packed).isTrue();
        assertThat(shown.inputs()).hasSize(6);
    }

    private Form choices(int count, int options) {
        return choices(count, options, Form.builder(title));
    }

    private Form choices(int count, int options, Form.Builder builder) {
        var items = java.util.stream.IntStream.range(0,options)
                .mapToObj(i -> ChoiceOption.of(i,Text.plain("Option "+i))).toList();
        for (int i=0;i<count;i++) builder.input(ChoiceInput.of("f"+i,title,items));
        return builder.build();
    }

    @ParameterizedTest @ValueSource(ints={10,17})
    void longChoiceListsFitFormBudget(int count) {
        open(choices(count,count==10 ? 10 : 5));
        assertThat(packed).isTrue();
        assertThat(shown.inputs()).hasSize(count);
    }

    @ParameterizedTest @ValueSource(booleans={false,true})
    void seventeenChoicesWithTenOptionsFitWithEitherSkin(boolean smooth) {
        when(delivery.curves(viewer)).thenReturn(smooth);
        open(choices(17,10));
        assertThat(packed).isTrue();
        assertThat(shown.inputs()).hasSize(17);
    }

    @Test void standaloneFormUsesTheSmallerSmoothPlateWhenAvailable() {
        when(delivery.curves(viewer)).thenReturn(true);
        open(choices(17,12));
        assertThat(packed).isTrue();
        assertThat(shown.inputs()).hasSize(17);
        assertThat(body()).contains("/rim");
        verify(logger,never()).fine(contains("native form"));
    }

    @Test void oversizedSmoothFacesRetryOnceWithTheBitmapThemeBeforeGoingNative() {
        when(delivery.curves(viewer)).thenReturn(true);
        var passes = new java.util.ArrayList<Boolean>();
        var theme = Theme.LIGHT.toBuilder().render(FormPart.CHOICE, ctx -> {
            boolean smooth = ctx.scope().measure() instanceof TextMeasure.Curves;
            if (passes.isEmpty() || passes.getLast() != smooth) passes.add(smooth);
            return smooth ? Shape.check().size(12).build() : ctx.content();
        }).build();
        open(choices(17,10,Form.builder(title).theme(theme)));
        assertThat(packed).isTrue();
        assertThat(body()).doesNotContain("/rim");
        assertThat(shown.inputs()).hasSize(17);
        assertThat(passes).containsExactly(true,false);
        verify(logger,never()).fine(contains("native form"));
    }

    @Test void retryExhaustionReportsTheNativeFallbackOnlyOnce() {
        when(delivery.curves(viewer)).thenReturn(true);
        for (int n=0;n<2;n++) {
            open(choices(17,20));
            assertThat(packed).isFalse();
            assertThat(shown.inputs()).hasSize(17);
        }
        verify(logger).fine(contains("limit 524288 bytes"));
    }

    @Test void sizeFallbackReportsOnlyCountsOncePerOwner() {
        open(choices(17,12));
        assertThat(packed).isFalse();
        assertThat(shown.inputs()).hasSize(17);
        open(choices(17,13));
        verify(logger).fine(matches(".*size [0-9]{6} bytes, limit 524288 bytes.*"));
        verify(logger,never()).fine(contains("Option"));
    }

    @ParameterizedTest
    @ValueSource(floats={-10.5f,-9,9,10,-1.14411314E-10f})
    void longSliderRunReturnsTheNumericResponseOnce(float value) {
        var builder = Form.builder(title);
        var changed = Math.abs(value)<1
                ? SliderInput.builder("qty1",title,value,0).step(-value).initial(0).build()
                : SliderInput.builder("qty1",title,-100,100).step(.5).initial(0).build();
        var response = mock(DialogResponseView.class);
        for (int i=0;i<5;i++) {
            builder.input(i==1 ? changed : SliderInput.builder("qty"+i,title,0,100).build());
            when(response.getFloat("i"+i)).thenReturn(i==1 ? value : 5f);
        }
        var session = open(builder.build());
        assertThat(packed).isTrue();
        assertThat(((DialogModel.Range)shown.inputs().get(1)).labelFormat()).startsWith("%2$s%1$s%2$s");
        ticket.accept(shown.buttons().getFirst().role(),response,viewer);
        fixture.advanceTicks(3);
        assertThat(session.result().toCompletableFuture().getNow(null).value().get(changed)).isEqualTo((double)value);
        verify(response).getFloat("i1");
    }

    @Test void longSliderRunWithoutPackUsesNativeRanges() {
        when(delivery.ready(viewer)).thenReturn(false);
        var builder = Form.builder(title);
        for (int i=0;i<10;i++) builder.input(SliderInput.builder("s"+i,title,0,100).build());
        open(builder.build());
        assertThat(packed).isFalse();
        for (var input : shown.inputs()) {
            var range = (DialogModel.Range) input;
            assertThat(range.labelFormat()).isEqualTo("%2$s%1$s");
            assertThat(range.label()).isEqualTo(Component.text("Send"));
        }
    }

    @ParameterizedTest @ValueSource(booleans={true,false})
    void standaloneLineLimitKeepsRows(boolean status) {
        var field = TextInput.builder("note", Text.plain("Note")).initial("Hello").maxLines(3).build();
        var form = Form.builder(title).input(field);
        if (status) form.status(Text.plain("Ready"));
        var session = open(form.build());
        assertThat(packed).isTrue();
        assertThat(shown.escapeCloses()).isFalse();
        assertThat(shown.buttons()).extracting(DialogModel.Button::role).containsExactly(new ButtonRole.Submit());
        assertThat(shown.exit().role()).isEqualTo(new ButtonRole.Cancel());
        assertThat(((DialogModel.Text) shown.inputs().getFirst()).initial()).isEqualTo("Hello");
        int rows = shown.body().getFirst().children().size();
        submit("a\nb\nc\nd");
        assertThat(packed).isTrue();
        assertThat(body()).contains("Default").doesNotContain("Ready");
        assertThat(shown.body().getFirst().children()).hasSize(rows);
        submit("Saved");
        assertThat(session.result().toCompletableFuture().getNow(null).value().get(field)).isEqualTo("Saved");
    }

    @NeedsSprites
    @Test void standaloneKeepsFieldKeysDefaultsAndAnswers() {
        var form = Form.builder(title).input(note).input(gift).icon(UiIcon.head(new UUID(42,24)))
                .status(Text.plain("Ready")).summary(Text.plain("Recipient")).addBody(Text.plain("Message")).build();
        var session = open(form);
        assertThat(packed).isTrue();
        assertThat(body()).contains("Ready","Recipient","Message","player").containsIgnoringCase("#10141c");
        assertThat(shown.inputs()).extracting(DialogModel.Input::key).containsExactly("i0","i1");
        var text = (DialogModel.Text) shown.inputs().getFirst();
        assertThat(text.initial()).isEqualTo("Ada");
        assertThat(text.maxLength()).isEqualTo(32);
        var toggle = (DialogModel.Single) shown.inputs().getLast();
        assertThat(toggle.options()).filteredOn(DialogModel.Option::initial).extracting(DialogModel.Option::id).containsExactly("true");
        assertThat(shown.escapeCloses()).isFalse();
        assertThat(shown.buttons().getFirst().role()).isInstanceOf(ButtonRole.Submit.class);
        submit("Ben");
        var result = session.result().toCompletableFuture().getNow(null).value();
        assertThat(result.get(note)).isEqualTo("Ben");
        assertThat(result.get(gift)).isFalse();
        verify(delivery).controls(eq(viewer),anyInt());
    }

    @Test void inheritsPageColorsWhenThePackLoadsBetweenViews() {
        var first = Layout.<FormResponse>builder(title).root(Controls.button(title,mock(FormResponse.class)))
                .theme(Theme.LIGHT).build();
        var form = Form.builder(title).input(note).build();
        when(delivery.ready(viewer)).thenReturn(false);
        UiPage.of(false).<FormResponse>view(next -> next ? form : first)
                .on((next, answer) -> UiPage.next(true)).show(service,viewer);
        fixture.advanceTicks(2);
        when(delivery.ready(viewer)).thenReturn(true);
        ticket.accept(new ButtonRole.Pick(0),null,viewer);
        fixture.advanceTicks(3);
        assertThat(packed).isTrue();
        assertThat(body()).containsIgnoringCase("#%06x".formatted(Theme.LIGHT.background()));
    }

    @Test void standaloneUsesOperatorColorsIncludingTheStatusOverride() {
        var palette = PanelTheme.read(Map.of("panel","#402060","status","#FACBAA","warning","#FFFF00"), ignored -> {});
        when(delivery.formTheme()).thenReturn(palette.formTheme());
        open(Form.builder(title).status(title).input(note).build());
        assertThat(packed).isTrue();
        assertThat(body()).containsIgnoringCase("#402060").containsIgnoringCase("#facbaa");
    }

    @Test void choiceAndSliderRetainOptionsAndValues() {
        var choice = ChoiceInput.of("mode",title,List.of(ChoiceOption.of(10,title),ChoiceOption.of(20,title)),20);
        var slider = SliderInput.builder("level",title,-1,10).step(.5).initial(2.5).build();
        var session = open(Form.builder(title).input(choice).input(slider).theme(Theme.LIGHT).build());
        assertThat(packed).isTrue();
        assertThat(body()).containsIgnoringCase("#%06x".formatted(Theme.LIGHT.background()));
        var select = (DialogModel.Single)shown.inputs().getFirst();
        assertThat(select.options()).extracting(DialogModel.Option::id).containsExactly("0","1");
        assertThat(select.options().getLast().initial()).isTrue();
        var range = (DialogModel.Range)shown.inputs().getLast();
        assertThat(range.initial()).isEqualTo(2.5f);
        assertThat(range.step()).isEqualTo(.5f);
        var response = mock(DialogResponseView.class);
        when(response.getText("i0")).thenReturn("0");
        when(response.getFloat("i1")).thenReturn(4.5f);
        ticket.accept(shown.buttons().getFirst().role(),response,viewer);
        fixture.advanceTicks(3);
        var result = session.result().toCompletableFuture().getNow(null).value();
        assertThat(result.get(choice)).isEqualTo(10);
        assertThat(result.get(slider)).isEqualTo(4.5);
    }

    @ParameterizedTest @ValueSource(booleans={true,false})
    void validationKeepsDraftEvenWhenPackDisappears(boolean lost) {
        when(delivery.formTheme()).thenReturn(PanelTheme.read(Map.of("danger-status","#ffd0d0"), ignored -> {}).formTheme());
        var session = open(Form.builder(title).input(note).input(gift)
                .check(note,s -> s.equals("ok"),Text.plain("Try again")).build());
        assertThat(packed).isTrue();
        when(delivery.ready(viewer)).thenReturn(!lost);
        submit("X");
        assertThat(session.isOpen()).isTrue();
        assertThat(packed).isEqualTo(!lost);
        assertThat(((DialogModel.Text)shown.inputs().getFirst()).initial()).isEqualTo("X");
        if (lost) {
            assertThat(((DialogModel.Toggle)shown.inputs().getLast()).initial()).isFalse();
            assertThat(shown.status()).isEqualTo(Component.text("Try again"));
        } else assertThat(body()).contains("Try again").containsIgnoringCase("#ffd0d0");
        submit("ok");
        assertThat(session.result().toCompletableFuture().getNow(null).value().get(note)).isEqualTo("ok");
    }

    @ParameterizedTest @ValueSource(booleans={true,false})
    void exitKeepsOriginalEscapePolicyAndPlayerReason(boolean validation) {
        var builder = Form.builder(title).input(note);
        if (validation) builder.required(note,title);
        var session = open(builder.build());
        assertThat(packed).isTrue();
        assertThat(shown.escapeCloses()).isEqualTo(validation);
        assertThat(shown.exit().role()).isInstanceOf(ButtonRole.Cancel.class);
        ticket.accept(shown.exit().role(),null,viewer);
        fixture.advanceTicks(2);
        assertThat(session.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Closed<>(CloseReason.PLAYER));
    }

    @Test void standaloneMultilineStillRejectsTooManyLines() {
        var field = TextInput.builder("memo",title).maxLines(2).build();
        var session = open(Form.builder(title).input(field).build());
        assertThat(packed).isTrue();
        submit("a\nb\nc");
        assertThat(session.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Closed<>(CloseReason.PLAYER));
    }

    @Test void oversizedFormKeepsReadableNativeLabels() {
        var form = Form.builder(title).theme(Theme.LIGHT).status(title).summary(title).addBody(title).input(note).input(gift);
        for (int i=0;i<16;i++) form.input(ToggleInput.of("more"+i,title,false));
        open(form.build());
        assertThat(packed).isFalse();
        var nativePanel = new PanelPresenter(PanelTheme.read(Map.of(), ignored -> {}));
        assertThat(nativePanel.tryShow(viewer,shown,ticket)).isNull();
        var ink = TextColor.color(Theme.LIGHT.text());
        assertThat(shown.inputs()).allSatisfy(input -> assertThat(input.label().color()).isEqualTo(ink));
        assertThat(PaperDialogPresenter.body(shown)).extracting(Component::color).containsExactly(ink,ink,ink);
    }

    @Test void longCancelStaysNative() {
        var form = Form.builder(title).input(note).build();
        var label = Text.plain("Cancel this order and return to the menu");
        UiPage.of(false).<FormResponse>view(next -> form).on((next, answer) -> UiPage.next(true))
                .labels(UiPage.Labels.DEFAULT.withCancel(label)).show(service,viewer);
        fixture.advanceTicks(2);
        assertThat(packed).isFalse();
        assertThat(shown.exit().label()).isEqualTo(messages.render(label, viewer));
    }

    @ParameterizedTest @ValueSource(booleans={true,false})
    void choiceDetailsSurviveStyling(boolean styled) {
        var theme = styled ? Theme.LIGHT.toBuilder().style(FormPart.CHOICE,(s,state) -> s.radius(2)).build() : Theme.LIGHT;
        var choice = ChoiceOption.builder(1,title).detail(Text.plain("5g")).build();
        open(Form.builder(title).theme(theme).input(ChoiceInput.of("mode",title,List.of(choice,ChoiceOption.of(2,title)),1)).build());
        assertThat(packed).isTrue();
        var option = ((DialogModel.Single)shown.inputs().getFirst()).options().getFirst();
        assertThat(GsonComponentSerializer.gson().serialize(option.display())).contains("5g");
    }

    @ParameterizedTest @ValueSource(booleans={true,false})
    void callbackFailureReportsPartOnceAndKeepsFormOpen(boolean style) {
        for (int i=0;i<2;i++) {
            String message = "attempt " + i;
            var builder = Theme.LIGHT.toBuilder();
            if (style) builder.style(FormPart.LABEL,(s,state) -> { throw new IllegalStateException(message); });
            else builder.render(FormPart.LABEL,ctx -> { throw new NoSuchMethodError(message); });
            shown = null;
            open(Form.builder(title).theme(builder.build()).input(note).build());
            assertThat(packed).isFalse();
        }
        verify(logger).warning(contains("LABEL"));
    }

    @ParameterizedTest @ValueSource(strings={"title","submit","option","STRIKETHROUGH","UNDERLINED","ITALIC","no-pack","tooTall","label","body","translation","wide"})
    void retainsOriginalNativeModel(String reason) {
        var wide = Text.plain("Send the parcel to the northern harbor ".repeat(3));
        var builder = Form.builder(reason.equals("title") ? wide : title).input(note).input(gift);
        switch (reason) {
            case "title" -> { }
            case "submit" -> builder.submit(wide);
            case "option" -> builder.input(ChoiceInput.of("mode",title,List.of(ChoiceOption.of(1,title),ChoiceOption.of(2,wide)),1));
            case "STRIKETHROUGH","UNDERLINED","ITALIC" -> builder.addBody(Text.literal(
                    Component.text("price").append(Component.text("5g").decorate(TextDecoration.valueOf(reason)))));
            case "no-pack" -> when(delivery.ready(viewer)).thenReturn(false);
            case "tooTall" -> { for (int i=0;i<16;i++) builder.input(ToggleInput.of("more"+i,title,false)); }
            case "label" -> builder.input(ToggleInput.of("name",Text.plain("e\u0301"),false));
            case "translation" -> builder.input(ToggleInput.of("tr",Text.literal(Component.translatable("item.minecraft.apple")),false));
            case "wide" -> builder.input(ToggleInput.of("wide",Text.plain("Wide".repeat(60)),false));
            case "body" -> builder.addBody(Text.plain("word ".repeat(400)));
            default -> throw new AssertionError();
        }
        var form = builder.build();
        open(form);
        assertThat(packed).isFalse();
        assertThat(shown).isEqualTo(new DialogMapper(messages).map(form,viewer,false));
        verify(delivery,never()).controls(any(),anyInt());
        if (reason.equals("tooTall")) verify(logger).fine(contains("571 pixels"));
        if (!reason.equals("no-pack")) verify(logger).fine(contains("native"));
    }
}
