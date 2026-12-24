package com.ultikits.ultitools.abstracts.command;

import com.ultikits.ultitools.abstracts.command.validation.CommandValidator;
import com.ultikits.ultitools.abstracts.command.validation.ValidatorChain;
import com.ultikits.ultitools.abstracts.command.validation.validators.CooldownValidator;
import com.ultikits.ultitools.abstracts.command.validation.validators.PermissionValidator;
import com.ultikits.ultitools.abstracts.command.validation.validators.SenderTypeValidator;
import com.ultikits.ultitools.abstracts.command.validation.validators.UsageLockValidator;
import com.ultikits.ultitools.annotations.command.AsyncCommand;
import com.ultikits.ultitools.annotations.command.RunAsync;
import com.ultikits.ultitools.manager.CommandExecutionManager;
import com.ultikits.ultitools.scheduling.TaskContext;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Text;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

/** Owns the admission checks until resolution either refuses or hands them to normal dispatch. */
final class PendingPlayerLookup {
    // Only invocations still resolving arguments. Removing the entry transfers sole responsibility for
    // the admission hooks to either the continuation or the refusing thread, never both.
    private static final Set<PendingPlayerLookup> PENDING = ConcurrentHashMap.newKeySet();

    // Reject before scheduling. Paper serializes misses, so queueing more work adds latency.
    private static final int MAX_LOOKUPS = 4;
    private static final Object PANEL = new Object();
    private static final Set<Object> SLOTS = new HashSet<>();
    private Object slot;
    private boolean resolving;

    private final BaseCommandExecutor executor;
    private final CommandContext context;
    private final Map<String, Object> names;
    private final CommandOrigin origin;
    private final ValidatorChain remaining;
    private final ValidatorChain.ChainValidationResult admission;

    private PendingPlayerLookup(BaseCommandExecutor executor, CommandContext context, Map<String, Object> names,
            CommandOrigin origin, ValidatorChain remaining, ValidatorChain.ChainValidationResult admission) {
        this.executor = executor;
        this.context = context;
        this.names = names;
        this.origin = origin;
        this.remaining = remaining;
        this.admission = admission;
    }

    static void start(BaseCommandExecutor executor, CommandContext context, Map<String, Object> names,
            CommandOrigin origin) {
        // Admission is a snapshot of the installed chain. Custom validators must see typed
        // parameters, and neither phase may acquire a lock or run a hook twice.
        var gates = new ArrayList<CommandValidator>();
        var custom = new ArrayList<CommandValidator>();
        for (var validator : executor.getValidatorChain().getValidators()) {
            if (validator instanceof SenderTypeValidator || validator instanceof PermissionValidator
                    || validator instanceof UsageLockValidator || validator instanceof CooldownValidator) {
                gates.add(validator);
            } else {
                custom.add(validator);
            }
        }
        var remaining = new ValidatorChain(custom);
        var admission = new ValidatorChain(gates).validate(context);
        if (!admission.isValid()) {
            executor.invokeValidated(context, admission, origin);
            return;
        }
        var lookup = new PendingPlayerLookup(executor, context, names, origin, remaining, admission);
        if (!executor.trackLookup(lookup)) {
            ValidatorChain.notifyRefused(context, admission.getPassedValidators());
            return;
        }
        try {
            lookup.resolveAndDispatch();
        } catch (RuntimeException | Error failure) {
            lookup.refuse(failure);
            throw failure;
        }
    }

    void track() {
        PENDING.add(this);
    }

    static void unload(BaseCommandExecutor executor) {
        PENDING.forEach(lookup -> {
            if (lookup.executor == executor) lookup.refuse(null);
        });
    }

    static void quit(Player player) {
        PENDING.forEach(lookup -> {
            if (lookup.context.getSender() == player) lookup.refuse(null);
        });
    }

    private void resolveAndDispatch() {
        var method = context.getMatchedMethod();
        if (method.isAnnotationPresent(RunAsync.class) || method.isAnnotationPresent(AsyncCommand.class)) {
            Text refusal = reserve();
            if (refusal != null) {
                reject(refusal);
                return;
            }
            var scheduler = CommandRuntime.scheduler();
            submit(scheduler.async(), () -> {
                Result result = resolveAsync();
                if (PENDING.contains(this)) submit(scheduler.global(), () -> finish(result));
            });
        } else {
            finish(resolve(false));
        }
    }

