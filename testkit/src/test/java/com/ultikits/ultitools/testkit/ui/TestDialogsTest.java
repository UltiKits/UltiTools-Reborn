package com.ultikits.ultitools.testkit.ui;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.testkit.UltiToolsTest;
import com.ultikits.ultitools.testkit.time.TestTime;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.*;
import com.ultikits.ultitools.ui.layout.FormPage;
import fixture.external.ExternalFixturePlugin;
import fixture.inprocess.FixtureModule;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.ServerMock;
import static org.assertj.core.api.Assertions.*;

@UltiToolsTest(value = FixtureModule.class, externalPlugins = ExternalFixturePlugin.class)
class TestDialogsTest {
    @Autowired private UiService ui;

    @Test void formPageSubmitsAndRestoresFields(ServerMock server, TestDialogs dialogs) {
        var time = new TestTime(server);
        var viewer = server.addPlayer();
        var rate = SliderInput.builder("rate", Text.plain("Rate"), 0, 1).step(0.1).initial(0.1).build();
        var form = Form.builder(Text.plain("Rate")).input(rate).range(rate, 0.5, 1, Text.plain("Low")).build();
        var page = FormPage.of(form, response -> response.get(rate)).build();
        var result = new CompletableFuture<Double>();
        UiPage.of(0).view(i -> page).on((i, value) -> {
            result.complete(value);
            return UiPage.end();
        }).show(ui, viewer);
        time.advanceTicks(4);
        assertThat(dialogs.layout(viewer)).isPresent();
        dialogs.submit(viewer, Map.of("rate", 0.2));
        time.advanceTicks(4);
        var retry = dialogs.current(viewer).orElseThrow();
        assertThat(retry.labels()).containsEntry("rate", "Rate");
        assertThat(retry.values()).containsEntry("rate", 0.2);
        assertThat(result).isNotDone();
        time.advance(java.time.Duration.ofSeconds(1));
        dialogs.submit(viewer, Map.of("rate", 0.8));
        time.advanceTicks(4);
        assertThat(result).isCompletedWithValue(0.8);
    }

    @Test void fractionalSliderUsesResponsePrecision(ServerMock server, TestDialogs dialogs) {
        var time = new TestTime(server);
        var viewer = server.addPlayer();
        var rate = SliderInput.builder("rate", Text.plain("Rate"), 0, 1).step(0.1).initial(0.1).build();
        var form = Form.builder(Text.plain("Rate")).input(rate).range(rate, 0.5, 1, Text.plain("Low")).build();
        ui.show(viewer, form);
        time.advanceTicks(4);
        assertThat(dialogs.current(viewer).orElseThrow().values()).containsEntry("rate", 0.1);
        dialogs.submit(viewer, Map.of("rate", 0.2));
        time.advanceTicks(4);
        assertThat(dialogs.current(viewer).orElseThrow().values()).containsEntry("rate", 0.2);
    }

