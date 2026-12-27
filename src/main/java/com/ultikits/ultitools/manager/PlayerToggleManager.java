package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.entities.ModifyResult;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.manager.PlayerToggleRow.Choice;
import com.ultikits.ultitools.playerdata.PlayerData;
import com.ultikits.ultitools.playerdata.PlayerRow;
import com.ultikits.ultitools.playerdata.internal.HostPlayerData;
import com.ultikits.ultitools.scheduling.internal.FrameworkScheduling;
import com.ultikits.ultitools.services.PlayerToggle;
import com.ultikits.ultitools.services.PlayerToggles;
import com.ultikits.ultitools.text.Text;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.regex.Pattern;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * Answers and stores the toggles of every {@link PlayerToggles}. The rows are {@link PlayerData} that the
 * framework itself owns, so they stay readable while a module or external plugin unloads. Nothing is opened,
 * and no table is created, until the first toggle is registered.
 */
@ApiStatus.Internal
public final class PlayerToggleManager implements Listener {
    private static final Pattern ID = Pattern.compile("[a-z0-9_-]{1,64}");
    private static final Duration FIRST_RETRY = Duration.ofSeconds(5);
    private static final Duration LAST_RETRY = Duration.ofSeconds(60);
    private static final Duration LONGEST_LOGIN_DELAY = Duration.ofSeconds(2);

    private final PlayerDataManager playerData;
    /** Oldest first. Two copies of a module can both have the same id while one replaces the other. */
    private final List<Toggle> registered = new CopyOnWriteArrayList<>();
    private final AtomicBoolean opened = new AtomicBoolean();
    /** What is wrong with stored rows, each logged once. */
    private final Set<String> reported = ConcurrentHashMap.newKeySet();
    private volatile @Nullable PlayerData<PlayerToggleRow> rows;
    private volatile @Nullable HostPlayerData host;
    private boolean stopping;

    PlayerToggleManager(PlayerDataManager playerData) {
        this.playerData = playerData;
    }

    /** Names are the identity on purpose: a module finds its choices again after an update or restart. */
    Owned serviceFor(boolean module, String name) {
        return new Owned(this, (module ? "module:" : "plugin:") + name);
    }

    List<Toggle> registered() {
        return List.copyOf(registered);
    }

    /** The toggles of one module instance or one external connection. */
    static final class Owned implements PlayerToggles {
        private final PlayerToggleManager manager;
        private final String owner;
        private final Set<String> ids = new HashSet<>();
        private boolean withdrawn;

        private Owned(PlayerToggleManager manager, String owner) {
            this.manager = manager;
            this.owner = owner;
        }

        @Override
        public Builder define(String id, Text name, BooleanSupplier byDefault) {
            if (!ID.matcher(id).matches()) {
                throw new IllegalArgumentException("Toggle id '" + id + "' of " + owner
                        + " must have 1 to 64 characters of a-z, 0-9, '_' and '-'.");
            }
            return new Definition(this, id, Objects.requireNonNull(name, "name"),
                    Objects.requireNonNull(byDefault, "byDefault"));
        }

        private synchronized PlayerToggle register(Definition definition) {
            if (withdrawn) {
                throw new IllegalStateException("Cannot register toggle '" + definition.id + "': " + owner
                        + " was unloaded.");
            }
            if (!ids.add(definition.id)) {
                throw new IllegalStateException(owner + " has already registered a toggle with the id '"
                        + definition.id + "'.");
            }
            Toggle toggle = new Toggle(manager, this, definition);
            manager.registered.add(toggle);
            manager.openOnce();
            return toggle;
        }

        /** The toggles themselves keep answering, for the owner's own cleanup code. */
        synchronized void withdraw() {
            withdrawn = true;
            manager.registered.removeIf(toggle -> toggle.owned.equals(this));
        }
    }

    private static final class Definition implements PlayerToggles.Builder {
        private final Owned owned;
        private final String id;
        private final Text name;
        private final BooleanSupplier byDefault;
        private @Nullable String permission;
        private @Nullable Boolean whenUnavailable;

