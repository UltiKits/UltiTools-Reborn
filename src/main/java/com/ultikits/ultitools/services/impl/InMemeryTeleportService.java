package com.ultikits.ultitools.services.impl;

import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import static com.ultikits.ultitools.services.impl.ServiceKeys.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.jetbrains.annotations.Nullable;
import com.ultikits.ultitools.scheduling.TaskHandle;
import com.ultikits.ultitools.scheduling.TaskState;
import com.ultikits.ultitools.scheduling.Ticks;
import com.ultikits.ultitools.scheduling.internal.FrameworkScheduling;
import java.time.Duration;
import java.util.function.IntFunction;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.annotations.PlayerCache;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.manager.PlayerCacheManager;
import com.ultikits.ultitools.services.TeleportResult;
import com.ultikits.ultitools.services.TeleportService;
import com.ultikits.ultitools.services.TeleportWarmup;

/**
 * Teleport service implementation.
 *
 * @author wisdomme
 * @version 1.0.0
 */
@Service
public class InMemeryTeleportService implements TeleportService {
    @PlayerCache
    private final static Map<UUID, Boolean> teleportingPlayers = new ConcurrentHashMap<>();
    @PlayerCache
    private final static Map<UUID, Position> locationMap = new ConcurrentHashMap<>();

    @PlayerCache
    private final static Map<UUID, Location> inMemoryLocationRecord = new ConcurrentHashMap<>();
    private static final Map<UUID, Countdown> activeCountdowns = new ConcurrentHashMap<>();
    private static volatile boolean schedulerInitialized = false;

    /**
     * True once ANY instance of this class has registered {@link #teleportingPlayers}/{@link
     * #locationMap}/{@link #inMemoryLocationRecord} -- static fields shared by every instance --
     * with the live {@link PlayerCacheManager} for quit-based sweeping (GEN-08, D-03). A STATIC
     * flag, not per-instance: only the first instance to reach {@link
     * #delayTeleport(Player, Location, int)} registers. Set lazily rather than in a constructor
     * for the same reason as {@code CooldownValidator}'s field of the same name: a bare {@code
     * new InMemeryTeleportService()} must never attempt contact with a core plugin that may not
     * exist yet.
     */
    private static volatile boolean playerCacheRegistered = false;

    /**
     * Attempts lazy first-use registration of THIS instance -- as the reference-identity handle
     * for the three shared static fields above -- with the live {@link PlayerCacheManager}
     * singleton. See {@link #playerCacheRegistered}'s javadoc for the static-flag rationale.
     */
    private void ensurePlayerCacheRegistered() {
        if (playerCacheRegistered) {
            return;
        }
        UltiTools instance = UltiTools.getInstance();
        // Checking getPluginManager() too, not just getInstance(), matters especially here:
        // playerCacheRegistered is a STATIC flag shared by every instance, so an earlier test
        // (or an earlier caller) reaching this method while getInstance() is stubbed but
        // getPluginManager() is not would otherwise latch it true forever, permanently skipping
        // the retry a later, genuinely-live chain would have needed.
        if (instance == null || instance.getPluginManager() == null) {
            return;
        }
        PlayerCacheManager.tryRegister(this);
        playerCacheRegistered = true;
    }

    /**
     * Initialize the movement check scheduler. Called lazily to avoid static initializer issues in tests.
     */
    static synchronized void initScheduler() {
        if (schedulerInitialized) {
            return;
        }
        try {
            FrameworkScheduling.scheduler().global().runRepeating(
                    Duration.ZERO, Ticks.of(10), handle -> checkAllPlayersMovement());
            schedulerInitialized = true;
        } catch (Exception e) {
            // Scheduler initialization failed - likely in test environment
        }
    }

    /**
     * Check movement for all teleporting players.
     * This method is extracted from the scheduled task for testability.
     */
    static void checkAllPlayersMovement() {
        for (UUID playerUUID : locationMap.keySet()) {
            checkPlayerMovement(playerUUID);
        }
    }

