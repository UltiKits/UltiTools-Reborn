package com.ultikits.ultitools.command.engine;

import static com.ultikits.ultitools.exceptions.DiagnosticAssertions.assertSingleLineDiagnostic;
import static com.ultikits.ultitools.exceptions.ErrorCode.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.junit.jupiter.api.Test;

class CommandBindingsTest {
    @Test void eventRegistersAllRootsAndUnbindHidesAndRefusesTheExistingProxy() throws Exception {
        CommandBindings bindings = new CommandBindings(Logger.getAnonymousLogger(), () -> {});
        Object owner = new Object();
        bindings.bind(owner, "module", owner, command("probe", "same", 7));
        bindings.bind(owner, "module", owner, command("other", "same", 9));
        RecordingCommands commands = new RecordingCommands();
        bindings.onCommands(commands);
        CommandSourceStack source = mock(CommandSourceStack.class);
        assertThat(commands.registrations).isEqualTo(2);
        assertThat(commands.getDispatcher().execute("probe ping", source)).isEqualTo(7);
        bindings.unbind(owner);
        assertThat(commands.getDispatcher().getRoot().getChild("probe").canUse(source)).isFalse();
        assertThatThrownBy(() -> commands.getDispatcher().execute("probe ping", source))
                .isInstanceOf(CommandSyntaxException.class);
    }

    @Test void sameSignatureRebindsToNewInstanceWithoutASecondEvent() throws Exception {
        var bindings = new CommandBindings(Logger.getAnonymousLogger(), () -> {});
        Object owner = new Object();
        bindings.bind(owner, "module", new Object(), command("probe", "same", 1));
        RecordingCommands commands = new RecordingCommands();
        bindings.onCommands(commands);
        bindings.unbind(owner);
        bindings.bind(owner, "module", new Object(), command("probe", "same", 2));
        assertThat(commands.registrations).isEqualTo(1);
        assertThat(commands.getDispatcher().execute("probe ping", mock(CommandSourceStack.class))).isEqualTo(2);
    }

    @Test void changedSignatureWaitsForTheNextEventAndWarnsExactlyOnce() throws Exception {
        Logger logger = Logger.getAnonymousLogger();
        List<String> warnings = capture(logger);
        var bindings = new CommandBindings(logger, () -> {});
        Object owner = new Object();
        bindings.bind(owner, "module", owner, command("probe", "one", 1));
        bindings.onCommands(new RecordingCommands());
        bindings.unbind(owner);
        bindings.bind(owner, "module", owner, command("probe", "two", 2));
        assertThat(warnings).singleElement().satisfies(message -> assertSingleLineDiagnostic(message, COMMAND_REGISTRATION_DEFERRED,
                "/probe", "module", Object.class.getName(), "after start-up", "next Paper command lifecycle"));
        RecordingCommands reload = new RecordingCommands();
        bindings.onCommands(reload);
        assertThat(reload.getDispatcher().execute("probe ping", mock(CommandSourceStack.class))).isEqualTo(2);
    }

    @Test void aDifferentOwnerCannotTakeTheRootOrReleaseItsBinding() throws Exception {
        Logger logger = Logger.getAnonymousLogger();
        var messages = capture(logger);
        var bindings = new CommandBindings(logger, () -> {});
        Object owner = new Object();
        Object intruder = new Object();
        assertThat(bindings.bind(owner, "first", owner, command("probe", "same", 1))).isTrue();
        assertThat(bindings.bind(intruder, "second", intruder, command("probe", "same", 2))).isFalse();
        bindings.unbind(intruder);
        RecordingCommands commands = new RecordingCommands();
        bindings.onCommands(commands);
        assertThat(commands.getDispatcher().execute("probe ping", mock(CommandSourceStack.class))).isEqualTo(1);
        assertThat(messages).singleElement().satisfies(message -> assertSingleLineDiagnostic(message, COMMAND_LABEL_ALREADY_OWNED,
                "/probe", "first", "second", Object.class.getName(), "rejected"));
    }

    @Test void aRootThatAnotherOwnerUsesAsRootOrAliasIsRefused() {
        for (String spelling : List.of("probe", "alias")) {
            Logger logger = Logger.getAnonymousLogger();
            List<String> messages = capture(logger);
            var bindings = new CommandBindings(logger, () -> { /* No client synchronization. */ });
            Object owner = new Object();
            Object intruder = new Object();
            assertThat(bindings.bind(owner, "first", owner, command("probe", List.of("alias"), 1))).isTrue();
            assertThat(bindings.bind(intruder, "second", intruder, command(spelling, "same", 2))).isFalse();
            assertThat(bindings.ownerByLabel(spelling)).isSameAs(owner);
            assertThat(messages).singleElement().satisfies(message -> assertSingleLineDiagnostic(message,
                    COMMAND_LABEL_ALREADY_OWNED, "/" + spelling, "first", "second", "rejected"));
        }
    }

