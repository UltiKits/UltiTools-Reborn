package com.ultikits.ultitools.ui.runtime;

import com.ultikits.ultitools.scheduling.ManualScheduler;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Grid;
import com.ultikits.ultitools.ui.GridSession;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@Timeout(15)
class RestoredSlotsWarningTest {
    private static final long INTERVAL = Duration.ofMinutes(10).toNanos();
    // The monotonic clock may be negative and may wrap.
    private final AtomicLong nanoTime = new AtomicLong(Long.MAX_VALUE - INTERVAL / 2);
    private final Logger logger = mock(Logger.class);
    private ManualScheduler.Engine clock;
    private UiRuntime runtime;

    @BeforeEach
    void setUp() {
        MockBukkit.mock();
        clock = new ManualScheduler.Engine();
        runtime = new UiRuntime(clock.scheduler("RestoredSlots"), new NoContainerRuntime(), logger, Thread.currentThread(),
                Duration.ofSeconds(1), nanoTime::get);
    }

    @AfterEach
    void tearDown() {
        try {
            runtime.close();
            clock.close();
        } finally {
            MockBukkit.unmock();
        }
    }

    @Test
    void oneOwnerIsReportedAgainOnlyAfterTenMinutes() {
        GridSession session = runtime.service("alpha")
                .show(MockBukkit.getMock().addPlayer("Alice"), Grid.builder(Text.plain("Grid"), 1).build());
        runtime.slotsRestored(session, 1);
        nanoTime.addAndGet(INTERVAL - 1);
        runtime.slotsRestored(session, 1);
        verify(logger, times(1)).log(any(LogRecord.class));
        nanoTime.incrementAndGet();
        runtime.slotsRestored(session, 1);
        verify(logger, times(2)).log(any(LogRecord.class));
    }
}
