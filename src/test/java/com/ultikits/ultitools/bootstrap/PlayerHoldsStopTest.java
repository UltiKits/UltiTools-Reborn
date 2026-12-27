package com.ultikits.ultitools.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;

import com.ultikits.testfixtures.holds.ArenaModule;
import com.ultikits.testfixtures.holds.ArenaPlugin;
import com.ultikits.ultitools.services.PlayerHolds.Part;
import com.ultikits.ultitools.services.PlayerToggle;
import com.ultikits.ultitools.services.PlayerToggles;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.PanelReceiverStateExtension;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

@ExtendWith({MockBukkitHelper.ServerStateExtension.class, PanelReceiverStateExtension.class, FrameworkLoggersExtension.class})
@DisplayName("A server stop gives back what was taken after every host's own teardown")
class PlayerHoldsStopTest {
    /** A server stop has no next tick: red if onDisable does not give back, or does so before the modules unload. */
    @Test
    void theStoppingFrameworkGivesBackLast(@TempDir Path root) throws Exception {
        List<String> cleared = new ArrayList<>();
        List<CompletableFuture<Void>> choices = new ArrayList<>();
        RealFrameworkTestBootTest.boot(root, "", server -> { }, framework -> {
            PlayerMock alice = player("Alice");
            PlayerMock bob = player("Bob");
            ArenaPlugin plugin = MockBukkit.loadSimple(ArenaPlugin.class);
            ArenaModule module = new ArenaModule(root, "1.0.0");
            assertThat(framework.getPluginManager().register(module)).isTrue();
            module.arena().holds.take(alice, Part.INVENTORY);
            plugin.arena.holds.take(bob, Part.INVENTORY);
            PlayerToggle sound = module.getContext().getBean(PlayerToggles.class)
                    .define("sound", Text.of(MessageKey.of("arena", "sound")), () -> true).register();
            module.onUnregister = () -> {
                clear(alice, cleared);
                choices.add(sound.choose(alice.getUniqueId(), false));
            };
            plugin.onDisable = () -> clear(bob, cleared);

            // The server disables whoever depends on UltiTools first, and calls the event before onDisable.
            Bukkit.getPluginManager().callEvent(new PluginDisableEvent(plugin));
            Bukkit.getPluginManager().disablePlugin(plugin);
            framework.onDisable();

            assertThat(choices).as("a choice made in the teardown is stored before the data stores close").singleElement()
                    .satisfies(choice -> assertThat(choice).isCompleted());
            for (PlayerMock player : List.of(alice, bob)) {
                assertThat(player.getInventory().getItem(40)).isEqualTo(new ItemStack(Material.SHIELD));
                assertThat(player.getPersistentDataContainer().isEmpty()).as("no record left").isTrue();
            }
        });
        assertThat(cleared).as("both hosts cleaned up themselves").containsExactly("Bob", "Alice");
    }

    private static PlayerMock player(String name) {
        PlayerMock player = MockBukkit.getMock().addPlayer(name);
        player.getInventory().setItem(40, new ItemStack(Material.SHIELD));
        return player;
    }

    private static void clear(PlayerMock player, List<String> cleared) {
        assertThat(player.getInventory().getItem(40)).as("still in the game").isNull();
        player.getInventory().clear();
        cleared.add(player.getName());
    }
}
