package com.ultikits.ultitools.testkit.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.testkit.UltiToolsTest;

import fixture.external.ExternalFixturePlugin;
import fixture.inprocess.FixtureModule;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/** Generated help of a module and of a connected external plugin, using only the public API. */
@UltiToolsTest(value = FixtureModule.class, externalPlugins = ExternalFixturePlugin.class)
class GeneratedHelpInProcessTest {
    @Test
    void moduleHelpListsUsableCommandsWithTheModulesDescriptions(ServerMock server) {
        assertGenerated(server, "kithelp");
    }

    @Test
    void externalPluginHelpListsUsableCommandsWithThePluginsDescriptions(ServerMock server) {
        assertGenerated(server, "kitexternalhelp");
    }

    private static void assertGenerated(ServerMock server, String label) {
        PlayerMock player = server.addPlayer();
        assertThat(server.dispatchCommand(player, label + " help")).isTrue();
        assertThat(replies(player)).containsExactly("Commands of /" + label + ":",
                "/" + label + " send <message> - Sends a message");

        player.setOp(true);
        assertThat(server.dispatchCommand(player, label + " help")).isTrue();
        assertThat(replies(player)).containsExactly("Commands of /" + label + ":",
                "/" + label + " purge - Deletes every message", "/" + label + " send <message> - Sends a message");
    }

    private static List<String> replies(PlayerMock player) {
        List<String> replies = new ArrayList<>();
        for (Component next = player.nextComponentMessage(); next != null; next = player.nextComponentMessage()) {
            replies.add(PlainTextComponentSerializer.plainText().serialize(next));
        }
        return replies;
    }
}
