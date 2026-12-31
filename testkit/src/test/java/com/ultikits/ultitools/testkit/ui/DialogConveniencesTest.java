package com.ultikits.ultitools.testkit.ui;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.testkit.UltiToolsTest;
import com.ultikits.ultitools.testkit.time.TestTime;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.*;
import com.ultikits.ultitools.ui.layout.*;
import fixture.external.ExternalFixturePlugin;
import fixture.inprocess.FixtureModule;
import java.util.List;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.ServerMock;
import static org.assertj.core.api.Assertions.*;

@UltiToolsTest(value = FixtureModule.class, externalPlugins = ExternalFixturePlugin.class)
class DialogConveniencesTest {
    private static final Text TITLE = Text.plain("Pick");
    @Autowired private UiService ui;

    private List<UiService> owners(ServerMock server) {
        var plugin = (ExternalFixturePlugin) server.getPluginManager().getPlugin("KitExternalFixture");
        return List.of(ui, UltiToolsAPI.getBeanRegistry(plugin).getBean(UiService.class));
    }

    private Choice.Builder<Integer> page(int number) {
        return Choice.<Integer>builder(TITLE).addBody(Text.plain("Items"))
                .option(ChoiceOption.builder(number + 1, Text.plain("Next"))
                        .detail(Text.plain("From " + number)).tooltip(Text.plain("Hint")).build())
                .option(0, Text.plain("Start"));
    }

    @Test void detailsBelongToOneFrameAndLeaveTheDefaultAlone(ServerMock server, TestDialogs dialogs) {
        var time = new TestTime(server);
        for (var owner : owners(server)) {
            var viewer = server.addPlayer();
            var normal = page(1).build();
            assertThat(normal.detailLines()).isFalse();
            owner.show(viewer, normal);
            time.advanceTicks(4);
            assertThat(dialogs.current(viewer).orElseThrow().buttons()).contains("Next · From 1");
            var reader = server.addPlayer();
            UiPage.of(1).view(i -> page(i).detailLines().build())
                    .on((i, value) -> UiPage.next(value)).show(owner, reader);
            for (int i = 1; i <= 2; i++) {
                time.advanceTicks(10);
                var shown = dialogs.current(reader).orElseThrow();
                assertThat(shown.body()).containsExactly("Items", "Next · From " + i);
                assertThat(shown.buttons()).startsWith("Next", "Start");
                assertThat(shown.model.buttons().getFirst().tooltip()).isEqualTo(Component.text("Hint"));
                if (i == 1) dialogs.click(reader, 2);
            }
        }
    }

    @Test void emptyChoicesCloseWithoutAnswersForBothOwners(ServerMock server, TestDialogs dialogs) {
        var time = new TestTime(server);
        var message = Text.plain("Nothing available");
        var builder = Choice.<Integer>builder(TITLE).status(Text.plain("OK")).summary(Text.plain("Today"))
                .addBody(Text.plain("Items")).cancel(Text.plain("Back")).emptyMessage(message);
        var empty = builder.build();
        assertThat(empty.emptyMessage()).isEqualTo(message);
        var answers = new java.util.ArrayList<Integer>();
        var page = UiPage.of(1).<Integer>view(i -> empty).on((i, v) -> {
            answers.add(v);
            return UiPage.next(i + v);
        });
        for (var owner : owners(server)) {
            var viewer = server.addPlayer();
            for (boolean escape : List.of(false, true)) {
                for (boolean embedded : List.of(false, true)) {
                    UiSession<?> session = embedded ? page.show(owner, viewer) : owner.show(viewer, empty);
                    time.advanceTicks(5);
                    var shown = dialogs.current(viewer).orElseThrow();
                    assertThat(shown.title()).isEqualTo("Pick");
                    assertThat(shown.body()).containsExactly("OK", "Today", "Items", "Nothing available");
                    assertThat(shown.buttons()).containsExactly("Back");
                    assertThatIllegalArgumentException().isThrownBy(() -> dialogs.click(viewer, 1));
                    assertThatIllegalArgumentException().isThrownBy(() -> dialogs.click(viewer, Ack.ACK));
                    if (escape) dialogs.close(viewer);
                    else dialogs.clickName(viewer, "Back");
                    time.advanceTicks(5);
                    assertThat(session.result().toCompletableFuture().getNow(null)).isEqualTo(new UiResult.Closed<>(CloseReason.PLAYER));
                    assertThat(dialogs.current(viewer)).isEmpty();
                    assertThat(answers).isEmpty();
                }
            }
            var populated = owner.show(viewer, Choice.<Integer>builder(TITLE).emptyMessage(message)
                    .option(1, Text.plain("One")).build());
            time.advanceTicks(5);
            assertThat(dialogs.current(viewer).orElseThrow().body()).isEmpty();
            dialogs.click(viewer, 1);
            time.advanceTicks(5);
            assertThat(populated.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Completed<>(1));
        }
    }

    @Test void compactIconsAndContrastForBothOwners(ServerMock server, TestDialogs dialogs) {
        for (var owner : owners(server)) {
            var viewer = server.addPlayer();
            var head = UiIcon.head(viewer.getUniqueId());
            assertThat(Node.icon8(head).size()).isEqualTo(8);
            assertThat(Node.icon16(head).size()).isEqualTo(16);
            var card = Card.<String>builder().title(TITLE).content(Node.row(2, Node.icon8(head), Node.icon16(head)));
            var normal = card.build();
            var compact = card.compact().build();
            var layout = Layout.<String>builder(TITLE).root(compact).build();
            var scope = TestLayout.scope(layout, Locale.ENGLISH, t -> ((Text.Literal) t).component());
            assertThat(Drawing.record(normal, scope, 162).height() - Drawing.record(compact, scope, 162).height())
                    .isEqualTo(8);
            owner.show(viewer, layout);
            new TestTime(server).advanceTicks(4);
            dialogs.layout(viewer).orElseThrow().assertTextContrast();
            var message = Component.text("Good", TextColor.color(0xffffff))
                    .append(Component.text("Invisible", TextColor.color(0x101010)))
                    .append(Component.text("Dim", TextColor.color(0x222222)));
            var bad = Layout.<String>builder(TITLE).root(Node.box(Style.builder().fill(0x101010).build(),
                    Node.text(Text.literal(message)))).build();
            assertThatThrownBy(() -> TestLayout.record(bad, scope).assertTextContrast())
                    .isInstanceOf(AssertionError.class).hasMessageContaining("Invisible").hasMessageContaining("Dim")
                    .hasMessageContaining("#101010").hasMessageNotContaining("Good");
        }
    }
}
