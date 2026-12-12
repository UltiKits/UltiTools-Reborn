package com.ultikits.ultitools.command.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import java.util.logging.Logger;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.junit.jupiter.api.Test;

class HandWrittenCommandsTest {
    @Test void narrowingWaitsForRegistration() throws Exception {
        reconnect(10, 2);
    }

    @Test void wideningWaitsForRegistration() throws Exception {
        reconnect(2, 10);
    }

    private static void reconnect(int before, int after) throws Exception {
        var bindings = new CommandBindings(Logger.getAnonymousLogger(), () -> {});
        var owner = new Object();
        var source = mock(CommandSourceStack.class);
        bindings.bind(owner, "test", owner, command(IntegerArgumentType.integer(1, before), 1));
        var original = new RecordingCommands();
        bindings.onCommands(original);
        assertThat(original.getDispatcher().execute("demo 1", source)).isEqualTo(1);
        bindings.unbind(owner);
        bindings.bind(owner, "test", owner, command(IntegerArgumentType.integer(1, after), 2));
        assertThatThrownBy(() -> original.getDispatcher().execute("demo 1", source))
                .isInstanceOf(CommandSyntaxException.class);
        assertThatThrownBy(() -> original.getDispatcher().execute("demo 8", source))
                .isInstanceOf(CommandSyntaxException.class);

        var fresh = new RecordingCommands();
        bindings.onCommands(fresh);
        assertThat(fresh.getDispatcher().execute("demo 1", source)).isEqualTo(2);
        if (after == 10) {
            assertThat(fresh.getDispatcher().execute("demo 8", source)).isEqualTo(2);
        } else {
            assertThatThrownBy(() -> fresh.getDispatcher().execute("demo 8", source))
                    .isInstanceOf(CommandSyntaxException.class);
        }
    }

    @Test void signaturesCompareRetainedParsersIndependentlyOfHandlers() {
        assertThat(signature(IntegerArgumentType.integer(1, 2))).isEqualTo(
                command(IntegerArgumentType.integer(1, 2), 2).signature());
        assertThat(signature(LongArgumentType.longArg())).isNotEqualTo(signature(LongArgumentType.longArg(0)));
        assertThat(signature(FloatArgumentType.floatArg())).isNotEqualTo(signature(FloatArgumentType.floatArg(0)));
        assertThat(signature(DoubleArgumentType.doubleArg())).isNotEqualTo(signature(DoubleArgumentType.doubleArg(0)));
        assertThat(signature(StringArgumentType.word())).isNotEqualTo(signature(StringArgumentType.string()))
                .isNotEqualTo(signature(StringArgumentType.greedyString()));
        assertThat(signature(BoolArgumentType.bool())).isEqualTo(signature(BoolArgumentType.bool()));
    }

    @Test void unknownParsersWaitForRegistrationEvenWhenReused() {
        ArgumentType<Integer> custom = reader -> reader.readInt();
        assertThat(signature(custom)).isNotEqualTo(signature(custom));
    }

    @Test void signaturesIncludeCallbackSlotsRetainedByTheProxy() {
        assertThat(callbackShape(false, false)).isNotEqualTo(callbackShape(true, false))
                .isNotEqualTo(callbackShape(false, true));
    }

    private static String callbackShape(boolean suggestions, boolean modifier) {
        return HandWrittenCommands.compile(() -> {
            var target = RequiredArgumentBuilder.<CommandSourceStack, String>argument("value", StringArgumentType.word());
            if (suggestions) target.suggests((context, builder) -> builder.buildFuture());
            var node = target.build();
            var alias = LiteralArgumentBuilder.<CommandSourceStack>literal("alias");
            if (modifier) alias.redirect(node, context -> context.getSource());
            else alias.redirect(node);
            return LiteralArgumentBuilder.<CommandSourceStack>literal("demo").then(node).then(alias).build();
        }).signature();
    }

    private static String signature(ArgumentType<?> type) {
        return command(type, 1).signature();
    }

    private static <T> CompiledCommand command(ArgumentType<T> type, int result) {
        return HandWrittenCommands.compile(() -> LiteralArgumentBuilder.<CommandSourceStack>literal("demo")
                .then(RequiredArgumentBuilder.<CommandSourceStack, T>argument("value", type)
                        .executes(context -> result)).build());
    }
}
