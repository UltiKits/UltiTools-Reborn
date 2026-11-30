package com.ultikits.ultitools.testkit.text;

import java.util.Objects;

import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import com.ultikits.ultitools.testkit.internal.InProcessDiagnostic;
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
    private final @Nullable String externalPluginName;

    /** @param messages the {@link Messages} bean of the module under test */
    public MessageAssertions(Messages messages) {
        this(messages, null);
    }

    private MessageAssertions(Messages messages, @Nullable String externalPluginName) {
        this.messages = Objects.requireNonNull(messages, "messages");
        this.externalPluginName = externalPluginName;
    }

    /**
     * Uses the connected plugin's injected bean and identifies its owner in a missing-key diagnostic.
     * An external plugin can inherit the framework bean, so the bean alone cannot identify its owner.
     *
     * @param plugin the connected external plugin under test
     * @param messages the {@link Messages} bean injected into one of the plugin's services
     * @return assertions for the external plugin
     */
    public static MessageAssertions forExternalPlugin(JavaPlugin plugin, Messages messages) {
        return new MessageAssertions(messages, Objects.requireNonNull(plugin, "plugin").getName());
    }

    /**
     * Consumes the player's next chat message and compares the full rendered component, including
     * styling. The expected component is rendered for that same player, using their locale and the
     * active catalogue overrides. The raw-key component is reserved for a missing translation;
     * it fails the assertion before any inbox entry is consumed. This is not a check of what key
     * the sender used.
     *
     * @param player the message recipient
     * @param key the namespaced key, typically from {@link Messages#key(String)}
     * @param args the expected named arguments
     */
    public void assertMessage(PlayerMock player, MessageKey key, Arg... args) {
        Component expected = messages.render(key, player, args);
        if (expected.equals(Component.text(key.translationKey()))) {
            String happened = "Message " + key.translationKey() + " rendered as the raw key for player locale "
                    + player.locale().toLanguageTag() + " after catalogue fallback.";
            String additionalFix = externalPluginName == null ? "" : " In-process tests do not load the bundled "
                    + "catalogue for external plugin " + externalPluginName + " yet. Verify it on Paper (issue #1098).";
            throw new AssertionError(InProcessDiagnostic.MISSING_MESSAGE.message(happened, additionalFix));
        }
        Component actual = player.nextComponentMessage();
        assertEquals(expected, actual, () -> "Next message for " + player.getName() + " (" + key + ")"
                + "\nRendered expected: " + MiniMessage.miniMessage().serialize(expected)
                + "\nRendered actual: " + (actual == null ? "<no message>" : MiniMessage.miniMessage().serialize(actual)));
    }
}
