package org.example.ultitools.demo;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.testkit.UltiToolsTest;
import com.ultikits.ultitools.testkit.config.ConfigOverride;

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

@UltiToolsTest(value = DemoModule.class, config = @ConfigOverride(
        module = DemoModule.class, entity = DemoConfig.class, key = "greeting", value = "Howdy"))
class DemoConfigOverrideTest {
    @Test
    void commandRepliesWithTheOverriddenGreeting(ServerMock server) {
        var player = server.addPlayer("Morgan");
        while (player.nextComponentMessage() != null) {
            // Discard join messages so only the command reply is checked.
        }
        assertThat(server.dispatchCommand(player, "ultidemo greet Casey")).isTrue();
        assertThat(player.nextComponentMessage()).isNotNull().satisfies(reply ->
                assertThat(PlainTextComponentSerializer.plainText().serialize(reply)).isEqualTo("Howdy, Casey!"));
    }
}
