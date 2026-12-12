package com.ultikits.ultitools.command.engine;

import java.util.function.Predicate;
import java.util.logging.Logger;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.abstracts.command.CommandTestExtension;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.annotations.command.CmdTarget;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

@ExtendWith(CommandTestExtension.class)
class CommandConfirmationTest {
    private record Marked(boolean restricted, Predicate<CommandSourceStack> access)
            implements Predicate<CommandSourceStack> {
        @Override public boolean test(CommandSourceStack source) { return access.test(source); }
    }

    @Test void rebuiltTreeSeparatesConfirmationFromAccess() {
        try (var paper = mockStatic(Commands.class)) {
            paper.when(() -> Commands.unrestricted(any())).thenAnswer(call -> new Marked(false, call.getArgument(0)));
            paper.when(() -> Commands.restricted(any())).thenAnswer(call -> new Marked(true, call.getArgument(0)));
            var root = CommandTestSupport.dispatcher(new Example(), "example").getRoot().getChild("example");
            assertThat(root.getRequirement()).isInstanceOf(Marked.class);
            assertThat(((Marked) root.getRequirement()).restricted()).isFalse();
            assertThat(((Marked) root.getChild("view").getRequirement()).restricted()).isFalse();
            assertThat(((Marked) root.getChild("help").getRequirement()).restricted()).isFalse();
            var shared = root.getChild("shared");
            assertThat(shared.getRequirement()).isNotInstanceOf(Marked.class);
            assertThat(((Marked) shared.getChild("admin").getRequirement()).restricted()).isTrue();
            assertThat(((Marked) shared.getChild("open").getRequirement()).restricted()).isFalse();

            var player = mock(Player.class);
            var source = CommandDispatchTest.source(player);
            assertThat(root.canUse(source)).isFalse();
            when(player.hasPermission("example.use")).thenReturn(true);
            assertThat(root.canUse(source)).isTrue();
            assertThat(root.getChild("view").canUse(source)).isTrue();
            assertThat(shared.getChild("admin").canUse(source)).isFalse();
            when(player.isOp()).thenReturn(true);
            assertThat(root.getChild("view").canUse(source)).isTrue();
            assertThat(shared.getChild("admin").canUse(source)).isTrue();
            var console = mock(CommandSender.class);
            when(console.hasPermission("example.use")).thenReturn(true);
            assertThat(root.canUse(CommandDispatchTest.source(console))).isFalse();

            var handwritten = LiteralArgumentBuilder.<CommandSourceStack>literal("other").build();
            var bindings = new CommandBindings(Logger.getAnonymousLogger(), () -> {});
            var proxy = new ProxyTreeFactory(bindings).create("other", handwritten);
            assertThat(proxy.getRequirement()).isNotInstanceOf(Marked.class);
        }
    }

    @Test void operatorRequirementsCoverRootsAndEmptyGreedyArguments() {
        try (var paper = mockStatic(Commands.class)) {
            paper.when(() -> Commands.unrestricted(any())).thenAnswer(call -> new Marked(false, call.getArgument(0)));
            paper.when(() -> Commands.restricted(any())).thenAnswer(call -> new Marked(true, call.getArgument(0)));
            var root = CommandTestSupport.dispatcher(new CommandVisibilityTest.Root(), "root").getRoot().getChild("root");
            assertThat(((Marked) root.getRequirement()).restricted()).isTrue();
            var example = CommandTestSupport.dispatcher(new Example(), "example").getRoot().getChild("example");
            var edit = example.getChild("edit");
            assertThat(((Marked) edit.getRequirement()).restricted()).isTrue();
            assertThat(((Marked) edit.getChild("text").getRequirement()).restricted()).isTrue();
        }
    }

    @CmdExecutor(alias = "example", permission = "example.use")
    @CmdTarget(CmdTarget.CmdTargetType.PLAYER)
    static class Example extends BaseCommandExecutor {
        @CmdMapping(format = "view") public void view() {}
        @CmdMapping(format = "shared open") public void open() {}
        @CmdMapping(format = "shared admin", requireOp = true) public void admin() {}
        @CmdMapping(format = "edit <text...>", requireOp = true)
        public void edit(@CmdParam("text") String text) {}
        @Override protected void handleHelp(CommandSender sender) {}
    }
}
