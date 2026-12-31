package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.*;
import com.ultikits.ultitools.ui.dialog.*;
import com.ultikits.ultitools.ui.layout.*;
import java.nio.file.Path;
import java.util.*;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.mockito.ArgumentCaptor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.NamedTextColor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class SharedThemeTest {
    private static final Text TITLE = Text.plain("Visit");
    private static final TextInput FIELD = TextInput.builder("name", TITLE).build();
    private final Player viewer = mock(Player.class);
    private final Messages messages = mock(Messages.class);
    private final UiSession<?> session = mock(UiSession.class);
    private final YamlConfiguration config = new YamlConfiguration();
    @TempDir Path dir;

    private DialogBackend backend(PanelDelivery delivery) {
        when(viewer.locale()).thenReturn(Locale.US);
        var server = mock(org.bukkit.Server.class);
        when(server.getPluginManager()).thenReturn(mock(org.bukkit.plugin.PluginManager.class));
        when(viewer.getServer()).thenReturn(server);
        when(viewer.getUniqueId()).thenReturn(UUID.randomUUID());
        when(viewer.getProtocolVersion()).thenReturn(777);
        when(session.viewer()).thenReturn(viewer);
        when(messages.render(any(Text.class), eq(viewer))).thenReturn(Component.text("Visit"));
        config.set("dialog-panel.mode", "merged");
        delivery.reload(config);
        return new DialogBackend(messages, delivery, mock(Logger.class), ignored -> "Test");
    }

    private PanelDelivery panels() throws Exception {
        return new PanelDelivery(dir, "7.15.0", ignored -> {}, mock(DialogPresenter.class), PanelPresenter::new, () -> {});
    }

    @Test void serverOrResolvesAtEveryDisplayAndKeepsPartStyles() throws Exception {
        try (var delivery = panels()) {
            var backend = backend(delivery);
            var fallback = Theme.LIGHT.toBuilder().background(0x987654)
                    .style(LayoutPart.TITLE,(s,state) -> s.textColor(0x123ABC)).build();
            var selection = Theme.serverOr(fallback);
            var layout = Layout.builder(TITLE).theme(selection).root(Node.text(TITLE)).build();
            var mapper = new DialogMapper(messages);
            var notice = Notice.builder(TITLE).theme(selection).build();
            for (String panel : List.of("bad","#123456","none")) {
                config.set("dialog-panel.colors.panel","none".equals(panel) ? null : panel);
                delivery.reload(config);
                var frame = backend.prepare(session,layout,UiPage.Labels.DEFAULT);
                var expected = panel.startsWith("#") ? 0x123456 : 0x987654;
                assertThat(frame.scope().theme().background()).isEqualTo(expected);
                assertThat(selection.background()).isEqualTo(0x987654);
                var colors = PanelSettings.read(config,"7.15.2",ignored -> {}).theme();
                var model = mapper.map(notice,viewer,false);
                var drawn = new PanelLayout(colors).messages(model,null).getFirst().page();
                for (var body : List.of(frame.page().body(),drawn.body()))
                    assertThat(GsonComponentSerializer.gson().serialize(body).toLowerCase(Locale.ROOT))
                            .contains("#%06x".formatted(expected),"#123abc");
            }
        }
    }

    @Test void defaults() throws Exception {
        try (var delivery = panels()) {
            var backend = backend(delivery);
            var page = Layout.builder(TITLE).root(Node.text(TITLE)).build();
            var frame = backend.prepare(session, page, UiPage.Labels.DEFAULT);
            assertThat(frame.scope().theme()).isEqualTo(Theme.LIGHT);
            var mapper = new DialogMapper(messages);
            var renderer = new PanelLayout(PanelTheme.read(Map.of(), ignored -> {}));
            var windows = List.of(Choice.builder(TITLE).option(1,TITLE).build(), Confirm.builder(TITLE).build(),
                    Notice.builder(TITLE).addBody(TITLE).build(), Form.builder(TITLE).input(FIELD).build());
            for (var window : windows) {
                var model = mapper.map(window, viewer, false);
                var result = renderer.layout(model);
                assertThat(result.reason()).isNull();
                var title = result.page() == null ? result.nativeTitle() : result.page().title();
                WindowFonts.check(title);
                assertThat(GsonComponentSerializer.gson().serialize(title).toLowerCase(Locale.ROOT)).contains("#10141c");
            }
            assertThat(GsonComponentSerializer.gson().serialize(frame.page().body()).toLowerCase(Locale.ROOT))
                    .contains("#eaf1f7");
        }
    }

    @Test void reloadAppliesToImplicitLayoutsOnly() throws Exception {
        try (var delivery = panels()) {
            var backend = backend(delivery);
            var page = Layout.builder(TITLE).root(Node.text(TITLE)).build();
            var light = Layout.builder(TITLE).root(Node.text(TITLE)).theme(Theme.LIGHT).build();
            config.set("dialog-panel.colors.panel", "#123456");
            delivery.reload(config);
            var frame = backend.prepare(session, page, UiPage.Labels.DEFAULT);
            assertThat(frame.scope().theme()).isEqualTo(Theme.DARK.toBuilder().background(0x123456).build());
            assertThat(GsonComponentSerializer.gson().serialize(frame.page().body())).contains("#123456");
            assertThat(backend.prepare(session, light, UiPage.Labels.DEFAULT).scope().theme()).isEqualTo(Theme.LIGHT);
            config.set("dialog-panel.colors.panel", null);
            delivery.reload(config);
            assertThat(backend.prepare(session, page, UiPage.Labels.DEFAULT).scope().theme()).isEqualTo(Theme.LIGHT);
        }
    }

    @Test void rejectsNonDialogFallbacksAtBuildTime() {
        var page = Layout.builder(TITLE).root(Node.text(TITLE)).build();
        for (var fallback : List.of(page, Grid.builder(TITLE, 1).build())) {
            assertThatThrownBy(() -> Layout.builder(TITLE).root(Node.text(TITLE)).fallback(fallback).build())
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("fallback").hasMessageContaining("Choice");
        }
    }

    @Test void allFourBuildersOverrideServerColorsAndKeepValueSemantics() {
        var layout = new PanelLayout(PanelTheme.read(Map.of("panel","#123456"), ignored -> {}));
        var mapper = new DialogMapper(messages);
        when(messages.render(any(Text.class), eq(viewer))).thenReturn(Component.text("Visit"));
        var theme = Theme.LIGHT.toBuilder().background(0xABCDEF).build();
        var windows = List.of(Choice.builder(TITLE).option(1,TITLE).theme(theme).build(),
                Confirm.builder(TITLE).theme(theme).build(), Notice.builder(TITLE).theme(theme).build(),
                Form.builder(TITLE).input(FIELD).theme(theme).build());
        for (var window : windows) {
            assertThat(window.explicitTheme()).isSameAs(theme);
            var result = layout.layout(mapper.map(window, viewer, false));
            var title = result.page() == null ? result.nativeTitle() : result.page().title();
            WindowFonts.check(title);
            assertThat(GsonComponentSerializer.gson().serialize(title).toLowerCase(Locale.ROOT))
                    .contains("#abcdef").doesNotContain("#123456");
        }
        assertThat(Confirm.builder(TITLE).build()).isNotEqualTo(Confirm.builder(TITLE).theme(theme).build());
        assertThatNullPointerException().isThrownBy(() -> Notice.builder(TITLE).theme(null));
    }

    @Test void formPageDefaultsAndExplicitLightStayDistinct() {
        var form = Form.builder(TITLE).input(FIELD);
        var implicit = FormPage.of(form.build(), r -> 1).build();
        assertThat(implicit.explicitTheme()).isNull();
        assertThat(implicit.toBuilder().build().explicitTheme()).isNull();
        assertThat(implicit.theme()).isSameAs(Theme.LIGHT);
        var builder = FormPage.of(form.theme(Theme.DARK).build(), r -> 1);
        assertThat(builder.build().explicitTheme()).isSameAs(Theme.DARK);
        assertThat(builder.theme(Theme.LIGHT).build().toBuilder().build().explicitTheme()).isSameAs(Theme.LIGHT);
    }

    @Test void colorAliasesOnlyFillMissingComponentKeys() {
        var colors = Map.of("danger-button","#123456","default","#223344","status","#334455",
                "danger-status","#445566","detail","#556677","secondary","#667788","unknown","#112233");
        var theme = PanelTheme.read(colors, ignored -> {});
        assertThat(theme.components()).isEqualTo(Theme.DARK.toBuilder().border(0x223344)
                .warning(0x334455).danger(0x445566).muted(0x667788).build());
        assertThat(theme.colors().get("detail").value()).isEqualTo(0x556677);
        assertThat(PanelTheme.read(Map.of("primary","oops","unknown","#123456"), ignored -> {}).components())
                .isSameAs(Theme.LIGHT);
        var mapped = PanelTheme.from(Theme.LIGHT);
        assertThat(mapped.colors()).hasSize(15);
        var config = new HashMap<String,String>();
        mapped.colors().forEach((name,color) -> config.put(name,color.asHexString()));
        assertThat(PanelTheme.read(config, ignored -> {}).components()).isEqualTo(Theme.LIGHT);
    }

    @Test void warnsAboutComponentTextAgainstBothSurfaces() {
        var warnings = new ArrayList<String>();
        PanelTheme.read(Map.of("danger","#991B1B","primary","#1E3A8A"), warnings::add);
        for (String key : List.of("danger", "primary")) {
            for (String surface : List.of("panel","button"))
                assertThat(warnings).anyMatch(w -> w.contains("component page") && w.contains(key) && w.contains(surface));
        }
        var danger = PanelTheme.read(Map.of("danger-button","#8B1A1A"), ignored -> {});
        assertThat(danger.components().surface()).isEqualTo(Theme.DARK.surface());
        assertThat(danger.colors().get("danger-button").value()).isEqualTo(0x8B1A1A);
    }

    @Test void noPackKeepsTheOriginalNativeForm() throws Exception {
        when(viewer.getUniqueId()).thenReturn(UUID.randomUUID());
        var plain = mock(DialogPresenter.class);
        var ticket = mock(DialogTicket.class);
        when(messages.render(any(Text.class),eq(viewer))).thenReturn(Component.text("Visit"));
        var form = Form.builder(TITLE).theme(Theme.LIGHT).input(FIELD).input(ToggleInput.of("on",TITLE,true))
                .summary(TITLE).status(TITLE).addBody(TITLE).build();
        var model = new DialogMapper(messages).map(form,viewer,false);
        try (var delivery = new PanelDelivery(dir,"7.15.0",ignored -> {},plain,PanelPresenter::new,() -> {})) {
            config.set("dialog-panel.mode","off");
            delivery.reload(config);
            delivery.show(viewer,model,ticket);
            verify(plain).show(same(viewer),same(model),same(ticket));
            assertThat(model.inputs()).allSatisfy(field -> assertThat(field.label().shadowColor()).isNull());
            assertThat(PaperDialogPresenter.body(model)).allSatisfy(text -> assertThat(text.shadowColor()).isNull());
        }
    }

    @Test void nativeLabelsUsePlateInkOnlyOutsideButtons() {
        var color = TextColor.color(Theme.LIGHT.text());
        var original = Component.text("blue", NamedTextColor.BLUE);
        var line = Component.text("Pick a\u0301");
        var form = Form.builder(TITLE).input(FIELD).input(ToggleInput.of("on", TITLE, true))
                .input(SliderInput.builder("count", TITLE, 1, 5).build())
                .input(ChoiceInput.of("choice",TITLE,List.of(ChoiceOption.of(1,TITLE),ChoiceOption.of(2,TITLE)),1))
                .summary(TITLE).status(TITLE).addBody(TITLE).addBody(Text.literal(original));
        when(messages.render(any(Text.class),eq(viewer))).thenAnswer(c ->
                c.getArgument(0) instanceof Text.Literal l ? l.component() : Component.text("Cancel"));
        var confirm = Confirm.builder(TITLE).addBody(Text.literal(line)).theme(Theme.LIGHT).build();
        var mapper = new DialogMapper(messages);
        try (var papers = mockConstruction(PaperDialogPresenter.class)) {
            var presenter = new PanelPresenter(PanelTheme.read(Map.of(), ignored -> {}));
            var paper = papers.constructed().getFirst();
            var ticket = mock(DialogTicket.class);
            var plain = mapper.map(form.build(),viewer,false);
            var themed = mapper.map(form.theme(Theme.LIGHT).build(),viewer,false);
            for (var model : List.of(plain,themed,mapper.map(confirm,viewer,false)))
                assertThat(presenter.tryShow(viewer,model,ticket)).isNull();
            var sent = ArgumentCaptor.forClass(DialogModel.class);
            var title = ArgumentCaptor.forClass(Component.class);
            verify(paper,times(2)).showNative(eq(viewer),sent.capture(),eq(ticket),title.capture());
            assertThat(title.getAllValues()).allSatisfy(t -> assertThat(t.shadowColor()).isEqualTo(ShadowColor.none()));
            for (var sentForm : sent.getAllValues().subList(0,2)) {
                assertThat(PaperDialogPresenter.body(sentForm)).hasSize(4).allSatisfy(text ->
                        assertThat(text.shadowColor()).isEqualTo(ShadowColor.none()));
                assertThat(sentForm.inputs()).extracting(field -> field.label().shadowColor())
                        .containsExactly(ShadowColor.none(),ShadowColor.none(),null,null);
                assertThat(sentForm.inputs().subList(2,4)).isEqualTo(plain.inputs().subList(2,4));
                assertThat(sentForm.buttons()).isEqualTo(plain.buttons());
            }
            assertThat(PaperDialogPresenter.body(sent.getAllValues().getFirst())).extracting(Component::color)
                    .containsExactly(null,null,null,original.color());
            var rendered = sent.getAllValues().get(1);
            assertThat(PaperDialogPresenter.body(rendered)).extracting(Component::color)
                    .containsExactly(color,color,color,original.color());
            assertThat(rendered.inputs()).extracting(field -> field.label().color())
                    .containsExactly(color,color,null,null);
            var page = ArgumentCaptor.forClass(PanelLayout.Page.class);
            verify(paper).showPanel(eq(viewer),page.capture(),eq(ticket));
            assertThat(page.getValue().body().children()).contains(line.color(color).shadowColor(ShadowColor.none()));
            assertThat(page.getValue().actions()).allSatisfy(button ->
                    assertThat(button.label().shadowColor()).isEqualTo(ShadowColor.none()));
        }
    }
}
