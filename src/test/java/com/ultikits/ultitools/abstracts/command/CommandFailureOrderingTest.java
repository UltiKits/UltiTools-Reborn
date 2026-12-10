package com.ultikits.ultitools.abstracts.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import com.ultikits.ultitools.abstracts.command.validation.CommandValidator;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.UsageLimit;
import com.ultikits.ultitools.command.engine.CommandTestSupport;
import com.ultikits.ultitools.handler.SystemLogHandler;
import com.ultikits.ultitools.manager.ErrorReportCollector;
import com.ultikits.ultitools.manager.TriggerContext;
import com.ultikits.ultitools.manager.UltiPanelLogTransmitter;
import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.utils.TestHelper;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;

@ExtendWith(CommandTestExtension.class)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class CommandFailureOrderingTest {
    @ParameterizedTest
    @ValueSource(strings = {"boom", "error"})
    void bodyFailureIsContainedReportedOnceAndUnlocks(String command) throws NoSuchMethodException {
        ErrorReportCollector collector = mock(ErrorReportCollector.class);
        TestHelper.mockUltiToolsInstance(plugin -> Mockito.when(plugin.getErrorReportCollector()).thenReturn(collector));
        UltiPanelLogTransmitter transmitter = mock(UltiPanelLogTransmitter.class);
        SystemLogHandler handler = new SystemLogHandler(transmitter);
        Handler reporter = SystemLogHandler.errorReportHandler(() -> collector, List.of());
        handler.setEnabledLevels(Set.of("error"));
        Logger logger = Logger.getLogger(BaseCommandExecutor.class.getName());
        var executor = new Fixture();
        Player sender = mock(Player.class);
        UUID id = UUID.randomUUID();
        Mockito.when(sender.getUniqueId()).thenReturn(id);
        String lockKey = Fixture.class.getMethod(command).toString();
        Throwable failure = command.equals("error") ? executor.bodyError : executor.failure;
        executor.addValidator(new CommandValidator() {
            @Override public int getOrder() { return 400; }
            @Override public ValidationResult validate(CommandContext context) {
                assertThat(executor.getLockValidator().isLocked(id, lockKey)).isTrue();
                return ValidationResult.success();
            }
        });

        logger.addHandler(handler);
        logger.addHandler(reporter);
        try {
            assertThatCode(() -> CommandTestSupport.dispatch(executor, sender, null, "probe", new String[]{command}))
                    .doesNotThrowAnyException();

            assertThat(executor.getLockValidator().isLocked(id, lockKey)).isFalse();
            verify(collector).reportErrorFromClass(same(failure), eq(Fixture.class), argThat(context ->
                    context.getTriggerType() == TriggerContext.TriggerType.COMMAND
                            && command.equals(context.getTriggerDetail())));
            verifyNoMoreInteractions(collector);
            verify(transmitter).sendLog(eq("error"), contains("Command execution failed: " + command),
                    any(), same(failure));
        } finally {
            logger.removeHandler(reporter);
            logger.removeHandler(handler);
        }
    }

    @Test
    void throwingReplyCannotHideTheCommandLogOrErrorReport() {
        ErrorReportCollector collector = mock(ErrorReportCollector.class);
        TestHelper.mockUltiToolsInstance(plugin -> Mockito.when(plugin.getErrorReportCollector()).thenReturn(collector));
        List<LogRecord> records = new ArrayList<>();
        Logger logger = Logger.getLogger(BaseCommandExecutor.class.getName());
        Handler handler = new Handler() {
            @Override public void publish(LogRecord record) { records.add(record); }
            @Override public void flush() { /* Memory only. */ }
            @Override public void close() { /* No owned resources. */ }
        };
        logger.addHandler(handler);
        CommandSender sender = mock(CommandSender.class);
        Messages messages = CommandRuntime.messages();
        var executor = new Fixture();
        doAnswer(call -> {
            assertThat(records).anySatisfy(record -> {
                assertThat(record.getLevel()).isEqualTo(Level.SEVERE);
                assertThat(record.getMessage()).contains("Command execution failed: boom");
            });
            verify(collector).reportErrorFromClass(any(Throwable.class), any(), any());
            throw new IllegalStateException("reply service unavailable");
        }).when(messages).send(any(), any(Text.class));
        try {
            assertThatCode(() -> CommandTestSupport.dispatch(executor, sender, null, "probe", new String[] {"boom"}))
                    .doesNotThrowAnyException();
            assertThat(records).isNotEmpty();
        } finally {
            logger.removeHandler(handler);
        }
    }

    @Test
    void refusalReleasesTheUsageLockBeforeTryingToSendItsReply() {
        var executor = new Fixture();
        Player sender = mock(Player.class);
        UUID id = UUID.randomUUID();
        Mockito.when(sender.getUniqueId()).thenReturn(id);
        executor.addValidator(new CommandValidator() {
            @Override public int getOrder() { return 400; }
            @Override public ValidationResult validate(CommandContext context) {
                assertThat(executor.getLockValidator().isLocked(id, context.getMatchedMethod().toString())).isTrue();
                doAnswer(call -> {
                    assertThat(executor.getLockValidator().isLocked(id, context.getMatchedMethod().toString())).isFalse();
                    throw new IllegalStateException("reply service unavailable");
                }).when(CommandRuntime.messages()).send(any(), any(Text.class));
                return ValidationResult.failure(Text.of(CommandKeys.COOLDOWN), "test refusal");
            }
        });
        assertThatThrownBy(() -> CommandTestSupport.dispatch(executor, sender, null, "probe", new String[] {"locked"}))
                .isInstanceOf(IllegalStateException.class).hasMessage("reply service unavailable");
    }

    static class Fixture extends BaseCommandExecutor {
        private final IllegalStateException failure = new IllegalStateException("command body failed");
        private final Error bodyError = new NoClassDefFoundError("command dependency unavailable");

        @CmdMapping(format = "boom")
        @UsageLimit(UsageLimit.LimitType.SENDER)
        public void boom() { throw failure; }
        @CmdMapping(format = "error")
        @UsageLimit(UsageLimit.LimitType.SENDER)
        public void error() { throw bodyError; }
        @CmdMapping(format = "locked")
        @UsageLimit(UsageLimit.LimitType.SENDER)
        public void locked() { throw new IllegalStateException("a refused command must not run"); }
        @Override protected void handleHelp(CommandSender sender) { /* Not exercised. */ }
    }
}
