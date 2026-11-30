package com.ultikits.ultitools.testkit.text;

import java.util.Objects;

import org.jetbrains.annotations.ApiStatus;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Messages;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Experimental assertions backed by the plugin's real message catalogue. */
@ApiStatus.Experimental
public final class MessageAssertions {
    private final Messages messages;

    /** @param messages the {@link Messages} bean of the module or external plugin under test */
    public MessageAssertions(Messages messages) {
        this.messages = Objects.requireNonNull(messages, "messages");
    }

    /**
     * Consumes the player's next chat message and compares the full rendered component, including
     * styling. The expected component is rendered for that same player, using their locale and the
     * active catalogue overrides. This is not a check of what key the sender used.
     *
     * @param player the message recipient
     * @param key the namespaced key, typically from {@link Messages#key(String)}
     * @param args the expected named arguments
     */
    public void assertMessage(PlayerMock player, MessageKey key, Arg... args) {
        Component expected = messages.render(key, player, args);
        Component actual = player.nextComponentMessage();
        assertEquals(expected, actual, () -> "Next message for " + player.getName() + " (" + key + ")"
                + "\nRendered expected: " + MiniMessage.miniMessage().serialize(expected)
                + "\nRendered actual: " + (actual == null ? "<no message>" : MiniMessage.miniMessage().serialize(actual)));
    }
}
