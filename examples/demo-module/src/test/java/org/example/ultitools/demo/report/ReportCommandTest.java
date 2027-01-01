package org.example.ultitools.demo.report;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.example.ultitools.demo.DemoModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.testkit.UltiToolsTest;
import com.ultikits.ultitools.testkit.ui.TestDialogs;

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

@UltiToolsTest(DemoModule.class)
class ReportCommandTest {
    @Autowired
    private DemoModule module;

    @BeforeEach
    void removeReportsOfOtherTests() {
        var reports = module.getDataOperator(Report.class);
        reports.getAll().forEach(report -> reports.delById(report.getId()));
    }

    @Test
    void savesAReportAndThanksThePlayer(ServerMock server) throws InterruptedException {
        var sender = player(server, "Sender");
        player(server, "Target");
        assertThat(run(server, sender, "report Target took my diamonds", 1))
                .containsExactly("Thanks! Your report about Target was saved.");
        assertThat(module.getDataOperator(Report.class).getAll()).singleElement().satisfies(report -> {
            assertThat(report.getPlayer()).isEqualTo("Target");
            assertThat(report.getReason()).isEqualTo("took my diamonds");
        });
    }

    @Test
    void repliesInThePlayersLanguage(ServerMock server) throws InterruptedException {
        var sender = player(server, "Sender");
        sender.setLocale(Locale.SIMPLIFIED_CHINESE);
        player(server, "Target");
        assertThat(run(server, sender, "report Target 偷东西", 1)).containsExactly("谢谢！你对 Target 的举报已保存。");
    }

    @Test
    void refusesAMissingReasonWithoutACooldownThenLimitsRepeats(ServerMock server) throws InterruptedException {
        var sender = player(server, "Sender");
        player(server, "Target");
        assertThat(run(server, sender, "report Target", 1)).containsExactly("Please add a reason.");
        assertThat(run(server, sender, "report Target griefing", 1)).singleElement().asString().startsWith("Thanks!");
        assertThat(run(server, sender, "report Target again", 1)).singleElement().asString().doesNotContain("Thanks!");
        assertThat(module.getDataOperator(Report.class).getAll()).hasSize(1);
    }

    @Test
    void refusesAPlayerWhoIsNotOnline(ServerMock server) throws InterruptedException {
        var sender = player(server, "Sender");
        assertThat(run(server, sender, "report Nobody griefing", 1)).singleElement().asString().doesNotContain("Thanks!");
        assertThat(module.getDataOperator(Report.class).getAll()).isEmpty();
    }

    @Test
    void listsTheFiveNewestForStaffOnly(ServerMock server) throws InterruptedException {
        for (int i = 1; i <= 6; i++) {
            module.getDataOperator(Report.class).insert(new Report("Target", "reason " + i));
            Thread.sleep(2); // Give every row its own timestamp.
        }
        var sender = player(server, "Sender");
        assertThat(run(server, sender, "report list", 1)).noneMatch(line -> line.contains("reason "));
        sender.addAttachment(server.getPluginManager().getPlugin("UltiTools"), "report.staff", true);
        assertThat(run(server, sender, "report list", 5)).containsExactly("Target: reason 6", "Target: reason 5",
                "Target: reason 4", "Target: reason 3", "Target: reason 2");
    }

    @Test
    void clearsOnlyAfterTheDialogIsConfirmed(ServerMock server, TestDialogs dialogs) throws InterruptedException {
        var reports = module.getDataOperator(Report.class);
        reports.insert(new Report("Target", "griefing"));
        reports.insert(new Report("Other", "spam"));
        var sender = player(server, "Sender");
        sender.addAttachment(server.getPluginManager().getPlugin("UltiTools"), "report.staff", true);
        server.dispatchCommand(sender, "report clear Target");
        server.getScheduler().performOneTick();
        assertThat(dialogs.current(sender)).isPresent();
        assertThat(reports.getAll()).hasSize(2);
        dialogs.click(sender, true);
        assertThat(replies(server, sender, 1)).containsExactly("Reports removed: 1");
        assertThat(reports.getAll()).extracting(Report::getPlayer).containsExactly("Other");
    }

    private static PlayerMock player(ServerMock server, String name) {
        var player = server.addPlayer(name);
        player.setLocale(Locale.US);
        drain(player);
        return player;
    }

    /** Runs a command that answers with this many lines. */
    private static List<String> run(ServerMock server, PlayerMock sender, String command, int lines)
            throws InterruptedException {
        server.dispatchCommand(sender, command);
        return replies(server, sender, lines);
    }

    /** The command bodies run on a worker thread, so give them up to five seconds. */
    private static List<String> replies(ServerMock server, PlayerMock player, int expected)
            throws InterruptedException {
        var lines = new ArrayList<String>();
        for (int i = 0; i < 1000 && lines.size() < expected; i++) {
            server.getScheduler().performOneTick();
            Thread.sleep(5);
            lines.addAll(drain(player));
        }
        return lines;
    }

    private static List<String> drain(PlayerMock player) {
        var lines = new ArrayList<String>();
        for (var next = player.nextComponentMessage(); next != null; next = player.nextComponentMessage()) {
            lines.add(PlainTextComponentSerializer.plainText().serialize(next));
        }
        return lines;
    }
}