    /**
     * Check if a single player has moved during teleport delay.
     * This method is extracted from the scheduled task for testability.
     *
     * @param playerUUID the UUID of the player to check
     * @return true if the player moved (teleport should be cancelled), false otherwise
     */
    static boolean checkPlayerMovement(UUID playerUUID) {
        if (!teleportingPlayers.getOrDefault(playerUUID, false)) {
            // ConcurrentHashMap.put(key, null) throws NullPointerException, unlike the HashMap
            // this field used to be -- remove() is the value-agnostic equivalent: absent from
            // the map reads as null via get() either way (D-05/GEN-08 concurrency conversion).
            locationMap.remove(playerUUID);
            return false;
        }
        Player player = Bukkit.getPlayer(playerUUID);
        if (player == null) {
            return false;
        }
        if (locationMap.putIfAbsent(playerUUID, Position.of(player)) == null) {
            return false;
        }
        if (hasMoved(player)) {
            teleportingPlayers.put(playerUUID, false);
            return true;
        }
        return false;
    }

    private static boolean hasMoved(Player player) {
        Position start = locationMap.get(player.getUniqueId());
        Countdown countdown = activeCountdowns.get(player.getUniqueId());
        return start == null || !start.isWithin(countdown == null ? 0 : countdown.moveTolerance, Position.of(player));
    }

    /** Where a player stood, without keeping the world itself reachable. */
    private record Position(UUID world, double x, double y, double z) {
        static Position of(Player player) {
            Location location = player.getLocation();
            return new Position(location.getWorld().getUID(), location.getX(), location.getY(), location.getZ());
        }

        boolean isWithin(double distance, Position other) {
            return world.equals(other.world)
                    && Math.hypot(Math.hypot(x - other.x, y - other.y), z - other.z) <= distance;
        }
    }

    /** One pending countdown. Whoever claims it first decides how it ends. */
    private static final class Countdown implements TeleportWarmup {
        private final double moveTolerance;
        @Nullable
        private final IntFunction<Title> text;
        private final CompletableFuture<TeleportResult> outcome = new CompletableFuture<>();
        private final AtomicBoolean claimed = new AtomicBoolean();
        private volatile TaskHandle handle;
        /** What an unclaimed countdown reports when its task ends. */
        private volatile TeleportResult endedAs = TeleportResult.CANCELLED;
        /** Seconds left. Only the player's own thread reads or writes it once the countdown runs. */
        private float timeLeft;

        Countdown(double moveTolerance, @Nullable IntFunction<Title> text) {
            this.moveTolerance = moveTolerance;
            this.text = text;
        }

        boolean claim() {
            return claimed.compareAndSet(false, true);
        }

        @Override
        public boolean cancel() {
            if (!claim()) {
                return false;
            }
            // Ending the task clears the player's countdown state before the caller's actions run.
            handle.cancel();
            outcome.complete(TeleportResult.CANCELLED);
            return true;
        }

        @Override
        public CompletionStage<TeleportResult> result() {
            return outcome.minimalCompletionStage();
        }
    }

    @Override
    public void teleport(Player player, Location location) {
        ensurePlayerCacheRegistered();
        tryTeleport(player, location);
    }

    @Override
    public TeleportResult teleportNow(Player player, Location location) {
        if (!player.isOnline()) {
            return TeleportResult.PLAYER_LEFT;
        }
        ensurePlayerCacheRegistered();
        if (!isDestinationLoaded(location)) {
            finishTeleport(player, player.getLocation(), false);
            return TeleportResult.REFUSED;
        }
        return tryTeleport(player, location) ? TeleportResult.MOVED : TeleportResult.REFUSED;
    }

    private static boolean tryTeleport(Player player, Location location) {
        Location origin = player.getLocation();
        return finishTeleport(player, origin, player.teleport(location));
    }

