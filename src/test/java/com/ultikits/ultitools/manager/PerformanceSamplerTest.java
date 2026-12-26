package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.contract.ContractFixtures;
import com.ultikits.ultitools.contract.ContractSchemas;
import com.ultikits.ultitools.contract.RecordingChannel;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

/** The load of the last minute on a clock the test moves. */
class PerformanceSamplerTest {

    private static final long MILLI = 1_000_000L;

    private final AtomicLong nanos = new AtomicLong(Long.MAX_VALUE - 30_000 * MILLI);
    private final PerformanceSampler sampler = new PerformanceSampler(nanos::get);
    private final World overworld = mock(World.class);
    private final World nether = mock(World.class);
    private MockedStatic<Bukkit> bukkit;

    @BeforeEach
    void setUp() {
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getWorlds).thenReturn(List.of(overworld, nether));
        when(overworld.getEntityCount()).thenReturn(1_800);
        when(nether.getEntityCount()).thenReturn(34);
        when(overworld.getChunkCount()).thenReturn(2_000);
        when(nether.getChunkCount()).thenReturn(116);
    }

    @AfterEach
    void tearDown() {
        bukkit.close();
    }

    @Test
    void nothingIsKnownBeforeTheFirstSample() {
        ticks(20, 40.0);
        assertThat(sampler.latest()).isNull();
    }

    @Test
    void withoutATickTheTimesAreUnknownAndNotZero() {
        sampler.sample();
        assertThat(sampler.latest().toString())
                .isEqualTo("{\"msptAvg\":null,\"msptMax\":null,\"entities\":1834,\"loadedChunks\":2116}");
    }

    @Test
    void theAverageCountsEveryTickOfTheMinuteOnceAndTheMaximumIsTheLongest() {
        ticks(600, 10.0);
        ticks(599, 40.0);
        ticks(1, 112.504);
        sampler.sample();
        // (600 * 10 + 599 * 40 + 112.504) / 1200
        assertThat(sampler.latest().get("msptAvg").getAsDouble()).isEqualTo(25.06);
        assertThat(sampler.latest().get("msptMax").getAsDouble()).isEqualTo(112.5);
    }

    @Test
    void ticksOlderThanAMinuteNoLongerCount() {
        ticks(20, 500.0);
        ticks(1_190, 40.0);
        sampler.sample();
        assertThat(sampler.latest().get("msptMax").getAsDouble()).as("59.5 s old").isEqualTo(500.0);
        ticks(40, 40.0);
        sampler.sample();
        assertThat(sampler.latest().get("msptMax").getAsDouble()).isEqualTo(40.0);
        assertThat(sampler.latest().get("msptAvg").getAsDouble()).isEqualTo(40.0);
    }

    @Test
    void theWindowStaysAMinuteLongOverManyMinutesAndAtSlowTicks() {
        ticks(12_000, 10.0);
        // 300 ms a tick: 200 ticks a minute.
        for (int tick = 0; tick < 210; tick++) {
            nanos.addAndGet(300 * MILLI);
            sampler.tickEnded(300.0);
        }
        sampler.sample();
        assertThat(sampler.latest().get("msptAvg").getAsDouble()).isEqualTo(300.0);
    }

    @Test
    void aLongStallCountsWhenItsTickEnds() {
        ticks(20, 10.0);
        nanos.addAndGet(20_000 * MILLI);
        sampler.tickEnded(20_000.0);
        sampler.sample();
        assertThat(sampler.latest().get("msptMax").getAsDouble()).isEqualTo(20_000.0);
        assertThat(sampler.latest().get("msptAvg").getAsDouble()).isEqualTo(961.9);
    }

    @Test
    void aPausedServerHasNoTickTimeAfterAMinute() {
        ticks(20, 10.0);
        nanos.addAndGet(59_000 * MILLI);
        sampler.sample();
        assertThat(sampler.latest().get("msptAvg").getAsDouble()).isEqualTo(10.0);
        nanos.addAndGet(2_000 * MILLI);
        sampler.sample();
        assertThat(sampler.latest().toString())
                .isEqualTo("{\"msptAvg\":null,\"msptMax\":null,\"entities\":1834,\"loadedChunks\":2116}");
    }

    @Test
    void theLastSampleStaysUntilTheNextOneHoweverSlowTheServerIs() {
        nanos.addAndGet(4_000 * MILLI);
        sampler.tickEnded(4_000.0);
        sampler.sample();
        // At 4 s a tick, the next once-in-20-ticks sample is 80 s away.
        for (int tick = 0; tick < 19; tick++) {
            nanos.addAndGet(4_000 * MILLI);
            sampler.tickEnded(4_000.0);
        }
        assertThat(sampler.latest().toString())
                .isEqualTo("{\"msptAvg\":4000.0,\"msptMax\":4000.0,\"entities\":1834,\"loadedChunks\":2116}");
    }

    @Test
    void aStoredValueThatIsNoValidNumberIsUnknownAndNotZero() {
        for (String broken : List.of("NaN", "-0.5", "-1")) {
            assertThat(PerformanceSampler.restored(JsonParser.parseString("{\"msptAvg\":" + broken + ",\"msptMax\":"
                    + broken + ",\"entities\":" + broken + ",\"loadedChunks\":" + broken + "}").getAsJsonObject())
                    .toString()).as(broken)
                    .isEqualTo("{\"msptAvg\":null,\"msptMax\":null,\"entities\":null,\"loadedChunks\":null}");
        }
    }

    @Test
    void entitiesAndChunksAreCountedOnceAMinute() {
        for (int second = 0; second < 120; second++) {
            sampler.sample();
            nanos.addAndGet(1_000 * MILLI);
        }
        verify(overworld, times(2)).getEntityCount();
        verify(overworld, times(2)).getChunkCount();
    }

    @Test
    void aCountTheServerCannotGiveIsUnknownAndLeavesTheOther() {
        when(nether.getEntityCount()).thenThrow(new UnsupportedOperationException());
        sampler.sample();
        assertThat(sampler.latest().toString())
                .isEqualTo("{\"msptAvg\":null,\"msptMax\":null,\"entities\":null,\"loadedChunks\":2116}");
    }

    @Test
    void valuesAboveTheContractsBoundsAreSentAsTheBoundInAValidFrame() {
        when(overworld.getEntityCount()).thenReturn(Integer.MAX_VALUE);
        when(nether.getEntityCount()).thenReturn(Integer.MAX_VALUE);
        when(overworld.getChunkCount()).thenReturn(10_000_001);
        ticks(2, 700_000.0);
        sampler.sample();
        assertThat(sampler.latest().toString()).isEqualTo("{\"msptAvg\":600000.0,\"msptMax\":600000.0,"
                + "\"entities\":10000000,\"loadedChunks\":10000000}");

        JsonObject frame = ContractFixtures.object("fixtures/agent/status/valid/with-performance.json");
        frame.getAsJsonObject("payload").add("performance", sampler.latest());
        ContractSchemas.assertFrameValid(frame);
        assertThat(new RecordingChannel().send("status", frame.getAsJsonObject("payload"))).isTrue();
    }

    /** 20 ticks a second, each reported when it ends. */
    private void ticks(int count, double millis) {
        for (int tick = 0; tick < count; tick++) {
            nanos.addAndGet(50 * MILLI);
            sampler.tickEnded(millis);
        }
    }
}
