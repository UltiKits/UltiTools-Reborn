package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.util.function.Consumer;
import java.util.logging.Logger;
import com.ultikits.ultitools.scheduling.Overlap;
import com.ultikits.ultitools.scheduling.StopSignal;
import com.ultikits.ultitools.scheduling.internal.PaperBackend;
import com.ultikits.ultitools.scheduling.internal.PaperSchedulerEngine;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;

import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.MockedStatic;
import org.mockbukkit.mockbukkit.MockBukkit;

import com.ultikits.ultitools.abstracts.ReloadReport;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.Scheduled;
import com.ultikits.ultitools.testutil.BindingTimingConfig;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.ReflectionUtil;
import com.ultikits.ultitools.utils.TestHelper;

/**
 * #535: control the order within a heartbeat, including the boot clock offset, and count live
 * scheduler tasks rather than registration calls. Worker bodies really run on a separate thread;
 * this probe is not a claim about real Paper dispatch latency (which still needs UAT).
 */
@DisplayName("Config-bound async @Scheduled observation and dispatch (#535)")
@Timeout(value = 30, unit = TimeUnit.SECONDS)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class TaskManagerConfigBoundAsyncTest {
    private UltiToolsPlugin module;
    private BindingTimingConfig config;
    private TaskManager manager;

    public static class AsyncBean {
        final List<Thread> bodyThreads = new ArrayList<>();
        boolean fail;

        @Scheduled(config = BindingTimingConfig.class, periodKey = "timer.period", async = true)
        public void tick() {
            bodyThreads.add(Thread.currentThread());
            if (fail) {
                throw new IllegalStateException("scheduled body failure");
            }
        }
    }

    public static class BlockingAsyncBean extends AsyncBean {
        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        boolean interrupted;

        @Override
        @Scheduled(config = BindingTimingConfig.class, periodKey = "timer.period", async = true)
        public void tick() {
            started.countDown();
            try {
                if (!release.await(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("worker was not released");
                }
                super.tick();
            } catch (InterruptedException failure) {
                interrupted = true;
                Thread.currentThread().interrupt();
            }
        }
    }

    public static class AsyncOnceBean extends AsyncBean {
        @Override
        @Scheduled(config = BindingTimingConfig.class, delayKey = "timer.delay", async = true)
        public void tick() {
            super.tick();
        }
    }

    /** Records each run's signal, then opens {@link #started}; a run blocks while {@link #gate} is closed. */
    public static class SignalBean {
        final List<StopSignal> signals = Collections.synchronizedList(new ArrayList<>());
        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch gate = new CountDownLatch(1);

        void body(StopSignal stop) {
            signals.add(stop);
            started.countDown();
            try {
                assertThat(gate.await(5, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException failure) {
                Thread.currentThread().interrupt();
            }
        }
    }

    public static class BoundOverlappingBean extends SignalBean {
        @Scheduled(config = BindingTimingConfig.class, periodKey = "timer.period", async = true)
        public void tick(StopSignal stop) {
            body(stop);
        }
    }

    public static class BoundSkippingBean extends SignalBean {
        @Scheduled(config = BindingTimingConfig.class, periodKey = "timer.period", async = true, overlap = Overlap.SKIP)
        public void tick(StopSignal stop) {
            body(stop);
        }
    }

    public static class LiteralSkippingBean extends SignalBean {
        @Scheduled(period = 20, async = true, overlap = Overlap.SKIP)
        public void tick(StopSignal stop) {
            body(stop);
        }
    }

    public static class SwitchedBean extends SignalBean {
        @Scheduled(config = BindingTimingConfig.class, enabledKey = "timer.enabled", delay = 10, period = 100,
                async = true)
        public void tick(StopSignal stop) {
            body(stop);
        }
    }

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        JavaPlugin host = MockBukkit.createMockPlugin();
        module = mock(UltiToolsPlugin.class);
        lenient().when(module.getPluginName()).thenReturn("AsyncTimingModule");
        config = new BindingTimingConfig();
        ConfigManager configs = mock(ConfigManager.class);
        when(configs.getConfigEntities(module, BindingTimingConfig.class))
                .thenReturn(Collections.singletonList(config));
        TestHelper.mockUltiToolsInstance(framework -> when(framework.getConfigManager()).thenReturn(configs));
        manager = new TaskManager(host);
    }

    @AfterEach
    void tearDown() {
        manager.cancelAll(module);
        MockBukkitHelper.safeUnmock();
    }

    @Test
    void bootTriggerFiresAtArmTickAndBodyRunsOnWorkerOneHeartbeatLater() throws Exception {
        AsyncBean bean = new AsyncBean();
        try (SchedulerProbe probe = new SchedulerProbe()) {
            manager.registerScheduledMethods(module, bean);
            probe.beginTick(0);
            probe.runTriggers();

            assertThat(probe.liveTriggers()).hasSize(1);
            assertThat(probe.liveWorkers()).hasSize(1);
            assertThat(probe.liveWorkers().get(0).due).isEqualTo(1);
            probe.runWorkers();
            assertThat(bean.bodyThreads).isEmpty();

            probe.advanceTo(1);
            assertThat(bean.bodyThreads).hasSize(1);
            assertThat(bean.bodyThreads.get(0)).isNotSameAs(Thread.currentThread());
            assertThat(probe.liveWorkers()).isEmpty();
            assertThat(probe.liveTriggers().get(0).due).isEqualTo(100);
        }
    }

    @Test
    void reloadAfterBootTriggerUsesObservedTickBeforeTheWorkerStarts() throws Exception {
        AsyncBean bean = new AsyncBean();
        try (SchedulerProbe probe = new SchedulerProbe()) {
            manager.registerScheduledMethods(module, bean);
            probe.beginTick(0);
            probe.runTriggers();
            config.setPeriodSeconds(6);
            manager.rescheduleBound(module);

            assertThat(probe.liveTriggers()).hasSize(1);
            assertThat(probe.liveTriggers().get(0).due).isEqualTo(120);
            assertThat(probe.liveWorkers()).hasSize(1);
            probe.advanceTo(119);
            assertThat(bean.bodyThreads).hasSize(1);
            probe.advanceTo(120);
            assertThat(probe.liveWorkers()).hasSize(1);
            assertThat(probe.liveTriggers()).hasSize(1);
            probe.advanceTo(121);
            assertThat(bean.bodyThreads).hasSize(2);
        }
    }

    @Test
    void reloadBeforeBootTriggerCancelsItAndRearmsForOneTick() throws Exception {
        AsyncBean bean = new AsyncBean();
        try (SchedulerProbe probe = new SchedulerProbe()) {
            manager.registerScheduledMethods(module, bean);
            probe.beginTick(0);
            config.setPeriodSeconds(6);
            manager.rescheduleBound(module);
            probe.runTriggers();

            assertThat(probe.liveTriggers()).hasSize(1);
            assertThat(probe.liveTriggers().get(0).due).isEqualTo(1);
            assertThat(probe.liveWorkers()).isEmpty();
            probe.advanceTo(2);
            assertThat(bean.bodyThreads).hasSize(1);
            assertThat(probe.liveTriggers().get(0).due).isEqualTo(121);
        }
    }

    @Test
    void reloadBeforeDueTriggerKeepsPhaseAndNeverLeavesTwoLiveTriggers() throws Exception {
        config.setPeriodSeconds(1);
        AsyncBean bean = new AsyncBean();
        try (SchedulerProbe probe = new SchedulerProbe()) {
            manager.registerScheduledMethods(module, bean);
            probe.advanceTo(19);
            probe.beginTick(20);
            config.setPeriodSeconds(2);
            manager.rescheduleBound(module);
            probe.runTriggers();

            assertThat(probe.liveWorkers()).isEmpty();
            assertThat(probe.liveTriggers()).hasSize(1);
            assertThat(probe.liveTriggers().get(0).due).isEqualTo(40);
            config.setPeriodSeconds(3);
            manager.rescheduleBound(module);
            config.setPeriodSeconds(2);
            manager.rescheduleBound(module);
            assertThat(probe.liveTriggers()).hasSize(1);
            assertThat(probe.liveTriggers().get(0).due).isEqualTo(40);
            probe.advanceTo(41);
            assertThat(bean.bodyThreads).hasSize(2);
            assertThat(probe.liveTriggers()).hasSize(1);
            assertThat(probe.liveWorkers()).isEmpty();
        }
    }

    @Test
    void reloadAfterDueTriggerPreservesItsQueuedWorkAndUsesItsNewStamp() throws Exception {
        config.setPeriodSeconds(1);
        AsyncBean bean = new AsyncBean();
        try (SchedulerProbe probe = new SchedulerProbe()) {
            manager.registerScheduledMethods(module, bean);
            probe.advanceTo(20);
            config.setPeriodSeconds(2);
            manager.rescheduleBound(module);

            assertThat(probe.liveTriggers()).hasSize(1);
            assertThat(probe.liveTriggers().get(0).due).isEqualTo(60);
            assertThat(probe.liveWorkers()).hasSize(1);
            probe.advanceTo(21);
            assertThat(bean.bodyThreads).hasSize(2);
            probe.advanceTo(61);
            assertThat(bean.bodyThreads).hasSize(3);
        }
    }

    @Test
    void unchangedAndInvalidReloadsLeaveTriggerAndQueuedWorkerAlone() throws Exception {
        AsyncBean bean = new AsyncBean();
        try (SchedulerProbe probe = new SchedulerProbe()) {
            manager.registerScheduledMethods(module, bean);
            probe.advanceTo(0);
            List<Work> before = new ArrayList<>(probe.liveTriggers());
            List<Work> workers = new ArrayList<>(probe.liveWorkers());
            manager.rescheduleBound(module);
            config.setPeriodSeconds(0);
            ReloadReport report = new ReloadReport();
            manager.rescheduleBound(module, report);

            assertThat(probe.liveTriggers()).containsExactlyElementsOf(before);
            assertThat(probe.liveWorkers()).containsExactlyElementsOf(workers);
            assertThat(report.isPartial()).isTrue();
            probe.advanceTo(101);
            assertThat(bean.bodyThreads).hasSize(2);
        }
    }

    @Test
    void delayOnlyAsyncOneShotKeepsArmAnchorAndNeverRearmsAfterTrigger() throws Exception {
        config.setDelaySeconds(1);
        AsyncOnceBean bean = new AsyncOnceBean();
        try (SchedulerProbe probe = new SchedulerProbe()) {
            manager.registerScheduledMethods(module, bean);
            probe.advanceTo(10);
            config.setDelaySeconds(2);
            manager.rescheduleBound(module);
            assertThat(probe.liveTriggers()).hasSize(1);
            assertThat(probe.liveTriggers().get(0).due).isEqualTo(40);
            probe.advanceTo(40);
            config.setDelaySeconds(3);
            manager.rescheduleBound(module);
            assertThat(probe.liveTriggers()).isEmpty();
            assertThat(probe.liveWorkers()).hasSize(1);
            probe.advanceTo(100);
            assertThat(bean.bodyThreads).hasSize(1);
            assertThat(probe.liveWorkers()).isEmpty();
        }
    }

    @Test
    void unloadCancelsTriggerAndQueuedWorker() throws Exception {
        AsyncBean bean = new AsyncBean();
        try (SchedulerProbe probe = new SchedulerProbe()) {
            manager.registerScheduledMethods(module, bean);
            probe.advanceTo(0);
            assertThat(probe.liveWorkers()).hasSize(1);
            manager.cancelAll(module);

            assertThat(manager.getTaskCount(module)).isZero();
            assertThat(probe.liveTriggers()).isEmpty();
            assertThat(probe.liveWorkers()).isEmpty();
            probe.advanceTo(201);
            assertThat(bean.bodyThreads).isEmpty();
        }
    }

    @Test
    void unloadAfterOneShotTriggerStillCancelsItsQueuedWorker() throws Exception {
        config.setDelaySeconds(1);
        AsyncOnceBean bean = new AsyncOnceBean();
        try (SchedulerProbe probe = new SchedulerProbe()) {
            manager.registerScheduledMethods(module, bean);
            probe.advanceTo(19);
            assertThat(probe.liveTriggers()).isEmpty();
            assertThat(probe.liveWorkers()).hasSize(1);
            manager.cancelAll(module);
            assertThat(probe.liveWorkers()).isEmpty();
            probe.advanceTo(40);
            assertThat(bean.bodyThreads).isEmpty();
        }
    }

    @Test
    void unloadWhileWorkerRunsLetsThatBodyFinishButCancelsFutureFires() throws Exception {
        BlockingAsyncBean bean = new BlockingAsyncBean();
        try (SchedulerProbe probe = new SchedulerProbe()) {
            manager.registerScheduledMethods(module, bean);
            probe.advanceTo(0);
            Work dispatched = probe.liveWorkers().get(0);
            probe.beginTick(1);
            Future<?> running = probe.worker.submit(dispatched.runnable);
            try {
                assertThat(bean.started.await(5, TimeUnit.SECONDS)).isTrue();
                manager.cancelAll(module);
                assertThat(dispatched.cancelled).isFalse();
                assertThat(probe.liveTriggers()).isEmpty();
            } finally {
                bean.release.countDown();
                running.get(5, TimeUnit.SECONDS);
            }
            assertThat(bean.interrupted).isFalse();
            assertThat(bean.bodyThreads).hasSize(1);
            probe.advanceTo(201);
            assertThat(bean.bodyThreads).hasSize(1);
            assertThat(probe.liveWorkers()).isEmpty();
        }
    }

    @Test
    void failingAsyncBodyIsLoggedAndDoesNotStopFutureTriggers() throws Exception {
        config.setPeriodSeconds(1);
        AsyncBean bean = new AsyncBean();
        bean.fail = true;
        List<LogRecord> warnings = new ArrayList<>();
        Handler capture = new Handler() {
            @Override
            public void publish(LogRecord record) {
                if (Level.WARNING.equals(record.getLevel())) {
                    warnings.add(record);
                }
            }
            @Override
            public void flush() {
                // Records are appended directly to the in-memory list.
            }

            @Override
            public void close() {
                // No resources are owned by this capture handler.
            }
        };
        Bukkit.getLogger().addHandler(capture);
        try (SchedulerProbe probe = new SchedulerProbe()) {
            manager.registerScheduledMethods(module, bean);
            probe.advanceTo(21);
            assertThat(bean.bodyThreads).hasSize(2);
            assertThat(warnings).hasSize(2);
            assertThat(warnings.get(0).getMessage()).contains("AsyncBean.tick");
            assertThat(warnings.get(0).getThrown()).hasCauseInstanceOf(IllegalStateException.class);
            assertThat(probe.liveWorkers()).isEmpty();
            assertThat(probe.liveTriggers()).hasSize(1);
        } finally {
            Bukkit.getLogger().removeHandler(capture);
        }
    }

    @Test
    void aDueRunOverlapsASlowBodyByDefault() throws Exception {
        assertThat(workersDispatchedDuringASlowRun(new BoundOverlappingBean())).isEqualTo(3);
    }

    @Test
    void skipDropsDueRunsUntilTheSlowBodyEndsAndKeepsThePhase() throws Exception {
        assertThat(workersDispatchedDuringASlowRun(new BoundSkippingBean())).isEqualTo(1);
    }

    /** Runs the first body until tick 45 with a 20-tick period, then checks the run due at tick 60. */
    private int workersDispatchedDuringASlowRun(SignalBean bean) throws Exception {
        config.setPeriodSeconds(1);
        try (SchedulerProbe probe = new SchedulerProbe()) {
            manager.registerScheduledMethods(module, bean);
            probe.beginTick(0);
            probe.runTriggers();
            Work first = probe.liveWorkers().get(0);
            Future<?> running = probe.start(first, bean);
            probe.triggersOnlyTo(45);
            int dispatched = probe.workers().size();
            bean.gate.countDown();
            running.get(5, TimeUnit.SECONDS);
            first.complete = true;
            probe.advanceTo(59);
            int before = probe.workers().size();
            probe.advanceTo(60);
            assertThat(probe.workers()).hasSize(before + 1);
            return dispatched;
        }
    }

    @Test
    void literalSkipDropsDueRunsInsteadOfStartingALateOneWhenTheBodyEnds() throws Exception {
        LiteralSkippingBean bean = new LiteralSkippingBean();
        try (SchedulerProbe probe = new SchedulerProbe()) {
            manager.registerScheduledMethods(module, bean);
            probe.beginTick(0);
            probe.runWorkers(); // The due run at 0 hands the body over; the next due run is at 20.
            Work first = probe.liveWorkers().stream().filter(work -> work.due == 0).findFirst().orElseThrow();
            Future<?> running = probe.start(first, bean);
            first.complete = true;
            probe.advanceTo(45);
            assertThat(bean.signals).hasSize(1);
            bean.gate.countDown();
            running.get(5, TimeUnit.SECONDS);
            probe.advanceTo(59);
            assertThat(bean.signals).as("the runs due at 20 and 40 were dropped, not queued").hasSize(1);
            probe.advanceTo(61);
            assertThat(bean.signals).hasSize(2);
        }
    }

    @Test
    void unloadSetsTheSignalOfRunningLiteralAndBoundBodies() throws Exception {
        for (SignalBean bean : List.of(new LiteralSkippingBean(), new BoundOverlappingBean())) {
            try (SchedulerProbe probe = new SchedulerProbe()) {
                bean.gate.countDown();
                manager.registerScheduledMethods(module, bean);
                probe.advanceTo(2);
                assertThat(bean.signals).hasSize(1);
                assertThat(bean.signals.get(0).isCancelled()).isFalse();

                manager.cancelAll(module);

                assertThat(bean.signals.get(0).isCancelled()).as(bean.getClass().getSimpleName()).isTrue();
            }
        }
    }

    @Test
    void turningOffStopsTheTaskAndSignalsOnlyRunsStartedBefore() throws Exception {
        SwitchedBean bean = new SwitchedBean();
        bean.gate.countDown();
        try (SchedulerProbe probe = new SchedulerProbe()) {
            manager.registerScheduledMethods(module, bean);
            probe.advanceTo(109);
            assertThat(bean.signals).hasSize(1);
            assertThat(probe.liveWorkers()).as("the run due at 109 is queued").hasSize(1);

            config.setTimerEnabled(false);
            assertThat(bean.signals.get(0).isCancelled()).as("only a reload applies the setting").isFalse();
            manager.rescheduleBound(module);

            assertThat(bean.signals.get(0).isCancelled()).isTrue();
            assertThat(probe.liveTriggers()).isEmpty();
            assertThat(probe.liveWorkers()).isEmpty();
            probe.advanceTo(400);
            assertThat(bean.signals).hasSize(1);

            config.setTimerEnabled(true);
            manager.rescheduleBound(module);
            assertThat(probe.liveTriggers()).singleElement().satisfies(work ->
                    assertThat(work.due).as("the literal delay, counted from the reload").isEqualTo(410));
            probe.advanceTo(411);
            assertThat(bean.signals).hasSize(2);
            assertThat(bean.signals.get(0).isCancelled()).isTrue();
            assertThat(bean.signals.get(1).isCancelled()).isFalse();
        }
    }

    @Test
    void switchingOffAndOnNeverRunsTheTaskEarly() throws Exception {
        SwitchedBean bean = new SwitchedBean();
        bean.gate.countDown();
        try (SchedulerProbe probe = new SchedulerProbe()) {
            manager.registerScheduledMethods(module, bean);
            probe.advanceTo(30);
            config.setTimerEnabled(false);
            manager.rescheduleBound(module);
            config.setTimerEnabled(true);
            manager.rescheduleBound(module);

            assertThat(probe.liveTriggers()).singleElement().satisfies(work ->
                    assertThat(work.due).as("last run at 9 plus the period").isEqualTo(109));
        }
    }

    @Test
    void aTaskThatIsOffAtLoadStartsWhenAReloadTurnsItOn() throws Exception {
        config.setTimerEnabled(false);
        SwitchedBean bean = new SwitchedBean();
        bean.gate.countDown();
        try (SchedulerProbe probe = new SchedulerProbe()) {
            manager.registerScheduledMethods(module, bean);
            assertThat(manager.getTaskCount(module)).isEqualTo(1);
            probe.advanceTo(200);
            assertThat(probe.queue).isEmpty();

            config.setTimerEnabled(true);
            manager.rescheduleBound(module);
            probe.advanceTo(211);
            assertThat(bean.signals).hasSize(1);
        }
    }

    @Test
    void anUnvalidatedReloadKeepsTheRunningStateAndReportsIt() throws Exception {
        try (SchedulerProbe probe = new SchedulerProbe()) {
            manager.registerScheduledMethods(module, new SwitchedBean());
            config.setTimerEnabled(false);
            ReflectionUtil.setFieldValue(config, "lastInitIncomplete", true);
            ReloadReport report = new ReloadReport();
            manager.rescheduleBound(module, report);

            assertThat(probe.liveTriggers()).hasSize(1);
            assertThat(report.getPartialReasons()).singleElement().asString().contains("switch_kept");
        }
    }

    private static final class Work {
        final Runnable runnable;
        final boolean sync;
        long due;
        boolean cancelled;
        boolean complete;

        Work(Runnable runnable, boolean sync, long due) {
            this.runnable = runnable;
            this.sync = sync;
            this.due = due;
        }
    }

    /** Explicit queue state, not a replica of Paper's scheduler implementation. */
    private final class SchedulerProbe implements AutoCloseable {
        final List<Work> queue = new ArrayList<>();
        final ExecutorService worker = Executors.newSingleThreadExecutor();
        final MockedStatic<Bukkit> bukkit;
        int publicTick;
        int schedulerTick = -1;

        SchedulerProbe() {
            java.util.logging.Logger logger = Bukkit.getLogger();
            PaperBackend backend = mock(PaperBackend.class);
            manager = new TaskManager(new PaperSchedulerEngine(MockBukkit.getMock().getPluginManager().getPlugins()[0],
                    Logger.getAnonymousLogger(), backend));
            bukkit = mockStatic(Bukkit.class);
            bukkit.when(Bukkit::getLogger).thenReturn(logger);
            bukkit.when(Bukkit::getCurrentTick).thenAnswer(call -> publicTick);
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
            when(backend.global(any(), anyLong())).thenAnswer(call -> {
                Consumer<ScheduledTask> callback = call.getArgument(0);
                return add(callback, true, call.getArgument(1));
            });
            when(backend.async(any(), anyLong())).thenAnswer(call -> {
                Consumer<ScheduledTask> callback = call.getArgument(0);
                long nanos = call.getArgument(1);
                return add(callback, false, nanos / 50_000_000L);
            });
        }

        ScheduledTask add(Consumer<ScheduledTask> callback, boolean sync, long delay) {
            ScheduledTask paper = mock(ScheduledTask.class);
            Work work = new Work(() -> callback.accept(paper), sync, schedulerTick + delay);
            queue.add(work);
            doAnswer(call -> { work.cancelled = true; return null; }).when(paper).cancel();
            return paper;
        }

        /** Starts {@code bean}'s first body, which will block, off the probe's own worker; returns once it runs. */
        Future<?> start(Work work, SignalBean bean) throws InterruptedException {
            Future<?> running = CompletableFuture.runAsync(work.runnable);
            assertThat(bean.started.await(5, TimeUnit.SECONDS)).as("the first body started").isTrue();
            return running;
        }

        /** Every async delivery so far, finished or not. */
        List<Work> workers() {
            return queue.stream().filter(work -> !work.sync).toList();
        }

        void triggersOnlyTo(int tick) {
            while (schedulerTick < tick) {
                beginTick(schedulerTick + 1);
                runTriggers();
            }
        }

        void beginTick(int tick) {
            publicTick = tick;
            schedulerTick = tick;
        }

        List<Work> liveTriggers() { return live(true); }
        List<Work> liveWorkers() { return live(false); }

        List<Work> live(boolean sync) {
            List<Work> live = new ArrayList<>();
            for (Work work : queue) {
                if (work.sync == sync && !work.cancelled && !work.complete) {
                    live.add(work);
                }
            }
            return live;
        }

        void runTriggers() {
            for (Work work : liveTriggers()) {
                if (work.due <= schedulerTick) {
                    work.complete = true;
                    work.runnable.run();
                }
            }
        }

        void runWorkers() throws Exception {
            for (Work work : liveWorkers()) {
                if (work.due <= schedulerTick) {
                    worker.submit(work.runnable).get(5, TimeUnit.SECONDS);
                    work.complete = true;
                }
            }
        }

        void advanceTo(int tick) throws Exception {
            while (schedulerTick < tick) {
                beginTick(schedulerTick + 1);
                runTriggers();
                runWorkers();
            }
        }

        @Override
        public void close() {
            manager.cancelAll(module);
            worker.shutdownNow();
            bukkit.close();
        }
    }
}