    private static boolean finishTeleport(Player player, Location origin, boolean success) {
        if (!success) {
            player.showTitle(Title.title(FrameworkMessages.messages().render(TELEPORT_FAILED_TITLE, player),
                    Component.empty(), times(10, 50, 20)));
            return false;
        }
        inMemoryLocationRecord.put(player.getUniqueId(), origin);
        player.playSound(player.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 1, 0);
        return true;
    }

    @Override
    public void delayTeleport(Player player, Location location, int delay) {
        startCountdown(player, location, delay, new Countdown(0, null));
    }

    @Override
    public TeleportWarmup startWarmup(Player player, Location location, int seconds, double moveTolerance,
                                      @Nullable IntFunction<Title> countdown) {
        if (seconds < 0) {
            throw new IllegalArgumentException("seconds must not be negative: " + seconds);
        }
        if (Double.isNaN(moveTolerance) || moveTolerance < 0) {
            throw new IllegalArgumentException("moveTolerance must be zero or more: " + moveTolerance);
        }
        Countdown warmup = new Countdown(moveTolerance, countdown);
        startCountdown(player, location, seconds, warmup);
        return warmup;
    }

    private void startCountdown(Player player, Location location, int delay, Countdown countdown) {
        ensurePlayerCacheRegistered();
        initScheduler();
        UUID playerUUID = player.getUniqueId();
        Location target = location.clone();
        // This is only a prefetch. Paper's teleportAsync handles a still-cold chunk at expiry.
        if (target.isWorldLoaded()) {
            target.getWorld().getChunkAtAsync(target);
        }
        countdown.timeLeft = delay;
        countdown.handle = FrameworkScheduling.scheduler().entity(player).runRepeating(
                Duration.ZERO, Ticks.of(10), handle -> tick(handle, player, target, delay != 0, countdown));
        Countdown previous = activeCountdowns.put(playerUUID, countdown);
        if (delay == 0) {
            locationMap.remove(playerUUID);
        } else {
            locationMap.put(playerUUID, Position.of(player));
        }
        teleportingPlayers.put(playerUUID, true);
        countdown.handle.completion().whenComplete((ignored, failure) -> ended(playerUUID, countdown));
        // Last, because the replaced warm-up's caller may react by starting another one.
        if (previous != null) {
            previous.handle.cancel();
        }
    }

    @SuppressWarnings("PMD.CompareObjectsWithEquals") // Identity: a replacement is a different countdown.
    private static void tick(TaskHandle handle, Player player, Location target, boolean checkMovement,
                             Countdown countdown) {
        UUID playerUUID = player.getUniqueId();
        if (activeCountdowns.get(playerUUID) != countdown) {
            handle.cancel();
            return;
        }
        boolean goesOn = false;
        try {
            goesOn = advance(player, target, checkMovement, countdown);
        } finally {
            // A failed tick must not repeat, especially after teleport() has already moved the player.
            if (!goesOn) {
                handle.cancel();
            }
        }
    }

    @SuppressWarnings("PMD.CompareObjectsWithEquals") // Identity: a reloaded world is a different object.
    private static boolean isDestinationLoaded(Location target) {
        return target.isWorldLoaded() && Bukkit.getWorld(target.getWorld().getUID()) == target.getWorld();
    }

    /** Runs one countdown step and returns whether another one follows. */
    private static boolean advance(Player player, Location target, boolean checkMovement, Countdown countdown) {
        if (!player.isOnline()) {
            countdown.endedAs = TeleportResult.PLAYER_LEFT;
            return false;
        }
        if (!isDestinationLoaded(target)) {
            countdown.endedAs = TeleportResult.REFUSED;
            finishTeleport(player, player.getLocation(), false);
            return false;
        }
        if (checkMovement && countdown.timeLeft == 0 && hasMoved(player)) {
            teleportingPlayers.replace(player.getUniqueId(), false);
        }
        DelayTeleportResult result = processDelayTeleportTick(player, target, countdown.timeLeft);
        countdown.timeLeft = result.remainingTime;
        return !result.shouldCancel;
    }