        private Definition(Owned owned, String id, Text name, BooleanSupplier byDefault) {
            this.owned = owned;
            this.id = id;
            this.name = name;
            this.byDefault = byDefault;
        }

        @Override
        public PlayerToggles.Builder permission(String node) {
            if (node.isBlank()) {
                throw new IllegalArgumentException("The permission of toggle '" + id + "' of " + owned.owner + " is blank.");
            }
            permission = node;
            return this;
        }

        @Override
        public PlayerToggles.Builder whenUnavailable(boolean on) {
            whenUnavailable = on;
            return this;
        }

        @Override
        public PlayerToggle register() {
            return owned.register(this);
        }
    }

    static final class Toggle implements PlayerToggle {
        private final PlayerToggleManager manager;
        private final Owned owned;
        private final String id;
        private final Text name;
        private final BooleanSupplier byDefault;
        private final @Nullable String permission;
        private final @Nullable Boolean whenUnavailable;

        private Toggle(PlayerToggleManager manager, Owned owned, Definition definition) {
            this.manager = manager;
            this.owned = owned;
            id = owned.owner + "/" + definition.id;
            name = definition.name;
            byDefault = definition.byDefault;
            permission = definition.permission;
            whenUnavailable = definition.whenUnavailable;
        }

        Text name() { return name; }

        @Override public String id() { return id; }

        @Override
        public Reason reason(Player player) {
            if (permission != null && !player.hasPermission(permission)) { return Reason.NO_PERMISSION; }
            return reason(manager.choice(player.getUniqueId(), id));
        }

        private static Reason reason(@Nullable Choice choice) {
            if (choice == null || choice.problem() != null) { return Reason.UNAVAILABLE; }
            return choice.on() == null ? Reason.DEFAULT : Reason.CHOSEN;
        }

        @Override
        public boolean isOn(Player player) {
            if (permission != null && !player.hasPermission(permission)) { return false; }
            Choice choice = manager.choice(player.getUniqueId(), id);
            return switch (reason(choice)) {
                case CHOSEN -> choice.on();
                case UNAVAILABLE -> whenUnavailable == null ? byDefault.getAsBoolean() : whenUnavailable;
                default -> byDefault.getAsBoolean();
            };
        }

        @Override
        public CompletableFuture<Optional<Boolean>> storedChoice(UUID player) {
            Objects.requireNonNull(player, "player");
            return manager.onRows(data -> data.load(player).thenApply(copy -> {
                Choice choice = copy.row().map(row -> row.choice(id)).orElse(Choice.NONE);
                if (choice.problem() != null) { throw unreadable(player, choice.problem()); }
                return Optional.ofNullable(choice.on());
            }));
        }

        @Override
        public CompletableFuture<Void> choose(UUID player, boolean on) {
            Objects.requireNonNull(player, "player");
            return manager.onRows(data -> data.change(player, row -> {
                try {
                    return row.choose(id, on);
                } catch (IllegalArgumentException unreadable) {
                    throw unreadable(player, unreadable.getMessage());
                }
            }).thenApply(result -> {
                if (result == ModifyResult.CONTENDED) {
                    throw new DataAccessException(ErrorCode.DATA_OPERATION_FAILED,
                            "The choice was not stored, because other writers kept changing the row of " + player + ".");
                }
                return null;
            }));
        }
    }

    /** Returns {@code null} if the player's row is not in memory. */
    private @Nullable Choice choice(UUID player, String toggle) {
        PlayerData<PlayerToggleRow> data = rows;
        PlayerRow<PlayerToggleRow> copy = data == null ? PlayerRow.notLoaded() : data.get(player);
        if (!copy.isLoaded()) { return null; }
        Choice choice = copy.row().map(row -> row.choice(toggle)).orElse(Choice.NONE);
        if (choice.problem() != null && reported.add(player + " " + choice.problem())) {
            log(Level.WARNING, unreadable(player, choice.problem()).getMessage()
                    + " Until that is corrected, the choice counts as unknown.", null);
        }
        return choice;
    }

