package com.ultikits.testfixtures.startproblems;

import java.util.List;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.annotations.PluginDependency;
import com.ultikits.ultitools.annotations.config.Range;

/** Modules written with the public API only; a test packs each into a JAR of its own. */
public final class StartProblemModules {
    private StartProblemModules() {
        // Holds the module classes.
    }

    public abstract static class Working extends UltiToolsPlugin {
        @Override public boolean registerSelf() { return true; }
    }

    public static class Good extends Working { }

    public static class Unnamed extends Working { }

    public static class ReturnsFalse extends UltiToolsPlugin {
        @Override public boolean registerSelf() { return false; }
    }

    public static class Throws extends UltiToolsPlugin {
        @Override public boolean registerSelf() {
            throw new IllegalStateException("World 'arena' does not exist. Create it, then restart.\nsecond line");
        }
    }

    public static class ThrowsWhenBuilt extends Working {
        public ThrowsWhenBuilt() {
            throw new IllegalStateException("cannot open jdbc:mysql://shop:hunter2@db.local/shop");
        }
    }

    public static class NoMain { }

    public static class BadConfig extends Working {
        @Override public List<AbstractConfigEntity> getAllConfigs() { return List.of(new Homes()); }
    }

    @ConfigEntity("config/home.yml")
    public static class Homes extends AbstractConfigEntity {
        @ConfigEntry @Range(min = 1, max = 10) public int maxHomes = 3;

        public Homes() { super("config/home.yml"); }
    }

    @PluginDependency(depends = "BadConfig")
    public static class NeedsBadConfig extends Working { }

    @PluginDependency(depends = "NotInstalled")
    public static class NeedsMissing extends Working { }

    @PluginDependency(depends = "NeedsMissing")
    public static class NeedsNeedsMissing extends Working { }

    @PluginDependency(depends = "LoopB")
    public static class LoopA extends Working { }

    @PluginDependency(depends = "LoopA")
    public static class LoopB extends Working { }

    /** In the loop as well, over a second way round: LoopA, LoopC, LoopB, LoopA. */
    @PluginDependency(softDepends = "LoopA", loadBefore = "LoopB")
    public static class LoopC extends Working { }

    @PluginDependency(softDepends = "LoopA")
    public static class AfterLoop extends Working { }

    @PluginDependency(depends = "LoopB")
    public static class NeedsLoop extends Working { }
}
