package org.example.ultitools.external.report;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.example.ultitools.external.ExternalExamplePlugin;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.testkit.UltiToolsTest;

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

@UltiToolsTest(externalPlugins = ExternalExamplePlugin.class)
class ReportCommandTest {
    @Test
    void savesAReportInThePluginsOwnDataAndRepliesInThePlayersLanguage(ServerMock server) throws InterruptedException {
        var plugin = (ExternalExamplePlugin) server.getPluginManager().getPlugin("ExternalExamplePlugin");
        PlayerMock sender = server.addPlayer("Sender");
        sender.setLocale(Locale.SIMPLIFIED_CHINESE);
        server.addPlayer("Target");

        server.dispatchCommand(sender, "report Target took my diamonds");

        assertEquals(List.of("谢谢！你对 Target 的举报已保存。"), replies(server, sender));
        var reports = UltiToolsAPI.getDataOperator(plugin, Report.class).getAll();
        assertEquals(List.of("took my diamonds"), reports.stream().map(Report::getReason).toList());
    }

    /** The command body runs on a worker thread, so give it up to five seconds. */
    private static List<String> replies(ServerMock server, PlayerMock player) throws InterruptedException {
        var lines = new ArrayList<String>();
        for (int i = 0; i < 1000 && lines.isEmpty(); i++) {
            server.getScheduler().performOneTick();
            Thread.sleep(5);
            for (var next = player.nextComponentMessage(); next != null; next = player.nextComponentMessage()) {
                lines.add(PlainTextComponentSerializer.plainText().serialize(next));
            }
        }
        return lines;
    }
}