    /** Clears the countdown's state, then reports the result unless a cancel or the move itself does. */
    private static void ended(UUID playerUUID, Countdown countdown) {
        if (activeCountdowns.remove(playerUUID, countdown)) {
            locationMap.remove(playerUUID);
            teleportingPlayers.replace(playerUUID, false);
        }
        if (countdown.claim()) {
            countdown.outcome.complete(countdown.handle.state() == TaskState.RETIRED
                    ? TeleportResult.PLAYER_LEFT : countdown.endedAs);
        }
    }

    /**
     * Result object for delay teleport tick processing.
     */
    static class DelayTeleportResult {
        final boolean shouldCancel;
        final float remainingTime;

        DelayTeleportResult(boolean shouldCancel, float remainingTime) {
            this.shouldCancel = shouldCancel;
            this.remainingTime = remainingTime;
        }
    }

    /**
     * Process a single tick of the delay teleport countdown.
     * This method is extracted from the scheduled task for testability.
     *
     * @param player   the player being teleported
     * @param location the target location
     * @param time     the current remaining time
     * @return the result containing whether to cancel and the new remaining time
     */
    static DelayTeleportResult processDelayTeleportTick(Player player, Location location, float time) {
        Countdown countdown = activeCountdowns.get(player.getUniqueId());
        if (!teleportingPlayers.getOrDefault(player.getUniqueId(), false)) {
            var messages = FrameworkMessages.messages();
            player.showTitle(Title.title(messages.render(TELEPORT_FAILED_TITLE, player),
                    messages.render(TELEPORT_FAILED_SUBTITLE, player), times(10, 50, 20)));
            return new DelayTeleportResult(true, time);
        }
        if (time == 0) {
            teleportingPlayers.put(player.getUniqueId(), false);
            if (countdown == null) {
                submitMove(player, location, new CompletableFuture<>());
            } else if (countdown.claim()) {
                submitMove(player, location, countdown.outcome);
            }
            return new DelayTeleportResult(true, time);
        }
        if ((time / 0.5 % 2) == 0) {
            if (countdown != null && countdown.text != null) {
                Title title = Objects.requireNonNull(countdown.text.apply((int) time), "countdown title");
                // The caller's function may itself have cancelled the warm-up.
                if (countdown.claimed.get()) {
                    return new DelayTeleportResult(true, time);
                }
                player.showTitle(title);
                return new DelayTeleportResult(false, time - 0.5f);
            }
            var messages = FrameworkMessages.messages();
            player.showTitle(Title.title(messages.render(TELEPORT_PENDING_TITLE, player),
                    messages.render(TELEPORT_PENDING_SUBTITLE, player, Arg.number("seconds", (int) time)), times(10, 70, 20)));
        }
        return new DelayTeleportResult(false, time - 0.5f);
    }

    /** Hands the move to the server. Always completes {@code outcome}, even if no feedback can be shown. */
    private static void submitMove(Player player, Location target, CompletableFuture<TeleportResult> outcome) {
        var origin = new AtomicReference<>(player.getLocation());
        UltiTools owner = UltiTools.getInstance();
        CompletableFuture<Boolean> move;
        try {
            move = observeMove(player, target, owner, origin);
        } catch (RuntimeException | Error failure) {
            outcome.complete(TeleportResult.REFUSED);
            throw failure;
        }
        move.whenComplete((success, failure) -> {
            boolean moved = failure == null && Boolean.TRUE.equals(success);
            Runnable report = () -> outcome.complete(moved ? TeleportResult.MOVED
                    : player.isOnline() ? TeleportResult.REFUSED : TeleportResult.PLAYER_LEFT);
            Runnable feedback = () -> {
                try {
                    showOutcome(player, origin.get(), moved, owner);
                } finally {
                    report.run();
                }
            };
            // A future can also fail on a worker. Only touch the player on the owning thread.
            if (Bukkit.isPrimaryThread()) {
                feedback.run();
            } else if (owner != null && isRunning(owner)) {
                try {
                    // Reports from here only if the player left before the feedback could run.
                    FrameworkScheduling.scheduler().entity(player).run(feedback).completion()
                            .whenComplete((ignored, undelivered) -> report.run());
                } catch (RejectedExecutionException stopping) {
                    report.run();
                }
            } else {
                report.run();
            }
        });
    }

