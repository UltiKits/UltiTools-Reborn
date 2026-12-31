package com.ultikits.ultitools.testkit.ui;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.testkit.UltiToolsTest;
import com.ultikits.ultitools.testkit.time.TestTime;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.UiPage;
import com.ultikits.ultitools.ui.UiService;
import com.ultikits.ultitools.ui.layout.Controls;
import com.ultikits.ultitools.ui.layout.Node;
import com.ultikits.ultitools.ui.layout.PagedBody;
import com.ultikits.ultitools.ui.layout.UiComponent;
import fixture.external.ExternalFixturePlugin;
import fixture.inprocess.FixtureModule;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.ServerMock;

import static org.assertj.core.api.Assertions.assertThat;

@UltiToolsTest(value = FixtureModule.class, externalPlugins = ExternalFixturePlugin.class)
class PagedBodyDialogTest {
    @Autowired private UiService ui;

    private static Layout<Integer> reader(Text source, int start, int width) {
        UiComponent<Integer> root = scope -> {
            var page = PagedBody.<Integer>of(scope.withSize(width, 8), source, start);
            if (page.nextStart().isEmpty()) return page;
            return Node.column(0, page, Controls.button(Text.plain("Next"), page.nextStart().getAsInt()).key("next"));
        };
        return Layout.<Integer>builder(Text.plain("Reader")).root(root).build();
    }

    @Test void fallbackAlwaysFitsOneUnmeasurableGrapheme(ServerMock server, TestDialogs dialogs) {
        var viewer = server.addPlayer();
        var time = new TestTime(server);
        String cluster = "Z" + "\u0335".repeat(40);
        var source = Text.plain(cluster + "e\u0301");
        UiPage.of(0).view(offset -> reader(source, offset, 1))
                .on((offset, next) -> UiPage.next(next)).show(ui, viewer);
        time.advanceTicks(4);
        assertThat(dialogs.current(viewer).orElseThrow().body()).containsExactly(cluster);
        dialogs.clickKey(viewer, "next");
        time.advanceTicks(12);
        var last = dialogs.current(viewer).orElseThrow();
        assertThat(last.body()).containsExactly("e\u0301");
        assertThat(last.buttons()).doesNotContain("Next");
    }

    @Test void pageActionResumesInPanelAndAutomaticFallback(ServerMock server, TestDialogs dialogs) {
        var plugin = (ExternalFixturePlugin) server.getPluginManager().getPlugin("KitExternalFixture");
        var external = UltiToolsAPI.getBeanRegistry(plugin).getBean(UiService.class);
        var time = new TestTime(server);
        for (var service : List.of(ui, external)) {
            for (var suffix : List.of("", "e\u0301", "Z" + "\u0335".repeat(40))) {
                var viewer = server.addPlayer();
                var source = Text.plain("First" + suffix + "\nSecond" + suffix);
                UiPage.of(0).view(offset -> reader(source, offset, Layout.contentWidth()))
                        .on((offset, next) -> UiPage.next(next)).show(service, viewer);
                time.advanceTicks(4);
                assertThat(dialogs.layout(viewer).isPresent()).isEqualTo(suffix.isEmpty());
                assertThat(dialogs.current(viewer).orElseThrow().body())
                        .contains("First" + suffix).doesNotContain("Second" + suffix);
                dialogs.clickKey(viewer, "next");
                time.advanceTicks(12);
                assertThat(dialogs.layout(viewer).isPresent()).isEqualTo(suffix.isEmpty());
                var last = dialogs.current(viewer).orElseThrow();
                assertThat(last.body()).contains("Second" + suffix).doesNotContain("First" + suffix);
                assertThat(last.buttons()).doesNotContain("Next");
            }
        }
    }
}
