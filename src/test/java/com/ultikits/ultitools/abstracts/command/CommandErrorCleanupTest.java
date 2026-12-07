package com.ultikits.ultitools.abstracts.command;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.abstracts.command.validation.CommandValidator;
import com.ultikits.ultitools.abstracts.command.validation.ValidatorChain;
import com.ultikits.ultitools.abstracts.command.validation.validators.UsageLockValidator;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.UsageLimit;
import java.lang.reflect.Method;
import java.util.UUID;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@ExtendWith(CommandTestExtension.class)
class CommandErrorCleanupTest {
    private final UUID senderId = UUID.randomUUID();
    private final UsageLockValidator lock = new UsageLockValidator();
    private CommandContext context;

    @BeforeEach
    void setUp() throws NoSuchMethodException {
        Player sender = mock(Player.class);
        when(sender.getUniqueId()).thenReturn(senderId);
        context = CommandContext.builder().sender(sender).commandName("probe")
                .matchedMethod(Fixture.class.getMethod("go")).executorClass(Fixture.class).build();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void validationErrorPropagatesAndReleasesTheLock(boolean validateAll) {
        Error failure = new AssertionError("validator failed");
        ValidatorChain chain = ValidatorChain.builder().add(lock).add(new CommandValidator() {
            @Override public int getOrder() { return 400; }

            @Override public ValidationResult validate(CommandContext invocation) {
                assertTrue(isLocked());
                throw failure;
            }
        }).build();

        assertSame(failure, assertThrows(Error.class, () -> {
            if (validateAll) {
                chain.validateAll(context);
            } else {
                chain.validate(context);
            }
        }));
        assertFalse(isLocked());
    }

    @Test
    void refusalHookErrorPropagatesAndDoesNotSkipTheLock() {
        Error hookFailure = new AssertionError("refusal hook failed");
        var fixture = new Fixture(chainWithHookError(hookFailure).add(new CommandValidator() {
            @Override public int getOrder() { return 400; }

            @Override public ValidationResult validate(CommandContext invocation) {
                return ValidationResult.failure("refused");
            }
        }).build());

        assertSame(hookFailure, assertThrows(Error.class, () -> fixture.invokeTyped(context)));
        assertFalse(isLocked());
    }

    @Test
    void parameterBindingErrorPropagatesAndReleasesTheLock() {
        var fixture = new Fixture(ValidatorChain.builder().add(lock).build());
        fixture.bindingFailure = new AssertionError("binding failed");

        assertSame(fixture.bindingFailure, assertThrows(Error.class, () -> fixture.invokeTyped(context)));
        assertFalse(isLocked());
    }

    @Test
    void bindingExceptionSurvivesARefusalHookError() {
        Error hookFailure = new AssertionError("refusal hook failed");
        var fixture = new Fixture(chainWithHookError(hookFailure).build());
        fixture.bindingException = new IllegalStateException("binding failed");

        assertSame(fixture.bindingException,
                assertThrows(IllegalStateException.class, () -> fixture.invokeTyped(context)));
        assertArrayEquals(new Throwable[]{hookFailure}, fixture.bindingException.getSuppressed());
        assertFalse(isLocked());
    }

    @Test
    void schedulerErrorSurvivesARefusalHookError() {
        Error hookFailure = new AssertionError("refusal hook failed");
        Error schedulingFailure = new AssertionError("scheduling failed");
        var fixture = new Fixture(chainWithHookError(hookFailure).build());
        var global = CommandRuntime.scheduler().global();
        when(global.isCurrentThread()).thenReturn(false);
        when(global.run(any(Runnable.class))).thenAnswer(call -> {
            assertTrue(isLocked());
            throw schedulingFailure;
        });

        assertSame(schedulingFailure, assertThrows(Error.class, () -> fixture.invokeTyped(context)));
        assertArrayEquals(new Throwable[]{hookFailure}, schedulingFailure.getSuppressed());
        assertFalse(isLocked());
    }

    @Test
    void completionHookErrorPropagatesAndDoesNotSkipTheLock() {
        Error hookFailure = new AssertionError("completion hook failed");
        var fixture = new Fixture(chainWithHookError(hookFailure).build());

        assertSame(hookFailure, assertThrows(Error.class, () -> fixture.invokeTyped(context)));
        assertFalse(isLocked());
    }

    @Test
    void commandBodyErrorPropagatesAndReleasesTheLock() {
        var fixture = new Fixture(ValidatorChain.builder().add(lock).build());
        fixture.bodyFailure = new AssertionError("body failed");

        assertSame(fixture.bodyFailure, assertThrows(Error.class, () -> fixture.invokeTyped(context)));
        assertFalse(isLocked());
    }

    @Test
    void commandBodyErrorSurvivesACompletionHookError() {
        Error hookFailure = new AssertionError("completion hook failed");
        var fixture = new Fixture(chainWithHookError(hookFailure).build());
        fixture.bodyFailure = new AssertionError("body failed");

        assertSame(fixture.bodyFailure, assertThrows(Error.class, () -> fixture.invokeTyped(context)));
        assertArrayEquals(new Throwable[]{hookFailure}, fixture.bodyFailure.getSuppressed());
        assertFalse(isLocked());
    }

    private ValidatorChain.Builder chainWithHookError(Error failure) {
        return ValidatorChain.builder().add(new CommandValidator() {
            @Override public ValidationResult validate(CommandContext invocation) {
                return ValidationResult.success();
            }

            @Override public void onRefused(CommandContext invocation) {
                assertTrue(isLocked());
                throw failure;
            }

            @Override public void onComplete(CommandContext invocation, boolean succeeded) {
                assertTrue(isLocked());
                throw failure;
            }
        }).add(lock);
    }

    private boolean isLocked() {
        return lock.isLocked(senderId, context.getMatchedMethod().toString());
    }

    class Fixture extends BaseCommandExecutor {
        private Error bindingFailure;
        private RuntimeException bindingException;
        private Error bodyFailure;

        Fixture(ValidatorChain chain) {
            super(chain);
        }

        @Override protected Object[] buildMethodParams(CommandContext invocation, Method method) {
            assertTrue(isLocked());
            if (bindingFailure != null) {
                throw bindingFailure;
            }
            if (bindingException != null) {
                throw bindingException;
            }
            return super.buildMethodParams(invocation, method);
        }

        @CmdMapping(format = "go")
        @UsageLimit(UsageLimit.LimitType.ALL)
        public void go() {
            assertTrue(isLocked());
            if (bodyFailure != null) {
                throw bodyFailure;
            }
        }

        @Override protected void handleHelp(CommandSender sender) {}
    }
}
