package com.ultikits.ultitools.abstracts.command;

import static com.ultikits.ultitools.exceptions.DiagnosticAssertions.assertSingleLineDiagnostic;
import static com.ultikits.ultitools.exceptions.ErrorCode.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.ultikits.ultitools.abstracts.command.validation.CommandValidator.ValidationResult;
import com.ultikits.ultitools.abstracts.command.validation.ValidatorChain;
import com.ultikits.ultitools.abstracts.command.validation.validators.PermissionValidator;
import com.ultikits.ultitools.abstracts.command.validation.validators.SenderTypeValidator;
import com.ultikits.ultitools.annotations.command.AsyncCommand;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdSender;
import com.ultikits.ultitools.annotations.command.CmdTarget;
import com.ultikits.ultitools.command.engine.CommandTestSupport;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.InMemoryMessages;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.text.internal.ConfiguredLocaleResolver;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import com.ultikits.ultitools.scheduling.TaskHandle;
import org.junit.jupiter.api.extension.ExtendWith;

@ExtendWith(CommandTestExtension.class)
class CommandFeedbackSendingTest {
    @BeforeEach
    void executeAsyncBodiesExplicitly() {
        when(CommandRuntime.scheduler().async().run(any(Runnable.class))).thenAnswer(call -> {
            call.getArgument(0, Runnable.class).run();
            return mock(TaskHandle.class);
        });
    }

    @Test
    void validationAndHelpFailuresUseTheSameDeferredDeliveryMethod() {
        var sender = mock(CommandSender.class);
        Text text = Text.of(CommandKeys.PLAYER_ONLY);
        var executor = new Fixture(ValidatorChain.builder().add(context -> ValidationResult.failure(text, "player")).build());
        assertThat(CommandTestSupport.dispatch(executor, sender, null, "probe", new String[] {"body"})).isTrue();
        verify(CommandRuntime.messages()).send(sender, text);
        BaseCommandExecutor.sendValidationFailure(sender, null, "<red>legacy module text");
        verify(sender).sendMessage("<red>legacy module text");
        BaseCommandExecutor.sendValidationFailure(sender, null, null);
        assertThat(executor.bodies).isZero();
    }

    @Test
    void throwingBodySendsTheUnwrappedReasonAsALiteralArgument() {
        var sender = mock(CommandSender.class);
        assertThat(CommandTestSupport.dispatch(new Fixture(), sender, null, "probe", new String[] {"throwing"})).isTrue();
        verify(CommandRuntime.messages()).send(sender, Text.of(CommandKeys.EXECUTION_FAILED,
                Arg.string("error", "reason <red>")));
    }

    @Test
    void defaultAndValidCustomProcessingKeysUseMessages() throws Exception {
        var sender = mock(CommandSender.class);
        Logger logger = Logger.getAnonymousLogger();
        var messages = spy(new InMemoryMessages("ultitools", new ConfiguredLocaleResolver(() -> "auto", () -> "en", logger)));
        messages.put(MessageKey.of("probe", "busy"), Locale.ENGLISH, "<blue>Working");
        try (var runtime = CommandRuntime.override(messages, CommandRuntime.scheduler())) {
            var executor = new Fixture();
            assertThat(CommandTestSupport.dispatch(executor, sender, null, "probe", new String[] {"processing"})).isTrue();
            assertThat(CommandTestSupport.dispatch(executor, sender, null, "probe", new String[] {"custom"})).isTrue();
            verify(messages).send(sender, Text.of(CommandKeys.PROCESSING));
            verify(messages).send(sender, Text.of(MessageKey.of("probe", "busy")));
            assertThat(CommandMessageTestSupport.plain(messages.render(Text.of(MessageKey.of("probe", "busy")), Locale.ENGLISH)))
                    .isEqualTo("Working");
        }
    }