    private Text reserve() {
        // Paper creates a new feedback sender for every panel request.
        Object sender = context.isPlayer() ? context.getPlayer().getUniqueId() : context.getSender();
        if (!context.isPlayer() && CommandExecutionManager.isPanelDispatch()) sender = PANEL;
        synchronized (SLOTS) {
            if (!PENDING.contains(this) || SLOTS.contains(sender)) return Text.of(CommandKeys.SENDER_LOCKED);
            if (SLOTS.size() >= MAX_LOOKUPS) return Text.of(CommandKeys.PLAYER_LOOKUP_BUSY);
            SLOTS.add(sender);
            slot = sender;
            return null;
        }
    }

    private Result resolveAsync() {
        synchronized (SLOTS) {
            if (!PENDING.contains(this)) return null;
            resolving = true;
        }
        try {
            return resolve(true);
        } finally {
            synchronized (SLOTS) {
                resolving = false;
                // Quit and unload can refuse a dispatch, but cannot interrupt a running Bukkit call.
                if (!PENDING.contains(this)) SLOTS.remove(slot);
            }
        }
    }

    private boolean take() {
        synchronized (SLOTS) {
            if (!PENDING.remove(this)) return false;
            if (!resolving && slot != null) SLOTS.remove(slot);
            return true;
        }
    }

    private void submit(TaskContext target, Runnable action) {
        target.run(action).completion().whenComplete((ignored, failure) -> {
            if (failure != null) refuse(failure);
        });
    }

    private void refuse(Throwable failure) {
        if (take()) ValidatorChain.notifyRefused(context, admission.getPassedValidators(), failure);
    }

    private void reject(Text message) {
        if (!take()) return;
        ValidatorChain.notifyRefused(context, admission.getPassedValidators());
        CommandRuntime.messages().send(context.getSender(), message);
    }

    private void finish(Result result) {
        if (!PENDING.contains(this)) return;
        if (!origin.active().getAsBoolean() || (slot != null && context.isPlayer() && !context.getPlayer().isOnline())) {
            refuse(null);
            return;
        }
        // Turned off meanwhile: neither the lookup's own answer nor a custom validator may speak for the command.
        if (executor.refuseWhileOff(context)) {
            refuse(null);
            return;
        }
        if (result.error != null) {
            reject(result.error);
            return;
        }
        long seconds = remainingCooldown();
        if (seconds > 0) {
            reject(Text.of(CommandKeys.COOLDOWN, Arg.number("seconds", seconds)));
            return;
        }
        var resolved = context.withParsedParams(result.players);
        if (take()) {
            executor.invokeValidated(resolved, remaining.validateAfter(resolved, admission), origin);
        }
    }

    // A previously submitted body can finish during the lookup. Read its stamp without
    // running validation hooks or acquiring the usage lock a second time.
    private long remainingCooldown() {
        if (slot == null || !context.isPlayer()) return 0;
        for (var validator : admission.getPassedValidators()) {
            if (validator instanceof CooldownValidator cooldown) {
                long seconds = cooldown.getRemainingCooldown(context.getPlayer().getUniqueId(),
                        executor, context.getMatchedMethod().toString());
                if (seconds > 0) return seconds;
            }
        }
        return 0;
    }

    private record Result(Map<String, Object> players, Text error) { }

    private Result resolve(boolean async) {
        var players = new HashMap<String, Object>();
        for (var entry : names.entrySet()) {
            boolean single = entry.getValue() instanceof String;
            String[] inputs = single ? new String[]{(String) entry.getValue()} : (String[]) entry.getValue();
            var resolved = new OfflinePlayer[inputs.length];
            for (int i = 0; i < inputs.length; i++) {
                if (async && !PENDING.contains(this)) return new Result(Map.of(), null);
                String name = inputs[i];
                try {
                    resolved[i] = async ? Bukkit.getOfflinePlayer(name) : cached(name);
                } catch (RuntimeException failure) {
                    Logger.getLogger(PendingPlayerLookup.class.getName()).log(Level.WARNING,
                            "Command player profile lookup failed", failure);
                    return new Result(Map.of(), Text.of(CommandKeys.PLAYER_LOOKUP_FAILED));
                }
                if (resolved[i] == null) {
                    return new Result(Map.of(), Text.of(CommandKeys.PLAYER_NOT_FOUND, Arg.string("name", name)));
                }
            }
            players.put(entry.getKey(), single ? resolved[0] : resolved);
        }
        return new Result(players, null);
    }

    private static OfflinePlayer cached(String name) {
        var online = Bukkit.getPlayerExact(name);
        return online != null ? online : Bukkit.getOfflinePlayerIfCached(name);
    }
}
