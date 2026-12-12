package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ServerMonitorTpsTest {
    private final ServerMonitorManager monitor = new ServerMonitorManager();

    @Test
    void averagesCompletedTicksOverElapsedTime() {
        for (int i = 0; i < 9; i++) {
            monitor.recordTpsInterval(1_000);
        }
        monitor.recordTpsInterval(10_000);
        assertThat(monitor.getCurrentTPS()).isEqualTo(10.53);
    }

    @Test
    void steadyTicksStayAtTwenty() {
        for (int i = 0; i < 60; i++) {
            monitor.recordTpsInterval(1_000);
        }
        assertThat(monitor.getCurrentTPS()).isEqualTo(20.0);
    }

    @Test
    void expiresStallsAfterOneMinuteOfHealthyTicks() {
        monitor.recordTpsInterval(10_000);
        for (int i = 0; i < 55; i++) {
            monitor.recordTpsInterval(1_000);
        }
        assertThat(monitor.getCurrentTPS()).isEqualTo(18.5);
        for (int i = 0; i < 5; i++) {
            monitor.recordTpsInterval(1_000);
        }
        assertThat(monitor.getCurrentTPS()).isEqualTo(20.0);
    }
}
