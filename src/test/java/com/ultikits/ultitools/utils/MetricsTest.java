package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.TaskContext;
import com.ultikits.ultitools.scheduling.internal.FrameworkScheduling;
import java.nio.file.Path;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

class MetricsTest {
    @Test
    void metricsTimerHandsSubmissionToTheGlobalContext(@TempDir Path plugins) {
        JavaPlugin plugin = mock(JavaPlugin.class);
        when(plugin.getDataFolder()).thenReturn(plugins.resolve("MetricsHost").toFile());
        when(plugin.isEnabled()).thenReturn(true);
        Scheduler scheduler = mock(Scheduler.class);
        TaskContext global = mock(TaskContext.class);
        when(scheduler.global()).thenReturn(global);
        FrameworkScheduling.install(scheduler);
        try (var timers = mockConstruction(ScheduledThreadPoolExecutor.class)) {
            Metrics metrics = new Metrics(plugin, 1);
            try {
                assertThat(timers.constructed()).hasSize(1);
                ScheduledThreadPoolExecutor timer = timers.constructed().getFirst();
                ArgumentCaptor<Runnable> tick = ArgumentCaptor.forClass(Runnable.class);
                verify(timer).schedule(tick.capture(), anyLong(), eq(TimeUnit.MILLISECONDS));
                verifyNoInteractions(global);
                tick.getValue().run();
                verify(global).run(any(Runnable.class));
            } finally {
                metrics.shutdown();
            }
        } finally {
            FrameworkScheduling.uninstall(scheduler);
        }
    }
}
