package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.ui.dialog.layout.LayoutFonts;
import com.ultikits.ultitools.ui.dialog.layout.LayoutRenderer;
import com.ultikits.ultitools.ui.dialog.layout.LayoutSprites;
import org.bukkit.entity.Player;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import static org.mockito.Mockito.*;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.Tone;
import com.ultikits.ultitools.ui.dialog.*;
import com.ultikits.ultitools.ui.layout.*;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import static org.assertj.core.api.Assertions.assertThat;

class WindowPartsTest {
    private final PanelLayout renderer = new PanelLayout(PanelTheme.read(Map.of(), ignored -> {}));
    private final Component title = Component.text("Town");
    private final Component hover = Component.text("Read more");

    private DialogModel window(DialogModel.Kind kind, Theme theme) {
        var first = new DialogModel.Button(Component.text("Pay"),hover,switch (kind) {
            case NOTICE -> new ButtonRole.Ack();
            case EXIT_ONLY -> new ButtonRole.Cancel();
            case CONFIRMATION -> new ButtonRole.Yes();
            case MULTI_ACTION -> new ButtonRole.Pick(0);
        },Tone.DANGER,null,Component.text("5g"));
        var buttons = new ArrayList<DialogModel.Button>();
        buttons.add(first);
        if (kind == DialogModel.Kind.CONFIRMATION)
            buttons.add(new DialogModel.Button(Component.text("No"),null,new ButtonRole.No()));
        var exit = kind == DialogModel.Kind.MULTI_ACTION
                ? new DialogModel.Button(Component.text("Exit"),null,new ButtonRole.Cancel()) : null;
        return new DialogModel(title,List.of(Component.text("Hello")),List.of(),buttons,exit,kind,
                false,null,null,Component.text("Warning"),1,theme);
    }

    private static String json(Component value) {
        WindowFonts.check(value);
        return GsonComponentSerializer.gson().serialize(value).toLowerCase(Locale.ROOT);
    }

    @ParameterizedTest @EnumSource(DialogModel.Kind.class)
    void appliesStylesAndRenderersBeforeSending(DialogModel.Kind kind) {
        var theme = Theme.DARK.toBuilder().style(LayoutPart.PLATE,(s,st) -> s.fill(0x314159).border(0x123987))
                .style(LayoutPart.TITLE,(s,st) -> s.textColor(0x123456))
                .style(ButtonPart.BODY,(s,st) -> s.fill(st.tone()==Tone.DANGER ? 0x774411 : 0x997533))
                .style(ButtonPart.LABEL,(s,st) -> s.textColor(0x887755))
                .style(LayoutPart.LEAVE,(s,st) -> s.fill(0x321456)).build();
        var model = window(kind,theme);
        var result = renderer.layout(model);
        assertThat(result.reason()).isNull();
        var page = result.page();
        assertThat(json(page.title())).contains("#314159","#123987","#123456");
        boolean exitOnly = kind == DialogModel.Kind.EXIT_ONLY;
        assertThat(json(page.actions().getFirst().label())).contains(exitOnly ? "#321456" : "#774411","#887755","5g");
        assertThat(page.actions().getFirst().tooltip()).isEqualTo(hover.shadowColor(ShadowColor.none()));
        assertThat(page.actions().getFirst().role()).isSameAs(model.buttons().getFirst().role());
        if (page.exit()!=null) assertThat(json(page.exit().label())).contains("#321456");
        var replacements = theme.toBuilder()
                .render(LayoutPart.TITLE,c -> Node.text(Text.plain("Harbor")))
                .render(ButtonPart.LABEL,c -> Node.text(Text.plain("Charge")))
                .render(ButtonPart.BODY,c -> Node.row(0,c.content()))
                .render(LayoutPart.LEAVE,c -> Node.text(Text.plain("Return"))).build();
        var other = renderer.layout(window(kind,replacements)).page();
        assertThat(json(other.title())).contains("harbor").doesNotContain("town","#123456");
        if (exitOnly) assertThat(json(other.actions().getFirst().label())).contains("return").doesNotContain("pay");
        else assertThat(json(other.actions().getFirst().label())).contains("charge","5g","#774411").doesNotContain("pay","#887755");
        if (other.exit()!=null) assertThat(json(other.exit().label())).contains("return").doesNotContain("exit","#321456");
    }

