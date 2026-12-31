package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.*;
import com.ultikits.ultitools.ui.layout.*;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.*;

class ServerOrThemeTest {
    private static final Text TITLE = Text.plain("Visit");

    static final class Module extends UltiToolsPlugin {
        static Confirm question() {
            return Confirm.builder(TITLE).theme(Theme.serverOr(Theme.DARK)).build();
        }
        @Override public boolean registerSelf() { question(); return true; }
    }

    static final class Plugin extends JavaPlugin {
        static Layout<Void> page() {
            return Layout.<Void>builder(TITLE).theme(Theme.serverOr(Theme.DARK)).root(Node.text(TITLE)).build();
        }
        @Override public void onEnable() { UltiToolsAPI.connect(this); page(); }
        @Override public void onDisable() { UltiToolsAPI.disconnect(this); }
    }

    @Test void bothEntryPointsRetainTheFallbackAndItsSelectionPolicy() {
        var theme = Module.question().explicitTheme();
        assertThat(theme).isEqualTo(Plugin.page().theme()).isNotEqualTo(Theme.DARK)
                .isNotEqualTo(Theme.serverOr(Theme.LIGHT)).isEqualTo(theme.toBuilder().build());
        assertThat(theme.background()).isEqualTo(Theme.DARK.background());
        assertThat(theme.text()).isEqualTo(Theme.DARK.text());
        assertThat(theme.accent()).isEqualTo(Theme.DARK.accent());
        assertThatNullPointerException().isThrownBy(() -> Theme.serverOr(null));
    }
}
