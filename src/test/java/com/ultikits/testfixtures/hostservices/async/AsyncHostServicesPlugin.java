package com.ultikits.testfixtures.hostservices.async;

import com.ultikits.ultitools.annotations.Scheduled;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.scheduling.Scheduler;
import java.util.concurrent.atomic.AtomicInteger;
import org.bukkit.plugin.java.JavaPlugin;

public class AsyncHostServicesPlugin extends JavaPlugin {
    public final AtomicInteger annotatedRuns = new AtomicInteger();
    public Scheduler scheduler;

    @Service
    public static class Probe {
        private final AsyncHostServicesPlugin plugin;

        public Probe(AsyncHostServicesPlugin plugin, Scheduler scheduler) {
            this.plugin = plugin;
            this.plugin.scheduler = scheduler;
        }

        @Scheduled(delay = 1, period = 1, async = true)
        public void tick() {
            plugin.annotatedRuns.incrementAndGet();
        }
    }
}