    @Test void titleWrapperFitsTheTextOnBothPagesAndWindows() {
        var fill = Style.builder().fill(0x174963).build();
        var theme = Theme.LIGHT.toBuilder().render(LayoutPart.TITLE,c -> {
            var wrapped = Node.box(fill,c.content());
            var commands = Drawing.record(wrapped,c.scope(),c.scope().height()).commands();
            var box = (DrawCommand.Box)commands.getFirst();
            var line = (DrawCommand.Line)commands.getLast();
            assertThat(box.rect().width()).isEqualTo(c.scope().measure().width(line.runs(),line.size()));
            return wrapped;
        }).build();
        var page = Layout.<Void>builder(Text.literal(title)).theme(theme).root(Node.space(1,1)).build();
        var drawing = Drawing.layout(page,Locale.ROOT,LayoutFonts.INSTANCE,t -> title);
        assertThat(((DrawCommand.Box)drawing.commands().getFirst()).fill()).isEqualTo(fill.fill());
        var result = renderer.layout(window(DialogModel.Kind.NOTICE,theme));
        assertThat(json(result.page().title())).contains("#174963");
    }

    @ParameterizedTest @EnumSource(value = Node.Alignment.class, names = {"START","CENTER","END"})
    void alignsTheWrappedTitleButDoesNotAlignItsReplacement(Node.Alignment alignment) {
        var fill = Style.builder().fill(0x174963).build();
        var theme = Theme.LIGHT.toBuilder().style(LayoutPart.TITLE,(s,st) -> s.textAlign(alignment)).build();
        var wrapped = theme.toBuilder().render(LayoutPart.TITLE,c -> Node.box(fill,c.content())).build();
        var direct = theme.toBuilder().style(LayoutPart.TITLE,(s,st) -> s.textAlign(alignment).fill(fill.fill())).build();
        assertThat(noticeTitle(wrapped)).isEqualTo(noticeTitle(direct));
        var replacement = Node.box(fill,Node.<Void>text(Text.plain("New")));
        assertThat(noticeTitle(theme.toBuilder().render(LayoutPart.TITLE,c -> replacement).build()))
                .isEqualTo(noticeTitle(Theme.LIGHT.toBuilder().render(LayoutPart.TITLE,c -> replacement).build()));
    }

    private Component noticeTitle(Theme theme) {
        return renderer.layout(window(DialogModel.Kind.NOTICE,theme)).page().title();
    }

    @Test void replacementUsesTheNativeExitBackingAndPlainNodePosition() {
        var theme = Theme.LIGHT.toBuilder().style(LayoutPart.PLATE,(s,st) -> s.borderWidth(0))
                .style(LayoutPart.LEAVE,(s,st) -> s.fill(0x174963).padding(4).textAlign(Node.Alignment.END))
                .render(LayoutPart.LEAVE,c -> Node.text(Text.plain("Return"))).build();
        var result = renderer.layout(window(DialogModel.Kind.MULTI_ACTION,theme));
        assertThat(result.reason()).isNull();
        var scope = BuildScope.of(theme,288,Locale.ROOT,LayoutFonts.INSTANCE,t -> Component.text("Return"));
        var backing = Style.builder().width(286).height(20).fill(theme.surface()).border(theme.border()).build();
        var expected = Node.box(backing,Node.<Void>text(Text.plain("Return")));
        var encoder = new LayoutRenderer(LayoutFonts.INSTANCE,LayoutSprites.INSTANCE);
        assertThat(result.page().exit().label()).isEqualTo(encoder.window(expected,scope,286,null));
    }

    @Test void doesNotPublishPartialPanelsOnFailure() {
        for (var theme : List.of(
                Theme.LIGHT.toBuilder().style(ButtonPart.LABEL,(s,st) -> { throw new ClassCastException(); }).build(),
                Theme.LIGHT.toBuilder().render(LayoutPart.LEAVE,c -> { throw new NoSuchMethodError(); }).build(),
                Theme.LIGHT.toBuilder().render(LayoutPart.TITLE,c -> Node.space(600,10)).build(),
                Theme.LIGHT.toBuilder().render(ButtonPart.BODY,c -> Node.text(Text.plain("a\u0301"))).build())) {
            var model = window(DialogModel.Kind.MULTI_ACTION,theme);
            var result = renderer.layout(model);
            assertThat(result.page()).isNull();
            assertThat(result.reason()).isNotNull();
            assertThat(new PanelPresenter(PanelTheme.read(Map.of(), ignored -> {})).tryShow(null,model,null)).isNotNull();
        }
    }

    @Test void bodyRendererGetsTheRealActionAndKeepsItsRole() {
        var theme = Theme.DARK.toBuilder().style(ButtonPart.BODY,(s,st) -> s.fill(0x216544))
                .render(ButtonPart.BODY,c ->
                Node.text(Text.plain(c.state().clickable() ? "Pick"+c.state().index() : "Disabled"))).build();
        var model = window(DialogModel.Kind.MULTI_ACTION,theme);
        var action = renderer.layout(model).page().actions().getFirst();
        assertThat(json(action.label())).contains("pick0").doesNotContain("#216544");
        assertThat(action.role()).isSameAs(model.buttons().getFirst().role());
        assertThat(action.tooltip()).isEqualTo(hover.shadowColor(ShadowColor.none()));
    }

