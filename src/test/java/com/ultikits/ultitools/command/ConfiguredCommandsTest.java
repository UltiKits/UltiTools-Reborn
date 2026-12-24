package com.ultikits.ultitools.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.command.ConfiguredCommands.NotRun;
import com.ultikits.ultitools.command.ConfiguredCommands.Reason;
import com.ultikits.ultitools.command.ConfiguredCommands.Report;
import com.ultikits.ultitools.scheduling.ManualScheduler;
import com.ultikits.ultitools.scheduling.Scheduler;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandException;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;

class ConfiguredCommandsTest {
    private final ManualScheduler.Engine clock = new ManualScheduler.Engine();
    private final Scheduler scheduler = clock.scheduler("Rewards");
    private final ConsoleCommandSender console = mock(ConsoleCommandSender.class);
    private final List<String> dispatched = new ArrayList<>();
    private final List<CommandSender> senders = new ArrayList<>();
    private MockedStatic<Bukkit> bukkit;

    @BeforeEach
    void setUp() {
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getConsoleSender).thenReturn(console);
        bukkit.when(() -> Bukkit.dispatchCommand(any(), anyString())).thenAnswer(call -> {
            senders.add(call.getArgument(0));
            String line = call.getArgument(1);
            dispatched.add(line);
            if (line.startsWith("broken")) {
                throw new CommandException("Unhandled exception executing", new IllegalStateException("no storage"));
            }
            if (line.startsWith("unlinked")) {
                throw new NoClassDefFoundError("missing/Type");
            }
            if (line.startsWith("mute")) {
                throw new CommandException("Unhandled exception executing", new UnreadableException());
            }
            return !line.startsWith("unknown");
        });
    }

    @AfterEach
    void tearDown() {
        bukkit.close();
        clock.close();
    }

    private Report run(ConfiguredCommands commands) {
        CompletableFuture<Report> report = commands.runAsConsole(scheduler);
        clock.advanceTicks(1);
        return report.join();
    }

    @Test
    void runsOnTheNextTickInOrderAndReportsWhatDidNotRun() {
        List<String> configured = List.of("first", "unknown thing", "broken thing", "unlinked thing", "last");
        CompletableFuture<Report> pending = ConfiguredCommands.of(configured).runAsConsole(scheduler);
        assertThat(dispatched).isEmpty();
        assertThat(pending).isNotDone();

        clock.advanceTicks(1);

        assertThat(dispatched).containsExactlyElementsOf(configured);
        assertThat(senders).containsOnly(console);
        Report report = pending.join();
        assertThat(report.accepted()).containsExactly("first", "last");
        assertThat(report.notRun()).extracting(NotRun::command, NotRun::reason, NotRun::message).containsExactly(
                tuple("unknown thing", Reason.NOT_ACCEPTED,
                        "the command is unknown or its sender has no permission for it"),
                tuple("broken thing", Reason.FAILED,
                        "it failed with java.lang.IllegalStateException: no storage"),
                tuple("unlinked thing", Reason.FAILED,
                        "it failed with java.lang.NoClassDefFoundError: missing/Type"));
        assertThat(report.notRun()).extracting(NotRun::cause).satisfiesExactly(
                none -> assertThat(none).isNull(),
                thrown -> assertThat(thrown).isInstanceOf(CommandException.class),
                thrown -> assertThat(thrown).isInstanceOf(NoClassDefFoundError.class));
    }

    @Test
    void reportsAFailureWhoseTextCannotBeReadAndContinues() {
        Report report = run(ConfiguredCommands.of(List.of("mute", "last")));
        assertThat(report.accepted()).containsExactly("last");
        assertThat(report.notRun()).extracting(NotRun::reason, NotRun::message).containsExactly(
                tuple(Reason.FAILED, "it failed with " + UnreadableException.class.getName()));
    }

    @Test
    void acceptsOneLeadingSlashAndSkipsBlankEntries() {
        Report report = run(ConfiguredCommands.of(Arrays.asList("/say hi", " //wand ", "/ say  to\u00a0all", "", "  ", null, "/")));
        assertThat(dispatched).containsExactly("say hi", "/wand", "say to all");
        assertThat(report.accepted()).containsExactly("/say hi", " //wand ", "/ say  to\u00a0all");
        assertThat(report.notRun()).extracting(NotRun::command, NotRun::reason)
                .containsExactly(tuple("/", Reason.NOT_ACCEPTED));
    }

    @Test
    void insertsValuesOnceAndLeavesOtherBracesAlone() {
        Report report = run(ConfiguredCommands.of(List.of(
                        "tellraw {player} {\"text\":\"Hi {player}, {amount} coins\"}", "give {player} stone{a:1b} {x}"))
                .with("player", "Steve").with("amount", "3.5").with("x", "-12"));
        assertThat(dispatched).containsExactly(
                "tellraw Steve {\"text\":\"Hi Steve, 3.5 coins\"}", "give Steve stone{a:1b} -12");
        assertThat(report.notRun()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Steve", "a_b", ".Bedrock_Name", "\u5c0f\u660e", "42", "-5", "-0.5", "minecraft.stone",
        "069a79f4-44e9-4726-a5be-fca90e38aaf5"})
    void runsWithPlainValues(String value) {
        assertThat(run(ConfiguredCommands.of(List.of("give {player} diamond")).with("player", value)).notRun()).isEmpty();
        assertThat(dispatched).containsExactly("give " + value + " diamond");
    }

    @ParameterizedTest
    @ValueSource(strings = {"@a", "@e[type=player]", "Steve diamond 64", "Steve\u00a0x", "Steve\nop", "*", "-s", "--all",
        "~", "^", "", " ", "\"", "a:b", "{other}", "a,b", "<red>", "&c", "\u00a7c", "$1", "\\", "#all", "!x", "-5x", "a|b"})
    void refusesAnUnsafeValueAndRunsTheOtherCommands(String value) {
        Report report = run(ConfiguredCommands.of(List.of("give {player} diamond", "say someone won"))
                .with("player", value).with("other", "Alex"));
        assertThat(dispatched).containsExactly("say someone won");
        assertThat(report.notRun()).containsExactly(new NotRun("give {player} diamond", Reason.UNSAFE_PLACEHOLDER,
                "the value of {player} is empty or contains characters that are not allowed in a command", null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{player}", "/{player} now", "minecraft:{player} x", "  {player} x", "/ {player} now",
        "/\u00a0{player}", "\u00a0 {player} now", "/\u2003\u00a0{player} now"})
    void refusesAPlaceholderInTheCommandName(String command) {
        Report report = run(ConfiguredCommands.of(List.of(command)).with("player", "stop"));
        assertThat(dispatched).isEmpty();
        assertThat(report.notRun()).containsExactly(new NotRun(command, Reason.UNSAFE_PLACEHOLDER,
                "{player} must not be part of the command name", null));
    }

    @Test
    void refusesAPlaceholderWithoutAValue() {
        Report report = run(ConfiguredCommands.of(List.of("give {Player} diamond")).with("player", "Steve"));
        assertThat(dispatched).isEmpty();
        assertThat(report.notRun()).containsExactly(new NotRun("give {Player} diamond", Reason.UNKNOWN_PLACEHOLDER,
                "nothing provides a value for {Player}", null));
    }

    @Test
    void laterValuesDoNotChangeARunThatWasAlreadyRequested() {
        ConfiguredCommands commands = ConfiguredCommands.of(List.of("give {player} diamond")).with("player", "Steve");
        commands.runAsConsole(scheduler);
        commands.with("player", "Alex").runAsConsole(scheduler);
        clock.advanceTicks(1);
        assertThat(dispatched).containsExactly("give Steve diamond", "give Alex diamond");
    }

    @Test
    void runsAsThePlayerUntilThePlayerLeaves() {
        Player player = mock(Player.class);
        Player rejoined = mock(Player.class);
        UUID id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        // The same person is back under a new object, so the old one must not run anything.
        bukkit.when(() -> Bukkit.getPlayer(id)).thenReturn(player, rejoined);
        CompletableFuture<Report> report = ConfiguredCommands.of(List.of("spawn", "kit daily"))
                .runAsPlayer(scheduler, player);
        clock.advanceTicks(1);
        assertThat(dispatched).containsExactly("spawn");
        assertThat(senders).containsExactly(player);
        assertThat(report.join().accepted()).containsExactly("spawn");
        assertThat(report.join().notRun()).containsExactly(
                new NotRun("kit daily", Reason.PLAYER_LEFT, "the player has left the server", null));
    }

    @Test
    void unloadBeforeTheTickFailsTheReportAndLaterRunsAreRejected() {
        ConfiguredCommands commands = ConfiguredCommands.of(List.of("say hi"));
        CompletableFuture<Report> report = commands.runAsConsole(scheduler);
        clock.unload("Rewards");
        clock.advanceTicks(1);
        assertThat(dispatched).isEmpty();
        assertThatThrownBy(report::join).isInstanceOf(CancellationException.class);
        assertThatThrownBy(() -> commands.runAsConsole(scheduler)).isInstanceOf(RejectedExecutionException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "1st", "{player}", "player-name"})
    void rejectsPlaceholderNamesThatCannotMatch(String name) {
        ConfiguredCommands commands = ConfiguredCommands.of(List.of());
        assertThatIllegalArgumentException().isThrownBy(() -> commands.with(name, "Steve"));
    }

    /** An exception of a third-party command whose own message accessor fails. */
    private static final class UnreadableException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        @Override
        public String getMessage() {
            throw new IllegalStateException("no message");
        }
    }
}
