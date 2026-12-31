package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.ui.Tone;
import com.ultikits.ultitools.ui.UiIcon;
import com.ultikits.ultitools.ui.dialog.*;
import com.ultikits.ultitools.ui.layout.*;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class MessagePanelTest {
    private final DialogModel.Button no = new DialogModel.Button(Component.text("Back"),null,new ButtonRole.No());
    private final DialogModel.Button yes = new DialogModel.Button(Component.text("Erase"),null,
            new ButtonRole.Yes(),Tone.DANGER,null,null);
    private final DialogModel.Button exit = new DialogModel.Button(Component.text("Leave"),null,new ButtonRole.Cancel());
    private final DialogModel.Button ok = new DialogModel.Button(Component.text("OK"),null,new ButtonRole.Ack());

    private static String json(Component text) {
        WindowFonts.check(text);
        return GsonComponentSerializer.gson().serialize(text).toLowerCase(Locale.ROOT);
    }

    private static PanelLayout.Page sent(DialogModel model) {
        try (var adapters = mockConstruction(PaperDialogPresenter.class)) {
            var presenter = new PanelPresenter(PanelTheme.read(Map.of(),ignored -> {}));
            var player = mock(Player.class);
            var ticket = mock(DialogTicket.class);
            assertThat(presenter.tryShow(player,model,ticket)).isNull();
            var sent = ArgumentCaptor.forClass(PanelLayout.Page.class);
            verify(adapters.constructed().getFirst()).showPanel(same(player),sent.capture(),same(ticket));
            return sent.getValue();
        }
    }

    @Test void bothRoutesKeepModelOrderAndUseThePagePlateAndFonts() {
        for (boolean page : List.of(false,true)) {
            for (boolean confirm : List.of(false,true)) {
                var buttons = confirm ? List.of(no,yes) : List.of(ok);
                var kind = confirm ? DialogModel.Kind.CONFIRMATION : DialogModel.Kind.NOTICE;
                var model = new DialogModel(Component.text("Town"),List.of(Component.text("Line one\nLine two")),
                        List.of(),buttons,page ? exit : null,page ? DialogModel.Kind.MULTI_ACTION : kind,page,
                        UiIcon.head(new UUID(1,2)),Component.text("Summary"),Component.text("Status"),buttons.size(),null);
                var shown = sent(model);
                assertThat(shown.width()).isEqualTo(300);
                assertThat(json(shown.body())).contains("town","summary","status","line one","line two","player",
                        "#10141c",confirm ? "#ff7078" : "#ffd666","ultitools.l"+PanelPack.VERSION+".");
                assertThat(shown.actions()).extracting(PanelLayout.Action::role)
                        .containsExactlyElementsOf(buttons.stream().map(DialogModel.Button::role).toList());
                if (confirm) assertThat(json(shown.actions().getLast().label())).contains("#eb4858","erase");
                assertThat(shown.escapeCloses()).isEqualTo(page);
                assertThat(shown.notice()).isEqualTo(!page && !confirm);
                if (page) assertThat(shown.exit().role()).isEqualTo(exit.role());
                else assertThat(shown.exit()).isNull();
            }
        }
    }

    @Test void anUnavailableTitleSpriteDoesNotDiscardThePlateOrActions() {
        var theme = Theme.LIGHT.toBuilder().render(LayoutPart.TITLE,
                ctx -> TestNodes.sprite("motion/missing",8,8,0xffffff)).build();
        var model = new DialogModel(Component.text("Town"),List.of(Component.text("Read")),
                List.of(),List.of(no,yes),exit,DialogModel.Kind.MULTI_ACTION,true,null,null,null,2,theme);
        var page = sent(model);
        assertThat(json(page.title())).contains("town");
        assertThat(json(page.body())).contains("read","#eaf1f7");
        assertThat(json(page.actions().getLast().label())).contains("erase","#b33142");
    }

    @Test void aBrokenLabelAndDynamicLineLeaveOtherPartsIntact() {
        var theme = Theme.LIGHT.toBuilder().render(ButtonPart.LABEL,c -> {
            if (c.state().index()==0) throw new IllegalArgumentException("broken");
            return c.content();
        }).build();
        var model = new DialogModel(Component.text("Town"),List.of(Component.translatable("key.jump"),
                Component.text("Readable")),List.of(),List.of(no,yes),exit,DialogModel.Kind.MULTI_ACTION,true,
                null,null,null,2,theme);
        var page = sent(model);
        assertThat(json(page.body())).contains("key.jump","readable","town","#eaf1f7");
        assertThat(json(page.actions().getFirst().label())).contains("back");
        assertThat(json(page.actions().getLast().label())).contains("erase","#b33142");
    }

    @Test void overOneCompactWindowBudgetStillReachesTheLastLine() {
        var model = new DialogModel(Component.text("Chapter"),List.of(Component.text("a".repeat(8200)+"\nend")),
                List.of(),List.of(ok),null,DialogModel.Kind.NOTICE,false);
        var panel = new PanelLayout(PanelTheme.read(Map.of(),ignored -> {}));
        var pages = panel.messages(model,null);
        assertThat(pages.size()).isGreaterThan(2);
        assertThat(json(pages.getFirst().body())).doesNotContain("end");
        assertThat(json(pages.getLast().body())).contains("end");
    }

    @Test void longTextWrapsAcrossPagesWithoutMovingAnswersOrDroppingRows() {
        var panel = new PanelLayout(PanelTheme.read(Map.of(),ignored -> {}));
        for (var actions : List.of(List.of(no,yes),List.of(ok))) {
            var model = new DialogModel(Component.text("Town"),List.of(
                    Component.text("first\n"+"中文".repeat(210)+"\nlast")),List.of(),actions,exit,
                    DialogModel.Kind.MULTI_ACTION,true);
            var pages = panel.messages(model,null);
            assertThat(pages.size()).isGreaterThan(1);
            assertThat(json(pages.getFirst().body())).contains("first").doesNotContain("last");
            assertThat(json(pages.getLast().body())).contains("last").doesNotContain("first");
            int characters = 0;
            for (var page : pages) {
                characters += (int) json(page.body()).chars().filter(c -> c=='中' || c=='文').count();
                assertThat(page.actions()).isEqualTo(pages.getFirst().actions());
                assertThat(page.exit().role()).isEqualTo(exit.role());
                assertThat(page.columns()).isEqualTo(actions.size()==1 ? 3 : 2);
                assertThat(page.body().children()).hasSameSizeAs(pages.getFirst().body().children());
            }
            assertThat(characters).isEqualTo(420);
        }
    }
}