    @Test void resolvesReplacementInViewerScopeAndKeepsToneWhenOnlyLabelChanges() {
        var key = Text.of(MessageKey.of("example","amount"));
        var theme = Theme.DARK.toBuilder().render(ButtonPart.LABEL,c ->
                Node.text(c.scope().locale().equals(Locale.FRANCE) ? key : Text.plain("Wrong"))).build();
        var viewer = BuildScope.of(theme,288,Locale.FRANCE,LayoutFonts.INSTANCE,
                text -> key.equals(text) ? Component.text("Montant") : Component.text("Unknown"));
        var model = window(DialogModel.Kind.MULTI_ACTION,theme);
        var result = renderer.layout(model,viewer);
        assertThat(result.reason()).isNull();
        assertThat(json(result.page().actions().getFirst().label())).contains("montant","5g",
                "#%06x".formatted(theme.danger())).doesNotContain("wrong","unknown");
    }

    @ParameterizedTest @EnumSource(DialogModel.Kind.class)
    void roundedTitlePlateUsesTheViewerCurveCapability(DialogModel.Kind kind) {
        var theme = Theme.DARK.toBuilder().style(LayoutPart.PLATE,(s,st) ->
                s.radius(6).borderWidth(2).shadowOffsetY(-4)).build();
        var model = window(kind,theme);
        var plain = BuildScope.of(theme,288,Locale.US,LayoutFonts.INSTANCE,text -> title);
        var smooth = BuildScope.of(theme,288,Locale.US,LayoutFonts.CURVES,text -> title);
        var bitmap = renderer.layout(model,plain).page();
        var curved = renderer.layout(model,smooth).page();
        assertThat(bitmap.title()).isEqualTo(renderer.layout(model).page().title());
        assertThat(json(bitmap.title())).doesNotContain("/rim");
        assertThat(json(curved.title())).contains("/rim");
        assertThat(curved.actions()).isEqualTo(bitmap.actions());
        assertThat(curved.exit()).isEqualTo(bitmap.exit());
        assertThat(json(renderer.layout(window(kind,Theme.DARK),smooth).page().title())).doesNotContain("/rim");
    }

    @Test void stylesThePlateMaskIncludingItsShadow() {
        var theme = Theme.DARK.toBuilder().style(LayoutPart.PLATE,(s,st) ->
                s.radius(4).borderWidth(2).shadowColor(0x357924)).build();
        var result = renderer.layout(window(DialogModel.Kind.NOTICE,theme));
        assertThat(result.reason()).isNull();
        assertThat(json(result.page().title())).contains("#357924");
    }

    @ParameterizedTest @EnumSource(DialogModel.Kind.class)
    void noPackSkipsCallbacksAndBrokenMessageLabelsStayLocal(DialogModel.Kind kind, @TempDir Path dir) throws Exception {
        var plain = mock(DialogPresenter.class);
        var viewer = mock(Player.class,RETURNS_DEEP_STUBS);
        when(viewer.getUniqueId()).thenReturn(UUID.randomUUID());
        when(viewer.getServer().getPluginManager().getPlugin("ViaVersion")).thenReturn(null);
        when(viewer.getProtocolVersion()).thenReturn(777);
        var ticket = mock(DialogTicket.class);
        var invoked = new ArrayList<String>();
        var theme = Theme.LIGHT.toBuilder().render(ButtonPart.LABEL,c -> {
            invoked.add("label");
            throw new IllegalArgumentException("unavailable");
        }).build();
        var model = window(kind,theme);
        var config = new YamlConfiguration();
        try (var papers = mockConstruction(PaperDialogPresenter.class);
             var delivery = new PanelDelivery(dir,"7.15.0",ignored -> {},plain,PanelPresenter::new,() -> {})) {
            config.set("dialog-panel.mode","off");
            delivery.reload(config);
            delivery.show(viewer,model,ticket,() -> { throw new AssertionError("plain resolved a theme"); });
            assertThat(invoked).isEmpty();
            verify(plain).show(same(viewer),same(model),same(ticket));
            config.set("dialog-panel.mode","merged");
            delivery.reload(config);
            delivery.show(viewer,model,ticket,() -> BuildScope.of(theme,288,Locale.US,LayoutFonts.INSTANCE,
                    text -> ((Text.Literal)text).component()));
            if (kind == DialogModel.Kind.MULTI_ACTION || kind == DialogModel.Kind.EXIT_ONLY) {
                assertThat(invoked).containsExactly("label");
                verify(plain,times(2)).show(same(viewer),same(model),same(ticket));
            } else {
                assertThat(invoked).hasSize(model.buttons().size());
                verifyNoMoreInteractions(plain);
                verify(papers.constructed().getLast()).showPanel(same(viewer),any(),same(ticket));
            }
        }
    }
}
