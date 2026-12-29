package com.ultikits.ultitools.ui.dialog.panel;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ControlClockTest {
    public record Packet(long gameTime, java.util.Map<String,Long> clockUpdates) {}

    @Test void openRefreshAndClosePreserveAllClocks() throws Exception {
        var updates = java.util.Map.of("overworld",12345L,"custom",456L);
        var clock = new ControlClock.Packets(Packet.class);
        for (int band=0; band<32; band++) {
            for (long now : new long[]{12345,12595}) {
                var full = new Packet(now, updates);
                var shifted = (Packet) clock.translate(full,ControlClock.shift(now,band));
                assertSame(updates,shifted.clockUpdates());
                assertTrue(shifted.gameTime()<0);
                assertSame(full,clock.translate(full,0));
            }
        }
    }

    @Test void everyBandSurvivesDelayedRefresh() {
        for (int band=0; band<32; band++) for (long time=0; time<24000; time++) {
            long shift=ControlClock.shift(time,band);
            assertEquals(0,shift%131072);
            long start=time-shift;
            assertTrue(start<0);
            assertTrue(Math.floorMod(start,24000)-750*band>=128);
            assertTrue(Math.floorMod(start,24000)-750*band<=191);
            for (int late=0; late<=300; late+=100)
                assertEquals(band,(int)((1+(start+254+late)%24000/24000f)*32));
        }
    }
}
