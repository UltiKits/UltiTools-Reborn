package com.ultikits.ultitools.testkit.ui;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.testkit.UltiToolsTest;
import com.ultikits.ultitools.testkit.time.TestTime;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.*;
import com.ultikits.ultitools.ui.layout.*;
import fixture.inprocess.FixtureModule;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.ServerMock;
import static org.assertj.core.api.Assertions.*;

@UltiToolsTest(FixtureModule.class)
class PanelToggleTest {
    @Autowired private UiService ui;
    private final List<String> answers = new ArrayList<>();
    private final ToggleInput gift = ToggleInput.of("gift", Text.plain("Gift"), false);

    private org.bukkit.entity.Player open(ServerMock server, Layout.Appearance appearance) {
        var viewer = server.addPlayer();
        var form = Form.builder(Text.plain("Order")).input(gift).build();
        var page = FormPage.of(form, r -> "gift=" + r.get(gift)).appearance(appearance).build();
        UiPage.of(0).view(i -> page).on((i, a) -> { answers.add(a); return UiPage.end(); }).show(ui, viewer);
        new TestTime(server).advanceTicks(4);
        return viewer;
    }
    @Test void multilineDraftAndSubmission(ServerMock server, TestDialogs dialogs) {
        var viewer = server.addPlayer();
        var note = TextInput.builder("note", Text.plain("Note")).maxLines(6).build();
        var form = Form.builder(Text.plain("Post")).input(note).input(gift).build();
        UiPage.of(0).view(i -> FormPage.of(form, r -> r.get(note))
                .below("add", Controls.button(Text.plain("Add"), "add")).build())
                .on((i, a) -> { answers.add(a); return UiPage.next(i + 1); }).show(ui, viewer);
        var time = new TestTime(server);
        time.advanceTicks(20);
        var values = Map.of("note", "first\nsecond", "gift", true);
        dialogs.clickKey(viewer, "add", values);
        time.advanceTicks(20);
        assertThat(dialogs.current(viewer).orElseThrow().values()).containsEntry("note", "first\nsecond");
        dialogs.submit(viewer, values);
        time.advanceTicks(4);
        assertThat(answers).containsExactly("add", "first\nsecond");
    }

    @Test void belowCarriesBooleanOnRedraw(ServerMock server, TestDialogs dialogs) {
        var viewer = server.addPlayer();
        var form = Form.builder(Text.plain("Order")).input(gift).build();
        UiPage.of(0).view(i -> FormPage.of(form, r -> "submit")
                .below("add", Controls.button(Text.plain("Add"), "add")).build())
                .on((i, a) -> { answers.add(a); return UiPage.next(i + 1); }).show(ui, viewer);
        var time = new TestTime(server);
        time.advanceTicks(20);
        dialogs.clickKey(viewer, "add", Map.of("gift", true));
        time.advanceTicks(4);
        assertThat(answers).containsExactly("add");
        assertThat(dialogs.current(viewer).orElseThrow().values()).containsEntry("gift", true);
    }
    @Test void panelToggleCanBeRead(ServerMock server, TestDialogs dialogs) {
        var viewer = open(server, Layout.Appearance.PANEL);
        assertThat(dialogs.current(viewer).orElseThrow().values()).containsEntry("gift", false);
    }
    @Test void panelToggleCanBeSubmitted(ServerMock server, TestDialogs dialogs) {
        var viewer = open(server, Layout.Appearance.PANEL);
        dialogs.submit(viewer, Map.of("gift", true));
        new TestTime(server).advanceTicks(4);
        assertThat(answers).containsExactly("gift=true");
    }
    @Test void controlFullModeStillWorks(ServerMock server, TestDialogs dialogs) {
        var viewer = open(server, Layout.Appearance.FULL);
        assertThat(dialogs.current(viewer).orElseThrow().values()).containsEntry("gift", false);
        dialogs.submit(viewer, Map.of("gift", true));
        new TestTime(server).advanceTicks(4);
        assertThat(answers).containsExactly("gift=true");
    }
}
