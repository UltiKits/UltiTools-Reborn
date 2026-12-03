package com.ultikits.testfixtures.hostservices.tasks;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.PostConstruct;
import com.ultikits.ultitools.annotations.PreDestroy;
import com.ultikits.ultitools.annotations.Scheduled;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.ui.UiService;
import org.bukkit.plugin.java.JavaPlugin;

public class HostServicesPlugin extends JavaPlugin {
    public Probe probe;
    public Runnable onDestroy;

    @Service
    public static class Probe {
        public final Scheduler scheduler;
        private final HostServicesPlugin plugin;
        @Autowired(required = false) public UiService ui;
        public int annotatedRuns;

        public Probe(HostServicesPlugin plugin, Scheduler scheduler) {
            this.plugin = plugin;
            this.scheduler = scheduler;
        }

        @PostConstruct
        public void publish() {
            plugin.probe = this;
        }

        @Scheduled(delay = 1, period = 1)
        public void tick() {
            annotatedRuns++;
        }

        @PreDestroy
        public void destroy() {
            if (plugin.onDestroy != null) {
                plugin.onDestroy.run();
            }
        }
    }
}
