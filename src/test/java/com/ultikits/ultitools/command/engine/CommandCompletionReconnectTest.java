package com.ultikits.ultitools.command.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.annotations.command.CmdSender;
import com.ultikits.ultitools.commands.tabcomplete.TabCompletionContext;
import com.ultikits.ultitools.commands.tabcomplete.TabCompletionManager;
import com.ultikits.ultitools.utils.MockBukkitHelper;

class CommandCompletionReconnectTest {

    private static final String PROVIDER = "@reconnect-test-sites";
    private static final List<String> SITES = List.of("forest", "river", "mountain");

    @Test
    void firstRequestAfterEachReconnectReachesTheRegisteredPrefixProvider() {
        MockBukkitHelper.ensureCleanState();
        var server = MockBukkit.mock();
        var completions = TabCompletionManager.getInstance();
        List<TabCompletionContext> requests = new ArrayList<>();
        try (var ulti = mockStatic(UltiTools.class)) {
            var framework = mock(UltiTools.class);
            ulti.when(UltiTools::getInstance).thenReturn(framework);
            var lifecycle = CommandTestSupport.lifecycle(framework);
            var engine = new CommandEngine(new StringNativeArgumentTypes(), Logger.getAnonymousLogger());
            completions.register(PROVIDER, context -> {
                requests.add(context);
                return SITES.stream().filter(site -> site.startsWith(context.getPartialArg())).toList();
            });
            var fixture = new FieldJournal();
            assertThat(engine.register(fixture, "CompletionFixture", fixture, "", "", true, List.of("fieldjournal")))
                    .isTrue();
            var dispatcher = lifecycle.fire().getDispatcher();
            var player = server.addPlayer("JournalPlayer");
            player.setOp(true);

            for (int reconnect = 0; reconnect < 3; reconnect++) {
                assertThat(player.disconnect()).isTrue();
                assertThat(player.reconnect()).isTrue();
                assertThat(player.isOnline()).isTrue();
                var source = CommandTestSupport.source(player);

                assertThat(CommandTestSupport.clientSuggestions(dispatcher, "fieldjournal record r", source))
                        .containsExactly("river");
                assertThat(requests).hasSize(reconnect + 1);
                assertThat(requests.getLast().getSender()).isSameAs(player);
                assertThat(requests.getLast().getPartialArg()).isEqualTo("r");
            }

            assertThat(CommandTestSupport.clientSuggestions(dispatcher, "fieldjournal record ",
                    CommandTestSupport.source(player))).containsExactlyInAnyOrderElementsOf(SITES);
        } finally {
            completions.unregister(PROVIDER);
            MockBukkitHelper.safeUnmock();
        }
    }

    @CmdExecutor(alias = "fieldjournal", requireOp = true)
    static class FieldJournal extends BaseCommandExecutor {
        @CmdMapping(format = "record <site>")
        public void record(@CmdSender Player player, @CmdParam(value = "site", suggest = PROVIDER) String site) {
            player.sendMessage(site);
        }

        @Override
        protected void handleHelp(CommandSender sender) {
            sender.sendMessage("/fieldjournal record <site>");
        }
    }
}
