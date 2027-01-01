package com.ultikits.testfixtures.itemnames;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.ui.layout.BuildScope;
import com.ultikits.ultitools.ui.layout.ItemNames;
import com.ultikits.ultitools.ui.layout.Node;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/** Compile the same item naming code from both public entry points. */
public interface ItemNameExamples {
    default Node<Object> row(ItemStack item, BuildScope scope) {
        return Node.<Object>text(ItemNames.of(item, scope)).overflow(Node.Overflow.ELLIPSIS);
    }

    default Component message(ItemStack item, Player viewer) {
        return Component.text("> ").append(ItemNames.of(item, viewer));
    }

    abstract class Module extends UltiToolsPlugin implements ItemNameExamples {}

    class Plugin extends JavaPlugin implements ItemNameExamples {
        @Override public void onEnable() { UltiToolsAPI.connect(this); }
    }
}
