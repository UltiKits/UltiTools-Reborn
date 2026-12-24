package com.ultikits.ultitools.command.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ultikits.testfixtures.durationcommand.TempBanCommand;
import com.ultikits.ultitools.abstracts.command.CommandKeys;
import com.ultikits.ultitools.abstracts.command.CommandMessageTestSupport;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.abstracts.command.CommandTestExtension;
import com.ultikits.ultitools.abstracts.command.parser.TypeParseException;
import com.ultikits.ultitools.abstracts.command.parser.TypeParser;
import com.ultikits.ultitools.abstracts.command.parser.TypeParserRegistry;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

@ExtendWith(CommandTestExtension.class)
class DurationArgumentTest {
    private static final MessageKey REMAINING = MessageKey.of("tempban", "remaining");
    private static final MessageKey PERMANENT = MessageKey.of("tempban", "permanent");
    private final Messages moduleMessages = mock(Messages.class);
    private final CommandSender sender = mock(CommandSender.class);
    private TempBanCommand command;

    @BeforeEach void setUp() {
        when(moduleMessages.key("remaining")).thenReturn(REMAINING);
        when(moduleMessages.key("permanent")).thenReturn(PERMANENT);
        command = new TempBanCommand(moduleMessages);
    }

    @ParameterizedTest
    @CsvSource({"1d12h30m, PT36H30M", "2w, PT336H", "1w1d1h1m1s, PT193H1M1S", "5m, PT5M", "90s, PT1M30S",
        "0s, PT0S", "007m, PT7M", "\"1h\", PT1H", "4611686018427387s, PT4611686018427387S"})
    void acceptedTokensReachTheHandlerAndItsMessage(String token, Duration expected) throws Exception {
        execute("Steve " + token);
        assertThat(command.received()).containsExactly(expected);
        verify(moduleMessages).send(sender, REMAINING, Arg.duration("left", expected));
    }

    @ParameterizedTest
    @ValueSource(strings = {"30", "1d12", "1d12h30", "d", "1h2", "1m1h", "1h1h", "1D", "1M", "1mo", "1y", "-1h", "+1h",
        "1.5h", "1d,2h", "\"1d 2h\"", "\"\"", "١h", "forever", "PT1H"})
    void malformedTokensAreExplainedAndNeverReachTheHandler(String token) throws Exception {
        execute("Steve " + token);
        verifyRefused(CommandKeys.DURATION_INVALID, token.replace("\"", ""));
    }

    @ParameterizedTest
    @ValueSource(strings = {"99999999999999999999s", "9223372036854775807w", "9223372036854775807s1", "4611686018427388s",
        "15250284452471w4611686018427387s", "9223372036854775807d"})
    void lengthsThatCouldOverflowAreRefused(String token) throws Exception {
        execute("Steve " + token);
        verifyRefused(token.endsWith("1") ? CommandKeys.DURATION_INVALID : CommandKeys.DURATION_TOO_LONG, token);
    }

    @Test void theLongestAcceptedLengthCanBeAddedToTheCurrentTime() {
        long now = System.currentTimeMillis();
        assertThat(Math.addExact(now, DurationTypeParser.INSTANCE.parse("4611686018427387s").toMillis())).isGreaterThan(now);
    }

    @Test void aSeparateLiteralStillWinsOverTheDuration() throws Exception {
        execute("Steve permanent");
        verify(moduleMessages).send(sender, PERMANENT);
        assertThat(command.received()).isEmpty();
    }

    @Test void greedyArraysParseEachTokenAndExplainABadOne() throws Exception {
        execute("steps 1d 2h30m");
        assertThat(command.received()).containsExactly(Duration.ofDays(1), Duration.ofMinutes(150));
        command.received().clear();
        execute("steps 1d 30");
        verifyRefused(CommandKeys.DURATION_INVALID, "30");
    }

    @Test void aRegisteredParserKeepsReplacingTheBuiltInSyntax() throws Exception {
        var custom = new SecondsParser();
        TypeParserRegistry.getInstance().register(custom);
        try {
            execute("Steve 30");
            assertThat(command.received()).containsExactly(Duration.ofSeconds(30));
        } finally {
            TypeParserRegistry.getInstance().unregister(custom);
        }
        execute("Steve 1m");
        assertThat(command.received()).containsExactly(Duration.ofSeconds(30), Duration.ofMinutes(1));
    }

    @Test void refusalsAreWrittenInTheRecipientsLanguage() throws Exception {
        var english = new DurationTypeParser.LocalizedMessage(CommandKeys.DURATION_INVALID, "<red>30");
        var reply = Text.of(CommandKeys.ARGUMENT_ERROR, Arg.text("error", english.text()));
        try (var support = new CommandMessageTestSupport("zh");
                var ignored = FrameworkMessages.overrideForTests(support.messages(), Locale.CHINESE)) {
            assertThat(CommandMessageTestSupport.plain(support.messages().render(reply, Locale.US)))
                    .startsWith("'<red>30' is not a valid length of time.").endsWith("Example: 1d12h30m");
            assertThat(CommandMessageTestSupport.plain(support.messages().render(reply, Locale.CHINA)))
                    .startsWith("'<red>30' 不是有效的时长。").contains("m（分钟）");
            assertThat(english.getString()).startsWith("'<red>30' 不是有效的时长。");
        }
    }

    @Test void directCallersGetAnOrdinaryParseException() {
        assertThatThrownBy(() -> DurationTypeParser.INSTANCE.parse("30")).isInstanceOfSatisfying(TypeParseException.class, error -> {
            assertThat(error.getInputValue()).isEqualTo("30");
            assertThat(error.getTargetType()).isEqualTo(Duration.class);
        });
    }

    private void execute(String arguments) throws Exception {
        CommandTestSupport.dispatcher(command, "tempban").execute("tempban " + arguments, CommandTestSupport.source(sender));
    }

    private void verifyRefused(MessageKey key, String value) {
        assertThat(command.received()).isEmpty();
        verify(moduleMessages, never()).send(any(), any(MessageKey.class), any(Arg[].class));
        verify(CommandRuntime.messages()).send(sender, Text.of(CommandKeys.ARGUMENT_ERROR,
                Arg.text("error", Text.of(key, Arg.string("value", value)))));
    }

    private static final class SecondsParser implements TypeParser<Duration> {
        @Override public Class<Duration> getPrimaryType() { return Duration.class; }
        @Override public List<Class<?>> getSupportedTypes() { return List.of(Duration.class); }
        @Override public Duration parse(String value) { return Duration.ofSeconds(Long.parseLong(value)); }
    }
}
