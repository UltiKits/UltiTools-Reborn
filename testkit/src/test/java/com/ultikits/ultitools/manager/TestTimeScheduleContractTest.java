package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.annotations.Scheduled;
import com.ultikits.ultitools.exceptions.PluginModuleException;
import com.ultikits.ultitools.testkit.time.TestTime;
import fixture.inprocess.FixtureSettings;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.scheduler.BukkitSchedulerMock;

class TestTimeScheduleContractTest {
    @Test
    void tickDriverUsesTheFrameworkBindingRuleForValidSchedules() throws Exception {
        var server = mock(ServerMock.class);
        when(server.getScheduler()).thenReturn(mock(BukkitSchedulerMock.class));
        for (String method : new String[] {"syncLiteral", "asyncLiteral", "delayBound", "periodBound", "bothBound"}) {
            var schedule = Schedules.class.getDeclaredMethod(method).getAnnotation(Scheduled.class);
            var failure = catchThrowable(() -> new TestTime(server).advanceTicksFor(0, schedule));
            if (schedule.async() && !ConfigBindings.isBound(schedule)) {
                assertThat(failure).as(method).isInstanceOf(IllegalArgumentException.class)
                        .hasMessageContaining("ULTI-TEST-INPROC-013");
            } else {
                assertThat(failure).as(method).isNull();
            }
        }
    }

    @Test
    void rejectsAnAsyncConfigScheduleWithoutAnyTimingKey() throws Exception {
        var schedule = Schedules.class.getDeclaredMethod("configWithoutKey").getAnnotation(Scheduled.class);
        var server = mock(ServerMock.class);

        assertThat(ConfigBindings.isBound(schedule)).isTrue();
        assertThatThrownBy(() -> ConfigBindings.checkShape("configWithoutKey", schedule))
                .isInstanceOf(PluginModuleException.class).hasMessageContaining("but neither periodKey nor delayKey");
        assertThatThrownBy(() -> new TestTime(server).advanceTicksFor(1, schedule))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("ULTI-TEST-INPROC-013");
        verifyNoInteractions(server);
    }

    private interface Schedules {
        @Scheduled(delay = 1)
        void syncLiteral();

        @Scheduled(async = true, delay = 1)
        void asyncLiteral();

        @Scheduled(async = true, config = FixtureSettings.class, delayKey = "features.attempts")
        void delayBound();

        @Scheduled(async = true, config = FixtureSettings.class, periodKey = "features.attempts")
        void periodBound();

        @Scheduled(async = true, config = FixtureSettings.class, delayKey = "features.attempts", periodKey = "features.attempts")
        void bothBound();

        @Scheduled(async = true, config = FixtureSettings.class)
        void configWithoutKey();
    }
}