    @Test
    void invalidProcessingKeyWarnsOncePerOverloadAndUsesTheDefaultKey() {
        Logger logger = Logger.getLogger(BaseCommandExecutor.class.getName());
        List<LogRecord> records = new ArrayList<>();
        Handler handler = new Handler() {
            @Override public void publish(LogRecord record) { records.add(record); }
            @Override public void flush() { /* Memory only. */ }
            @Override public void close() { /* No owned resources. */ }
        };
        logger.addHandler(handler);
        var sender = mock(CommandSender.class);
        try {
            var executor = new Fixture();
            assertThat(CommandTestSupport.dispatch(executor, sender, null, "probe", new String[] {"invalid"})).isTrue();
            assertThat(CommandTestSupport.dispatch(executor, sender, null, "probe", new String[] {"invalid"})).isTrue();
            assertThat(CommandTestSupport.dispatch(executor, sender, null, "probe", new String[] {"second"})).isTrue();
            assertThat(CommandTestSupport.dispatch(executor, sender, null, "probe", new String[] {"second"})).isTrue();
            verify(CommandRuntime.messages(), times(4)).send(sender, Text.of(CommandKeys.PROCESSING));
            assertThat(records).filteredOn(record -> Level.WARNING.equals(record.getLevel())).satisfiesExactly(
                    record -> assertSingleLineDiagnostic(record.getMessage(), COMMAND_PROCESSING_MESSAGE_KEY_INVALID,
                            Fixture.class.getName() + "#invalid()", "not namespaced", "using the default processing message"),
                    record -> assertSingleLineDiagnostic(record.getMessage(), COMMAND_PROCESSING_MESSAGE_KEY_INVALID,
                            Fixture.class.getName() + "#invalid(org.bukkit.command.CommandSender)",
                            "not namespaced", "using the default processing message"));
        } finally {
            logger.removeHandler(handler);
        }
    }

    static class Fixture extends BaseCommandExecutor {
        int bodies;
        Fixture() { super(ValidatorChain.builder().build()); }
        Fixture(ValidatorChain chain) { super(chain); }
        @CmdMapping(format = "body")
        public void body() { bodies++; }
        @CmdMapping(format = "throwing")
        public void throwing() { throw new IllegalStateException("reason <red>"); }
        @AsyncCommand(timeout = 0)
        @CmdMapping(format = "processing")
        public void processing() { bodies++; }
        @AsyncCommand(timeout = 0, processingMessageKey = "probe:busy")
        @CmdMapping(format = "custom")
        public void custom() { bodies++; }
        @AsyncCommand(timeout = 0, processingMessageKey = "not namespaced")
        @CmdMapping(format = "invalid")
        public void invalid() { bodies++; }
        @AsyncCommand(timeout = 0, processingMessageKey = "not namespaced")
        @CmdMapping(format = "second")
        public void invalid(@CmdSender CommandSender sender) { bodies++; }
        @Override protected void handleHelp(CommandSender sender) { /* Not exercised. */ }
    }

    @Test
    void defaultValidatorsUseComposedSenderAndPermissionRequirements() {
        var chain = new ComposedCommand().createDefaultValidatorChain();
        var console = CommandContext.builder().sender(mock(CommandSender.class)).build();
        var player = CommandContext.builder().sender(mock(Player.class)).build();

        assertThat(chain.validate(console).getFailedValidator()).isInstanceOf(SenderTypeValidator.class);
        assertThat(chain.validate(player).getFailedValidator()).isInstanceOf(PermissionValidator.class);
    }

    @Retention(RetentionPolicy.RUNTIME)
    @CmdExecutor(alias = "composed", permission = "fixture.composed")
    @CmdTarget(CmdTarget.CmdTargetType.PLAYER)
    @interface ComposedRules { }

    @ComposedRules
    static class ComposedCommand extends BaseCommandExecutor {
        @Override
        protected void handleHelp(CommandSender sender) {
            fail("Validator construction must not invoke help");
        }
    }
}
