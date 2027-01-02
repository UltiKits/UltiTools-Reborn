package com.ultikits.ultitools.abstracts.command;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.compat.ScopedValue;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.internal.FrameworkScheduling;
import com.ultikits.ultitools.scheduling.internal.UnloadWait;
import com.ultikits.ultitools.text.Messages;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.Objects;
import java.util.Set;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;

/** Framework services for executors constructed outside the root container. */
@ApiStatus.Internal
public final class CommandRuntime {
    private static final ScopedValue<CommandWaitBudget> UNLOAD_BUDGET = ScopedValue.newInstance();
    private static volatile Services testServices;
    private static CommandWaitBudget shutdownBudget;
    private static Supplier<CommandWaitBudget> waitBudgets = CommandWaitBudget::new;

    /** Starts the command shutdown allowance once; repeated calls never replenish it. */
    public static synchronized void beginShutdown() {
        if (shutdownBudget == null) {
            shutdownBudget = waitBudgets.get();
        }
    }

    /** Starts a new framework enable lifecycle, with no active server-stop allowance. */
    public static synchronized void beginEnable() {
        shutdownBudget = null;
    }

    static synchronized CommandWaitBudget waitBudget() {
        return shutdownBudget == null && UNLOAD_BUDGET.isBound() ? UNLOAD_BUDGET.get() : newUnloadBudget();
    }

    private static synchronized CommandWaitBudget newUnloadBudget() {
        return shutdownBudget == null ? waitBudgets.get() : shutdownBudget;
    }

    /**
     * Runs one module's or external plugin's teardown with a single ten-second allowance, shared by
     * its async commands and its ordered background work. A nested teardown gets its own allowance.
     * During server stop every teardown uses the shutdown's remaining allowance instead.
     */
    public static <T> T withUnloadBudget(Supplier<T> teardown) {
        return ScopedValue.where(UNLOAD_BUDGET, newUnloadBudget()).call(teardown::get);
    }

    /** Returns the current teardown's remaining allowance for work other than commands. */
    public static UnloadWait unloadWait() {
        return waitBudget()::await;
    }

    static AutoCloseable overrideWaitBudgets(Supplier<CommandWaitBudget> factory) {
        Supplier<CommandWaitBudget> previous = waitBudgets;
        CommandWaitBudget previousShutdown = shutdownBudget;
        waitBudgets = factory;
        shutdownBudget = null;
        return () -> {
            waitBudgets = previous;
            shutdownBudget = previousShutdown;
        };
    }

    private CommandRuntime() {
        // Static service lookup only; executors retain their public constructors.
    }

    /** Returns the framework's root-container messages, never a module's namespace binding. */
    public static Messages messages() {
        Services override = testServices;
        if (override != null) {
            return override.messages();
        }
        UltiTools plugin = UltiTools.getInstance();
        try {
            if (plugin != null && plugin.getDependenceManagers() != null) {
                Messages messages = plugin.getDependenceManagers().getContext().getBean(Messages.class);
                if (messages != null) {
                    return messages;
                }
            }
        } catch (RuntimeException unavailable) {
            throw new IllegalStateException("Framework messages are not available", unavailable);
        }
        throw new IllegalStateException("Framework messages are not available");
    }

    /**
     * Internal bridge for a mapping with one or more profile arguments.
     * @param executor the registered executor
     * @param context the matched invocation with its non-profile values
     * @param names a name or array of names per profile parameter
     * @param active whether the original command is still bound and enabled
     */
    public static void invokeWithPlayerNames(BaseCommandExecutor executor, CommandContext context,
            Map<String, Object> names, BooleanSupplier active) {
        executor.invokeWithPlayerNames(context, names, CommandOrigin.of(active));
    }

    /**
     * Internal bridge for a matched invocation from the command's registration.
     * @param executor the registered executor
     * @param context the matched invocation with its non-profile values
     * @param names a name or array of names per profile parameter; may be empty
     * @param origin what the registration knows about this call
     */
    public static void invoke(BaseCommandExecutor executor, CommandContext context, Map<String, Object> names,
            CommandOrigin origin) {
        if (names.isEmpty()) executor.invokeTyped(context, origin);
        else executor.invokeWithPlayerNames(context, names, origin);
    }

    /**
     * Installs the {@code @EnabledBy} setting that switches an executor. The executor keeps it for life.
     * @param executor the executor
     * @param enabled answers whether the command is on
     */
    public static void bindSwitch(BaseCommandExecutor executor, BooleanSupplier enabled) {
        executor.enabled = enabled;
    }

    /**
     * Returns the setting installed by {@link #bindSwitch}.
     * @param executor the executor
     * @return its switch; one that is always on without {@code @EnabledBy}
     */
    public static BooleanSupplier switchOf(BaseCommandExecutor executor) {
        return executor.enabled;
    }

    /**
     * Records the root label that generated help prints when it is not answering a command.
     * @param executor the accepted executor
     * @param label its root label
     */
    public static void registered(BaseCommandExecutor executor, String label) {
        executor.registeredLabel = label;
    }

    /**
     * Refuses unfinished profile arguments before the quit sweep frees the player's locks.
     * @param player the departing session
     */
    public static void playerQuit(Player player) {
        PendingPlayerLookup.quit(player);
    }

    /** Returns the framework-owned scheduler, not the dispatching module's scheduler. */
    public static Scheduler scheduler() {
        Services override = testServices;
        return override == null ? FrameworkScheduling.scheduler() : override.scheduler();
    }

    /** Runs work that a page started for a command, so that an unload waits for it like for the command itself. */
    public static void runTracked(BaseCommandExecutor executor, Runnable body) {
        executor.submitAsyncCommand(body, never -> { });
    }

    /**
     * Drains instantiated command executors before their container's other resources are released.
     * Aliases of the same bean are visited only once; no lazy beans are constructed.
     * All executors stop accepting work before the first wait. A module unload shares one
     * ten-second allowance; during server stop every drain shares the shutdown's remaining
     * allowance instead. Only actual command waiting consumes it, not intervening service cleanup.
     * @param beans the container's existing singleton values
     */
    public static void awaitAsyncCommands(Iterable<?> beans) {
        CommandWaitBudget budget = waitBudget();
        Set<BaseCommandExecutor> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        List<BaseCommandExecutor> executors = new ArrayList<>();
        for (Object bean : beans) {
            if (bean instanceof BaseCommandExecutor executor && seen.add(executor)) {
                executor.beginAsyncUnload(budget);
                executors.add(executor);
            }
        }
        for (BaseCommandExecutor executor : executors) {
            executor.awaitAsyncCommands();
        }
    }

    /**
     * Temporarily replaces both services for a test; close scopes in reverse installation order.
     * @param messages test message service
     * @param scheduler test scheduler
     * @return a scope restoring the previous services
     */
    static AutoCloseable override(Messages messages, Scheduler scheduler) {
        Services previous = testServices;
        testServices = new Services(Objects.requireNonNull(messages, "messages"),
                Objects.requireNonNull(scheduler, "scheduler"));
        return () -> testServices = previous;
    }

    private record Services(Messages messages, Scheduler scheduler) { }
}