    @Test void aTakenAliasIsDroppedAndTheRestOfTheCommandWorks() throws Exception {
        for (String spelling : List.of("probe", "alias")) {
            Logger logger = Logger.getAnonymousLogger();
            List<String> messages = capture(logger);
            var bindings = new CommandBindings(logger, () -> { /* No client synchronization. */ });
            Object owner = new Object();
            Object other = new Object();
            bindings.bind(owner, "first", owner, command("probe", List.of("alias"), 1));
            assertThat(bindings.bind(other, "second", other, command("other", List.of(spelling, "free"), 3))).isTrue();
            assertThat(messages).singleElement().satisfies(message -> assertSingleLineDiagnostic(message,
                    COMMAND_LABEL_ALREADY_OWNED, "/" + spelling, "/other", "first", "second", "alias was dropped"));
            assertThat(bindings.ownerByLabel(spelling)).isSameAs(owner);
            assertThat(bindings.ownerByLabel("free")).isSameAs(other);
            RecordingCommands commands = new RecordingCommands();
            bindings.onCommands(commands);
            var source = mock(CommandSourceStack.class);
            assertThat(commands.getDispatcher().execute(spelling + " ping", source)).isEqualTo(1);
            assertThat(commands.getDispatcher().execute("other ping", source)).isEqualTo(3);
            assertThat(commands.getDispatcher().execute("free ping", source)).isEqualTo(3);
        }
    }

    @Test void aSecondCommandOfTheSameOwnerCannotReplaceTheFirst() throws Exception {
        Logger logger = Logger.getAnonymousLogger();
        var messages = capture(logger);
        var bindings = new CommandBindings(logger, () -> { /* No client synchronization. */ });
        Object owner = new Object();
        var first = new StringBuilder();
        var second = new ArrayList<String>();
        assertThat(bindings.bind(owner, "module", first, command("probe", "one", 1))).isTrue();
        assertThat(bindings.bind(owner, "module", second, command("probe", "two", 2))).isFalse();
        assertThat(messages).singleElement().satisfies(message -> assertSingleLineDiagnostic(message,
                COMMAND_LABEL_ALREADY_OWNED, "/probe", StringBuilder.class.getName(), ArrayList.class.getName(), "rejected"));
        // Registering the same instance again is a rescan, not a conflict.
        assertThat(bindings.bind(owner, "module", first, command("probe", "one", 1))).isTrue();
        assertThat(messages).hasSize(1);
        RecordingCommands commands = new RecordingCommands();
        bindings.onCommands(commands);
        assertThat(commands.getDispatcher().execute("probe ping", mock(CommandSourceStack.class))).isEqualTo(1);
    }

    @Test void aRootOfTheSameOwnerTakesASiblingsAliasInEitherOrder() {
        for (boolean rootFirst : List.of(true, false)) {
            Logger logger = Logger.getAnonymousLogger();
            var messages = capture(logger);
            var bindings = new CommandBindings(logger, () -> { /* No client synchronization. */ });
            Object owner = new Object();
            CompiledCommand root = command("short", "same", 1);
            CompiledCommand aliased = command("probe", List.of("short"), 2);
            assertThat(bindings.bind(owner, "module", new Object(), rootFirst ? root : aliased)).isTrue();
            assertThat(bindings.bind(owner, "module", new Object(), rootFirst ? aliased : root)).isTrue();
            assertThat(messages).singleElement().satisfies(message -> assertSingleLineDiagnostic(message,
                    COMMAND_LABEL_ALREADY_OWNED, "Alias /short of /probe", "alias was dropped"));
        }
    }

    @Test void aSiblingThatLostItsAliasToARootIsNoLongerNamedAsItsHolder() {
        Logger logger = Logger.getAnonymousLogger();
        var messages = capture(logger);
        var bindings = new CommandBindings(logger, () -> { /* No client synchronization. */ });
        Object owner = new Object();
        Object other = new Object();
        var loser = new StringBuilder();
        var holder = new ArrayList<String>();
        bindings.bind(owner, "module", loser, command("probe", List.of("clear"), 1));
        bindings.bind(owner, "module", holder, command("clear", "same", 2));
        messages.clear();
        assertThat(bindings.bind(other, "other", other, command("third", List.of("clear"), 3))).isTrue();
        assertThat(bindings.bind(other, "other", other, command("clear", "same", 4))).isFalse();
        assertThat(messages).hasSize(2).allSatisfy(message ->
                assertThat(message).contains(ArrayList.class.getName()).doesNotContain(StringBuilder.class.getName()));
        messages.clear();
        RecordingCommands commands = new RecordingCommands();
        commands.getDispatcher().register(LiteralArgumentBuilder.literal("minecraft:clear"));
        bindings.onCommands(commands);
        assertThat(messages).singleElement().satisfies(message ->
                assertThat(message).contains("/minecraft:clear", ArrayList.class.getName()));
    }

    @Test void aDroppedAliasDoesNotChangeTheSignatureThatAReloadedOwnerReuses() throws Exception {
        var bindings = new CommandBindings(Logger.getAnonymousLogger(), () -> { /* No client synchronization. */ });
        Object owner = new Object();
        Object other = new Object();
        bindings.bind(owner, "first", owner, command("probe", List.of("alias"), 1));
        bindings.bind(other, "second", other, command("other", List.of("alias"), 2));
        RecordingCommands commands = new RecordingCommands();
        bindings.onCommands(commands);
        bindings.unbind(owner);
        bindings.unbind(other);
        bindings.bind(other, "second", other, command("other", List.of("alias"), 4));
        assertThat(commands.getDispatcher().execute("other ping", mock(CommandSourceStack.class))).isEqualTo(4);
    }

