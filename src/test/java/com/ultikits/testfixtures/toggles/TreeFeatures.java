package com.ultikits.testfixtures.toggles;

import com.ultikits.ultitools.annotations.PreDestroy;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.services.PlayerToggle;
import com.ultikits.ultitools.services.PlayerToggles;
import com.ultikits.ultitools.text.Text;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.entity.Player;

/** Third-party code that uses only the public API; a module and an external plugin share it unchanged. */
@Service
public class TreeFeatures {
    /** The latest instance, and what each instance found out while it was cleaned up. */
    public static TreeFeatures latest;
    public static final List<String> CLEANUP = new ArrayList<>();
    /** Stands for somebody who flies when the owner is unloaded. */
    public static Player flying;

    public final PlayerToggles toggles;
    public final PlayerToggle fell;
    public final PlayerToggle fly;

    public TreeFeatures(PlayerToggles toggles) {
        this.toggles = toggles;
        fell = toggles.define("fell-tree", Text.plain("Fell whole trees"), () -> true).register();
        fly = toggles.define("fly", Text.plain("Fly"), () -> false).register();
        latest = this; // NOPMD - the test needs the bean that the container created
    }

    public void cleanUp(String when) {
        if (flying != null) {
            CLEANUP.add(when + ": " + (fly.isOn(flying) ? "land" : "leave alone"));
        }
    }

    @PreDestroy
    void destroy() {
        cleanUp("@PreDestroy");
    }
}
