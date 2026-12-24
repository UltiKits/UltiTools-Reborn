package com.ultikits.ultitools.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

import java.util.UUID;

import com.destroystokyo.paper.profile.PlayerProfile;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import com.ultikits.testfixtures.offlineplayers.NameOnlyMailService;
import com.ultikits.ultitools.services.impl.NoOpGameMailService;

/** Mail by UUID through services that only implement the name-based methods. */
class GameMailServiceByUuidTest {
    private final UUID id = UUID.randomUUID();
    private final NameOnlyMailService service = new NameOnlyMailService();
    private final OfflinePlayer receiver = player(id);
    private final PlayerProfile profile = mock(PlayerProfile.class);
    private MockedStatic<Bukkit> bukkit;
    private String cachedName = "Alex";

    @BeforeEach
    void receiverIsInTheProfileCache() {
        bukkit = mockStatic(Bukkit.class);
        // The receiver never joined, so the server has no player file and no name for this object.
        bukkit.when(() -> Bukkit.getOfflinePlayer(any(UUID.class))).thenReturn(receiver);
        bukkit.when(() -> Bukkit.createProfile(id)).thenReturn(profile);
        when(profile.completeFromCache()).thenAnswer(call -> {
            when(profile.getName()).thenReturn(cachedName);
            return cachedName != null;
        });
        bukkit.when(() -> Bukkit.getOfflinePlayerIfCached("Alex")).thenReturn(receiver);
    }

    @AfterEach
    void neverAsksTheNetwork() {
        bukkit.verify(() -> Bukkit.getOfflinePlayer(anyString()), never());
        bukkit.close();
    }

    private static OfflinePlayer player(UUID id) {
        OfflinePlayer player = mock(OfflinePlayer.class);
        when(player.getUniqueId()).thenReturn(id);
        return player;
    }

    private MailResult send(ItemStack... items) {
        return service.sendMailTo(null, "Harbour", id, "Welcome", "Hello", items);
    }

    @Test
    void sendsUnderTheReceiversNameWithAndWithoutItems() {
        assertThat(send()).isEqualTo(MailResult.SENT);
        assertThat(send((ItemStack[]) null)).isEqualTo(MailResult.SENT);
        assertThat(send(mock(ItemStack.class), mock(ItemStack.class))).isEqualTo(MailResult.SENT);
        assertThat(service.sendSystemMailTo(id, "Restart", "Soon")).isEqualTo(MailResult.SENT);
        assertThat(service.stored()).containsExactly("Harbour > Alex: Welcome/Hello", "Harbour > Alex: Welcome/Hello",
                "Harbour > Alex: Welcome/Hello +2", "system > Alex: Restart/Soon");
    }

    @Test
    void sendsNothingWhenSomeoneElseHasTakenTheName() {
        OfflinePlayer newOwner = player(UUID.randomUUID());
        bukkit.when(() -> Bukkit.getOfflinePlayerIfCached("Alex")).thenReturn(newOwner);
        assertNobodyFound();
    }

    @Test
    void sendsNothingWhenTheNameCannotBeConfirmed() {
        bukkit.when(() -> Bukkit.getOfflinePlayerIfCached("Alex")).thenReturn(null);
        assertNobodyFound();
    }

    @Test
    void sendsNothingWhenTheUuidIsNotCached() {
        cachedName = null;
        assertNobodyFound();
    }

    private void assertNobodyFound() {
        assertThat(send(mock(ItemStack.class))).isEqualTo(MailResult.UNKNOWN_RECEIVER);
        assertThat(service.sendSystemMailTo(id, "Restart", "Soon")).isEqualTo(MailResult.UNKNOWN_RECEIVER);
        assertThat(service.stored()).isEmpty();
    }

    @Test
    void reportsAFalseFromTheMailServiceAsRefused() {
        service.refuseEverything();
        assertThat(send()).isEqualTo(MailResult.REFUSED);
        assertThat(service.sendSystemMailTo(id, "Restart", "Soon")).isEqualTo(MailResult.REFUSED);
    }

    @Test
    void reportsThatNoMailServiceIsInstalled() {
        GameMailService none = new NoOpGameMailService();
        assertThat(none.sendMailTo(null, "Harbour", id, "Welcome", "Hello")).isEqualTo(MailResult.UNAVAILABLE);
        assertThat(none.sendSystemMailTo(id, "Restart", "Soon")).isEqualTo(MailResult.UNAVAILABLE);
    }

    @Test
    void rejectsAMissingReceiver() {
        assertThatThrownBy(() -> service.sendMailTo(null, "Harbour", null, "Welcome", "Hello"))
                .isInstanceOf(NullPointerException.class).hasMessage("receiverUuid");
    }
}
