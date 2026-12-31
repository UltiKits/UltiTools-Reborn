package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.ui.Tone;
import com.ultikits.ultitools.ui.UiIcon;
import com.ultikits.ultitools.ui.layout.LayoutPart;
import com.ultikits.ultitools.ui.dialog.*;
import com.ultikits.ultitools.ui.layout.Theme;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.ShadowColor;
import org.bukkit.entity.Player;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class WindowShadowTest {
    @ParameterizedTest @EnumSource(DialogModel.Kind.class)
    void suppressesVanillaShadowOnEverySentTextRun(DialogModel.Kind kind) {
        var borderless = Theme.LIGHT.toBuilder().style(LayoutPart.PLATE,(s,st) -> s.borderWidth(0)).build();
        for (var theme : List.of(Theme.LIGHT,borderless)) {
            checkWindow(kind,theme,null);
            checkWindow(kind,theme,UiIcon.head(new UUID(1,2)));
        }
    }

    private void checkWindow(DialogModel.Kind kind, Theme theme, UiIcon icon) {
        var role = switch (kind) {
            case NOTICE -> new ButtonRole.Ack();
            case EXIT_ONLY -> new ButtonRole.Cancel();
            case CONFIRMATION -> new ButtonRole.Yes();
            case MULTI_ACTION -> new ButtonRole.Pick(0);
        };
        var buttons = new ArrayList<DialogModel.Button>();
        buttons.add(new DialogModel.Button(Component.text("Yes"),Component.text("Help"),role,Tone.PRIMARY,
                icon,Component.text("Detail")));
        if (kind==DialogModel.Kind.CONFIRMATION)
            buttons.add(new DialogModel.Button(Component.text("No"),null,new ButtonRole.No()));
        var exit = kind==DialogModel.Kind.MULTI_ACTION ?
                new DialogModel.Button(Component.text("Exit"),Component.text("Back"),new ButtonRole.Cancel(),Tone.DEFAULT,icon,null) : null;
        var model = new DialogModel(Component.text("Town"),List.of(Component.text("Pick")),List.of(),
                buttons,exit,kind,false,icon,Component.text("Summary"),Component.text("Status"),1,theme);
        try (var papers = mockConstruction(PaperDialogPresenter.class)) {
            var presenter = new PanelPresenter(PanelTheme.read(Map.of(), ignored -> {}));
            var viewer = mock(Player.class);
            var ticket = mock(DialogTicket.class);
            assertThat(presenter.tryShow(viewer,model,ticket)).isNull();
            var sent = ArgumentCaptor.forClass(PanelLayout.Page.class);
            verify(papers.constructed().getFirst()).showPanel(same(viewer),sent.capture(),same(ticket));
            var page = sent.getValue();
            var shadows = new LinkedHashMap<String,ShadowColor>();
            collect(page.title(),null,shadows);
            collect(page.body(),null,shadows);
            for (var action : page.actions()) collect(action.label(),null,shadows);
            collect(page.actions().getFirst().tooltip(),null,shadows);
            if (exit!=null) {
                collect(page.exit().label(),null,shadows);
                collect(page.exit().tooltip(),null,shadows);
                assertThat(shadows).containsKeys("Exit","Back");
            }
            assertThat(shadows).containsKeys("Town","Pick","Status","Summary","Yes","Detail","Help");
            if (kind==DialogModel.Kind.CONFIRMATION) assertThat(shadows).containsKey("No");
            assertThat(shadows).allSatisfy((text,shadow) -> assertThat(shadow).as(text).isEqualTo(ShadowColor.none()));
        }
    }

    private static void collect(Component component, ShadowColor parent, Map<String,ShadowColor> out) {
        if (parent==null) WindowFonts.check(component);
        var shadow = component.shadowColor()==null ? parent : component.shadowColor();
        if (component instanceof TextComponent text && !text.content().isBlank()) out.put(text.content(),shadow);
        for (var child : component.children()) collect(child,shadow,out);
    }
}
