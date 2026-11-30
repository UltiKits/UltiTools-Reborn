package com.ultikits.ultitools.testkit.text;

import java.util.Locale;

import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.testkit.UltiToolsTest;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Messages;

import fixture.inprocess.FixtureModule;
import fixture.timing.ExternalSchedulePlugin;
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

    @Test
    void rejectsAMissingModuleKeyEvenWhenThePlayerReceivedTheRawKey(ServerMock server) {
        var player = playerWithEmptyInbox(server, "Morgan");
        player.setLocale(Locale.CANADA_FRENCH);
        var key = messages.key("greet.missing");
        messages.send(player, key);

        assertThatThrownBy(() -> new MessageAssertions(messages).assertMessage(player, key))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("[ULTI-TEST-INPROC-014] What happened:")
                .hasMessageContaining(key.translationKey())
                .hasMessageContaining("fr-CA")
                .hasMessageContaining("How to fix:")
                .hasMessageContaining("Where to read: META-INF/ultitools-docs/errors/ULTI-TEST-INPROC-014.md");
        assertThat(player.nextComponentMessage()).isEqualTo(Component.text(key.translationKey()));
    }

    @Test
    void rejectsWrongArgumentsForAnExistingKey(ServerMock server) {
        var player = playerWithEmptyInbox(server, "Robin");
        var key = messages.key("greet.hello");
        messages.send(player, key, Arg.string("player", "Robin"));

        assertThatThrownBy(() -> new MessageAssertions(messages).assertMessage(player, key, Arg.string("player", "Sam")))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("Rendered expected: <green>Hello, Sam!")
                .hasMessageContaining("Rendered actual: <green>Hello, Robin!");
    }

    @Test
    void acceptsATranslationFromTheFallbackChain(ServerMock server) {
        var player = playerWithEmptyInbox(server, "Alex");
        player.setLocale(Locale.CANADA_FRENCH);
        var key = messages.key("greet.hello");
        var arg = Arg.string("player", "Alex");
        assertThat(messages.isDefined(key, player.locale())).isFalse();
        messages.send(player, key, arg);

        new MessageAssertions(messages).assertMessage(player, key, arg);
        player.assertNoMoreSaid();
    }

    @Test
    void assertsTheBundledExternalTranslationAndLeavesTheInboxIntactForMissingKeys(ServerMock server) {
        var description = new PluginDescriptionFile("ExternalSchedule", "1.0", ExternalSchedulePlugin.class.getName());
        var plugin = MockBukkit.loadWith(ExternalSchedulePlugin.class, description);
        try {
            var player = playerWithEmptyInbox(server, "Drew");
            var pluginMessages = plugin.messages();
            var key = pluginMessages.key("greet.external");
            var assertions = MessageAssertions.forExternalPlugin(plugin, pluginMessages);
            assertThat(pluginMessages.render(key, player)).isEqualTo(Component.text("Hello from the external plugin!"));
            pluginMessages.send(player, key);

            var missing = pluginMessages.key("greet.missing");
            assertThatThrownBy(() -> assertions.assertMessage(player, missing))
                    .isInstanceOf(AssertionError.class)
                    .hasMessageContaining("[ULTI-TEST-INPROC-014] What happened:")
                    .hasMessageContaining(missing.translationKey())
                    .hasMessageNotContaining("Verify it on Paper");
            assertions.assertMessage(player, key);
            player.assertNoMoreSaid();
        } finally {
            server.getPluginManager().disablePlugin(plugin);
        }
    }

    private static PlayerMock playerWithEmptyInbox(ServerMock server, String name) {
        var player = server.addPlayer(name);
        while (player.nextComponentMessage() != null) {
            // Only messages produced by the action under test belong in the assertion.
        }
        return player;
    }
}
