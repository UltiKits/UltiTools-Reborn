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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
    /** What the administrator set for everybody, by full id. Empty for a value that is neither on nor off. */
    private volatile Map<String, Optional<Boolean>> fixed = Map.of();
    private volatile Runnable registrationListener = () -> { };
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

    /** What players can see, by full id: of two copies of a module, the one that registered last. */
    Map<String, Toggle> current() {
        Map<String, Toggle> current = new LinkedHashMap<>();
        registered.forEach(toggle -> current.put(toggle.id, toggle));
        return current;
    }

    void fix(Map<String, Optional<Boolean>> values) { fixed = Map.copyOf(values); }

    /** Runs after every registration and withdrawal, on the thread that caused it. */
    void onRegistration(Runnable listener) { registrationListener = listener; }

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
            manager.registrationListener.run();
            return toggle;
        }

        /** The toggles themselves keep answering, for the owner's own cleanup code. */
        synchronized void withdraw() {
            withdrawn = true;
            if (manager.registered.removeIf(toggle -> toggle.owned.equals(this))) { manager.registrationListener.run(); }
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

        /** The name of the module or external plugin, without its kind. */
        String ownerName() { return owned.owner.substring(owned.owner.indexOf(':') + 1); }

        @Nullable Boolean whenUnavailable() { return whenUnavailable; }

        /** Whether the administrator's configuration decides, also with a value that is not usable. */
        boolean isFixed() { return manager.fixed.containsKey(id); }

        @Override public String id() { return id; }

        @Override public Reason reason(Player player) { return decide(player).reason; }

        @Override
        public boolean isOn(Player player) {
            Decision decision = decide(player);
            return decision.on == null ? byDefault.getAsBoolean() : decision.on;
        }

        /** {@code on} is {@code null} if the default value applies, which only {@link #isOn} asks for. */
        private record Decision(Reason reason, @Nullable Boolean on) { }

        private Decision decide(Player player) {
            if (permission != null && !player.hasPermission(permission)) { return new Decision(Reason.NO_PERMISSION, false); }
            Optional<Boolean> set = manager.fixed.get(id);
            if (set != null) {
                return set.map(on -> new Decision(Reason.FIXED, on)).orElseGet(() -> new Decision(Reason.UNAVAILABLE, whenUnavailable));
            }
            Choice choice = manager.choice(player.getUniqueId(), id);
            if (choice == null || choice.problem() != null) { return new Decision(Reason.UNAVAILABLE, whenUnavailable); }
            return new Decision(choice.on() == null ? Reason.DEFAULT : Reason.CHOSEN, choice.on());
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
            return manager.choose(Objects.requireNonNull(player, "player"), Map.of(id, on));
        }
    }

    /** Stores choices by full id, all of them or none. */
    CompletableFuture<Void> choose(UUID player, Map<String, Boolean> choices) {
        return onRows(data -> data.change(player, row -> {
            boolean changed = false;
            for (Map.Entry<String, Boolean> choice : choices.entrySet()) {
                try {
                    changed |= row.choose(choice.getKey(), choice.getValue());
                } catch (IllegalArgumentException unreadable) {
                    throw unreadable(player, unreadable.getMessage());
                }
            }
            return changed;
        }).thenApply(result -> {
            if (result == ModifyResult.CONTENDED) {
                throw new DataAccessException(ErrorCode.DATA_OPERATION_FAILED,
                        "The choice was not stored, because other writers kept changing the row of " + player + ".");
            }
            return null;
        }));
    }

    /** Reads an online player's row again. Fails if it cannot be used. */
    CompletableFuture<Void> reread(UUID player) {
        return onRows(data -> data.load(player).thenAccept(copy -> copy.row().map(PlayerToggleRow::problem).ifPresent(problem -> {
            throw unreadable(player, problem);
        })));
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
