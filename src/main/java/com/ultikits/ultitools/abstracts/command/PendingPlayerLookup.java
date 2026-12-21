package com.ultikits.ultitools.abstracts.command;

import com.ultikits.ultitools.abstracts.command.validation.CommandValidator;
import com.ultikits.ultitools.abstracts.command.validation.ValidatorChain;
import com.ultikits.ultitools.abstracts.command.validation.validators.CooldownValidator;
import com.ultikits.ultitools.abstracts.command.validation.validators.PermissionValidator;
import com.ultikits.ultitools.abstracts.command.validation.validators.SenderTypeValidator;
import com.ultikits.ultitools.abstracts.command.validation.validators.UsageLockValidator;
import com.ultikits.ultitools.annotations.command.AsyncCommand;
import com.ultikits.ultitools.annotations.command.RunAsync;
import com.ultikits.ultitools.scheduling.TaskContext;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Text;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

/** Owns the admission checks until resolution either refuses or hands them to normal dispatch. */
final class PendingPlayerLookup {
    // Only invocations still resolving arguments. Removing the entry transfers sole responsibility for
    // the admission hooks to either the continuation or the refusing thread, never both.
    private static final Set<PendingPlayerLookup> PENDING = ConcurrentHashMap.newKeySet();

    private final BaseCommandExecutor executor;
    private final CommandContext context;
    private final Map<String, Object> names;
    private final BooleanSupplier active;
    private final ValidatorChain remaining;
    private final ValidatorChain.ChainValidationResult admission;

    private PendingPlayerLookup(BaseCommandExecutor executor, CommandContext context, Map<String, Object> names,
            BooleanSupplier active, ValidatorChain remaining, ValidatorChain.ChainValidationResult admission) {
        this.executor = executor;
        this.context = context;
        this.names = names;
        this.active = active;
        this.remaining = remaining;
        this.admission = admission;
    }

    static void start(BaseCommandExecutor executor, CommandContext context, Map<String, Object> names,
            BooleanSupplier active) {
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
            executor.invokeValidated(context, admission);
            return;
        }
        var lookup = new PendingPlayerLookup(executor, context, names, active, remaining, admission);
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
            var scheduler = CommandRuntime.scheduler();
            submit(scheduler.async(), () -> {
                if (!PENDING.contains(this)) return;
                Result result = resolve(true);
                if (PENDING.contains(this)) submit(scheduler.global(), () -> finish(result));
            });
        } else {
            finish(resolve(false));
        }
    }

    private void submit(TaskContext target, Runnable action) {
        target.run(action).completion().whenComplete((ignored, failure) -> {
            if (failure != null) refuse(failure);
        });
    }

    private void refuse(Throwable failure) {
        if (PENDING.remove(this)) ValidatorChain.notifyRefused(context, admission.getPassedValidators(), failure);
    }

    private void finish(Result result) {
        if (!PENDING.contains(this)) return;
        if (!active.getAsBoolean() || (context.isPlayer() && !context.getPlayer().isOnline())) {
            refuse(null);
            return;
        }
        if (result.missing != null) {
            refuse(null);
            CommandRuntime.messages().send(context.getSender(),
                    Text.of(CommandKeys.PLAYER_NOT_FOUND, Arg.string("name", result.missing)));
            return;
        }
        var resolved = context.withParsedParams(result.players);
        if (PENDING.remove(this)) {
            executor.invokeValidated(resolved, remaining.validateAfter(resolved, admission));
        }
    }

    private record Result(Map<String, Object> players, String missing) { }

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
                    return new Result(Map.of(), name);
                }
                if (resolved[i] == null) return new Result(Map.of(), name);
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
