package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.layout.Node;
import java.time.Duration;
import net.kyori.adventure.key.Key;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class PanelMotionTest {
    private static final Key GROUP = Key.key("ultitools", "ui/layout/veil");
    private static final Duration FADE = Duration.ofMillis(300);
    private final PanelMotion motion = new PanelMotion();
    private final Player viewer = mock(Player.class);
    private final Runnable send = mock(Runnable.class);

    @Test
    void layoutDurationsControlCooldownWithoutChangingDelivery() {
        var page = Layout.builder(Text.plain("Status")).root(Node.text(Text.plain("Orders")));
        motion.show(viewer, page.build().fadeIn(), send);
        motion.show(viewer, page.fadeIn(Duration.ZERO).build().fadeIn(), send);
        motion.show(viewer, page.fadeIn(Duration.ofMillis(400)).build().fadeIn(), send).run();
        verify(send, times(3)).run();
        verify(viewer).setCooldown(GROUP, 24);
        verify(viewer).setCooldown(GROUP, 32);
        verify(viewer, times(2)).setCooldown(GROUP, 0);
        verifyNoMoreInteractions(viewer);
        assertThatIllegalArgumentException().isThrownBy(() -> page.fadeIn(Duration.ofNanos(-1)).build());
        assertThatIllegalArgumentException().isThrownBy(() -> page.fadeIn(Duration.ofMillis(401)).build());
    }

    @Test
    void defaultFadeSurvivesEightServerCatchUpTicks() {
        var ticks = org.mockito.ArgumentCaptor.forClass(Integer.class);
        motion.show(viewer, FADE, send);
        verify(viewer).setCooldown(eq(GROUP), ticks.capture());
        // Paper sends a zero duration as soon as endTime <= tickCount.
        int endTime = ticks.getValue();
        for (int tick = 1; tick <= 8; tick++) assertThat(endTime).isGreaterThan(tick);
        verifyNoMoreInteractions(viewer);
    }

    @Test
    void replaceBeforeSendingAndIgnoreLateOrRepeatedClose() {
        Runnable old = motion.show(viewer, FADE, send);
        Runnable current = motion.show(viewer, Duration.ofMillis(51), send);
        old.run();
        var order = inOrder(viewer, send);
        order.verify(viewer).setCooldown(GROUP, 24);
        order.verify(send).run();
        order.verify(viewer).setCooldown(GROUP, 0);
        order.verify(viewer).setCooldown(GROUP, 8);
        order.verify(send).run();
        order.verifyNoMoreInteractions();
        current.run();
        current.run();
        verify(viewer, times(2)).setCooldown(GROUP, 0);
        verifyNoMoreInteractions(viewer);
    }

    @Test
    void disconnectForgetsOnlyThisConnectionAndShutdownClearsRemainingOwners() {
        Player other = mock(Player.class);
        Runnable late = motion.show(viewer, FADE, send);
        motion.show(other, Duration.ofMillis(400), send);
        motion.quit(viewer);
        late.run();
        motion.clear();
        verify(viewer).setCooldown(GROUP, 24);
        verify(other).setCooldown(GROUP, 32);
        verify(other).setCooldown(GROUP, 0);
        verifyNoMoreInteractions(viewer, other);
    }

    @Test
    void disabledOrZeroDurationStillSendsWithoutStartingAnotherCooldown() {
        motion.show(viewer, Duration.ZERO, send).run();
        motion.show(viewer, Duration.ofNanos(1), send);
        motion.enabled(false);
        motion.show(viewer, FADE, send).run();
        assertThat(motion.enabled()).isFalse();
        verify(send, times(3)).run();
        verify(viewer).setCooldown(GROUP, 4);
        verify(viewer).setCooldown(GROUP, 0);
        verifyNoMoreInteractions(viewer);
    }

    @Test
    void failedShowReleasesOwnership() {
        doThrow(new IllegalStateException()).when(send).run();
        assertThatIllegalStateException().isThrownBy(() -> motion.show(viewer, FADE, send));
        motion.clear();
        verify(viewer).setCooldown(GROUP, 0);
    }

    @Test
    void absentKeyDefaultsOnAndSwitchPreservesPanelMode() {
        var config = new YamlConfiguration();
        config.set("dialog-panel.mode", "merged");
        assertThat(PanelSettings.read(config, "7.15.0", ignored -> {}).animations()).isTrue();
        config.set("dialog-panel.animations", false);
        var settings = PanelSettings.read(config, "7.15.0", ignored -> {});
        assertThat(settings.animations()).isFalse();
        assertThat(settings.mode()).isEqualTo("merged");
    }
}
