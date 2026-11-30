package com.ultikits.ultitools.testkit.time;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.Scheduled;
import com.ultikits.ultitools.testkit.UltiToolsTest;

import fixture.inprocess.FixtureModule;
import fixture.inprocess.ScheduledCounter;

import static org.assertj.core.api.Assertions.assertThat;

@UltiToolsTest(FixtureModule.class)
class ScheduledModuleExampleTest {
    @Autowired private ScheduledCounter counter;

    @Test
    void advancesActualModuleScheduleAtTickBoundaries(ServerMock server) throws NoSuchMethodException {
        var time = new TestTime(server);
        int once = counter.once();
        int repeated = counter.repeated();
        time.advanceTicks(1);
        assertThat(counter.once()).isEqualTo(once);
        assertThat(counter.repeated()).isEqualTo(repeated);

        time.advance(Duration.ofMillis(50));
        assertThat(counter.once()).isEqualTo(once + 1);
        assertThat(counter.repeated()).isEqualTo(repeated);

        time.advanceTicks(1);
        assertThat(counter.repeated()).isEqualTo(repeated + 1);
        var repeating = ScheduledCounter.class.getMethod("repeat").getAnnotation(Scheduled.class);
        time.advanceTicksFor(8, repeating);
        assertThat(counter.once()).isEqualTo(once + 1);
        assertThat(counter.repeated()).isEqualTo(repeated + 3);
    }
}
