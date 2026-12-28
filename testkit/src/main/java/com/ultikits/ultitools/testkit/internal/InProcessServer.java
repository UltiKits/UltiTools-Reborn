package com.ultikits.ultitools.testkit.internal;
import com.ultikits.ultitools.testkit.ui.TestDialogs;
import com.ultikits.ultitools.ui.dialog.DialogPresenter;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Level;

import org.bukkit.event.player.PlayerKickEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import io.papermc.paper.threadedregions.scheduler.EntityScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.Component;

/**
 * MockBukkit's server, except that a player who leaves takes the waiting entity tasks along, as on Paper:
 * {@code PlayerList#remove} retires the player's scheduler right after {@code PlayerQuitEvent}, and a retired
 * scheduler refuses every task. MockBukkit keeps such tasks. This covers players that the server creates; a
 * {@code PlayerMock} that a test constructs itself keeps MockBukkit's scheduler.
 */
final class InProcessServer extends ServerMock implements DialogPresenter.TestServer {
    final TestDialogs capture = new TestDialogs();
    @Override public DialogPresenter dialogs() { return capture.presenter(); }
    @Override public long dialogNanos() { return getScheduler().getCurrentTick() * 50_000_000L; }

    @Override
    public PlayerMock addPlayer() {
        // An unknown id takes the next name of MockBukkit's own sequence and is not remembered.
        UUID id = UUID.randomUUID();
        return join(new Player(this, getOfflinePlayer(id).getName(), id));
    }

    @Override
    public PlayerMock addPlayer(String name) {
        return join(new Player(this, name, UUID.randomUUID()));
    }

    private PlayerMock join(Player player) {
        addPlayer(player);
        return player;
    }

    /** Every join ends here, a return through {@code PlayerMock#reconnect()} included. */
    @Override
    public void addPlayer(PlayerMock player) {
        if (player instanceof Player own) {
            own.startSession();
        }
        super.addPlayer(player);
        // The login, or the whitelist after the join event, can still have refused the player.
        retireGone(List.of(player));
    }

    @Override
    public void setPlayers(int num) {
        var before = List.copyOf(getOnlinePlayers());
        getPlayerList().clearOnlinePlayers();
        retireGone(before);
        super.setPlayers(num);
    }

    /** A failed assertion in a callback surfaces, but only after every task of these players has ended. */
    private static void retireGone(List<? extends PlayerMock> players) {
        var ended = new ArrayList<Waiting>();
        for (var player : players) {
            if (player instanceof Player own && !own.isOnline()) {
                ended.addAll(own.session.retire());
            }
        }
        Error first = null;
        for (var task : ended) {
            try {
                task.runRetired();
            } catch (Error failure) {
                first = first == null ? failure : first;
            }
        }
        if (first != null) {
            throw first;
        }
    }

    private static final class Player extends PlayerMock {
        private volatile Session session = new Session(super.getScheduler());

        private Player(ServerMock server, String name, UUID id) {
            super(server, name, id);
        }

        /** Paper creates a new player for each session; a test keeps using the same object. */
        void startSession() {
            if (session.isRetired()) {
                session = new Session(super.getScheduler());
            }
        }

        @Override
        public EntityScheduler getScheduler() {
            return session;
        }

        @Override
        public boolean disconnect() {
            boolean left = super.disconnect();
            retireGone(List.of(this));
            return left;
        }

        /** The other {@code kick} methods and banning end here. MockBukkit fires no quit event for it. */
        @Override
        public void kick(@Nullable Component message, PlayerKickEvent.Cause cause) {
            super.kick(message, cause);
            retireGone(List.of(this));
        }
    }

    /** The scheduler of one stay on the server. It is retired once and never comes back. */
    private static final class Session implements EntityScheduler {
        private final EntityScheduler live;
        private final Set<Waiting> waiting = new LinkedHashSet<>();
        private boolean retired;

        private Session(EntityScheduler live) {
            this.live = live;
        }

        synchronized boolean isRetired() {
            return retired;
        }

        /** @return the tasks that were waiting; the caller runs their callbacks, outside the lock */
        synchronized List<Waiting> retire() {
            retired = true;
            var ended = List.copyOf(waiting);
            waiting.clear();
            return ended;
        }

        /** Submits under the lock, so that a task is either refused or known to {@link #retire()}. */
        private synchronized <T> T submit(Plugin plugin, Object run, @Nullable Runnable onRetired,
                                          boolean repeating, T refused, Function<Waiting, T> submission) {
            Objects.requireNonNull(plugin, "plugin");
            Objects.requireNonNull(run, "task");
            if (retired) {
                return refused;
            }
            var task = new Waiting(this, plugin, onRetired, repeating);
            T submitted = submission.apply(task);
            waiting.add(task);
            return submitted;
        }

        synchronized boolean claim(Waiting task) {
            return task.repeating ? waiting.contains(task) : waiting.remove(task);
        }

        @Override
        public boolean execute(Plugin plugin, Runnable run, @Nullable Runnable onRetired, long delay) {
            return submit(plugin, run, onRetired, false, false,
                    task -> live.execute(plugin, task.ifWaiting(run), task.ifWaiting(task::runRetired), delay));
        }

        @Override
        public @Nullable ScheduledTask run(Plugin plugin, Consumer<ScheduledTask> run, @Nullable Runnable onRetired) {
            return submit(plugin, run, onRetired, false, null,
                    task -> live.run(plugin, task.ifWaiting(run), task.ifWaiting(task::runRetired)));
        }

        @Override
        public @Nullable ScheduledTask runDelayed(Plugin plugin, Consumer<ScheduledTask> run,
                                                  @Nullable Runnable onRetired, long delay) {
            return submit(plugin, run, onRetired, false, null,
                    task -> live.runDelayed(plugin, task.ifWaiting(run), task.ifWaiting(task::runRetired), delay));
        }

        @Override
        public @Nullable ScheduledTask runAtFixedRate(Plugin plugin, Consumer<ScheduledTask> run,
                                                      @Nullable Runnable onRetired, long initialDelay, long period) {
            return submit(plugin, run, onRetired, true, null, task -> live.runAtFixedRate(plugin, task.ifWaiting(run),
                    task.ifWaiting(task::runRetired), initialDelay, period));
        }
    }

    /** One submitted task; a repeating one waits until its session ends. Compared by identity. */
    private static final class Waiting {
        private final Session session;
        private final Plugin plugin;
        private final @Nullable Runnable onRetired;
        private final boolean repeating;

        private Waiting(Session session, Plugin plugin, @Nullable Runnable onRetired, boolean repeating) {
            this.session = session;
            this.plugin = plugin;
            this.onRetired = onRetired;
            this.repeating = repeating;
        }

        Runnable ifWaiting(Runnable action) {
            return () -> {
                if (session.claim(this)) {
                    action.run();
                }
            };
        }

        Consumer<ScheduledTask> ifWaiting(Consumer<ScheduledTask> action) {
            return scheduled -> {
                if (session.claim(this)) {
                    action.accept(scheduled);
                }
            };
        }

        /** Like Paper, skips a disabled plugin and logs an exception, so that the other tasks still retire. */
        void runRetired() {
            if (onRetired == null || !plugin.isEnabled()) {
                return;
            }
            try {
                onRetired.run();
            } catch (RuntimeException failure) {
                plugin.getLogger().log(Level.WARNING, "Entity task for " + plugin.getName()
                        + " generated an exception", failure);
            }
        }
    }
}
