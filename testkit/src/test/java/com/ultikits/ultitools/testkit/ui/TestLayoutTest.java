package com.ultikits.ultitools.testkit.ui;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.*;
import com.ultikits.ultitools.ui.dialog.*;
import com.ultikits.ultitools.ui.dialog.layout.LayoutHits;
import com.ultikits.ultitools.ui.layout.*;
import java.util.*;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class TestLayoutTest {
    private final BuildScope scope = BuildScope.of(Theme.LIGHT, Layout.contentWidth(), Locale.US,
            (runs, size) -> runs.stream().mapToInt(run -> run.text().length()).sum() * 6, text -> ((Text.Literal) text).component());
    private final Drawing<String> drawing = new Drawing<>(List.of(
            new DrawCommand.Line(List.of(new DrawCommand.Run("He", 0, false),
                    new DrawCommand.Run("llo", 255, true)), 0, 0, FontSize.BODY),
            new DrawCommand.Hit(new Rect(0, 0, 20, 10), 0, Text.plain("Below"), null, "a"),
            new DrawCommand.Hit(new Rect(20, 0, 20, 10), 1, Text.plain("Partial"), null, "b"),
            new DrawCommand.Hit(new Rect(0, 0, 30, 10), null, Text.plain("Mask"), Text.plain("Hint"), null),
            new DrawCommand.Hit(new Rect(4, 2, 8, 6), 2, Text.plain("顶层"), null, "c")),
            List.of("zero", "one", "two"), 10);

    private TestLayout<String> over(Node<String> layer, int color) {
        return over(layer, color, scope);
    }

    private TestLayout<String> over(Node<String> layer, int color, BuildScope viewer) {
        var root = Node.<String>stack(64, 64, List.of(Node.at(0, 0, layer),
                Node.at(26, 28, Node.<String>text(Text.plain("OK")).color(color))));
        return TestLayout.record(Layout.<String>builder(Text.plain("Title")).root(root).build(), viewer);
    }

    @Test void curveRendererAlsoChecksSolidCirclesAndSkipsUnknownColors() {
        var curves = BuildScope.of(Theme.LIGHT, Layout.contentWidth(), Locale.US,
                (TextMeasure.Curves) scope.measure()::width, scope.resolve());
        var view = over(Shape.circle().fill(0x101820).build(), 0x243651, curves);
        assertThatThrownBy(view::assertTextContrast).isInstanceOf(AssertionError.class)
                .hasMessageContaining("#101820");
        over(Shape.ring().build(), 0xffffff, curves).assertTextContrast();
    }

    @Test void imageDoesNotHideACloserFill() {
        var layer = Node.<String>stack(64, 64, List.of(
                Node.at(0, 0, Node.image("bay", 64, 64, Text.plain("Bay"))),
                Node.at(0, 0, Shape.circle().fill(0x101820).build())));
        assertThatThrownBy(over(layer, 0x243651)::assertTextContrast).isInstanceOf(AssertionError.class)
                .hasMessageContaining("#101820");
    }

    @Test void brightTextOnDarkCircleIsReadable() {
        over(Shape.circle().fill(0x101820).build(), 0xffffff).assertTextContrast();
    }

    @Test void darkTextOnDarkCircleIsReported() {
        var view = over(Shape.circle().fill(0x101820).build(), 0x243651);
        assertThatThrownBy(view::assertTextContrast).isInstanceOf(AssertionError.class)
                .hasMessageContaining("OK").hasMessageContaining("#101820");
    }

    @Test void imagePreventsComparisonAgainstTheUnderlyingPlate() {
        over(Node.image("bay", 64, 64, Text.plain("Bay")), 0xffffff).assertTextContrast();
    }

    @Test void visibleBackgroundImagePreventsComparisonAgainstTheTheme() {
        var page = Layout.<String>builder(Text.plain("Title")).backgroundImage("bay").contentFill(false)
                .root(Node.<String>text(Text.plain("OK")).color(0xffffff)).build();
        TestLayout.record(page, scope).assertTextContrast();
    }

    @Test void realPageRecordsLabelsAndPreservesActionIdentity() {
        var page = Layout.<String>builder(Text.plain("Title"))
                .root(Node.column(1, Node.text(Text.plain("详情")), Controls.button(Text.plain("Save"), "save")))
                .footer(Controls.button(Text.plain("Back"), "back")).build();
        var recorded = TestLayout.record(page, scope);
        assertThat(recorded.lines()).containsExactly("Title", "详情", "Save", "Back");
        assertThat(recorded.clickName("Save")).isEqualTo("save");
        assertThat(recorded.clickName("Back")).isEqualTo("back");
    }

    @Test void formPreflightIncludesFieldCaptionsAndButtons() {
        var field = TextInput.builder("id", Text.plain("Name")).build();
        var form = Form.builder(Text.plain("Edit")).input(field).build();
        var oversized = FormPage.of(form, answers -> "saved")
                .render(FormPart.INPUT, context -> Node.space(500, 10)).build();
        var disabled = FormPage.of(form, answers -> "saved")
                .below("extra", Controls.button(Text.plain("Add"), null)).build();
        var invalid = FormPage.of(form, answers -> "saved").below("extra", Node.row(2,
                Controls.button(Text.plain("Add"), "add"), Controls.button(Text.plain("Reset"), "reset"))).build();
        var valid = FormPage.of(form, answers -> "saved").below("extra", Controls.button(Text.plain("Add"), "add")).build();
        var viewer = TestLayout.scope(valid, Locale.US, text -> text instanceof Text.Literal literal
                ? literal.component() : net.kyori.adventure.text.Component.text("Default"));
        assertThat(TestLayout.record(valid, viewer).lines()).contains("Edit");
        assertThatThrownBy(() -> TestLayout.record(oversized, viewer))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("LABEL").hasMessageContaining("500");
        assertThat(TestLayout.record(disabled, viewer).lines()).contains("Edit");
        assertThatThrownBy(() -> TestLayout.record(invalid, viewer))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Expected at most one action per form button");
    }

    @Test void oversizedContentFailsEvenWithAnExplicitFallback() {
        var page = Layout.<String>builder(Text.plain("Title")).root(Node.space(289, 1))
                .fallback(Choice.<String>builder(Text.plain("Alternative")).option("ok", Text.plain("OK")).build())
                .build();
        assertThatThrownBy(() -> TestLayout.record(page, scope)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Space").hasMessageContaining("289").hasMessageContaining("288");
    }

    @Test void realOverlayBlocksAnchorAndAllowsDismissalByName() {
        var overlay = Node.overlay(Controls.button(Text.plain("Open"), "open"),
                Controls.button(Text.plain("Pick"), "pick"), Text.plain("Dismiss"), "dismiss");
        var page = Layout.<String>builder(Text.plain("Title")).root(overlay).build();
        var snapshot = TestLayout.record(page, scope);
        assertThat(snapshot.clickableActionIds()).containsExactlyInAnyOrder(1, 2);
        assertThatThrownBy(() -> snapshot.clickName("Open")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Dismiss");
        assertThat(snapshot.clickName("Pick")).isEqualTo("pick");
        assertThat(snapshot.clickName("Dismiss")).isEqualTo("dismiss");
    }

    @Test void twoClickableTargetsWithTheSameNameRemainAmbiguous() {
        var name = Text.plain("Pick");
        var page = Layout.<String>builder(Text.plain("Title"))
                .root(Node.column(1, Controls.button(name, "first"), Controls.button(name, "second"))).build();
        var snapshot = TestLayout.record(page, scope);
        assertThatThrownBy(() -> snapshot.clickName("Pick")).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Ambiguous");
    }

    @Test void laterHitsIncludingHoverRegionsBlockEarlierPixels() {
        var snapshot = new TestLayout<>(drawing, scope);
        assertThat(LayoutHits.of(drawing,2,null).actions().values())
                .containsExactlyInAnyOrderElementsOf(snapshot.clickableActionIds());
        assertThat(snapshot.clickableActionIds()).containsExactlyInAnyOrder(1, 2);
        assertThat(snapshot.lines()).containsExactly("Hello");
        assertThat(snapshot.targets().get(2).hint()).isEqualTo("Hint");
        assertThat(snapshot.clickName("Partial")).isEqualTo("one");
        assertThat(snapshot.clickKey("c")).isEqualTo("two");
        assertThatThrownBy(() -> snapshot.clickName("Below")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Mask").hasMessageContaining("顶层");
        assertThatThrownBy(() -> snapshot.clickName("Mask")).hasMessageContaining("hover-only");
        assertThatThrownBy(() -> snapshot.clickKey("missing")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void capturedClicksUseTheActualTicketAndCanPreviewTheAlternative() {
        var dialogs = new TestDialogs();
        var viewer = mock(Player.class);
        when(viewer.getUniqueId()).thenReturn(UUID.randomUUID());
        var ticket = mock(DialogTicket.class);
        when(ticket.showing()).thenReturn(true);
        var title = Text.plain("Hello");
        var layout = Layout.<String>builder(title).root(Controls.button(title, "one")).build();
        ((DialogPresenter.Capture) dialogs.presenter()).presentLayout(viewer, mock(DialogModel.class),
                ticket, layout, drawing, scope);
        assertThat(dialogs.layout(viewer).orElseThrow().targets()).hasSize(4);
        dialogs.clickName(viewer, "Partial");
        dialogs.clickKey(viewer, "c");
        verify(ticket).accept(new ButtonRole.Pick(1), null, viewer);
        verify(ticket).accept(new ButtonRole.Pick(2), null, viewer);
        assertThat(TestLayout.plainPages(layout, scope).getFirst()).isInstanceOf(Choice.class);
        when(ticket.showing()).thenReturn(false);
        assertThat(dialogs.layout(viewer)).isEmpty();
    }

    @Test void tallSubtreeUsesItsActualBounds() {
        var node = Node.target(Text.plain("Tall"), "tall", Node.<String>space(10, 200));
        assertThat(new TestLayout<>(Drawing.record(node, scope, 400), scope).clickName("Tall")).isEqualTo("tall");
    }

    @Test void plainBackendAcceptsVisibleNamesKeysAndNavigation() {
        var dialogs = new TestDialogs();
        var player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        var session = mock(UiSession.class);
        when(session.viewer()).thenReturn(player);
        when(session.isOpen()).thenReturn(true);
        var messages = mock(com.ultikits.ultitools.text.Messages.class);
        when(messages.render(any(Text.class), eq(player))).thenAnswer(call ->
                call.getArgument(0) instanceof Text.Literal l ? l.component() : net.kyori.adventure.text.Component.text("Cancel"));
        var backend = new DialogBackend(messages, dialogs.presenter(), java.util.logging.Logger.getAnonymousLogger(), s -> "test");
        var name = Text.plain("Save");
        var page = Layout.<String>builder(name).root(Node.column(0, Collections.nCopies(9, Node.text(name))))
                .footer(Node.target(name, "save", Node.text(name)).key("k")).build();
        var answers = new ArrayList<String>();
        var labels = UiPage.Labels.DEFAULT.withNext(Text.plain("More")).withPrevious(Text.plain("Less"))
                .withOk(Text.plain("Done"));
        Runnable show = () -> LayoutFallback.show(backend, session, page, new java.util.concurrent.atomic.AtomicReference<>(() -> {}),
                answers::add, mock(UiBackend.BackendCallbacks.class), null, scope, labels);
        show.run();
        dialogs.clickName(player, "More");
        dialogs.clickName(player, "Less");
        dialogs.clickName(player, "More");
        dialogs.clickKey(player, "k");
        show.run();
        dialogs.clickName(player, "More");
        dialogs.clickName(player, "Save");
        assertThat(answers).containsExactly("save", "save");
        LayoutFallback.show(backend, session, Layout.<String>builder(name).root(Node.text(name)).build(),
                new java.util.concurrent.atomic.AtomicReference<>(() -> {}), answers::add,
                mock(UiBackend.BackendCallbacks.class), null, scope, labels);
        assertThat(dialogs.current(player).orElseThrow().buttons()).contains("Done");
    }

    @Test void publicFactorySupportsBothPresentations() {
        var layout = Layout.<String>builder(Text.plain("Title")).root(Controls.button(Text.plain("Go"),"go")).build();
        var viewer = TestLayout.scope(layout, Locale.US, text -> ((Text.Literal) text).component());
        assertThat(TestLayout.record(layout,viewer).clickName("Go")).isEqualTo("go");
        assertThat(TestLayout.plainPages(layout,viewer)).hasSize(1);
    }
}
