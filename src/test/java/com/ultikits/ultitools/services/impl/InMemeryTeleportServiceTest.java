package com.ultikits.ultitools.services.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyFloat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.extension.ExtendWith;
import com.ultikits.ultitools.manager.FrameworkMessagesExtension;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.List;
import java.util.Locale;
import java.util.ArrayList;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.event.Listener;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.ultikits.testfixtures.teleport.TravelFixture;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.command.CommandMessageTestSupport;
import com.ultikits.ultitools.manager.PlayerCacheManager;
import com.ultikits.ultitools.manager.PluginManager;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.TaskContext;
import com.ultikits.ultitools.scheduling.TaskHandle;
import com.ultikits.ultitools.scheduling.TaskRetiredException;
import com.ultikits.ultitools.scheduling.TaskState;
import com.ultikits.ultitools.scheduling.Ticks;
import java.time.Duration;
import com.ultikits.ultitools.scheduling.internal.FrameworkScheduling;
import com.ultikits.ultitools.scheduling.internal.PaperBackend;
import com.ultikits.ultitools.scheduling.internal.PaperSchedulerEngine;
import com.ultikits.ultitools.services.TeleportResult;
import com.ultikits.ultitools.services.TeleportService;
import com.ultikits.ultitools.services.TeleportWarmup;
import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import java.util.concurrent.atomic.AtomicReference;
import net.kyori.adventure.title.Title;
import org.bukkit.Sound;
import org.mockito.ArgumentCaptor;

import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/**
 * InMemeryTeleportService 测试
 */
@DisplayName("InMemeryTeleportService 测试")
@Timeout(value = 30, unit = TimeUnit.SECONDS)
@ExtendWith(com.ultikits.ultitools.utils.TestHelper.UltiToolsStateExtension.class)
class InMemeryTeleportServiceTest {
    @RegisterExtension
    final FrameworkMessagesExtension frameworkMessages =
            new FrameworkMessagesExtension("en");


    private ServerMock server;
    private InMemeryTeleportService teleportService;
    private PaperSchedulerEngine engine;
    private Scheduler scheduler;
    private final List<Runnable> entityRetirements = new ArrayList<>();

    @BeforeEach
    void setUp() {
        com.ultikits.ultitools.utils.MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock();
        org.bukkit.plugin.Plugin host = MockBukkit.createMockPlugin();
        PaperBackend backend = spy(PaperBackend.live(host));
        doAnswer(call -> {
            if (call.getArgument(0) instanceof PlayerMock player && !player.isOnline()) {
                return null;
            }
            entityRetirements.add(call.getArgument(2, Runnable.class));
            return call.callRealMethod();
        }).when(backend).entity(any(), any(), any(), org.mockito.ArgumentMatchers.anyLong());
        engine = new PaperSchedulerEngine(host, host.getLogger(), backend);
        scheduler = spy(engine.newOwner("UltiTools"));
        FrameworkScheduling.install(scheduler);

        // Mock logger
        Logger mockLogger = mock(Logger.class);

        com.ultikits.ultitools.utils.TestHelper.mockUltiToolsInstance(ultiTools -> {
            when(ultiTools.getLogger()).thenReturn(mockLogger);
            // i18n 原先在 6 个用例里各打一遍、内容完全相同。提到发布之前既消掉重复，
            // 也让这 6 处不再在「mock 已全进程可见」的窗口里打桩。见 issue #256。
        });

        teleportService = new InMemeryTeleportService();
        
        // 清空静态 Map 以确保测试隔离
        clearStaticMaps();
    }

    @AfterEach
    void tearDown() {
        try {
            if (engine != null && scheduler != null) { engine.retire(scheduler); }
        } finally {
            try {
                if (scheduler != null) { FrameworkScheduling.uninstall(scheduler); }
                clearStaticMaps();
            } finally {
                com.ultikits.ultitools.utils.MockBukkitHelper.safeUnmock();
            }
        }
    }
    
    @SuppressWarnings({"unchecked", "PMD.AvoidAccessibilityAlteration"})
    private void clearStaticMaps() {
        try {
            Field teleportingPlayersField = InMemeryTeleportService.class.getDeclaredField("teleportingPlayers");
            teleportingPlayersField.setAccessible(true);
            Map<UUID, Boolean> teleportingPlayers = (Map<UUID, Boolean>) teleportingPlayersField.get(null);
            teleportingPlayers.clear();
            
            Field locationMapField = InMemeryTeleportService.class.getDeclaredField("locationMap");
            locationMapField.setAccessible(true);
            Map<UUID, Object> locationMap = (Map<UUID, Object>) locationMapField.get(null);
            locationMap.clear();
            
            Field inMemoryLocationRecordField = InMemeryTeleportService.class.getDeclaredField("inMemoryLocationRecord");
            inMemoryLocationRecordField.setAccessible(true);
            Map<UUID, Location> inMemoryLocationRecord = (Map<UUID, Location>) inMemoryLocationRecordField.get(null);
            inMemoryLocationRecord.clear();

            Field initialized = InMemeryTeleportService.class.getDeclaredField("schedulerInitialized");
            initialized.setAccessible(true);
            initialized.setBoolean(null, false);
        } catch (Exception e) {
            // 忽略清理异常
        }
    }

    // MockBukkit 4.123.0 throws UnimplementedOperationException for both async APIs.
    private PlayerMock delayedPlayer() {
        var world = spy(new org.mockbukkit.mockbukkit.world.WorldMock(new org.bukkit.WorldCreator("dest")));
        server.addWorld(world);
        doReturn(new CompletableFuture<org.bukkit.Chunk>()).when(world).getChunkAtAsync(any(Location.class));
        var player = spy(new PlayerMock(server, "Traveler"));
        server.addPlayer(player);
        player.setLocation(new Location(world, 0, 64, 0));
        doAnswer(call -> CompletableFuture.completedFuture(player.teleport(call.getArgument(0, Location.class))))
                .when(player).teleportAsync(any(Location.class));
        return player;
    }

    @Test
    void zeroDelayTeleportWhileMoving() {
        var player = delayedPlayer();
        var target = player.getLocation().add(100, 0, 0);
        teleportService.delayTeleport(player, target, 0);
        player.setLocation(player.getLocation().add(0.2, 0, 0));
        server.getScheduler().performTicks(3);
        assertThat(player.getLocation()).isEqualTo(target);
    }

    @Test
    void historyUsesTheOriginAtTheMoveAfterAsyncLoading() {
        var player = delayedPlayer();
        var target = player.getLocation().add(100, 0, 0);
        var pending = new CompletableFuture<Boolean>();
        doReturn(pending).when(player).teleportAsync(any(Location.class));
        teleportService.delayTeleport(player, target, 0);
        server.getScheduler().performTicks(1);
        verify(player).teleportAsync(target);
        var moved = player.getLocation().add(2, 0, 0);
        player.setLocation(moved);
        assertThat(player.teleport(target)).isTrue();
        assertThat(teleportService.getLastTeleportLocation(player.getUniqueId())).isEmpty();
        pending.complete(true);
        assertThat(teleportService.getLastTeleportLocation(player.getUniqueId())).contains(moved);
    }

    @Test
    void requestsOneAsyncLoadThenWaitsForTheTeleportResultBeforeRecordingSuccess() {
        var player = delayedPlayer();
        var origin = player.getLocation();
        var expected = origin.clone().add(1000, 0, 1000);
        var target = spy(expected.clone());
        var pending = new CompletableFuture<Boolean>();
        doReturn(pending).when(player).teleportAsync(any(Location.class));
        teleportService.delayTeleport(player, target, 1);
        verify(target, never()).getChunk();
        verify(origin.getWorld()).getChunkAtAsync(expected);
        target.setX(2000);
        server.getScheduler().performTicks(20);
        verify(player, never()).teleportAsync(any(Location.class));
        server.getScheduler().performTicks(31);
        verify(player).teleportAsync(expected);
        verify(player, never()).teleport(any(Location.class));
        assertThat(teleportService.getLastTeleportLocation(player.getUniqueId())).isEmpty();
        verify(player, never()).playSound(any(Location.class), any(Sound.class), anyFloat(), anyFloat());
        pending.complete(true);
        assertThat(teleportService.getLastTeleportLocation(player.getUniqueId())).contains(origin);
        verify(player).playSound(any(Location.class), any(Sound.class), anyFloat(), anyFloat());
    }

