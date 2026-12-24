package com.ultikits.ultitools.testkit.command;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.command.ConfiguredCommands;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.testkit.UltiToolsTest;
import com.ultikits.ultitools.testkit.time.TestTime;

import fixture.commands.Rewards;
import fixture.commands.RewardsExternalPlugin;
import fixture.inprocess.FixtureModule;

import static org.assertj.core.api.Assertions.assertThat;

/** The same author code runs configured commands for a module and for a connected external plugin. */
@UltiToolsTest(FixtureModule.class)
class ConfiguredCommandsExampleTest {
    @Autowired private Scheduler scheduler;

    @Test
    void moduleRunsItsRewardCommands(ServerMock server) {
        assertThat(scheduler.owner()).isEqualTo("InProcessFixture");
        assertRunsAndReports(server, new Rewards(scheduler), "Module");
    }

    @Test
    void externalPluginRunsItsRewardCommands(ServerMock server) {
        var description = new PluginDescriptionFile("RewardsExternal", "1.0", RewardsExternalPlugin.class.getName());
        var plugin = MockBukkit.loadWith(RewardsExternalPlugin.class, description);
        try {
            assertRunsAndReports(server, plugin.rewards(), "External");
        } finally {
            server.getPluginManager().disablePlugin(plugin);
        }
    }

    /** The tests share one server, so each uses its own command and player. */
    private static void assertRunsAndReports(ServerMock server, Rewards rewards, String name) {
        var recorded = new ArrayList<String>();
        var reward = name.toLowerCase(Locale.ROOT) + "reward";
        assertThat(server.getCommandMap().register("fixture", new Command(reward) {
            @Override
            public boolean execute(CommandSender sender, String label, String[] arguments) {
                recorded.add(sender.getName() + ": " + String.join(" ", arguments));
                return true;
            }
        })).isTrue();
        var player = server.addPlayer(name);
        var configured = List.of(reward + " {player} 3", "fixturemissing {player}", "/" + reward + " {player} 4");

        var asConsole = rewards.give(player, configured);
        assertThat(recorded).isEmpty();
        new TestTime(server).advanceTicks(1);
        var console = server.getConsoleSender().getName();
        assertThat(recorded).containsExactly(console + ": " + name + " 3", console + ": " + name + " 4");
        assertThat(asConsole.join().notRun()).extracting(ConfiguredCommands.NotRun::command)
                .containsExactly("fixturemissing {player}");

        recorded.clear();
        var asPlayer = rewards.runAs(player, List.of(reward + " {player} 5"));
        new TestTime(server).advanceTicks(1);
        assertThat(recorded).containsExactly(name + ": " + name + " 5");
        assertThat(asPlayer.join().notRun()).isEmpty();

        var afterQuit = rewards.runAs(player, configured);
        player.disconnect();
        new TestTime(server).advanceTicks(1);
        assertThat(recorded).hasSize(1);
        assertThat(afterQuit.join().notRun()).extracting(ConfiguredCommands.NotRun::reason)
                .containsOnly(ConfiguredCommands.Reason.PLAYER_LEFT).hasSize(3);
    }
}
