package com.ultikits.ultitools.testkit.doubles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import com.ultikits.ultitools.scheduling.TaskState;

import fixture.doubles.Reminder;

/** Tests an author's service with a manual clock and no server. */
class TestSchedulerTest {
    private final TestScheduler time = new TestScheduler();
    private final Reminder reminder = new Reminder(time.scheduler());
    private final Player player = mock(Player.class);
    private final List<String> events = new ArrayList<>();

    @Test
    void runsWorkWhenItsTimeComesWithoutAServer() {
        assertThat(Bukkit.getServer()).isNull();
        var handle = reminder.remind(player, Duration.ofMinutes(5), () -> events.add("now"));

        time.advance(Duration.ofMinutes(5).minusMillis(50));
        assertThat(events).isEmpty();
        time.advanceTicks(1);
        assertThat(events).containsExactly("now");
        assertThat(handle.state()).isEqualTo(TaskState.COMPLETED);
    }

    @Test
    void oneAdvanceRunsEveryRepeatAndWhatItSubmitsInOrder() {
        reminder.every(Duration.ofSeconds(1), () -> {
            events.add("repeat");
            time.scheduler().global().run(() -> events.add("follow-up"));
        });

        time.advance(Duration.ofMillis(2_050));

        assertThat(events).containsExactly("repeat", "follow-up", "repeat", "follow-up");
    }

    @Test
    void aTickRunsGlobalAndRegionWorkBeforeEntityWorkAndOtherwiseKeepsTheOrder() {
        var scheduler = time.scheduler();
        scheduler.entity(player).run(() -> events.add("entity 1"));
        scheduler.global().run(() -> events.add("global 1"));
        scheduler.entity(player).run(() -> events.add("entity 2"));
        scheduler.region(mock(World.class), 0, 0).run(() -> events.add("region"));
        scheduler.global().run(() -> events.add("global 2"));

        time.advanceTicks(1);

        assertThat(events).containsExactly("global 1", "region", "global 2", "entity 1", "entity 2");
    }

    @Test
    void asyncResultsComeBackOnTheTickThread() {
        Thread test = Thread.currentThread();
        reminder.load(() -> Thread.currentThread().equals(test) ? "tick thread" : "other thread", result -> {
            events.add(result);
            assertThat(Thread.currentThread()).isSameAs(test);
        });
        assertThat(events).isEmpty();

        time.advanceTicks(0);
        assertThat(events).as("the read ended, its continuation waits for a tick").isEmpty();
        time.advanceTicks(1);
        assertThat(events).containsExactly("other thread");
    }

    @Test
    void aRemovedPlayerOrAnUnloadedOwnerGetsNoMoreWork() {
        var ofPlayer = reminder.remind(player, Duration.ofSeconds(1), () -> events.add("player"));
        var repeating = reminder.every(Duration.ofSeconds(1), () -> events.add("repeat"));

        time.removeEntity(player);
        assertThat(ofPlayer.state()).isEqualTo(TaskState.RETIRED);
        time.unload();
        assertThat(repeating.state()).isEqualTo(TaskState.CANCELLED);
        time.advance(Duration.ofSeconds(5));
        assertThat(events).isEmpty();
        assertThatThrownBy(() -> reminder.every(Duration.ofSeconds(1), () -> { }))
                .isInstanceOf(RejectedExecutionException.class);
    }

    @Test
    void theClockRefusesOtherThreadsTasksAndNegativeSteps() {
        assertThatThrownBy(() -> CompletableFuture.runAsync(() -> time.advanceTicks(1)).join())
                .isInstanceOf(CompletionException.class).hasCauseInstanceOf(IllegalStateException.class);
        var nested = time.scheduler().global().supply(() -> {
            assertThatIllegalStateException().isThrownBy(() -> time.advanceTicks(1));
            return "refused";
        });
        time.advanceTicks(1);
        assertThat(nested).isCompletedWithValue("refused");
        assertThatIllegalArgumentException().isThrownBy(() -> time.advance(Duration.ofNanos(-1)));
    }

    @Test
    void explainsAnAsyncTaskThatWaitsForATick() {
        var impatient = new TestScheduler(Logger.getAnonymousLogger(), Duration.ofMillis(200));
        impatient.scheduler().async().supply(() -> impatient.scheduler().global().supply(() -> "never").join());

        assertThatThrownBy(() -> impatient.advanceTicks(5)).isInstanceOf(AssertionError.class)
                .hasMessageContaining("did not end within PT0.2S").hasMessageContaining("thenAccept");
    }
}
