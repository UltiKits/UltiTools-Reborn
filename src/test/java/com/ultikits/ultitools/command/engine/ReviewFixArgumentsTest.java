package com.ultikits.ultitools.command.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.junit.jupiter.api.Test;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;

class ReviewFixArgumentsTest {
    @Test void offlineNamesStayUnresolvedUntilValidation() throws Exception {
        try (var bukkit = mockStatic(Bukkit.class)) {
            Object parsed = new OfflinePlayerArgumentType().parse(new StringReader("Alice"));
            bukkit.verify(() -> Bukkit.getOfflinePlayer(anyString()), times(0));
            assertThat(parsed).isEqualTo("Alice");
            assertThat(new PaperNativeArgumentTypes().resolve(OfflinePlayer.class, parsed, null)).isEqualTo(new ArgumentMapping.PlayerName("Alice"));
            bukkit.verify(() -> Bukkit.getOfflinePlayer("Alice"), times(0));
        }
    }

    @Test void emptyOfflineNameIsASyntaxErrorRatherThanABukkitArgumentError() {
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getOfflinePlayer("")).thenThrow(new IllegalArgumentException("empty name"));
            assertThatThrownBy(() -> new OfflinePlayerArgumentType().parse(new StringReader(" ")))
                    .isInstanceOf(CommandSyntaxException.class);
        }
    }
}
