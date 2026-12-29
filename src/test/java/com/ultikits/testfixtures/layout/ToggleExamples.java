package com.ultikits.testfixtures.layout;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.UiIcon;
import com.ultikits.ultitools.ui.layout.Controls;
import com.ultikits.ultitools.ui.layout.Node;
import com.ultikits.ultitools.ui.layout.Theme;
import com.ultikits.ultitools.ui.layout.TogglePart;
import org.bukkit.plugin.java.JavaPlugin;

/** Compile the same page code from both public entry points. */
interface ToggleExamples {
    record Toggle(boolean on) {}

    default Node<Toggle> square(Text name, boolean on) {
        return Controls.toggle(name, on, Toggle::new)
                .style(TogglePart.TRACK, (s, st) -> s.radius(0).fill(st.on() ? 0x246BCE : 0x808080))
                .style(TogglePart.THUMB, (s, st) -> s.radius(0));
    }

    default Node<Toggle> illustrated(Text name, boolean on, UiIcon sun, UiIcon moon) {
        return Controls.toggle(name, on, Toggle::new)
                .render(TogglePart.THUMB, ctx -> new Node.Icon<>(ctx.state().on() ? sun : moon, 8));
    }

    default Theme theme() {
        return Theme.LIGHT.toBuilder().style(TogglePart.TRACK, (s, st) -> s.radius(0)).build();
    }

    abstract class Module extends UltiToolsPlugin implements ToggleExamples {}

    class Plugin extends JavaPlugin implements ToggleExamples {
        @Override public void onEnable() { UltiToolsAPI.connect(this); }
    }
}
