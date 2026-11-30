package com.ultikits.testfixtures.externalscan;

import org.bukkit.plugin.java.JavaPlugin;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.Configuration;
import com.ultikits.ultitools.annotations.PostConstruct;
import com.ultikits.ultitools.annotations.PreDestroy;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.annotations.Table;

/** A configuration that needs a closeable component during the component scan. */
public class ScanLifecyclePlugin extends JavaPlugin {
    public int componentsCreated;
    public int componentsDestroyed;
    public Runnable duringScan = () -> {};
    public Runnable duringDestroy = () -> {};

    @Table("scan_lifecycle_visits")
    public static class Visit extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;
    }

    @Configuration
    public static class Startup {
        @Autowired private Resource resource;

        @PostConstruct
        public void start() {
            resource.owner.duringScan.run();
        }
    }

    @Service
    public static class Resource {
        private final ScanLifecyclePlugin owner;

        public Resource(ScanLifecyclePlugin owner) {
            this.owner = owner;
            owner.componentsCreated++;
        }

        @PreDestroy
        public void close() {
            owner.componentsDestroyed++;
            owner.duringDestroy.run();
        }
    }
}
