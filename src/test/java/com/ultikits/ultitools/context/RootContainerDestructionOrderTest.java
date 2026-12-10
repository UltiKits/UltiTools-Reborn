package com.ultikits.ultitools.context;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.annotations.PreDestroy;
import com.ultikits.ultitools.manager.DependenceManagers;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.internal.PaperBackend;
import com.ultikits.ultitools.utils.EconomyUtils;
import com.ultikits.ultitools.utils.ReflectionUtil;

class RootContainerDestructionOrderTest {

    @Test
    void rootSchedulerIsTheLastBeanToRetire(@TempDir Path dataFolder) {
        UltiTools plugin = mock(UltiTools.class);
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        when(plugin.getDataFolder()).thenReturn(dataFolder.toFile());
        when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        PaperBackend backend = mock(PaperBackend.class);
        when(backend.global(any(), anyLong())).thenAnswer(invocation -> mock(ScheduledTask.class));
        PluginManager pluginManager = mock(PluginManager.class);

        try (MockedStatic<PaperBackend> backends = mockStatic(PaperBackend.class);
             MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
             MockedStatic<EconomyUtils> economy = mockStatic(EconomyUtils.class)) {
            backends.when(() -> PaperBackend.live(plugin)).thenReturn(backend);
            bukkit.when(Bukkit::getPluginManager).thenReturn(pluginManager);
            DependenceManagers managers = new DependenceManagers(plugin, getClass().getClassLoader());
            SimpleContainer root = managers.getContext();
            List<Long> completedAtRetirement = new ArrayList<>();
            AtomicLong completedHooks = new AtomicLong();
            Logger lifecycleLogger = Logger.getLogger(SimpleContainer.class.getName());
            Level previousLevel = lifecycleLogger.getLevel();
            Handler observer = mock(Handler.class);
            long closingThread = Thread.currentThread().threadId();
            doAnswer(invocation -> {
                LogRecord record = invocation.getArgument(0);
                if (record.getLongThreadID() == closingThread
                        && record.getMessage().startsWith("Invoked @PreDestroy method: ")) {
                    completedHooks.incrementAndGet();
                }
                return null;
            }).when(observer).publish(any(LogRecord.class));

            long rootHooks;
            try {
                rootHooks = root.getSingletonValues().stream()
                        .flatMap(bean -> ReflectionUtil.getAllMethods(bean.getClass()).stream())
                        .filter(method -> method.isAnnotationPresent(PreDestroy.class))
                        .count();
                assertTrue(rootHooks > 1, "The root must have a destruction hook besides the scheduler");
                ScheduledTask pendingProbe = mock(ScheduledTask.class);
                when(pendingProbe.cancel()).thenAnswer(invocation -> {
                    completedAtRetirement.add(completedHooks.get());
                    return ScheduledTask.CancelledState.CANCELLED_BY_CALLER;
                });
                doReturn(pendingProbe).when(backend).global(any(), anyLong());
                root.getBean(Scheduler.class).global().run(() -> { });
            } finally {
                lifecycleLogger.addHandler(observer);
                lifecycleLogger.setLevel(Level.FINE);
                try {
                    managers.closeContext();
                } finally {
                    lifecycleLogger.removeHandler(observer);
                    lifecycleLogger.setLevel(previousLevel);
                }
            }

            assertEquals(rootHooks, completedHooks.get());
            assertEquals(List.of(rootHooks - 1), completedAtRetirement);
        }
    }
}