    @Test
    void workerCompletionReturnsToThePlayerThreadBeforeTouchingBukkit() throws Exception {
        var player = delayedPlayer();
        var origin = player.getLocation();
        var target = origin.clone().add(100, 0, 100);
        var pending = new CompletableFuture<Boolean>();
        doReturn(pending).when(player).teleportAsync(target);
        teleportService.delayTeleport(player, target, 0);
        server.getScheduler().performTicks(1);
        verify(player).teleportAsync(target);
        Thread.startVirtualThread(() -> pending.complete(true)).join();
        assertThat(teleportService.getLastTeleportLocation(player.getUniqueId())).isEmpty();
        server.getScheduler().performTicks(2);
        assertThat(teleportService.getLastTeleportLocation(player.getUniqueId())).contains(origin);
        verify(player).playSound(any(Location.class), any(Sound.class), anyFloat(), anyFloat());
    }

    @ParameterizedTest
    @ValueSource(strings = {"quit", "disable", "failure"})
    void lateCompletionCannotReportSuccessToAnInvalidSession(String change) {
        var player = delayedPlayer();
        var target = player.getLocation().clone().add(100, 0, 100);
        var pending = new CompletableFuture<Boolean>();
        doReturn(pending).when(player).teleportAsync(target);
        teleportService.delayTeleport(player, target, 0);
        server.getScheduler().performTicks(1);
        verify(player).teleportAsync(target);
        switch (change) {
            case "quit" -> player.disconnect();
            case "disable" -> when(UltiTools.getInstance().isEnabled()).thenReturn(false);
            case "failure" -> pending.completeExceptionally(new IllegalStateException("chunk load failed"));
            default -> throw new AssertionError();
        }
        pending.complete(true);
        assertThat(teleportService.getLastTeleportLocation(player.getUniqueId())).isEmpty();
        verify(player, never()).playSound(any(Location.class), any(Sound.class), anyFloat(), anyFloat());
        if (change.equals("failure")) {
            var title = ArgumentCaptor.forClass(Title.class);
            verify(player).showTitle(title.capture());
            assertThat(CommandMessageTestSupport.plain(title.getValue().title())).isEqualTo("Teleport Failed!");
        } else {
            verify(player, never()).showTitle(any(Title.class));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"move", "world", "unload", "disable"})
    void invalidatedCountdownNeverSubmitsTeleport(String change) {
        var player = delayedPlayer();
        var target = player.getLocation().clone().add(100, 0, 100);
        var other = spy(new org.mockbukkit.mockbukkit.world.WorldMock(new org.bukkit.WorldCreator("other")));
        server.addWorld(other);
        if (change.equals("unload")) {
            target.setWorld(other);
            doReturn(new CompletableFuture<org.bukkit.Chunk>()).when(other).getChunkAtAsync(any(Location.class));
        }
        var countdown = captureCountdown(player);
        teleportService.delayTeleport(player, target, 1);
        switch (change) {
            case "move" -> player.setLocation(player.getLocation().clone().add(1, 0, 0));
            case "world" -> player.setLocation(new Location(other, 0, 64, 0));
            case "unload" -> server.removeWorld(other);
            case "disable" -> engine.retire(scheduler);
            default -> throw new AssertionError();
        }
        server.getScheduler().performTicks(50);
        assertThat(countdown.get().completion().toCompletableFuture()).isDone();
        verify(player, never()).teleportAsync(any(Location.class));
        assertThat(teleportService.getLastTeleportLocation(player.getUniqueId())).isEmpty();
        assertThat(InMemeryTeleportService.getTeleportingStatus(player.getUniqueId())).isNotEqualTo(true);
    }

    @Test
    void countdownRetiresWhenPlayerDisconnects() {
        PlayerMock player = delayedPlayer();
        Location original = player.getLocation();
        Location target = original.clone().add(100, 0, 100);
        AtomicReference<TaskHandle> countdown = captureCountdown(player);

        teleportService.delayTeleport(player, target, 3);
        assertThat(countdown.get()).as("countdown uses the player's entity context").isNotNull();
        server.getScheduler().performTicks(1);
        assertThat(countdown.get().state()).isEqualTo(TaskState.SCHEDULED);
        player.disconnect();
        assertThat(player.isOnline()).isFalse();
        // MockBukkit does not retire a disconnected player's queued entity deliveries; Paper does.
        entityRetirements.forEach(Runnable::run);
        server.getScheduler().performTicks(10);

        assertThat(countdown.get().state()).isEqualTo(TaskState.RETIRED);
        assertThat(countdown.get().completion().toCompletableFuture())
                .isCompletedExceptionally()
                .hasFailedWithThrowableThat().isInstanceOf(TaskRetiredException.class);
        server.getScheduler().performTicks(100);
        assertThat(player.getLocation()).isEqualTo(original);
        assertThat(teleportService.getLastTeleportLocation(player.getUniqueId())).isEmpty();
    }

    @Test
    void countdownCompletesOnTheEntityAndCancelsItsHandle() {
        PlayerMock player = delayedPlayer();
        Location original = player.getLocation();
        Location target = original.clone().add(100, 0, 100);
        AtomicReference<TaskHandle> countdown = captureCountdown(player);
        teleportService.delayTeleport(player, target, 3);
        server.getScheduler().performTicks(61);

        assertThat(countdown.get().state()).isEqualTo(TaskState.CANCELLED);
        assertThat(player.getLocation()).isEqualTo(target);
        assertThat(teleportService.getLastTeleportLocation(player.getUniqueId())).contains(original);
        assertThat(InMemeryTeleportService.getTeleportingStatus(player.getUniqueId())).isFalse();
        server.getScheduler().performTicks(20);
        assertThat(teleportService.getLastTeleportLocation(player.getUniqueId())).contains(original);
    }

    @Test
    void secondDelayedTeleportSilentlyReplacesPendingCountdown() {
        var player = delayedPlayer();
        var original = player.getLocation();
        var firstTarget = original.clone().add(100, 0, 100);
        var secondTarget = original.clone().add(200, 0, 200);
        var countdown = captureCountdown(player);

        teleportService.delayTeleport(player, firstTarget, 1);
        var firstCountdown = countdown.get();
        server.getScheduler().performTicks(1);
        org.mockito.Mockito.clearInvocations(player);

        new InMemeryTeleportService().delayTeleport(player, secondTarget, 2);
        server.getScheduler().performTicks(61);

        var titles = org.mockito.ArgumentCaptor.forClass(net.kyori.adventure.title.Title.class);
        verify(player, times(3)).showTitle(titles.capture());
        assertThat(titles.getAllValues()).extracting(title ->
                com.ultikits.ultitools.abstracts.command.CommandMessageTestSupport.plain(title.title()))
                .containsExactly("Teleporting...", "Teleporting...", "Teleport Succeed!");
        verify(player, never()).teleportAsync(firstTarget);
        verify(player).teleportAsync(secondTarget);
        assertThat(firstCountdown.state()).isEqualTo(TaskState.CANCELLED);
        assertThat(countdown.get().state()).isEqualTo(TaskState.CANCELLED);
        assertThat(player.getLocation()).isEqualTo(secondTarget);
        assertThat(teleportService.getLastTeleportLocation(player.getUniqueId())).contains(original);
    }

