package com.ultikits.ultitools.testkit.ui;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.testkit.UltiToolsTest;
import com.ultikits.ultitools.testkit.time.TestTime;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.*;
import com.ultikits.ultitools.ui.layout.Controls;
import com.ultikits.ultitools.ui.layout.FormPage;
import com.ultikits.ultitools.ui.layout.Node;
import fixture.external.ExternalFixturePlugin;
import fixture.inprocess.FixtureModule;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.ServerMock;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@UltiToolsTest(value = FixtureModule.class, externalPlugins = ExternalFixturePlugin.class)
class PageApiTest {
    @Autowired private UiService ui;

    private enum Action { OPEN, ACCEPT, DECLINE }

    private static ExternalFixturePlugin plugin(ServerMock server) {
        return (ExternalFixturePlugin) server.getPluginManager().getPlugin("KitExternalFixture");
    }

    private List<UiService> owners(ServerMock server) {
        return List.of(ui, UltiToolsAPI.getBeanRegistry(plugin(server)).getBean(UiService.class));
    }

    @Test void formKeysSurviveBothPresentations(ServerMock server, TestDialogs dialogs) {
        var gift = ToggleInput.of("gift", Text.plain("Gift"), false);
        var form = Form.builder(Text.plain("Order")).input(gift).build();
        var layout = FormPage.of(form, r -> "submit")
                .below("add", Controls.button(Text.plain("Add"), "fixed"), r -> "add=" + r.get(gift))
                .below("below/add", Controls.button(Text.plain("More"), "more"), r -> "more=" + r.get(gift))
                .belowDiscarding("back", Controls.button(Text.plain("Back"), "back")).build();
        var page = UiPage.of(0).view(i -> layout).<String>onResult((i, action) -> UiPage.end(action));
        var time = new TestTime(server);
        for (var owner : owners(server)) for (boolean packed : List.of(false, true)) {
            dialogs.panelPack(packed);
            var viewer = server.addPlayer();
            for (var entry : Map.of("add", "add=true", "below/add", "more=true", "back", "back").entrySet()) {
                var result = page.show(owner, viewer).result().toCompletableFuture();
                time.advanceTicks(20);
                assertThat(dialogs.layout(viewer).isPresent()).isEqualTo(packed);
                dialogs.clickKey(viewer, entry.getKey(), Map.of("gift", true));
                time.advanceTicks(4);
                assertThat(result).isCompletedWithValue(new UiResult.Completed<>(entry.getValue()));
            }
        }
    }

    @Test void formButtonWithoutValuesExplainsTheOverload(ServerMock server, TestDialogs dialogs) {
        var form = Form.builder(Text.plain("Order")).input(ToggleInput.of("gift", Text.plain("Gift"), false)).build();
        var page = FormPage.of(form, r -> "submit")
                .belowDiscarding("back", Controls.button(Text.plain("Back"), "back")).build();
        for (boolean packed : List.of(true, false)) {
            var viewer = server.addPlayer();
            dialogs.panelPack(viewer, packed);
            UiPage.of(0).view(i -> page).on((i, action) -> UiPage.end()).show(ui, viewer);
            new TestTime(server).advanceTicks(20);
            assertThatThrownBy(() -> dialogs.clickKey(viewer, "back"))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("field values").hasMessageContaining("back");
            assertThat(dialogs.current(viewer)).isPresent();
        }
    }

    @Test void plainFallbackAndPackedViewAreIndependent(ServerMock server, TestDialogs dialogs) {
        var time = new TestTime(server);
        dialogs.panelPack(true);
        var confirm = Confirm.builder(Text.plain("Proceed?")).yes(Text.plain("Buy")).no(Text.plain("Back")).build();
        var mapped = confirm.mapAnswer(yes -> yes ? Action.ACCEPT : Action.DECLINE);
        var layout = Layout.<Action>builder(Text.plain("Panel"))
                .root(Node.target(Text.plain("Next"), Action.OPEN, Node.text(Text.plain("Next"))))
                .fallback(mapped).build();
        for (var owner : owners(server)) {
            var plain = server.addPlayer();
            var packed = server.addPlayer();
            dialogs.panelPack(plain, false);
            var first = owner.show(plain, layout);
            owner.show(packed, layout);
            time.advanceTicks(4);
            assertThat(dialogs.layout(packed)).isPresent();
            assertThat(dialogs.layout(plain)).isEmpty();
            var shown = dialogs.current(plain).orElseThrow();
            assertThat(shown.title()).isEqualTo("Proceed?");
            assertThat(shown.buttons()).containsExactly("Buy", "Back", "Leave");
            dialogs.click(plain, false);
            time.advanceTicks(4);
            assertThat(first.result().toCompletableFuture().getNow(null).value()).isEqualTo(Action.DECLINE);
            var direct = owner.show(plain, mapped);
            time.advanceTicks(4);
            dialogs.clickName(plain, "Buy");
            time.advanceTicks(4);
            assertThat(direct.result().toCompletableFuture().getNow(null).value()).isEqualTo(Action.ACCEPT);
        }
    }

