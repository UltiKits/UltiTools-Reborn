package org.example.smallhelpers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.annotations.PlayerCache;
import com.ultikits.ultitools.selection.Players;
import com.ultikits.ultitools.text.ChatPage;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.PermissionLimits;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

/** Uses the helpers the way a module or an external plugin does: public API only, from its own package. */
class HomeListUsageTest {
    /** Lists homes in pages and acts on "number n of the list I was just shown". */
    static final class Homes {
        @PlayerCache
        private final Map<UUID, List<String>> shown = new HashMap<>();

        void list(Player player, List<String> homes, int number) {
            shown.put(player.getUniqueId(), List.copyOf(homes));
            ChatPage<String> page = ChatPage.of(homes, 2, number);
            int position = page.first();
            for (String home : page.entries()) {
                player.sendMessage(Component.text(position++ + ". " + home));
            }
            player.sendMessage(page.turner(target -> "/homes " + target));
        }

        String pick(Player player, int position) {
            return shown.getOrDefault(player.getUniqueId(), List.of()).get(position - 1);
        }

        static boolean mayAddAnother(Player player, List<String> homes) {
            return homes.size() < PermissionLimits.highest(player, "home.max").orElse(1);
        }
    }

    private ServerMock server;

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock();
    }

    @AfterEach
    void tearDown() {
        MockBukkitHelper.safeUnmock();
    }

    @Test
    void theNumberShownInChatPicksTheSameHomeAfterTheListChanged() {
        var player = server.addPlayer("Settler");
        Homes homes = new Homes();
        homes.list(player, List.of("base", "farm", "mine"), 2);

        assertThat(player.nextMessage()).isEqualTo("3. mine");
        assertThat(player.nextMessage()).endsWith("2/2");
        assertThat(homes.pick(player, 3)).isEqualTo("mine");
    }

    @Test
    void aGrantedNumberRaisesTheLimit() {
        var player = server.addPlayer("Settler");
        assertThat(Homes.mayAddAnother(player, List.of("base"))).isFalse();
        Plugin owner = mock(Plugin.class);
        when(owner.isEnabled()).thenReturn(true);
        player.addAttachment(owner, "home.max.2", true);
        assertThat(Homes.mayAddAnother(player, List.of("base"))).isTrue();
        assertThat(Players.visibleTo(player).toList()).containsExactly(player);
    }
}