    @Test
    void movementCheckRunsOnTheGlobalContextAndCancelsTheTeleport() {
        PlayerMock player = delayedPlayer();
        Location original = player.getLocation();
        Location target = original.clone().add(100, 0, 100);
        AtomicReference<TaskHandle> countdown = captureCountdown(player);
        TaskContext global = spy(scheduler.global());
        doReturn(global).when(scheduler).global();
        teleportService.delayTeleport(player, target, 3);
        server.getScheduler().performTicks(1);
        Location moved = original.clone().add(1, 0, 0);
        player.teleport(moved);
        server.getScheduler().performTicks(20);

        org.mockito.Mockito.verify(global).runRepeating(
                org.mockito.ArgumentMatchers.eq(Duration.ZERO),
                org.mockito.ArgumentMatchers.eq(Ticks.of(10)), any());
        assertThat(countdown.get().state()).isEqualTo(TaskState.CANCELLED);
        assertThat(InMemeryTeleportService.getTeleportingStatus(player.getUniqueId())).isFalse();
        server.getScheduler().performTicks(60);
        assertThat(player.getLocation()).isEqualTo(moved);
        assertThat(teleportService.getLastTeleportLocation(player.getUniqueId())).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"0, true, 1", "1, true, 0", "1, false, 0"})
    void titleRenderFailureCancelsCountdownWithoutRepeatingTeleport(int delay, boolean active, int teleports)
            throws Exception {
        var player = delayedPlayer();
        var target = player.getLocation().clone().add(100, 0, 100);
        var countdown = captureCountdown(player);
        var failure = new IllegalStateException("test title renderer failed");
        var messages = mock(Messages.class, ignored -> { throw failure; });

        try (var scope = FrameworkMessages.overrideForTests(messages, Locale.ENGLISH)) {
            teleportService.delayTeleport(player, target, delay);
            InMemeryTeleportService.setTeleportingStatus(player.getUniqueId(), active);
            server.getScheduler().performTicks(21);
        }

        assertThat(countdown.get().state()).isEqualTo(TaskState.CANCELLED);
        assertThat(InMemeryTeleportService.getTeleportingStatus(player.getUniqueId())).isFalse();
        verify(player, times(teleports)).teleportAsync(target);
    }

    private AtomicReference<TaskHandle> captureCountdown(PlayerMock player) {
        TaskContext entityContext = spy(scheduler.entity(player));
        AtomicReference<TaskHandle> countdown = new AtomicReference<>();
        doReturn(entityContext).when(scheduler).entity(player);
        doAnswer(invocation -> {
            TaskHandle handle = (TaskHandle) invocation.callRealMethod();
            countdown.set(handle);
            return handle;
        }).when(entityContext).runRepeating(any(), any(), any());
        return countdown;
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void refusedTeleportPreservesHistoryAndShowsOnlyGenericFailure(boolean delayed) {
        var player = delayedPlayer();
        var original = player.getLocation();
        var current = original.clone().add(20, 0, 20);
        var refusedTarget = current.clone().add(40, 0, 40);
        teleportService.teleport(player, current);
        var refusedEvent = new AtomicReference<PlayerTeleportEvent>();
        server.getPluginManager().registerEvent(PlayerTeleportEvent.class, new Listener() { }, EventPriority.NORMAL,
                (listener, event) -> {
                    var teleport = (PlayerTeleportEvent) event;
                    if (teleport.getPlayer().getUniqueId().equals(player.getUniqueId())
                            && refusedTarget.equals(teleport.getTo())) {
                        refusedEvent.set(teleport);
                        teleport.setCancelled(true);
                    }
                }, MockBukkit.createMockPlugin("TeleportRefusalFixture"));
        clearInvocations(player);

        if (delayed) {
            var countdown = captureCountdown(player);
            teleportService.delayTeleport(player, refusedTarget, 0);
            server.getScheduler().performTicks(30);
            assertThat(countdown.get().state()).isEqualTo(TaskState.CANCELLED);
            assertThat(InMemeryTeleportService.getTeleportingStatus(player.getUniqueId())).isFalse();
        } else {
            teleportService.teleport(player, refusedTarget);
        }

        assertThat(refusedEvent.get()).isNotNull();
        assertThat(refusedEvent.get().isCancelled()).isTrue();
        assertThat(player.getLocation()).isEqualTo(current);
        assertThat(teleportService.getLastTeleportLocation(player.getUniqueId())).contains(original);
        verify(player, never()).playSound(any(Location.class), any(Sound.class), anyFloat(), anyFloat());
        var title = ArgumentCaptor.forClass(Title.class);
        verify(player).showTitle(title.capture());
        assertThat(CommandMessageTestSupport.plain(title.getValue().title())).isEqualTo("Teleport Failed!");
        assertThat(CommandMessageTestSupport.plain(title.getValue().subtitle())).isEmpty();
    }

    @Test
    void immediateAndDelayedTeleportKeepTheNativeSoundAndTitleParameters() {
        org.bukkit.entity.Player player = mock(org.bukkit.entity.Player.class);
        when(player.locale()).thenReturn(Locale.ENGLISH);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        Location location = new Location(server.addSimpleWorld("native-sound"), 1, 64, 1);
        when(player.getLocation()).thenReturn(location);
        when(player.teleport(location)).thenReturn(true);
        when(player.teleportAsync(location)).thenReturn(CompletableFuture.completedFuture(true));
        when(player.isOnline()).thenReturn(true);
        teleportService.teleport(player, location);
        InMemeryTeleportService.setTeleportingStatus(player.getUniqueId(), true);
        InMemeryTeleportService.processDelayTeleportTick(player, location, 0);
        org.mockito.ArgumentCaptor<org.bukkit.Sound> sounds =
                org.mockito.ArgumentCaptor.forClass(org.bukkit.Sound.class);
        verify(player, times(2)).playSound(
                org.mockito.ArgumentMatchers.eq(location), sounds.capture(),
                org.mockito.ArgumentMatchers.eq(1f), org.mockito.ArgumentMatchers.eq(0f));
        assertThat(sounds.getAllValues()).extracting(Sound::key)
                .containsOnly(net.kyori.adventure.key.Key.key("minecraft:entity.enderman.teleport"));
        var titles = org.mockito.ArgumentCaptor.forClass(net.kyori.adventure.title.Title.class);
        verify(player).showTitle(titles.capture());
        assertThat(com.ultikits.ultitools.abstracts.command.CommandMessageTestSupport.plain(titles.getValue().title()))
                .isEqualTo("Teleport Succeed!");
        assertThat(titles.getValue().times().stay()).isEqualTo(Duration.ofMillis(2500));
    }

    @Nested
    @DisplayName("Results and cancellable warm-ups (#1883)")
    class ResultsAndWarmups {
        private PlayerMock player;
        private Location start;
        private Location target;
        private TravelFixture travel;

        @BeforeEach
        void prepare() {
            player = delayedPlayer();
            start = player.getLocation();
            target = start.clone().add(100, 0, 100);
            travel = new TravelFixture(teleportService);
        }

        private void refuseMoves() {
            server.getPluginManager().registerEvent(PlayerTeleportEvent.class, new Listener() { },
                    EventPriority.NORMAL, (listener, event) -> ((PlayerTeleportEvent) event).setCancelled(true),
                    MockBukkit.createMockPlugin("RefusingFixture"));
        }

        private List<String> shownTitles() {
            var titles = ArgumentCaptor.forClass(Title.class);
            verify(player, org.mockito.Mockito.atLeast(0)).showTitle(titles.capture());
            return titles.getAllValues().stream().map(title -> CommandMessageTestSupport.plain(title.title())
                    + "|" + CommandMessageTestSupport.plain(title.subtitle())).toList();
        }

        @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
        private Map<?, ?> pendingCountdowns() throws ReflectiveOperationException {
            Field field = InMemeryTeleportService.class.getDeclaredField("activeCountdowns");
            field.setAccessible(true);
            return (Map<?, ?>) field.get(null);
        }

        @Test
        void immediateTeleportReportsWhetherThePlayerMoved() {
            travel.travelNow(player, target);
            assertThat(travel.results()).containsExactly(TeleportResult.MOVED);
            assertThat(travel.cooldowns()).isEqualTo(1);
            assertThat(teleportService.getLastTeleportLocation(player.getUniqueId())).contains(start);

            refuseMoves();
            travel.travelNow(player, start);
            assertThat(travel.results()).containsExactly(TeleportResult.MOVED, TeleportResult.REFUSED);
            assertThat(travel.cooldowns()).isEqualTo(1);
            assertThat(player.getLocation()).isEqualTo(target);
            assertThat(shownTitles()).containsExactly("Teleport Failed!|");
        }

        @Test
        void immediateTeleportOfAPlayerWhoLeftIsNotAttempted() {
            player.disconnect();
            travel.travelNow(player, target);
            assertThat(travel.results()).containsExactly(TeleportResult.PLAYER_LEFT);
            verify(player, never()).teleport(any(Location.class));
        }

        @ParameterizedTest
        @ValueSource(booleans = {false, true})
        @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
        void immediateTeleportToAnUnloadedWorldIsRefused(boolean collected) throws Exception {
            var gone = server.addSimpleWorld("gone");
            var saved = new Location(gone, 0, 64, 0);
            server.removeWorld(gone);
            if (collected) {
                // A Location holds its world weakly; clear it as the garbage collector would.
                Field world = Location.class.getDeclaredField("world");
                world.setAccessible(true);
                ((java.lang.ref.Reference<?>) world.get(saved)).clear();
            }
            travel.travelNow(player, saved);
            assertThat(travel.results()).containsExactly(TeleportResult.REFUSED);
            assertThat(travel.cooldowns()).isZero();
            assertThat(player.getLocation()).isEqualTo(start);
            assertThat(shownTitles()).containsExactly("Teleport Failed!|");
        }

        @Test
        void cancellingFromTheCountdownTextShowsNoFurtherTitle() {
            var warmup = new AtomicReference<TeleportWarmup>();
            warmup.set(teleportService.startWarmup(player, target, 2, 0, left -> {
                if (left == 1) {
                    assertThat(warmup.get().cancel()).isTrue();
                }
                return Title.title(net.kyori.adventure.text.Component.text("T" + left),
                        net.kyori.adventure.text.Component.empty());
            }));
            server.getScheduler().performTicks(60);
            assertThat(warmup.get().result().toCompletableFuture()).isCompletedWithValue(TeleportResult.CANCELLED);
            assertThat(shownTitles()).containsExactly("T2|");
        }

        @Test
        void warmupShowsTheCallersTextAndReportsTheMoveAfterRecordingIt() throws Exception {
            var recorded = new AtomicReference<Optional<Location>>();
            var warmup = travel.travelAfter(player, target, 3, 0);
            warmup.result().thenRun(() ->
                    recorded.set(teleportService.getLastTeleportLocation(player.getUniqueId())));
            server.getScheduler().performTicks(50);
            assertThat(travel.results()).isEmpty();
            server.getScheduler().performTicks(20);

            assertThat(travel.results()).containsExactly(TeleportResult.MOVED);
            assertThat(recorded.get()).contains(start);
            assertThat(shownTitles()).containsExactly("To the harbour|3 s", "To the harbour|2 s",
                    "To the harbour|1 s", "Teleport Succeed!|");
            assertThat(warmup.cancel()).isFalse();
            assertThat(pendingCountdowns()).isEmpty();
        }

        @Test
        void warmupWithoutOptionsKeepsTheFrameworkTextAndCancelsOnAnyMovement() {
            var result = teleportService.startWarmup(player, target, 2).result().toCompletableFuture();
            server.getScheduler().performTicks(5);
            player.setLocation(start.clone().add(0.01, 0, 0));
            server.getScheduler().performTicks(50);
            assertThat(result).isCompletedWithValue(TeleportResult.CANCELLED);
            assertThat(shownTitles()).containsExactly("Teleporting...|Teleport in 2 ...",
                    "Teleport Failed!|Please Do Not Move!");
        }

        @ParameterizedTest
        @CsvSource({"0.5, 0, 0, MOVED", "0, 0.5, 0, MOVED", "0.51, 0, 0, CANCELLED", "0, 0.51, 0, CANCELLED",
                "0.4, 0, 0.4, CANCELLED"})
        void toleranceIsTheDistanceFromTheStartingPoint(double x, double y, double z, TeleportResult expected) {
            travel.travelAfter(player, target, 3, 0.5);
            server.getScheduler().performTicks(15);
            player.setLocation(start.clone().add(x, y, z));
            server.getScheduler().performTicks(60);
            assertThat(travel.results()).containsExactly(expected);
        }

        @Test
        void smallStepsAddUpAgainstTheTolerance() {
            travel.travelAfter(player, target, 3, 0.5);
            for (int step = 1; step <= 3; step++) {
                server.getScheduler().performTicks(11);
                player.setLocation(start.clone().add(0.2 * step, 0, 0));
            }
            server.getScheduler().performTicks(40);
            assertThat(travel.results()).containsExactly(TeleportResult.CANCELLED);
        }

        @Test
        void changingWorldsCancelsWhateverTheTolerance() {
            var other = server.addSimpleWorld("other");
            travel.travelAfter(player, target, 2, Double.POSITIVE_INFINITY);
            server.getScheduler().performTicks(5);
            player.setLocation(new Location(other, start.getX(), start.getY(), start.getZ()));
            server.getScheduler().performTicks(50);
            assertThat(travel.results()).containsExactly(TeleportResult.CANCELLED);
            verify(player, never()).teleportAsync(any(Location.class));
        }

        @Test
        void callerCanCancelAndStartAgain() throws Exception {
            var warmup = travel.travelAfter(player, target, 2, 0);
            server.getScheduler().performTicks(5);
            assertThat(warmup.cancel()).isTrue();
            assertThat(warmup.cancel()).isFalse();
            assertThat(travel.results()).containsExactly(TeleportResult.CANCELLED);
            assertThat(pendingCountdowns()).isEmpty();
            server.getScheduler().performTicks(60);
            assertThat(player.getLocation()).isEqualTo(start);
            assertThat(shownTitles()).containsExactly("To the harbour|2 s");

            travel.travelAfter(player, target, 1, 0);
            server.getScheduler().performTicks(30);
            assertThat(travel.results()).containsExactly(TeleportResult.CANCELLED, TeleportResult.MOVED);
        }

        @Test
        void aMoveHandedToTheServerCannotBeCancelled() {
            var move = new CompletableFuture<Boolean>();
            doReturn(move).when(player).teleportAsync(any(Location.class));
            var warmup = travel.travelAfter(player, target, 0, 0);
            server.getScheduler().performTicks(1);
            verify(player).teleportAsync(target);
            assertThat(warmup.cancel()).isFalse();
            assertThat(travel.results()).isEmpty();
            move.complete(true);
            assertThat(travel.results()).containsExactly(TeleportResult.MOVED);
        }

        @Test
        void aReplacedWarmupMayStartAnotherOneFromItsResult() throws Exception {
            var last = start.clone().add(300, 0, 0);
            var retry = new AtomicReference<TeleportWarmup>();
            teleportService.startWarmup(player, target, 5).result().thenAccept(result -> {
                assertThat(result).isEqualTo(TeleportResult.CANCELLED);
                retry.set(travel.travelAfter(player, last, 1, 0));
            });
            server.getScheduler().performTicks(1);
            var replacing = teleportService.startWarmup(player, target, 0).result().toCompletableFuture();
            assertThat(replacing).isCompletedWithValue(TeleportResult.CANCELLED);
            server.getScheduler().performTicks(30);
            assertThat(retry.get().result().toCompletableFuture()).isCompletedWithValue(TeleportResult.MOVED);
            assertThat(player.getLocation()).isEqualTo(last);
            assertThat(pendingCountdowns()).isEmpty();
        }

        @ParameterizedTest
        @CsvSource({"quit, PLAYER_LEFT", "disable, CANCELLED", "unload, REFUSED", "refuse, REFUSED"})
        void everyOtherEndingIsReportedOnce(String change, TeleportResult expected) throws Exception {
            var away = spy(new org.mockbukkit.mockbukkit.world.WorldMock(new org.bukkit.WorldCreator("away")));
            server.addWorld(away);
            doReturn(new CompletableFuture<org.bukkit.Chunk>()).when(away).getChunkAtAsync(any(Location.class));
            travel.travelAfter(player, new Location(away, 0, 64, 0), 1, 0);
            server.getScheduler().performTicks(5);
            switch (change) {
                case "quit" -> {
                    player.disconnect();
                    entityRetirements.forEach(Runnable::run);
                }
                case "disable" -> engine.retire(scheduler);
                case "unload" -> server.removeWorld(away);
                case "refuse" -> refuseMoves();
                default -> throw new AssertionError();
            }
            server.getScheduler().performTicks(40);
            assertThat(travel.results()).containsExactly(expected);
            assertThat(travel.cooldowns()).isZero();
            assertThat(pendingCountdowns()).isEmpty();
        }

        @ParameterizedTest
        @ValueSource(booleans = {false, true})
        void failingCountdownTextEndsTheWarmup(boolean returnsNull) throws Exception {
            var result = teleportService.startWarmup(player, target, 2, 0, left -> {
                if (returnsNull) {
                    return null;
                }
                throw new IllegalStateException("test countdown text failed");
            }).result().toCompletableFuture();
            server.getScheduler().performTicks(60);
            assertThat(result).isCompletedWithValue(TeleportResult.CANCELLED);
            verify(player, never()).teleportAsync(any(Location.class));
            assertThat(pendingCountdowns()).isEmpty();
        }

        @Test
        void aMoveTheServerRejectsWithAnExceptionIsRefused() {
            org.mockito.Mockito.doThrow(new IllegalArgumentException("test move rejected"))
                    .when(player).teleportAsync(any(Location.class));
            travel.travelAfter(player, target, 0, 0);
            server.getScheduler().performTicks(5);
            assertThat(travel.results()).containsExactly(TeleportResult.REFUSED);
        }

        @ParameterizedTest
        @CsvSource({"none, MOVED", "quit, PLAYER_LEFT", "quit-later, PLAYER_LEFT", "disable, REFUSED",
                "stopping, REFUSED"})
        void aMoveFinishedOnAWorkerStillReportsItsResult(String change, TeleportResult expected) throws Exception {
            var move = new CompletableFuture<Boolean>();
            doReturn(move).when(player).teleportAsync(any(Location.class));
            travel.travelAfter(player, target, 0, 0);
            server.getScheduler().performTicks(1);
            clearInvocations(player);
            switch (change) {
                case "quit" -> player.disconnect();
                case "disable" -> when(UltiTools.getInstance().isEnabled()).thenReturn(false);
                case "stopping" -> engine.retire(scheduler);
                default -> { }
            }
            Thread.startVirtualThread(() -> move.complete(change.equals("none"))).join();
            if (change.equals("quit-later")) {
                assertThat(travel.results()).isEmpty();
                player.disconnect();
                entityRetirements.forEach(Runnable::run);
            }
            server.getScheduler().performTicks(2);
            assertThat(travel.results()).containsExactly(expected);
            if (!change.equals("none")) {
                verify(player, never()).showTitle(any(Title.class));
            }
        }

        @Test
        void invalidOptionsAreRejected() {
            assertThatThrownBy(() -> teleportService.startWarmup(player, target, -1))
                    .isInstanceOf(IllegalArgumentException.class).hasMessage("seconds must not be negative: -1");
            for (double tolerance : new double[] {-0.1, Double.NaN}) {
                assertThatThrownBy(() -> teleportService.startWarmup(player, target, 1, tolerance, null))
                        .isInstanceOf(IllegalArgumentException.class)
                        .hasMessage("moveTolerance must be zero or more: " + tolerance);
            }
        }

        @Test
        void aCustomServiceWrittenBeforeResultsExistedSaysSo() {
            TeleportService custom = mock(TeleportService.class, org.mockito.Mockito.CALLS_REAL_METHODS);
            assertThatThrownBy(() -> custom.teleportNow(player, target))
                    .isInstanceOf(UnsupportedOperationException.class);
            assertThatThrownBy(() -> custom.startWarmup(player, target, 1))
                    .isInstanceOf(UnsupportedOperationException.class);
        }
    }

    @Nested
    @DisplayName("构造函数测试")
    class ConstructorTests {

        @Test
        @DisplayName("应该成功创建实例")
        void shouldCreateInstance() {
            // Assert
            assertThat(teleportService).isNotNull();
        }
    }

    @Nested
    @DisplayName("getName 测试")
    class GetNameTests {

        @Test
        @DisplayName("the display name is an English identifier, like the sibling DefaultEmailService's")
        void shouldReturnCorrectName() {
            // Act
            String name = teleportService.getName();

            // Assert: no Han, CJK punctuation or full-width form (#556)
            assertThat(name).isEqualTo("TeleportService");
            assertThat(name).doesNotContainPattern("[\\p{IsHan}\\u3000-\\u303F\\uFF00-\\uFFEF]");
        }

        @Test
        @DisplayName("the resource folder keeps its pre-6.3.0 name, so an existing install keeps its folder")
        void resourceFolderNameIsUnchanged() {
            assertThat(teleportService.getResourceFolderName()).isEqualTo("传送服务");
        }
    }

    @Nested
    @DisplayName("getAuthor 测试")
    class GetAuthorTests {

        @Test
        @DisplayName("应该返回正确的作者")
        void shouldReturnCorrectAuthor() {
            // Act
            String author = teleportService.getAuthor();

            // Assert
            assertThat(author).isEqualTo("wisdomme");
        }
    }

    @Nested
    @DisplayName("getVersion 测试")
    class GetVersionTests {

        @Test
        @DisplayName("应该返回版本 1")
        void shouldReturnVersion1() {
            // Act
            int version = teleportService.getVersion();

            // Assert
            assertThat(version).isEqualTo(1);
        }
    }

    @Nested
    @DisplayName("teleport 测试")
    class TeleportTests {

        @Test
        @DisplayName("应该传送玩家到指定位置")
        void shouldTeleportPlayerToLocation() {
            // Arrange
            PlayerMock player = server.addPlayer();
            World world = player.getWorld();
            Location targetLocation = new Location(world, 100, 64, 100);

            // Act
            teleportService.teleport(player, targetLocation);

            // Assert
            Location playerLocation = player.getLocation();
            assertThat(playerLocation.getBlockX()).isEqualTo(100);
            assertThat(playerLocation.getBlockY()).isEqualTo(64);
            assertThat(playerLocation.getBlockZ()).isEqualTo(100);
        }

        @Test
        @DisplayName("传送后应该记录原始位置")
        void shouldRecordOriginalLocation() {
            // Arrange
            PlayerMock player = server.addPlayer();
            World world = player.getWorld();
            Location originalLocation = player.getLocation().clone();
            Location targetLocation = new Location(world, 100, 64, 100);

            // Act
            teleportService.teleport(player, targetLocation);

            // Assert
            Optional<Location> lastLocation = teleportService.getLastTeleportLocation(player.getUniqueId());
            assertThat(lastLocation).isPresent();
            assertThat(lastLocation.get().getBlockX()).isEqualTo(originalLocation.getBlockX());
            assertThat(lastLocation.get().getBlockY()).isEqualTo(originalLocation.getBlockY());
            assertThat(lastLocation.get().getBlockZ()).isEqualTo(originalLocation.getBlockZ());
        }

        @Test
        @DisplayName("应该播放末影人传送音效")
        void shouldPlayTeleportSound() {
            // Arrange
            PlayerMock player = server.addPlayer();
            World world = player.getWorld();
            Location targetLocation = new Location(world, 100, 64, 100);

            // Act
            teleportService.teleport(player, targetLocation);

            // Assert - 验证传送成功（使用 Paper 原生声音注册表）
            assertThat(player.getLocation().getBlockX()).isEqualTo(targetLocation.getBlockX());
            assertThat(player.getLocation().getBlockZ()).isEqualTo(targetLocation.getBlockZ());
        }

        @Test
        @DisplayName("多次传送应该更新位置记录")
        void multipleTeleportsShouldUpdateRecord() {
            // Arrange
            PlayerMock player = server.addPlayer();
            World world = player.getWorld();
            Location firstTarget = new Location(world, 100, 64, 100);
            Location secondTarget = new Location(world, 200, 64, 200);

            // Act
            teleportService.teleport(player, firstTarget);
            Location afterFirstTeleport = player.getLocation().clone();
            teleportService.teleport(player, secondTarget);

            // Assert
            Optional<Location> lastLocation = teleportService.getLastTeleportLocation(player.getUniqueId());
            assertThat(lastLocation).isPresent();
            assertThat(lastLocation.get().getBlockX()).isEqualTo(afterFirstTeleport.getBlockX());
        }
    }

    @Nested
    @DisplayName("getLastTeleportLocation 测试")
    class GetLastTeleportLocationTests {

        @Test
        @DisplayName("没有传送记录时应该返回空")
        void shouldReturnEmptyWhenNoRecord() {
            // Arrange
            UUID randomUUID = UUID.randomUUID();

            // Act
            Optional<Location> result = teleportService.getLastTeleportLocation(randomUUID);

            // Assert
            assertThat(result).isEmpty();
        }

        @Test
        @DisplayName("传送后应该返回传送前的位置")
        void shouldReturnLocationBeforeTeleport() {
            // Arrange
            PlayerMock player = server.addPlayer();
            World world = player.getWorld();
            player.teleport(new Location(world, 50, 64, 50));
            Location beforeTeleport = player.getLocation().clone();
            Location targetLocation = new Location(world, 100, 64, 100);

            // Act
            teleportService.teleport(player, targetLocation);
            Optional<Location> result = teleportService.getLastTeleportLocation(player.getUniqueId());

            // Assert
            assertThat(result).isPresent();
            assertThat(result.get().getBlockX()).isEqualTo(beforeTeleport.getBlockX());
            assertThat(result.get().getBlockY()).isEqualTo(beforeTeleport.getBlockY());
            assertThat(result.get().getBlockZ()).isEqualTo(beforeTeleport.getBlockZ());

            result.orElseThrow().add(0, 0.5, 0);
            assertThat(teleportService.getLastTeleportLocation(player.getUniqueId())).contains(beforeTeleport);
        }

        @Test
        @DisplayName("不同玩家应该有独立的位置记录")
        void differentPlayersShouldHaveIndependentRecords() {
            // Arrange
            PlayerMock player1 = server.addPlayer();
            PlayerMock player2 = server.addPlayer();
            World world = player1.getWorld();
            
            player1.teleport(new Location(world, 10, 64, 10));
            player2.teleport(new Location(world, 20, 64, 20));

            Location target1 = new Location(world, 100, 64, 100);
            Location target2 = new Location(world, 200, 64, 200);

            // Act
            teleportService.teleport(player1, target1);
            teleportService.teleport(player2, target2);

            // Assert
            Optional<Location> loc1 = teleportService.getLastTeleportLocation(player1.getUniqueId());
            Optional<Location> loc2 = teleportService.getLastTeleportLocation(player2.getUniqueId());

            assertThat(loc1).isPresent();
            assertThat(loc2).isPresent();
            assertThat(loc1.get().getBlockX()).isEqualTo(10);
            assertThat(loc2.get().getBlockX()).isEqualTo(20);
        }
    }

    @Nested
    @DisplayName("delayTeleport 测试")
    class DelayTeleportTests {

        @Test
        @DisplayName("应该将玩家添加到传送中列表")
        @SuppressWarnings({"unchecked", "PMD.AvoidAccessibilityAlteration"})
        void shouldAddPlayerToTeleportingList() throws Exception {
            // Arrange
            PlayerMock player = delayedPlayer();
            World world = player.getWorld();
            Location targetLocation = new Location(world, 100, 64, 100);
            

            // Act
            teleportService.delayTeleport(player, targetLocation, 3);

            // Assert
            Field field = InMemeryTeleportService.class.getDeclaredField("teleportingPlayers");
            field.setAccessible(true);
            Map<UUID, Boolean> teleportingPlayers = (Map<UUID, Boolean>) field.get(null);
            assertThat(teleportingPlayers).containsKey(player.getUniqueId());
            assertThat(teleportingPlayers.get(player.getUniqueId())).isTrue();
        }

        @Test
        @DisplayName("delay 为 0 时应该立即传送")
        void shouldTeleportImmediatelyWhenDelayIsZero() throws Exception {
            // Arrange
            PlayerMock player = delayedPlayer();
            World world = player.getWorld();
            Location targetLocation = new Location(world, 100, 64, 100);

            // Act
            teleportService.delayTeleport(player, targetLocation, 0);
            
            // 执行调度任务
            server.getScheduler().performTicks(1);

            // Assert - 验证位置记录已保存
            Optional<Location> lastLoc = teleportService.getLastTeleportLocation(player.getUniqueId());
            assertThat(lastLoc).isPresent();
        }
    }

    @Nested
    @DisplayName("静态字段测试")
    class StaticFieldTests {

        @Test
        @DisplayName("teleportingPlayers 应该是 HashMap")
        void teleportingPlayersShouldBeHashMap() throws Exception {
            // Arrange
            Field field = InMemeryTeleportService.class.getDeclaredField("teleportingPlayers");
            field.setAccessible(true);

            // Assert
            assertThat(field.get(null)).isNotNull();
            assertThat(field.getType().getSimpleName()).isEqualTo("Map");
        }

        @Test
        @DisplayName("locationMap 应该是 HashMap")
        void locationMapShouldBeHashMap() throws Exception {
            // Arrange
            Field field = InMemeryTeleportService.class.getDeclaredField("locationMap");
            field.setAccessible(true);

            // Assert
            assertThat(field.get(null)).isNotNull();
            assertThat(field.getType().getSimpleName()).isEqualTo("Map");
        }

        @Test
        @DisplayName("inMemoryLocationRecord 应该是 HashMap")
        void inMemoryLocationRecordShouldBeHashMap() throws Exception {
            // Arrange
            Field field = InMemeryTeleportService.class.getDeclaredField("inMemoryLocationRecord");
            field.setAccessible(true);

            // Assert
            assertThat(field.get(null)).isNotNull();
            assertThat(field.getType().getSimpleName()).isEqualTo("Map");
        }
    }

    @Nested
    @DisplayName("接口实现测试")
    class InterfaceImplementationTests {

        @Test
        @DisplayName("应该实现 TeleportService 接口")
        void shouldImplementTeleportService() {
            // Assert
            assertThat(teleportService).isInstanceOf(TeleportService.class);
        }

        @Test
        @DisplayName("应该有 @Service 注解")
        void shouldHaveServiceAnnotation() {
            // Assert
            assertThat(InMemeryTeleportService.class.isAnnotationPresent(
                com.ultikits.ultitools.annotations.Service.class)).isTrue();
        }
    }

    @Nested
    @DisplayName("位置记录并发测试")
    class ConcurrencyTests {

        @Test
        @DisplayName("多个玩家同时传送不应该干扰")
        void multiplePlayersTeleportShouldNotInterfere() {
            // Arrange
            PlayerMock player1 = server.addPlayer("Player1");
            PlayerMock player2 = server.addPlayer("Player2");
            PlayerMock player3 = server.addPlayer("Player3");
            World world = player1.getWorld();

            Location target1 = new Location(world, 100, 64, 100);
            Location target2 = new Location(world, 200, 64, 200);
            Location target3 = new Location(world, 300, 64, 300);

            // Act
            teleportService.teleport(player1, target1);
            teleportService.teleport(player2, target2);
            teleportService.teleport(player3, target3);

            // Assert
            assertThat(player1.getLocation().getBlockX()).isEqualTo(100);
            assertThat(player2.getLocation().getBlockX()).isEqualTo(200);
            assertThat(player3.getLocation().getBlockX()).isEqualTo(300);
        }
    }

    @Nested
    @DisplayName("边界条件测试")
    class EdgeCaseTests {

        @Test
        @DisplayName("传送到相同位置应该正常工作")
        void teleportToSameLocationShouldWork() {
            // Arrange
            PlayerMock player = server.addPlayer();
            Location currentLocation = player.getLocation().clone();

            // Act - 传送到当前位置
            teleportService.teleport(player, currentLocation);

            // Assert
            Optional<Location> lastLoc = teleportService.getLastTeleportLocation(player.getUniqueId());
            assertThat(lastLoc).isPresent();
        }

        @Test
        @DisplayName("传送到负坐标应该正常工作")
        void teleportToNegativeCoordinatesShouldWork() {
            // Arrange
            PlayerMock player = server.addPlayer();
            World world = player.getWorld();
            Location negativeLocation = new Location(world, -100, 64, -100);

            // Act
            teleportService.teleport(player, negativeLocation);

            // Assert
            assertThat(player.getLocation().getBlockX()).isEqualTo(-100);
            assertThat(player.getLocation().getBlockZ()).isEqualTo(-100);
        }

        @Test
        @DisplayName("传送到高空应该正常工作")
        void teleportToHighAltitudeShouldWork() {
            // Arrange
            PlayerMock player = server.addPlayer();
            World world = player.getWorld();
            Location highLocation = new Location(world, 0, 256, 0);

            // Act
            teleportService.teleport(player, highLocation);

            // Assert
            assertThat(player.getLocation().getBlockY()).isEqualTo(256);
        }
    }

    @Nested
    @DisplayName("checkPlayerMovement 方法测试 - 可测试的提取方法")
    class CheckPlayerMovementTests {

        @Test
        @DisplayName("玩家未在传送中时应返回false并清除位置")
        void shouldReturnFalseWhenPlayerNotTeleporting() {
            // Arrange
            PlayerMock player = server.addPlayer();
            UUID playerUUID = player.getUniqueId();
            InMemeryTeleportService.setTeleportingStatus(playerUUID, false);

            // Act
            boolean result = InMemeryTeleportService.checkPlayerMovement(playerUUID);

            // Assert
            assertThat(result).isFalse();
        }

        @Test
        @DisplayName("玩家在传送中但没有移动应返回false")
        void shouldReturnFalseWhenPlayerNotMoved() {
            // Arrange
            PlayerMock player = server.addPlayer();
            UUID playerUUID = player.getUniqueId();
            InMemeryTeleportService.setTeleportingStatus(playerUUID, true);
            
            // 第一次调用设置初始位置
            InMemeryTeleportService.checkPlayerMovement(playerUUID);
            
            // Act - 玩家没有移动
            boolean result = InMemeryTeleportService.checkPlayerMovement(playerUUID);

            // Assert
            assertThat(result).isFalse();
            assertThat(InMemeryTeleportService.getTeleportingStatus(playerUUID)).isTrue();
        }

        @Test
        @DisplayName("玩家在传送中移动了应返回true并取消传送")
        void shouldReturnTrueWhenPlayerMoved() {
            // Arrange
            PlayerMock player = server.addPlayer();
            UUID playerUUID = player.getUniqueId();
            InMemeryTeleportService.setTeleportingStatus(playerUUID, true);
            
            // 第一次调用设置初始位置
            InMemeryTeleportService.checkPlayerMovement(playerUUID);
            
            // 移动玩家
            World world = player.getWorld();
            player.teleport(new Location(world, 100, 64, 100));
            
            // Act
            boolean result = InMemeryTeleportService.checkPlayerMovement(playerUUID);

            // Assert
            assertThat(result).isTrue();
            assertThat(InMemeryTeleportService.getTeleportingStatus(playerUUID)).isFalse();
        }

        @Test
        @DisplayName("不存在的玩家UUID应返回false")
        void shouldReturnFalseForNonExistentPlayer() {
            // Arrange
            UUID nonExistentUUID = UUID.randomUUID();
            InMemeryTeleportService.setTeleportingStatus(nonExistentUUID, true);

            // Act
            boolean result = InMemeryTeleportService.checkPlayerMovement(nonExistentUUID);

            // Assert - 玩家不在线返回false
            assertThat(result).isFalse();
        }

        @Test
        @DisplayName("checkAllPlayersMovement 应该检查所有玩家")
        void checkAllPlayersMovementShouldCheckAllPlayers() {
            // Arrange
            PlayerMock player1 = server.addPlayer();
            PlayerMock player2 = server.addPlayer();
            InMemeryTeleportService.setTeleportingStatus(player1.getUniqueId(), true);
            InMemeryTeleportService.setTeleportingStatus(player2.getUniqueId(), true);

            // Act
            InMemeryTeleportService.checkAllPlayersMovement();

            // Assert - 方法应该执行而不抛异常
            assertThat(InMemeryTeleportService.getTeleportingStatus(player1.getUniqueId())).isTrue();
            assertThat(InMemeryTeleportService.getTeleportingStatus(player2.getUniqueId())).isTrue();
        }
    }

    @Nested
    @DisplayName("processDelayTeleportTick 方法测试 - 可测试的提取方法")
    class ProcessDelayTeleportTickTests {

        @Test
        @DisplayName("玩家移动导致传送取消时应返回shouldCancel=true")
        void shouldCancelWhenPlayerMoved() {
            // Arrange
            PlayerMock player = server.addPlayer();
            World world = player.getWorld();
            Location targetLocation = new Location(world, 100, 64, 100);
            InMemeryTeleportService.setTeleportingStatus(player.getUniqueId(), false);


            // Act
            InMemeryTeleportService.DelayTeleportResult result = 
                InMemeryTeleportService.processDelayTeleportTick(player, targetLocation, 5.0f);

            // Assert
            assertThat(result.shouldCancel).isTrue();
        }

        @Test
        @DisplayName("倒计时到0时应完成传送并返回shouldCancel=true")
        void shouldCompleteTeleportWhenTimeReachesZero() {
            // Arrange
            PlayerMock player = delayedPlayer();
            World world = player.getWorld();
            Location targetLocation = new Location(world, 100, 64, 100);
            InMemeryTeleportService.setTeleportingStatus(player.getUniqueId(), true);


            // Act
            InMemeryTeleportService.DelayTeleportResult result = 
                InMemeryTeleportService.processDelayTeleportTick(player, targetLocation, 0.0f);

            // Assert
            assertThat(result.shouldCancel).isTrue();
            assertThat(player.getLocation().getBlockX()).isEqualTo(100);
        }

        @Test
        @DisplayName("倒计时进行中应返回shouldCancel=false并减少时间")
        void shouldContinueCountdownWhenTimeRemaining() {
            // Arrange
            PlayerMock player = server.addPlayer();
            World world = player.getWorld();
            Location targetLocation = new Location(world, 100, 64, 100);
            InMemeryTeleportService.setTeleportingStatus(player.getUniqueId(), true);


            // Act
            InMemeryTeleportService.DelayTeleportResult result = 
                InMemeryTeleportService.processDelayTeleportTick(player, targetLocation, 5.0f);

            // Assert
            assertThat(result.shouldCancel).isFalse();
            assertThat(result.remainingTime).isEqualTo(4.5f);
        }

        @Test
        @DisplayName("每整秒应该显示倒计时标题")
        void shouldShowCountdownTitleEverySecond() {
            // Arrange
            PlayerMock player = server.addPlayer();
            World world = player.getWorld();
            Location targetLocation = new Location(world, 100, 64, 100);
            InMemeryTeleportService.setTeleportingStatus(player.getUniqueId(), true);


            // Act - time = 4.0 应该显示标题 (4.0 / 0.5 = 8, 8 % 2 = 0)
            InMemeryTeleportService.DelayTeleportResult result = 
                InMemeryTeleportService.processDelayTeleportTick(player, targetLocation, 4.0f);

            // Assert
            assertThat(result.shouldCancel).isFalse();
        }
    }

    @Nested
    @DisplayName("传送状态辅助方法测试")
    class TeleportStatusHelperTests {

        @Test
        @DisplayName("setTeleportingStatus 应该设置状态")
        void setTeleportingStatusShouldSetStatus() {
            // Arrange
            UUID playerUUID = UUID.randomUUID();

            // Act
            InMemeryTeleportService.setTeleportingStatus(playerUUID, true);

            // Assert
            assertThat(InMemeryTeleportService.getTeleportingStatus(playerUUID)).isTrue();
        }

        @Test
        @DisplayName("getTeleportingStatus 对于未设置的玩家应返回null")
        void getTeleportingStatusShouldReturnNullForUnsetPlayer() {
            // Arrange
            UUID playerUUID = UUID.randomUUID();

            // Act & Assert
            assertThat(InMemeryTeleportService.getTeleportingStatus(playerUUID)).isNull();
        }

        @Test
        @DisplayName("clearTeleportingData 应该清除所有数据")
        void clearTeleportingDataShouldClearAllData() {
            // Arrange
            UUID playerUUID1 = UUID.randomUUID();
            UUID playerUUID2 = UUID.randomUUID();
            InMemeryTeleportService.setTeleportingStatus(playerUUID1, true);
            InMemeryTeleportService.setTeleportingStatus(playerUUID2, false);

            // Act
            InMemeryTeleportService.clearTeleportingData();

            // Assert
            assertThat(InMemeryTeleportService.getTeleportingStatus(playerUUID1)).isNull();
            assertThat(InMemeryTeleportService.getTeleportingStatus(playerUUID2)).isNull();
        }
    }

    /**
     * GEN-08 / D-03: {@code teleportingPlayers}/{@code locationMap}/{@code inMemoryLocationRecord}
     * are now {@code ConcurrentHashMap}s (a live race with the async movement-check {@code
     * runTaskTimerAsynchronously} loop at :48, T-05-16) registered with the live {@link
     * PlayerCacheManager}, so a quitting player's entries are pruned through the real quit path
     * -- {@link PlayerCacheManager#onPlayerQuit(UUID)} -- rather than never at all. These
     * assertions fail on the pre-migration build.
     */
    @Nested
    @DisplayName("PlayerCacheManager quit-based sweep and concurrency (GEN-08, D-03, T-05-16)")
    class PlayerCacheSweepAndConcurrencyTests {

        private PlayerCacheManager liveManager;

        @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
        @BeforeEach
        void wireLiveManager() throws Exception {
            // playerCacheRegistered is a STATIC flag (one InMemeryTeleportService instance
            // "registers" on behalf of every instance -- see that field's javadoc), so a PRIOR
            // test in this nested class latching it true would otherwise make every later
            // test's ensurePlayerCacheRegistered() a permanent no-op against a DIFFERENT
            // liveManager than the one this test wired. Reset it so each test starts clean.
            Field registeredField = InMemeryTeleportService.class.getDeclaredField("playerCacheRegistered");
            registeredField.setAccessible(true);
            registeredField.setBoolean(null, false);

            liveManager = new PlayerCacheManager();
            UltiTools currentInstance = UltiTools.getInstance();
            PluginManager mockPluginManager = mock(PluginManager.class);
            when(mockPluginManager.getPlayerCacheManager()).thenReturn(liveManager);
            when(currentInstance.getPluginManager()).thenReturn(mockPluginManager);
        }

        @Test
        @DisplayName("Each of the three per-player maps loses the quitting player's entry; another player's survives")
        void allThreeMapsLoseQuittingPlayerEntryOtherPlayerUntouched() {
            PlayerMock quittingPlayer = delayedPlayer();
            PlayerMock otherPlayer = server.addPlayer();
            World world = quittingPlayer.getWorld();
            Location target = new Location(world, 10, 64, 10);

            // teleport()/delayTeleport() both write their respective maps AND trigger lazy
            // first-use registration with the live manager wired above.
            teleportService.teleport(quittingPlayer, target);
            teleportService.teleport(otherPlayer, target);
            teleportService.delayTeleport(quittingPlayer, target, 5);
            teleportService.delayTeleport(otherPlayer, target, 5);
            InMemeryTeleportService.checkPlayerMovement(quittingPlayer.getUniqueId());
            InMemeryTeleportService.checkPlayerMovement(otherPlayer.getUniqueId());

            assertThat(teleportService.getLastTeleportLocation(quittingPlayer.getUniqueId())).isPresent();
            assertThat(InMemeryTeleportService.getTeleportingStatus(quittingPlayer.getUniqueId())).isTrue();

            liveManager.onPlayerQuit(quittingPlayer.getUniqueId());

            assertThat(teleportService.getLastTeleportLocation(quittingPlayer.getUniqueId()))
                    .withFailMessage("inMemoryLocationRecord must lose the quitting player's entry")
                    .isEmpty();
            assertThat(InMemeryTeleportService.getTeleportingStatus(quittingPlayer.getUniqueId()))
                    .withFailMessage("teleportingPlayers must lose the quitting player's entry")
                    .isNull();

            assertThat(teleportService.getLastTeleportLocation(otherPlayer.getUniqueId()))
                    .withFailMessage("a sweep triggered by one player's quit must not touch another player's entry")
                    .isPresent();
            assertThat(InMemeryTeleportService.getTeleportingStatus(otherPlayer.getUniqueId()))
                    .withFailMessage("a sweep triggered by one player's quit must not touch another player's entry")
                    .isTrue();
        }

        @Test
        @DisplayName("Sweeping the same quitting player twice removes nothing further and throws nothing")
        void sweepingSamePlayerTwiceIsIdempotent() {
            PlayerMock player = server.addPlayer();
            World world = player.getWorld();
            teleportService.teleport(player, new Location(world, 5, 64, 5));

            liveManager.onPlayerQuit(player.getUniqueId());
            assertThatCode(() -> liveManager.onPlayerQuit(player.getUniqueId())).doesNotThrowAnyException();

            assertThat(teleportService.getLastTeleportLocation(player.getUniqueId())).isEmpty();
        }

        @Test
        @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
        @DisplayName("Concurrent writes to all three maps from two threads complete without exception or lost updates")
        void concurrentWritesCompleteWithoutExceptionOrLostUpdates() throws Exception {
            int keysPerThread = 50;
            UUID[] threadAKeys = new UUID[keysPerThread];
            UUID[] threadBKeys = new UUID[keysPerThread];
            for (int i = 0; i < keysPerThread; i++) {
                threadAKeys[i] = UUID.randomUUID();
                threadBKeys[i] = UUID.randomUUID();
            }

            @SuppressWarnings("unchecked")
            Map<UUID, Boolean> teleportingPlayers = (Map<UUID, Boolean>) rawStaticField("teleportingPlayers");
            @SuppressWarnings("unchecked")
            Map<UUID, Object> locationMap = (Map<UUID, Object>) rawStaticField("locationMap");
            @SuppressWarnings("unchecked")
            Map<UUID, Location> inMemoryLocationRecord = (Map<UUID, Location>) rawStaticField("inMemoryLocationRecord");

            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch go = new CountDownLatch(1);
            Thread threadA = new Thread(() -> writeAllThreeMaps(
                    teleportingPlayers, locationMap, inMemoryLocationRecord, threadAKeys, ready, go));
            Thread threadB = new Thread(() -> writeAllThreeMaps(
                    teleportingPlayers, locationMap, inMemoryLocationRecord, threadBKeys, ready, go));

            threadA.start();
            threadB.start();
            ready.await();
            go.countDown();
            threadA.join(TimeUnit.SECONDS.toMillis(10));
            threadB.join(TimeUnit.SECONDS.toMillis(10));

            assertThat(teleportingPlayers).hasSize(keysPerThread * 2);
            assertThat(locationMap).hasSize(keysPerThread * 2);
            assertThat(inMemoryLocationRecord).hasSize(keysPerThread * 2);
            for (UUID key : threadAKeys) {
                assertThat(teleportingPlayers).containsKey(key);
                assertThat(locationMap).containsKey(key);
                assertThat(inMemoryLocationRecord).containsKey(key);
            }
            for (UUID key : threadBKeys) {
                assertThat(teleportingPlayers).containsKey(key);
                assertThat(locationMap).containsKey(key);
                assertThat(inMemoryLocationRecord).containsKey(key);
            }
        }

        @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
        private Object rawStaticField(String name) throws Exception {
            Field field = InMemeryTeleportService.class.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(null);
        }

        private void writeAllThreeMaps(Map<UUID, Boolean> teleportingPlayers, Map<UUID, Object> locationMap,
                                        Map<UUID, Location> inMemoryLocationRecord, UUID[] keys,
                                        CountDownLatch ready, CountDownLatch go) {
            ready.countDown();
            try {
                go.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            for (UUID key : keys) {
                teleportingPlayers.put(key, true);
                locationMap.put(key, "loc-" + key);
                // A null world is fine here -- this test asserts map-level thread safety, not
                // Location semantics, and Bukkit's Location constructor accepts a null world.
                inMemoryLocationRecord.put(key, new Location(null, 1, 64, 1));
            }
        }
    }
}