    @Test void typedFlowAndAutomaticFallback(ServerMock server, TestDialogs dialogs) {
        var time = new TestTime(server);
        dialogs.panelPack(false);
        var text = Text.plain("Select");
        var layout = Layout.<Action>builder(text).root(Node.target(text, Action.OPEN, Node.text(text))).build();
        var confirm = Confirm.builder(Text.plain("Proceed?")).build();
        var page = UiPage.of(0).<Action>view(i -> i == 0 ? layout
                : confirm.mapAnswer(yes -> yes ? Action.ACCEPT : Action.DECLINE))
                .<String>onResult((state, action) -> switch (action) {
                    case OPEN -> UiPage.continueWith(state + 1);
                    case ACCEPT -> UiPage.end("ok");
                    case DECLINE -> UiPage.end("no");
                });
        for (var owner : owners(server)) {
            var first = server.addPlayer();
            var second = server.addPlayer();
            var accepted = page.show(owner, first);
            var declined = page.show(owner, second);
            time.advanceTicks(4);
            assertThat(dialogs.layout(first)).isEmpty();
            dialogs.click(first, Action.OPEN);
            dialogs.click(second, Action.OPEN);
            time.advanceTicks(12);
            dialogs.click(first, true);
            dialogs.click(second, false);
            time.advanceTicks(4);
            assertThat(accepted.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Completed<>("ok"));
            assertThat(declined.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Completed<>("no"));
        }
    }

    @Test void asyncResultUsesTheWinningOutcome(ServerMock server, TestDialogs dialogs) {
        var time = new TestTime(server);
        for (var owner : owners(server)) {
            var viewer = server.addPlayer();
            var page = UiPage.of(0).view(i -> Confirm.builder(Text.plain("Save")).build())
                    .<String>onResultAsync((i, yes, context) -> CompletableFuture.completedFuture(
                            UiPage.end(yes && context.isCurrent() ? "saved" : "skipped")))
                    .labels(UiPage.Labels.DEFAULT.withLeave(Text.plain("Exit")));
            var session = page.show(owner, viewer);
            time.advanceTicks(4);
            assertThat(dialogs.current(viewer).orElseThrow().buttons()).contains("Exit");
            dialogs.click(viewer, true);
            time.advanceTicks(4);
            assertThat(session.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Completed<>("saved"));
            assertThat(session.session().result().toCompletableFuture()).isCompletedWithValue(new UiResult.Completed<>(Ack.ACK));
        }
    }

    @Test void contextExpiresOnCloseOrPluginDisable(ServerMock server, TestDialogs dialogs) {
        var time = new TestTime(server);
        for (var owner : owners(server)) {
            var player = server.addPlayer();
            var ref = new AtomicReference<UiPage.Context>();
            var session = UiPage.of(0).view(i -> Confirm.builder(Text.plain("Submit")).build())
                    .onAsyncWithContext((i, answer, context) -> {
                        ref.set(context);
                        return new CompletableFuture<Optional<Integer>>();
                    }).show(owner, player);
            time.advanceTicks(4);
            dialogs.click(player, true);
            time.advanceTicks(4);
            assertThat(ref.get().isCurrent()).isTrue();
            if (owner == ui) {
                session.close();
                assertThat(ref.get().isCurrent()).isFalse();
            } else {
                var plugin = plugin(server);
                try {
                    server.getPluginManager().disablePlugin(plugin);
                    assertThat(ref.get().isCurrent()).isFalse();
                } finally {
                    server.getPluginManager().enablePlugin(plugin);
                }
            }
        }
    }
}
