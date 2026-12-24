package com.ultikits.ultitools.services.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.RejectedExecutionException;

import com.destroystokyo.paper.profile.PlayerProfile;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.ultikits.testfixtures.offlineplayers.NameOnlyMailService;
import com.ultikits.testfixtures.offlineplayers.WelcomeGifts;
import com.ultikits.ultitools.scheduling.ManualScheduler;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.TaskContext;
import com.ultikits.ultitools.services.PlayerLookup;

import io.papermc.paper.configuration.ServerConfiguration;

class QueuedPlayerLookupTest {
    private final ManualScheduler.Engine engine = new ManualScheduler.Engine();
    private final Server server = mock(Server.class);
    private final ServerConfiguration configuration = mock(ServerConfiguration.class);
    private final List<Thread> workers = new ArrayList<>();
    private final PlayerLookup players = new QueuedPlayerLookup(engine.scheduler("ultitools"));
    private Object previousServer;

    @BeforeEach
    void authenticatingServer() throws Exception {
        previousServer = swapServer(server);
        when(server.getServerConfig()).thenReturn(configuration);
        when(configuration.isProxyOnlineMode()).thenReturn(true);
        // What Paper does for a name that no account has, or when the profile service is down.
        when(server.getOfflinePlayer(anyString())).thenAnswer(call -> {
            workers.add(Thread.currentThread());
            return player(offlineId(call.getArgument(0)));
        });
    }

    @AfterEach
    void restore() throws Exception {
        engine.close();
        swapServer(previousServer);
    }

    // Lookups run on another thread, where a Mockito static mock would not apply.
    private static Object swapServer(Object replacement) throws ReflectiveOperationException {
        Field field = Bukkit.class.getDeclaredField("server");
        field.setAccessible(true); // NOPMD - Bukkit.setServer refuses a replacement.
        Object previous = field.get(null);
        field.set(null, replacement);
        return previous;
    }

    private static OfflinePlayer player(UUID id) {
        OfflinePlayer player = mock(OfflinePlayer.class);
        when(player.getUniqueId()).thenReturn(id);
        return player;
    }

    private static UUID offlineId(String name) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
    }

    private OfflinePlayer account(String name) {
        OfflinePlayer account = player(UUID.randomUUID());
        when(server.getOfflinePlayer(name)).thenAnswer(call -> {
            workers.add(Thread.currentThread());
            return account;
        });
        workers.clear();
        return account;
    }

    private static <T> T now(CompletionStage<T> stage) {
        CompletableFuture<T> future = stage.toCompletableFuture();
        assertThat(future).isDone();
        return future.join();
    }

    private void work() {
        engine.elapseAsync(Duration.ZERO);
    }

    @Test
    void onlineAndCachedPlayersAnswerAtOnceWithoutALookup() {
        Player online = mock(Player.class);
        OfflinePlayer cached = player(UUID.randomUUID());
        when(server.getPlayerExact("Online")).thenReturn(online);
        when(server.getOfflinePlayerIfCached("Cached")).thenReturn(cached);
        assertThat(now(players.find("Online"))).containsSame(online);
        assertThat(now(players.find("Cached"))).containsSame(cached);
        verify(server, never()).getOfflinePlayer(anyString());
    }

    @Test
    void anUncachedNameIsLookedUpOffTheCallingThread() {
        OfflinePlayer account = account("Remote");
        var found = players.find("Remote");
        assertThat(found.toCompletableFuture()).isNotDone();
        assertThat(workers).isEmpty();
        work();
        assertThat(now(found)).containsSame(account);
        assertThat(workers).hasSize(1).doesNotContain(Thread.currentThread());
    }

    @Test
    void anAuthenticatingServerDoesNotPassOffAMadeUpUuidAsAPlayer() {
        var found = players.find("Nobody");
        work();
        assertThat(now(found)).isEmpty();
    }

    @Test
    void withoutAuthenticationEveryNameHasItsOfflineUuid() {
        when(configuration.isProxyOnlineMode()).thenReturn(false);
        var found = players.find("Local");
        work();
        assertThat(now(found)).get().extracting(OfflinePlayer::getUniqueId).isEqualTo(offlineId("Local"));
    }

    @Test
    void aBlankNameFindsNobodyAndAMissingNameIsRejected() {
        assertThat(now(players.find(" "))).isEmpty();
        assertThatThrownBy(() -> players.find(null)).isInstanceOf(NullPointerException.class);
        verify(server, never()).getPlayerExact(any());
    }

    @Test
    void lookupsWaitForEachOtherAndAFailureDoesNotStopTheNext() {
        Queue<CompletableFuture<Object>> submitted = new ArrayDeque<>();
        TaskContext async = mock(TaskContext.class);
        Scheduler scheduler = mock(Scheduler.class);
        when(scheduler.async()).thenReturn(async);
        when(async.supply(any())).thenAnswer(call -> {
            submitted.add(new CompletableFuture<>());
            return submitted.element();
        });
        PlayerLookup queued = new QueuedPlayerLookup(scheduler);
        var first = queued.find("First").toCompletableFuture();
        var second = queued.find("Second").toCompletableFuture();
        assertThat(submitted).hasSize(1);
        submitted.remove().completeExceptionally(new IllegalStateException("lookup failed"));
        assertThatThrownBy(first::join).hasCauseInstanceOf(IllegalStateException.class);
        assertThat(submitted).hasSize(1);
        submitted.remove().complete(Optional.empty());
        assertThat(now(second)).isEmpty();
    }

    @Test
    void afterShutdownTheStageFailsInsteadOfTheCall() {
        engine.unload("ultitools");
        assertThatThrownBy(players.find("Late").toCompletableFuture()::join)
                .hasCauseInstanceOf(RejectedExecutionException.class);
    }

    @Test
    void aThirdPartyCanMailAPlayerItOnlyKnowsByName() {
        OfflinePlayer account = account("Remote");
        UUID id = account.getUniqueId();
        PlayerProfile profile = mock(PlayerProfile.class);
        when(profile.getName()).thenReturn("Remote");
        when(server.createProfile(id)).thenReturn(profile);
        when(server.getOfflinePlayer(id)).thenReturn(account);
        NameOnlyMailService mail = new NameOnlyMailService();
        WelcomeGifts gifts = new WelcomeGifts(players, mail, engine.scheduler("harbour"));
        gifts.give("Remote");
        gifts.give("Nobody");
        when(server.getOfflinePlayerIfCached("Remote")).thenReturn(account); // Paper caches the answer.
        engine.advanceTicks(2);
        assertThat(gifts.replies()).containsExactlyInAnyOrder("sent", "nobody is called Nobody");
        assertThat(mail.stored()).containsExactly("Harbour > Remote: Welcome/A gift for you");
    }

    @Test
    void theContinuationDoesNotRunOnceItsOwnerIsUnloaded() {
        NameOnlyMailService mail = new NameOnlyMailService();
        WelcomeGifts gifts = new WelcomeGifts(players, mail, engine.scheduler("harbour"));
        gifts.give("Nobody");
        engine.unload("harbour");
        engine.advanceTicks(2);
        assertThat(workers).hasSize(1);
        assertThat(gifts.replies()).isEmpty();
    }
}
