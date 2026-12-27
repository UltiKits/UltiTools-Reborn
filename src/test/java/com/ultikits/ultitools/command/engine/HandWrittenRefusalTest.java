package com.ultikits.ultitools.command.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.abstracts.command.CommandTestExtension;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.exceptions.Refusal;
import com.ultikits.ultitools.text.Text;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/** A {@link Refusal} from a command tree the author builds by hand, and from generated help. */
@ExtendWith(CommandTestExtension.class)
class HandWrittenRefusalTest {
    private static final Text NO = Text.plain("The arena is full");

    private final CommandSender sender = mock(CommandSender.class);
    private final CommandSourceStack source = CommandTestSupport.source(sender);

    @Test
    void theSenderReadsTheSentenceAndTheResultIsZero() throws Exception {
        var direct = dispatcher(context -> { throw Refusal.of(NO); });
        var joined = dispatcher(context -> CompletableFuture.<Integer>failedFuture(Refusal.of(NO)).join());

        assertThat(direct.execute("arena join", source)).isZero();
        assertThat(joined.execute("arena join", source)).isZero();

        verify(CommandRuntime.messages(), org.mockito.Mockito.times(2)).send(sender, NO);
    }

    @Test
    void otherFailuresStillReachTheServer() {
        var failure = new IllegalStateException("broken");
        assertThatThrownBy(() -> dispatcher(context -> { throw failure; }).execute("arena join", source))
                .isSameAs(failure);
        assertThatThrownBy(() -> dispatcher(context -> { throw ProxyTreeFactory.unknown(); })
                .execute("arena join", source)).isInstanceOf(CommandSyntaxException.class);

        verify(CommandRuntime.messages(), never()).send(any(), any(Text.class));
    }

    @Test
    void aHelpPageMayRefuse() {
        var executor = new BaseCommandExecutor() {
            @CmdMapping(format = "join") public void join() { /* Not called. */ }

            @Override protected void handleHelp(CommandSender recipient) { throw Refusal.of(NO); }
        };

        CommandTestSupport.dispatch(executor, sender, null, "arena", new String[]{"help"});

        verify(CommandRuntime.messages()).send(sender, NO);
    }

    private static CommandDispatcher<CommandSourceStack> dispatcher(Command<CommandSourceStack> join) {
        var bindings = new CommandBindings(Logger.getAnonymousLogger(), () -> { /* No clients. */ });
        var owner = new Object();
        bindings.bind(owner, "test", owner, HandWrittenCommands.compile(() ->
                LiteralArgumentBuilder.<CommandSourceStack>literal("arena")
                        .then(LiteralArgumentBuilder.<CommandSourceStack>literal("join").executes(join)).build()));
        var commands = new RecordingCommands();
        bindings.onCommands(commands);
        return commands.getDispatcher();
    }
}
