package com.ultikits.ultitools.abstracts.command.validation.validators;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.command.CommandContext;
import com.ultikits.ultitools.abstracts.command.CommandKeys;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.abstracts.command.validation.CommandValidator;
import com.ultikits.ultitools.annotations.PlayerCache;
import com.ultikits.ultitools.annotations.PlayerCacheSaver;
import com.ultikits.ultitools.annotations.command.UsageLimit;
import com.ultikits.ultitools.manager.PlayerCacheManager;
import com.ultikits.ultitools.utils.ReflectionUtil;
import org.jetbrains.annotations.ApiStatus;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Validates and manages command usage locks to prevent concurrent execution.
 * Supports sender-specific and server-wide locks.
 * <p>
 * <b>Acquire-then-execute (D-02, GEN-09, @since 6.3.0):</b> acquisition is no longer a
 * separate step called by field from {@code BaseCommandExecutor.executeCommand}. It happens
 * inside {@link #validate(CommandContext)} itself -- "acquire-as-you-validate" -- so that on
 * the synchronous dispatch path there is no scheduling point between deciding the lock is free
 * and taking it. A failed acquisition surfaces as an ordinary {@link ValidationResult#failure}
 * through the normal validation-rejection path; the mapped method is never invoked. Release
 * happens in {@link #onComplete(CommandContext, boolean)}, driven by the validator chain that
 * actually ran this validator (see {@link CommandValidator#onComplete(CommandContext, boolean)}) --
 * never called twice, and never called for an invocation whose acquisition failed -- or, when the
 * dispatch is refused after this validator acquired the lock but before the method runs, in
 * {@link #onRefused(CommandContext)} (#568).
 * <p>
 * <b>Ownership (#1795, as of 7.9.0):</b> a lock records the command call that acquired it, and a
 * call releases only its own lock. A body still running after its lock was cleared -- its player
 * quit, or {@link #clearPlayerLocks(UUID)} ran -- therefore cannot free the lock a later call took,
 * even when the same player made both.
 * <p>
 * <b>Player-cache lifecycle (case 48, @since 6.3.0):</b> an instance registers itself with {@link
 * PlayerCacheManager} at its first {@link #validate(CommandContext)}, so quits and the periodic
 * sweep reach its per-player state. It is released when the last executor that has dispatched
 * through it unloads -- {@code BaseCommandExecutor}'s teardown decides that and calls {@link
 * #releasePlayerCacheRegistration()} -- and it registers again on its next use, so a chain reused
 * after a release keeps being swept.
 *
 * @author wisdomme
 * @version 2.0.0
 * @since 6.2.0
 */
public class UsageLockValidator implements CommandValidator, PlayerCacheSaver {

    private static final int ORDER = 250;

    /**
     * Locks per sender: player UUID -> locked method key -> identity of the call holding it.
     * Inner maps are changed only inside this map's atomic operations, so one that is dropped as
     * empty can never be one that another call has just locked.
     * <p>
     * {@code saveBeforeRemove = true} so {@link #savePlayerData(UUID)} -- which delegates to
     * the pre-existing {@link #clearPlayerLocks(UUID)}, clearing BOTH this field and {@link
     * #serverLocks} in one call -- fires exactly once per quit (GEN-08, D-03).
     */
    @PlayerCache(saveBeforeRemove = true)
    private final Map<UUID, Map<String, Object>> senderLocks = new ConcurrentHashMap<>();

    /**
     * Server-wide locks: method key -> holding player and call. Not a {@code @PlayerCache} field:
     * {@link #savePlayerData(UUID)} clears it on quit together with {@link #senderLocks}.
     */
    private final Map<String, ServerLock> serverLocks = new ConcurrentHashMap<>();

    /**
     * Calls that asked this validator for a lock, whether or not they got one. {@link
     * #releaseLock(CommandContext)} uses it to tell such a call from a context a third party built
     * only to release. Weak, so an entry goes with the last context of its call.
     */
    private final Set<Object> askingCalls =
            Collections.newSetFromMap(Collections.synchronizedMap(new WeakHashMap<>()));

    /** The player and call holding a server-wide lock. */
    record ServerLock(UUID playerId, Object call) { }

    /**
     * True once this instance has registered {@link #senderLocks} with the live {@link
     * PlayerCacheManager} for quit-based sweeping (GEN-08, D-03). Set lazily from
     * {@link #validate(CommandContext)} rather than the constructor, mirroring {@code
     * CooldownValidator}'s identical field of the same name and rationale: a bare {@code new
     * UsageLockValidator()} must never attempt contact with a core plugin that may not exist
     * yet, and a failed attempt is retried on the next call rather than permanently abandoned.
     * <p>
     * Cleared by {@link #releasePlayerCacheRegistration()} when the last executor that has
     * dispatched through this instance unloads, so a reused instance registers again on its next
     * {@link #validate(CommandContext)} instead of staying unswept (case 48).
     */
    private volatile boolean playerCacheRegistered = false;

    /**
     * Validates -- and, per the acquire-then-execute contract on this class, ATTEMPTS TO
     * ACQUIRE -- the lock for this invocation. Delegates entirely to {@link #acquireLock(CommandContext)}:
     * a successful acquisition is a successful validation; a failed acquisition is reported as
     * an ordinary validation failure carrying the scope-appropriate i18n key.
     *
     * @param context the command context
     * @return the validation result
     */
    @Override
    public ValidationResult validate(CommandContext context) {
        ensurePlayerCacheRegistered();

        if (acquireLock(context)) {
            return ValidationResult.success();
        }

        // acquireLock() only returns false when the method (or its declaring class, per D-01
        // follow-up most-derived-wins resolution) carries @UsageLimit with a SENDER or ALL
        // scope, so this resolves non-null here.
        Method method = context.getMatchedMethod();
        UsageLimit limit = resolveLimit(method, context.getExecutorClass());
        if (limit.value() == UsageLimit.LimitType.SENDER) {
            return ValidationResult.failure(
                    Text.of(CommandKeys.SENDER_LOCKED),
                    "command.error.sender_locked"
            );
        }
        return ValidationResult.failure(
                Text.of(CommandKeys.SERVER_LOCKED),
                "command.error.server_locked"
        );
    }

    /**
     * Post-action hook that releases the lock acquired by {@link #validate(CommandContext)} for
     * this invocation. Delegates to {@link #releaseLock(CommandContext)} and is invoked only by
     * a chain that actually ran this validator for the current dispatch -- see
     * {@link CommandValidator#onComplete(CommandContext, boolean)}. An invocation whose
     * acquisition failed never reaches this hook (it is absent from the chain's
     * passed-validator list), so there is nothing here to release on that path.
     *
     * @param context          the command context
     * @param commandSucceeded ignored -- the lock releases whether the mapped method
     *                         succeeded or threw
     * @since 6.3.0
     */
    @Override
    public void onComplete(CommandContext context, boolean commandSucceeded) {
        releaseLock(context);
    }

    /**
     * Releases the lock this validator acquired for a dispatch that was then refused before the
     * mapped method ran -- by a later validator (such as the cooldown, which runs after this one),
     * the argument-count check, or parameter parsing. Before 6.3.0 nothing released it on those
     * paths, and the lock stayed held until the player quit (#568).
     *
     * @param context the command context
     * @since 6.3.0
     */
    @Override
    public void onRefused(CommandContext context) {
        releaseLock(context);
    }

    /**
     * Attempts lazy first-use registration of this instance with the live {@link
     * PlayerCacheManager} singleton. Safe to call unconditionally on every {@link
     * #validate(CommandContext)} invocation: a no-op once {@link #playerCacheRegistered} is
     * true, and a cheap, safely-no-op-on-failure retry otherwise (see that field's javadoc).
     */
    private void ensurePlayerCacheRegistered() {
        if (playerCacheRegistered) {
            return;
        }
        UltiTools instance = UltiTools.getInstance();
        // Checking getPluginManager() too, not just getInstance(), matters: a mock/test double
        // that stands up UltiTools.getInstance() without yet wiring getPluginManager() would
        // otherwise latch this flag true on a no-op attempt, permanently skipping the retry that
        // would have succeeded once the chain was genuinely live.
        if (instance == null || instance.getPluginManager() == null) {
            return;
        }
        PlayerCacheManager.tryRegister(this);
        playerCacheRegistered = true;
    }

    /**
     * Stops {@link PlayerCacheManager} tracking of this instance and re-arms its lazy
     * registration, so the next {@link #validate(CommandContext)} registers it again (case 48).
     * <p>
     * Called by {@code BaseCommandExecutor}'s unload teardown once no other loaded executor that
     * has dispatched still uses this validator. For the executor lifecycle only: releasing a
     * validator that a loaded executor still uses stops the quit sweep from reaching it until its
     * next dispatch; the locks it holds are left as they are ({@link #clearAllLocks()} is the
     * teardown's separate step).
     *
     * @since 6.3.0
     */
    @ApiStatus.Internal
    public final void releasePlayerCacheRegistration() {
        PlayerCacheManager.tryUnregister(this);
        playerCacheRegistered = false;
    }

    /**
     * {@link PlayerCacheSaver} hook: fired by {@link PlayerCacheManager#onPlayerQuit(UUID)}
     * ("the quit sweep") for the quitting player -- before the generic {@code @PlayerCache}
     * field sweep removes the (by then already absent) {@link #senderLocks} entry. Delegates to
     * {@link #clearPlayerLocks(UUID)}, which clears both maps (GEN-08).
     *
     * @param playerId the UUID of the player quitting
     * @since 6.3.0
     */
    @Override
    public void savePlayerData(UUID playerId) {
        clearPlayerLocks(playerId);
    }

    /**
     * Acquires a lock for command execution.
     * Should be called before executing the command. As of 6.3.0 this is also the method
     * {@link #validate(CommandContext)} itself calls -- see the class-level acquire-then-execute
     * note.
     *
     * @param context the command context
     * @return true if lock was acquired, false if already locked
     */
    public boolean acquireLock(CommandContext context) {
        Method method = context.getMatchedMethod();
        UsageLimit limit = resolveLimit(method, context.getExecutorClass());
        if (limit == null) {
            return true;
        }

        String methodKey = method.toString();
        
        if (!context.isPlayer() && !limit.ContainConsole()) {
            return true;
        }
        
        if (limit.value() == UsageLimit.LimitType.SENDER) {
            if (!context.isPlayer()) {
                // senderLocks is keyed by player UUID -- a non-player sender permitted through
                // by ContainConsole() can never OWN a SENDER-scope lock, so it acquires nothing.
                return true;
            }
            Object call = context.callIdentity();
            askingCalls.add(call);
            AtomicBoolean acquired = new AtomicBoolean();
            senderLocks.compute(context.getPlayer().getUniqueId(), (id, held) -> {
                Map<String, Object> locks = held == null ? new ConcurrentHashMap<>() : held;
                acquired.set(locks.putIfAbsent(methodKey, call) == null);
                return locks;
            });
            return acquired.get();
        } else if (limit.value() == UsageLimit.LimitType.ALL) {
            if (!context.isPlayer()) {
                // serverLocks' value names a player -- a non-player sender permitted through
                // by ContainConsole() can never OWN an ALL-scope lock either, but it is still
                // gated by whatever player currently holds it.
                return !serverLocks.containsKey(methodKey);
            }
            Object call = context.callIdentity();
            askingCalls.add(call);
            ServerLock lock = new ServerLock(context.getPlayer().getUniqueId(), call);
            return serverLocks.putIfAbsent(methodKey, lock) == null;
        }
        
        return true;
    }
    
    /**
     * Releases a lock after command execution.
     * Should be called after command execution completes (success or failure). As of 6.3.0 this
     * is also the method {@link #onComplete(CommandContext, boolean)} calls -- see the
     * class-level acquire-then-execute note.
     * <p>
     * As of 7.9.0 only the lock this call acquired is released (#1795). Contexts derived from the
     * acquiring one ({@code toBuilder}, {@code withParsedParams}, {@code withMatchedMethod}) belong
     * to the same call. A context whose call never asked this validator for a lock, such as one
     * built separately just to release, still releases whatever lock its player holds on the method,
     * as before 7.9.0. Pass the acquiring context to be exact.
     *
     * @param context the command context
     */
    public void releaseLock(CommandContext context) {
        Method method = context.getMatchedMethod();
        UsageLimit limit = resolveLimit(method, context.getExecutorClass());
        if (limit == null) {
            return;
        }

        String methodKey = method.toString();
        
        if (!context.isPlayer()) {
            return;
        }

        UUID playerId = context.getPlayer().getUniqueId();
        Object call = context.callIdentity();
        boolean builtToRelease = !askingCalls.contains(call);
        if (limit.value() == UsageLimit.LimitType.SENDER) {
            senderLocks.computeIfPresent(playerId, (id, locks) -> {
                if (builtToRelease || call.equals(locks.get(methodKey))) {
                    locks.remove(methodKey);
                }
                return locks.isEmpty() ? null : locks;
            });
        } else if (limit.value() == UsageLimit.LimitType.ALL) {
            // Ownership-gated, atomic conditional removal (Pitfall 5 / T-05-03): no other
            // sender may release an ALL-scope lock.
            serverLocks.computeIfPresent(methodKey, (key, lock) ->
                    lock.playerId().equals(playerId) && (builtToRelease || call.equals(lock.call())) ? null : lock);
        }
    }
    
    /**
     * Resolves the effective {@code @UsageLimit} for {@code method}: the method's own
     * declaration, falling back to a class-level one on the CONCRETE executor class dispatching
     * this command, falling back to a class-level one on the method's declaring class --
     * most-derived-wins, via {@link ReflectionUtil#resolveMethodOrClassAnnotation(Method, Class,
     * Class)}. This is the SAME resolution {@code PluginManager}'s load-time refusal treats as
     * satisfying the contract: a
     * class-level {@code @UsageLimit} that passes the load-time check -- whether declared on a
     * shared abstract base or on the concrete executor class itself -- now actually locks every
     * inherited mapping that does not declare its own.
     *
     * @param method        the matched command mapping method, or {@code null}
     * @param executorClass the concrete executor class dispatching this command, or {@code null} when unavailable;
     *                      falls back to declaring-class-only resolution in that case
     * @return the resolved annotation, or {@code null} when {@code method} is {@code null} or
     *         neither the method, {@code executorClass}, nor its declaring class carries one
     * @since 6.3.0
     */
    private static UsageLimit resolveLimit(Method method, Class<?> executorClass) {
        if (method == null) {
            return null;
        }
        return ReflectionUtil.resolveMethodOrClassAnnotation(method, executorClass, UsageLimit.class);
    }

    /**
     * Clears all locks for a player.
     * Useful when a player disconnects.
     *
     * @param playerId the player's UUID
     */
    public void clearPlayerLocks(UUID playerId) {
        senderLocks.remove(playerId);
        serverLocks.entrySet().removeIf(entry -> entry.getValue().playerId().equals(playerId));
    }
    
    /**
     * Clears all locks.
     */
    public void clearAllLocks() {
        senderLocks.clear();
        serverLocks.clear();
    }
    
    /**
     * Checks if a specific method is locked for a player.
     *
     * @param playerId  the player's UUID
     * @param methodKey the method key
     * @return true if locked
     */
    public boolean isLocked(UUID playerId, String methodKey) {
        Map<String, Object> locks = senderLocks.get(playerId);
        if (locks != null && locks.containsKey(methodKey)) {
            return true;
        }
        return serverLocks.containsKey(methodKey);
    }
    
    @Override
    public int getOrder() {
        return ORDER;
    }
    
    @Override
    public String getName() {
        return "UsageLockValidator";
    }
}
