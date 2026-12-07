package com.ultikits.ultitools.context;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.logging.Logger;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.manager.DependenceManagers;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.internal.PaperBackend;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.utils.EconomyUtils;

class RootContainerDestructionOrderTest {

    @Test
    void rootSchedulerRetiresAfterTextEngineIsDestroyed(@TempDir Path dataFolder) {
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
            List<Boolean> catalogueDefinedAtRetirement = new ArrayList<>();
            try {
                Messages messages = managers.getContext().getBean(Messages.class);
                MessageKey key = MessageKey.parse("ultitools:command.error.op_required");
                assertTrue(messages.isDefined(key, Locale.ENGLISH));
                ScheduledTask pendingProbe = mock(ScheduledTask.class);
                when(pendingProbe.cancel()).thenAnswer(invocation -> {
                    catalogueDefinedAtRetirement.add(messages.isDefined(key, Locale.ENGLISH));
                    return ScheduledTask.CancelledState.CANCELLED_BY_CALLER;
                });
                doReturn(pendingProbe).when(backend).global(any(), anyLong());
                managers.getContext().getBean(Scheduler.class).global().run(() -> { });
            } finally {
                managers.closeContext();
            }

            assertEquals(List.of(false), catalogueDefinedAtRetirement);
        }
    }
}
