package com.ultikits.testfixtures.startproblems;

import java.util.List;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.annotations.PluginDependency;
import com.ultikits.ultitools.annotations.config.Pattern;
import com.ultikits.ultitools.annotations.config.Range;

/** Modules written with the public API only; a test packs each into a JAR of its own. */
public interface StartProblemModules {
    abstract class Working extends UltiToolsPlugin {
        @Override public boolean registerSelf() { return true; }
    }

    class Good extends Working { }

    class Unnamed extends Working { }

    class ReturnsFalse extends UltiToolsPlugin {
        @Override public boolean registerSelf() { return false; }
    }

    class Throws extends UltiToolsPlugin {
        @Override public boolean registerSelf() {
            throw new IllegalStateException("World 'arena' does not exist. Create it, then restart.\nsecond line");
        }
    }

    /** An exception that fails when it is read. */
    class Unreadable extends RuntimeException {
        private static final long serialVersionUID = 1L;

        @Override public String getMessage() { throw new IllegalStateException("message unavailable"); }

        @Override public synchronized Throwable getCause() { throw new IllegalStateException("cause unavailable"); }
    }

    class ThrowsUnreadable extends UltiToolsPlugin {
        @Override public boolean registerSelf() { throw new Unreadable(); }
    }

    class ThrowsWhenBuilt extends Working {
        public ThrowsWhenBuilt() {
            throw new IllegalStateException("cannot open jdbc:mysql://shop:hunter2@db.local/shop");
        }
    }

    class NoMain { }

    class BadConfig extends Working {
        @Override public List<AbstractConfigEntity> getAllConfigs() { return List.of(new Homes()); }
    }

    @ConfigEntity("config/home.yml")
    class Homes extends AbstractConfigEntity {
        @ConfigEntry @Range(min = 1, max = 10) public int maxHomes = 3;

        public Homes() { super("config/home.yml"); }
    }

    class BadLogin extends Working {
        @Override public List<AbstractConfigEntity> getAllConfigs() { return List.of(new Login()); }
    }

    /** A secret-shaped key on a field with a plain name. */
    @ConfigEntity("config/login.yml")
    class Login extends AbstractConfigEntity {
        @ConfigEntry(path = "mysql.password") @Pattern(regex = "[a-z]+") public String entry = "changeme";

        public Login() { super("config/login.yml"); }
    }

    @PluginDependency(depends = "BadConfig")
    class NeedsBadConfig extends Working { }

    @PluginDependency(depends = "NotInstalled")
    class NeedsMissing extends Working { }

    @PluginDependency(depends = "NeedsMissing")
    class NeedsNeedsMissing extends Working { }

    @PluginDependency(depends = "LoopB")
    class LoopA extends Working { }

    @PluginDependency(depends = "LoopA")
    class LoopB extends Working { }

    /** In the loop as well, over a second way round: LoopA, LoopC, LoopB, LoopA. */
    @PluginDependency(softDepends = "LoopA", loadBefore = "LoopB")
    class LoopC extends Working { }

    @PluginDependency(softDepends = "LoopA")
    class AfterLoop extends Working { }

    @PluginDependency(depends = "LoopB")
    class NeedsLoop extends Working { }
}