    @Test void moduleRetriesWithEveryValue(ServerMock server, TestDialogs dialogs) {
        var time = new TestTime(server);
        var viewer = server.addPlayer();
        var name = TextInput.builder("name", Text.plain("Name")).maxLines(2).build();
        var enabled = ToggleInput.of("enabled", Text.plain("Enabled"), false);
        var count = SliderInput.builder("count", Text.plain("Count"), 1, 10).build();
        var mode = ChoiceInput.of("mode", Text.plain("Mode"), List.of(
                ChoiceOption.of(10, Text.plain("First")), ChoiceOption.of(20, Text.plain("Second"))));
        var form = Form.builder(Text.plain("Order")).input(name).input(enabled).input(count).input(mode)
                .status(Text.plain("Ready")).summary(Text.plain("Preview")).addBody(Text.plain("Edit"))
                .submit(Text.plain("Send")).required(name, Text.plain("Missing"))
                .range(count, 1, 5, Text.plain("Too many")).build();
        var session = ui.show(viewer, form);
        time.advanceTicks(4);
        var first = dialogs.current(viewer).orElseThrow();
        assertThat(first.title()).isEqualTo("Order");
        assertThat(first.labels()).containsEntry("name", "Name");
        assertThat(first.buttons()).startsWith("Send");
        assertThat(first.body()).containsExactly("Ready", "Preview", "Edit");
        assertThat(dialogs.current(server.addPlayer())).isEmpty();
        var data = Map.of("name", "<red>\nA ", "enabled", true, "count", 8.0, "mode", 20);
        dialogs.submit(viewer, data);
        time.advanceTicks(4);
        var retry = dialogs.current(viewer).orElseThrow();
        assertThat(retry.body()).containsExactly("Too many", "Preview", "Edit");
        assertThat(retry.values()).isEqualTo(data);
        assertThat(session.isOpen()).isTrue();
        var corrected = Map.of("name", "OK", "enabled", false, "count", 5.0, "mode", 10);
        dialogs.submit(viewer, corrected);
        time.advance(java.time.Duration.ofSeconds(1));
        assertThat(session.isOpen()).isTrue();
        dialogs.submit(viewer, corrected);
        time.advanceTicks(4);
        assertThat(session.result().toCompletableFuture()).isDone();
        var result = session.result().toCompletableFuture().getNow(null).value();
        assertThat(result.get(name)).isEqualTo("OK");
        assertThat(result.get(mode)).isEqualTo(10);
        assertThat(dialogs.current(viewer)).isEmpty();
    }

    @Test void externalPageWaitsAndExpires(ServerMock server, TestDialogs dialogs) {
        var plugin = (ExternalFixturePlugin) server.getPluginManager().getPlugin("KitExternalFixture");
        var external = UltiToolsAPI.getBeanRegistry(plugin).getBean(UiService.class);
        var viewer = server.addPlayer();
        var time = new TestTime(server);
        var pending = new CompletableFuture<Optional<Integer>>();
        var session = UiPage.of(1).view(i -> Choice.<Integer>builder(Text.plain("Step " + i))
                .option(7, Text.plain("More")).build()).onAsync((i, value) -> i == 1
                        ? CompletableFuture.completedFuture(UiPage.next(value)) : pending).show(external, viewer);
        time.advanceTicks(4);
        assertThatThrownBy(() -> dialogs.click(viewer, 0)).isInstanceOf(IllegalArgumentException.class);
        dialogs.click(viewer, 7);
        time.advanceTicks(4);
        assertThat(dialogs.current(viewer).orElseThrow().title()).isEqualTo("Step 7");
        time.advance(java.time.Duration.ofSeconds(1));
        dialogs.click(viewer, 7);
        time.advanceTicks(26);
        assertThat(dialogs.current(viewer).orElseThrow().title()).isEqualTo("Processing…");
        time.advanceTicks(200);
        assertThat(session.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Closed<>(CloseReason.TIMED_OUT));
        pending.complete(UiPage.next(3));
        time.advanceTicks(4);
        assertThat(dialogs.current(viewer)).isEmpty();
    }

    @Test void deathAndCancel(ServerMock server, TestDialogs dialogs) {
        var viewer = server.addPlayer();
        var time = new TestTime(server);
        var notice = Notice.builder(Text.plain("Hello")).build();
        var yes = ui.show(viewer, Confirm.builder(Text.plain("Sure?")).build());
        time.advanceTicks(4);
        dialogs.click(viewer, true);
        time.advanceTicks(4);
        assertThat(yes.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Completed<>(true));
        var cancelled = ui.show(viewer, notice);
        time.advanceTicks(4);
        dialogs.close(viewer);
        time.advanceTicks(4);
        assertThat(cancelled.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Closed<>(CloseReason.PLAYER));
        var interrupted = ui.show(viewer, notice);
        time.advanceTicks(4);
        assertThat(dialogs.current(viewer)).isPresent();
        viewer.setHealth(0);
        time.advanceTicks(4);
        assertThat(interrupted.closeCause()).contains(CloseCause.DEATH);
        assertThat(dialogs.current(viewer)).isEmpty();
    }
}