    private static DataAccessException unreadable(UUID player, String problem) {
        return new DataAccessException(ErrorCode.DATA_OPERATION_FAILED, "The row of player " + player + " in the table "
                + PlayerToggleRow.TABLE + " cannot be used: " + problem + ".");
    }

    private <T> CompletableFuture<T> onRows(Function<PlayerData<PlayerToggleRow>, CompletableFuture<T>> call) {
        PlayerData<PlayerToggleRow> data = rows;
        if (data == null) {
            return CompletableFuture.failedFuture(new DataAccessException(ErrorCode.DATA_OPERATION_FAILED,
                    "The table " + PlayerToggleRow.TABLE + " is not open."));
        }
        try {
            return call.apply(data);
        } catch (RejectedExecutionException stopped) {
            return CompletableFuture.failedFuture(stopped);
        }
    }

    private void openOnce() {
        if (opened.compareAndSet(false, true)) { open(FIRST_RETRY); }
    }

    /** A table that cannot be opened must not stop the module that registers a toggle. */
    private void open(Duration retry) {
        try {
            UltiTools framework = UltiTools.getInstance();
            // Before the player data is told, because that makes joining players wait while it opens a table.
            use(framework.getDataStore().getOperator(
                    new DataScope("UltiTools", framework.getDataFolder(), Set.of(PlayerToggleRow.class)), PlayerToggleRow.class));
        } catch (RuntimeException failure) { // NOPMD - whatever failed, the next attempt may succeed
            if (retry.equals(FIRST_RETRY)) {
                log(Level.WARNING, "Could not open the table " + PlayerToggleRow.TABLE + ". Until a later attempt succeeds, "
                        + "what players chose is unknown and cannot be changed", failure);
            }
            Duration doubled = retry.multipliedBy(2);
            Duration next = doubled.compareTo(LAST_RETRY) > 0 ? LAST_RETRY : doubled;
            try {
                FrameworkScheduling.scheduler().async().runLater(retry, () -> open(next));
            } catch (RejectedExecutionException | IllegalPluginAccessException stopping) {
                log(Level.FINE, "No further attempt while the server stops", stopping);
            }
        }
    }

    private synchronized void use(DataOperator<PlayerToggleRow> table) {
        if (stopping) { return; }
        HostPlayerData opening = playerData.serviceFor(this, FrameworkScheduling.scheduler(), new HostPlayerData.Operators() {
            @Override
            @SuppressWarnings("unchecked") // Only this manager uses this player data, and only for this entity.
            public <T extends BaseDataEntity<String>> DataOperator<T> open(Class<T> entity) {
                return (DataOperator<T>) table;
            }
        });
        rows = opening.of(PlayerToggleRow.class);
        host = opening;
    }

    /**
     * Reads what the player chose before the player joins, so that join listeners get the real answers. Never refuses
     * the player: if the choices are not there in time, they are unknown until the load that follows the join.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onLogin(AsyncPlayerPreLoginEvent event) {
        HostPlayerData data = host;
        if (data == null || registered.isEmpty() || event.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) { return; }
        try {
            data.expect(event.getUniqueId()).get(LONGEST_LOGIN_DELAY.toNanos(), TimeUnit.NANOSECONDS);
        } catch (ExecutionException | TimeoutException | RejectedExecutionException unread) {
            log(Level.FINE, "The choices of " + event.getUniqueId() + " are read after the join instead", unread);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /** Waits a bounded time until every choice is stored. Called while the data stores are still open. */
    void close() {
        synchronized (this) { stopping = true; }
        playerData.unload(this);
    }

    private static void log(Level level, String message, @Nullable Throwable failure) {
        Bukkit.getLogger().log(level, "[UltiTools-API] " + message, failure);
    }
}