    private static void showOutcome(Player player, Location origin, boolean moved, UltiTools owner) {
        if (isRunning(owner) && player.isOnline() && finishTeleport(player, origin, moved)) {
            player.showTitle(Title.title(FrameworkMessages.messages().render(TELEPORT_SUCCESS_TITLE, player),
                    Component.empty(), times(10, 50, 20)));
        }
    }

    /** Whether the framework that submitted a move is still the running one; both are null in unit tests. */
    @SuppressWarnings("PMD.CompareObjectsWithEquals") // Identity: a reloaded framework is a different instance.
    private static boolean isRunning(@Nullable UltiTools owner) {
        return owner == UltiTools.getInstance() && (owner == null || owner.isEnabled());
    }

    // Paper may spend several ticks loading chunks between submission and the actual move.
    // Capture the event origin before other plugins can redirect the destination.
    private static CompletableFuture<Boolean> observeMove(Player player, Location target, UltiTools owner,
                                                           AtomicReference<Location> origin) {
        if (owner == null) {
            return player.teleportAsync(target);
        }
        Listener observer = new Listener() {};
        Bukkit.getPluginManager().registerEvent(PlayerTeleportEvent.class, observer, EventPriority.LOWEST,
                (listener, raw) -> {
                    var event = (PlayerTeleportEvent) raw;
                    if (player.equals(event.getPlayer()) && target.equals(event.getTo())) {
                        origin.set(event.getFrom().clone());
                    }
                }, owner);
        try {
            return player.teleportAsync(target).whenComplete((ok, error) ->
                    PlayerTeleportEvent.getHandlerList().unregister(observer));
        } catch (RuntimeException | Error failure) {
            PlayerTeleportEvent.getHandlerList().unregister(observer);
            throw failure;
        }
    }

    private static Title.Times times(long fadeIn, long stay, long fadeOut) {
        return Title.Times.times(net.kyori.adventure.util.Ticks.duration(fadeIn),
                net.kyori.adventure.util.Ticks.duration(stay), net.kyori.adventure.util.Ticks.duration(fadeOut));
    }

    /**
     * Set a player's teleporting status. Used for testing.
     */
    static void setTeleportingStatus(UUID playerUUID, boolean status) {
        teleportingPlayers.put(playerUUID, status);
    }

    /**
     * Get a player's teleporting status. Used for testing.
     */
    static Boolean getTeleportingStatus(UUID playerUUID) {
        return teleportingPlayers.get(playerUUID);
    }

    /**
     * Clear all teleporting data. Used for testing.
     */
    static void clearTeleportingData() {
        teleportingPlayers.clear();
        locationMap.clear();
    }

    @Override
    public Optional<Location> getLastTeleportLocation(UUID uuid) {
        return Optional.ofNullable(inMemoryLocationRecord.get(uuid)).map(Location::clone);
    }

    /**
     * The display name. English, named after the service interface, like {@code DefaultEmailService}'s
     * {@code "EmailService"}; it is no longer the folder name, see {@link #getResourceFolderName()}.
     */
    @Override
    public String getName() {
        return "TeleportService";
    }

    /**
     * The resource folder name, kept at its pre-6.3.0 value so an existing install keeps its folder.
     * {@link com.ultikits.ultitools.interfaces.BaseService#getResourceFolderName()} defaults to
     * {@link #getName()}, which changed; this override pins the folder instead. It is an identifier,
     * not text shown to anyone.
     */
    @Override
    public String getResourceFolderName() {
        return "传送服务";
    }

    @Override
    public String getAuthor() {
        return "wisdomme";
    }

    @Override
    public int getVersion() {
        return 1;
    }
}
