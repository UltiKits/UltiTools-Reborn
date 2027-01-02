package com.ultikits.ultitools.command.engine;

import java.util.Arrays;
import java.util.function.Predicate;
import java.util.logging.Logger;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.tree.CommandNode;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.abstracts.command.CommandTestExtension;
import com.ultikits.ultitools.abstracts.command.validation.ValidatorChain;
import com.ultikits.ultitools.abstracts.command.validation.validators.PermissionValidator;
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
import org.mockito.MockedStatic;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEFAULTS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

@ExtendWith(CommandTestExtension.class)
class CommandConfirmationTest {
    private record Marked(boolean restricted, Predicate<CommandSourceStack> access)
            implements Predicate<CommandSourceStack> {
        @Override public boolean test(CommandSourceStack source) { return access.test(source); }
    }

    /** Older servers lack {@code unrestricted}. Their client asks for no command that is not restricted. */
    private static final boolean MARKS_ORDINARY = Arrays.stream(Commands.class.getMethods())
            .anyMatch(method -> method.getName().equals("unrestricted"));

    private static MockedStatic<Commands> paper() {
        return mockStatic(Commands.class, call -> switch (call.getMethod().getName()) {
            case "unrestricted" -> new Marked(false, call.getArgument(0));
            case "restricted" -> new Marked(true, call.getArgument(0));
            default -> RETURNS_DEFAULTS.answer(call);
        });
    }

    private static boolean asks(CommandNode<?> node) {
        if (MARKS_ORDINARY) assertThat(node.getRequirement()).isInstanceOf(Marked.class);
        return node.getRequirement() instanceof Marked marked && marked.restricted();
    }

    @Test void rebuiltTreeSeparatesConfirmationFromAccess() {
        try (var paper = paper()) {
            var root = CommandTestSupport.dispatcher(new Example(), "example").getRoot().getChild("example");
            assertThat(asks(root)).isFalse();
            assertThat(asks(root.getChild("view"))).isFalse();
            assertThat(asks(root.getChild("help"))).isFalse();
            var shared = root.getChild("shared");
            assertThat(shared.getRequirement()).isNotInstanceOf(Marked.class);
            assertThat(asks(shared.getChild("admin"))).isTrue();
            assertThat(asks(shared.getChild("open"))).isFalse();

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
        try (var paper = paper()) {
            var root = CommandTestSupport.dispatcher(new CommandVisibilityTest.Root(), "root").getRoot().getChild("root");
            assertThat(asks(root)).isTrue();
            var example = CommandTestSupport.dispatcher(new Example(), "example").getRoot().getChild("example");
            var edit = example.getChild("edit");
            assertThat(asks(edit)).isTrue();
            assertThat(asks(edit.getChild("text"))).isTrue();
        }
    }

    @Test void restrictedParseCannotReachAnOperatorMappingThroughAnotherArgument() {
        try (var paper = paper()) {
            var dispatcher = CommandTestSupport.dispatcher(new Alternatives(), "example");
            var player = mock(Player.class);
            when(player.isOp()).thenReturn(true);
            var source = CommandDispatchTest.source(player);
            var client = new CommandDispatcher<CommandSourceStack>();
            client.getRoot().addChild(clientNode(dispatcher.getRoot().getChild("example")));
            for (String input : new String[]{"example 5", "example Edit", "example sub Edit", "example Sub edit"}) {
                assertThat(dispatcher.parse(input, source).getReader().canRead()).as(input).isFalse();
                assertThat(client.parse(input, source).getReader().canRead()).as(input).isTrue();
            }
            assertThat(client.parse("example view", source).getReader().canRead()).isFalse();
        }
    }

    // The client parses the same input again with restricted nodes disabled.
    private static CommandNode<CommandSourceStack> clientNode(CommandNode<CommandSourceStack> node) {
        var copy = node.createBuilder().requires(source ->
                !(node.getRequirement() instanceof Marked marker && marker.restricted()) && node.canUse(source)).build();
        node.getChildren().forEach(child -> copy.addChild(clientNode(child)));
        return copy;
    }

    @CmdExecutor(alias = "example")
    @CmdTarget(CmdTarget.CmdTargetType.PLAYER)
    static class Alternatives extends BaseCommandExecutor {
        @CmdMapping(format = "<count>", requireOp = true)
        public void count(@CmdParam("count") int count) { /* Only the numeric parse matters. */ }
        @CmdMapping(format = "edit", requireOp = true) public void edit() { /* Only literal matching matters. */ }
        @CmdMapping(format = "sub edit", requireOp = true) public void subEdit() { /* Only nested literal matching matters. */ }
        @CmdMapping(format = "sub <word>") public void word(@CmdParam("word") String word) { /* Only the competing argument parse matters. */ }
        @CmdMapping(format = "view") public void view() { /* Only the ordinary parse matters. */ }
        @Override protected void handleHelp(CommandSender sender) { /* Parsing never invokes help. */ }
    }

    @Test void explicitValidatorOperatorRequirementAffectsConfirmationAndRebinding() {
        try (var paper = paper()) {
            var executor = new Managed(true);
            var root = CommandTestSupport.dispatcher(executor, "example").getRoot().getChild("example");
            assertThat(asks(root)).isTrue();
            assertThat(asks(root.getChild("manage"))).isTrue();
            // Validator checks still run at dispatch, independently of tree visibility.
            assertThat(root.canUse(CommandDispatchTest.source(mock(Player.class)))).isTrue();
            var compiler = new CommandTreeCompiler(new StringNativeArgumentTypes());
            var privileged = compiler.compile(executor, "", (ctx, method, args) -> 1, ctx -> 1);
            var ordinary = compiler.compile(new Managed(false), "", (ctx, method, args) -> 1, ctx -> 1);
            assertThat(privileged.signature()).isNotEqualTo(ordinary.signature());
        }
    }

    @CmdExecutor(alias = "example")
    @CmdTarget(CmdTarget.CmdTargetType.PLAYER)
    static class Managed extends BaseCommandExecutor {
        Managed(boolean operator) {
            super(new ValidatorChain().addValidator(new PermissionValidator("", operator)));
        }
        @CmdMapping(format = "manage") public void manage() { /* The test inspects registration metadata only. */ }
        @Override protected void handleHelp(CommandSender sender) { /* Registration never invokes help. */ }
    }

    @CmdExecutor(alias = "example", permission = "example.use")
    @CmdTarget(CmdTarget.CmdTargetType.PLAYER)
    static class Example extends BaseCommandExecutor {
        @CmdMapping(format = "view") public void view() { /* Only player access is checked. */ }
        @CmdMapping(format = "shared open") public void open() { /* Only the ordinary branch is inspected. */ }
        @CmdMapping(format = "shared admin", requireOp = true) public void admin() { /* Only the operator requirement is checked. */ }
        @CmdMapping(format = "edit <text...>", requireOp = true)
        public void edit(@CmdParam("text") String text) { /* Only the greedy argument tree is inspected. */ }
        @Override protected void handleHelp(CommandSender sender) { /* Only the help node is inspected. */ }
    }
}