    @Test void replacingAVanillaCommandIsLoggedOncePerLabel() {
        Logger logger = Logger.getAnonymousLogger();
        var messages = capture(logger);
        var bindings = new CommandBindings(logger, () -> { /* No client synchronization. */ });
        Object owner = new Object();
        bindings.bind(owner, "module", owner, command("clear", List.of("wipe", "msg"), 1));
        RecordingCommands commands = new RecordingCommands("ultitools");
        for (String vanilla : List.of("minecraft:clear", "minecraft:msg", "minecraft:give")) {
            commands.getDispatcher().register(LiteralArgumentBuilder.literal(vanilla));
        }
        bindings.onCommands(commands);
        assertThat(messages).hasSize(2)
                .anySatisfy(message -> assertThat(message).contains("/clear", "module", Object.class.getName(), "/minecraft:clear"))
                .anySatisfy(message -> assertThat(message).contains("/msg", "module", Object.class.getName(), "/minecraft:msg"));
    }

    @Test void aLabelThatPaperDidNotRegisterHidesNoVanillaCommand() {
        Logger logger = Logger.getAnonymousLogger();
        var messages = capture(logger);
        var bindings = new CommandBindings(logger, () -> { /* No client synchronization. */ });
        Object owner = new Object();
        bindings.bind(owner, "module", owner, command("clear", "same", 1));
        var vanilla = new RecordingCommands();
        vanilla.getDispatcher().register(LiteralArgumentBuilder.literal("minecraft:clear"));
        var registrar = mock(io.papermc.paper.command.brigadier.Commands.class);
        org.mockito.Mockito.when(registrar.getDispatcher()).thenReturn(vanilla.getDispatcher());
        org.mockito.Mockito.when(registrar.register(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyCollection()))
                .thenReturn(java.util.Set.of());
        bindings.onCommands(registrar);
        assertThat(messages).singleElement().satisfies(message ->
                assertSingleLineDiagnostic(message, COMMAND_LABEL_OCCUPIED_IN_PAPER, "/clear"));
    }

    @Test void freshRootsAfterStartWaitForAnEventAndCloseReleasesAllOwners() {
        Logger logger = Logger.getAnonymousLogger();
        var messages = capture(logger);
        var bindings = new CommandBindings(logger, () -> {});
        bindings.onCommands(new RecordingCommands());
        Object owner = new Object();
        bindings.bind(owner, "late", owner, command("probe", "same", 1));
        assertThat(messages).hasSize(1);
        assertThat(bindings.find("probe")).isNull();
        RecordingCommands reload = new RecordingCommands();
        bindings.onCommands(reload);
        assertThat(bindings.find("probe")).isNotNull();
        bindings.clear();
        assertThat(reload.getDispatcher().getRoot().getChild("probe").canUse(mock(CommandSourceStack.class))).isFalse();
    }

    @Test void paperRefusalWarnsForOnlyTheUnregisteredLabel() {
        var logger = Logger.getAnonymousLogger();
        var messages = capture(logger);
        var bindings = new CommandBindings(logger, () -> {});
        Object owner = new Object();
        var command = command("probe", "same", 1);
        bindings.bind(owner, "fixture", owner, new CompiledCommand("probe", List.of("occupied"),
                command.description(), command.tree(), command.signature()));
        var registrar = mock(io.papermc.paper.command.brigadier.Commands.class);
        org.mockito.Mockito.when(registrar.register(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.eq("test"), org.mockito.ArgumentMatchers.eq(List.of("occupied"))))
                .thenReturn(java.util.Set.of("probe"));

        bindings.onCommands(registrar);

        assertThat(messages).singleElement().satisfies(message -> assertSingleLineDiagnostic(message,
                COMMAND_LABEL_OCCUPIED_IN_PAPER, "/occupied", "fixture", Object.class.getName(), "not registered by Paper"));
        assertThat(bindings.find("probe")).isNotNull();
    }

    static CompiledCommand command(String name, String signature, int result) {
        return new CompiledCommand(name, List.of(), "test", LiteralArgumentBuilder.<CommandSourceStack>literal(name)
                .then(LiteralArgumentBuilder.<CommandSourceStack>literal("ping").executes(context -> result)).build(), signature);
    }
    private static CompiledCommand command(String name, List<String> aliases, int result) {
        CompiledCommand plain = command(name, "same", result);
        return new CompiledCommand(name, aliases, plain.description(), plain.tree(), plain.signature());
    }
    private static List<String> capture(Logger logger) {
        List<String> result = new ArrayList<>();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override public void publish(LogRecord record) { result.add(record.getMessage()); }
            @Override public void flush() { /* No buffered output. */ }
            @Override public void close() { /* In-memory handler. */ }
        });
        return result;
    }
}
