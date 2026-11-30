package com.ultikits.ultitools.testkit.text;

import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.testkit.UltiToolsTest;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Messages;

import fixture.inprocess.FixtureModule;
import net.kyori.adventure.text.Component;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@UltiToolsTest(FixtureModule.class)
class MessageAssertionsTest {
    @Autowired private Messages messages;

    @Test
    void checksActualCommandReplyUsingTheModuleCatalogue(ServerMock server) {
        var player = playerWithEmptyInbox(server, "Mia");
        assertThat(player.performCommand("kitfixture greet")).isTrue();
        new MessageAssertions(messages).assertMessage(player, messages.key("greet.hello"), Arg.string("player", "Mia"));
        player.assertNoMoreSaid();
    }

    @Test
    void identifiesStyleMismatchAndMissingMessage(ServerMock server) {
        var player = playerWithEmptyInbox(server, "Kai");
        var assertions = new MessageAssertions(messages);
        var key = messages.key("greet.hello");
        var arg = Arg.string("player", "Kai");
        player.sendMessage(Component.text("Hello, Kai!"));

        assertThatThrownBy(() -> assertions.assertMessage(player, key, arg))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("greet.hello")
                .hasMessageContaining("Rendered expected: <green>Hello, Kai!")
                .hasMessageContaining("Rendered actual: Hello, Kai!");
        assertThatThrownBy(() -> assertions.assertMessage(player, key, arg))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("Rendered actual: <no message>");
    }

    private static PlayerMock playerWithEmptyInbox(ServerMock server, String name) {
        var player = server.addPlayer(name);
        while (player.nextComponentMessage() != null) {
            // Only messages produced by the action under test belong in the assertion.
        }
        return player;
    }
}
