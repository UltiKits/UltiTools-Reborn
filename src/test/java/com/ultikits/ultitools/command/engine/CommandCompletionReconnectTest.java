package com.ultikits.ultitools.command.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

import com.ultikits.testfixtures.completionrejoin.FieldJournal;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.commands.tabcomplete.TabCompletionContext;
import com.ultikits.ultitools.commands.tabcomplete.TabCompletionManager;
import com.ultikits.ultitools.utils.MockBukkitHelper;

class CommandCompletionReconnectTest {

    @Test
    void registeredPrefixProviderReceivesEachMockBukkitRequest() {
        MockBukkitHelper.ensureCleanState();
        var server = MockBukkit.mock();
        var completions = TabCompletionManager.getInstance();
        List<TabCompletionContext> requests = new ArrayList<>();
        try (var ulti = mockStatic(UltiTools.class)) {
            var framework = mock(UltiTools.class);
            ulti.when(UltiTools::getInstance).thenReturn(framework);
            var lifecycle = CommandTestSupport.lifecycle(framework);
            var engine = new CommandEngine(new StringNativeArgumentTypes(), Logger.getAnonymousLogger());
            completions.register(FieldJournal.PROVIDER, context -> {
                requests.add(context);
                return FieldJournal.sitesForPrefix(context.getPartialArg());
            });
            var fixture = new FieldJournal();
            assertThat(engine.register(fixture, "CompletionFixture", fixture, "", FieldJournal.PERMISSION,
                    false, List.of("fieldjournal")))
                    .isTrue();
            var dispatcher = lifecycle.fire().getDispatcher();
            var player = server.addPlayer("JournalPlayer");
            player.setOp(true);

            for (int reconnect = 0; reconnect < 3; reconnect++) {
                assertThat(player.disconnect()).isTrue();
                assertThat(player.reconnect()).isTrue();
                assertThat(player.isOnline()).isTrue();
                assertThat(player.hasPermission(FieldJournal.PERMISSION)).isTrue();
                var source = CommandTestSupport.source(player);

                assertThat(CommandTestSupport.clientSuggestions(dispatcher, "fieldjournal record r", source))
                        .containsExactly("river");
                assertThat(requests).hasSize(reconnect + 1);
                assertThat(requests.getLast().getSender()).isSameAs(player);
                assertThat(requests.getLast().getPartialArg()).isEqualTo("r");
            }

            assertThat(CommandTestSupport.clientSuggestions(dispatcher, "fieldjournal record ",
                    CommandTestSupport.source(player))).containsExactlyInAnyOrderElementsOf(FieldJournal.SITES);
        } finally {
            completions.unregister(FieldJournal.PROVIDER);
            MockBukkitHelper.safeUnmock();
        }
    }
}
