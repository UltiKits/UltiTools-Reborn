package com.ultikits.ultitools.text.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.ultikits.ultitools.exceptions.Refusal;
import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.Text;
import java.lang.reflect.InvocationTargetException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import net.kyori.adventure.audience.Audience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RefusalsTest {
    private final Refusal refusal = Refusal.of(Text.plain("no"));
    private final Messages messages = mock(Messages.class);
    private final Audience asker = mock(Audience.class);
    private final List<LogRecord> logged = new ArrayList<>();
    private final Logger logger = Logger.getLogger(Refusals.class.getName());
    private final Handler capture = new Handler() {
        @Override public void publish(LogRecord record) { logged.add(record); }
        @Override public void flush() { /* Records are captured synchronously. */ }
        @Override public void close() { /* No resources. */ }
    };

    @BeforeEach void setUp() { logger.addHandler(capture); }

    @AfterEach void tearDown() { logger.removeHandler(capture); }

    @Test
    void findsARefusalUnderAnyNumberOfTransportWrappers() {
        assertThat(Refusals.find(refusal)).isSameAs(refusal);
        assertThat(Refusals.find(new InvocationTargetException(new CompletionException(new ExecutionException(refusal)))))
                .isSameAs(refusal);
    }

    @Test
    void anExceptionTheAuthorPutAroundARefusalIsAFailure() {
        assertThat(Refusals.find(new IllegalStateException(refusal))).isNull();
        assertThat(Refusals.find(new CompletionException(new IllegalStateException(refusal)))).isNull();
        assertThat(Refusals.find(new InvocationTargetException(null))).isNull();
        assertThat(Refusals.reply(() -> messages, asker, new IllegalStateException(refusal))).isFalse();
        verify(messages, never()).send(any(), any(Text.class));
    }

    @Test
    void wrappersThatWrapEachOtherAreAFailure() {
        var first = new Wrapper();
        var second = new Wrapper();
        first.initCause(second);
        second.initCause(first);

        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> assertThat(Refusals.find(first)).isNull());
    }

    private static final class Wrapper extends ExecutionException {
        private static final long serialVersionUID = 1L;

        Wrapper() { super("wrapper"); }
    }

    @Test
    void sendsTheSentenceAndLogsNothing() {
        assertThat(Refusals.reply(() -> messages, asker, refusal)).isTrue();

        verify(messages).send(asker, refusal.getText());
        assertThat(logged).isEmpty();
    }

    /** For example a failed rollback, or a refund hook that failed around {@code future.join()}. */
    @Test
    void aSuppressedFailureIsLoggedWhereverItIsAttached() {
        var onTheRefusal = Refusal.of(Text.plain("not now"));
        onTheRefusal.addSuppressed(new IllegalStateException("rollback failed"));
        var onTheWrapper = new CompletionException(refusal);
        onTheWrapper.addSuppressed(new IllegalStateException("refund failed"));

        assertThat(Refusals.reply(() -> messages, asker, new CompletionException(onTheRefusal))).isTrue();
        assertThat(Refusals.reply(() -> messages, asker, onTheWrapper)).isTrue();

        verify(messages).send(asker, onTheRefusal.getText());
        verify(messages).send(asker, refusal.getText());
        assertThat(logged).extracting(LogRecord::getLevel).containsExactly(Level.WARNING, Level.WARNING);
        assertThat(logged.get(0).getThrown()).hasCause(onTheRefusal);
        assertThat(logged.get(1).getThrown()).isSameAs(onTheWrapper);
    }

    @Test
    void aSentenceThatCannotBeSentIsOneLogLine() {
        assertThat(Refusals.reply(() -> { throw new IllegalStateException("stopped"); }, asker, refusal)).isTrue();
        doThrow(new IllegalStateException("gone")).when(messages).send(any(), any(Text.class));
        assertThat(Refusals.reply(() -> messages, asker, refusal)).isTrue();

        assertThat(logged).hasSize(2).allSatisfy(record -> {
            assertThat(record.getLevel()).isEqualTo(Level.WARNING);
            assertThat(record.getThrown()).isNull();
        });
    }
}
