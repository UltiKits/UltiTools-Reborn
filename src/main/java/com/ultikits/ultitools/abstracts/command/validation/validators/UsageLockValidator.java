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
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import javax.annotation.Nullable;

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
 * dispatch is refused after this validator acquired the lock, before the method runs or by the method, in
 * {@link #onRefused(CommandContext)} (#568).
 * <p>
 * <b>Ownership (#1795, as of 7.9.0):</b> a lock records the command call that acquired it, and a
 * call releases only its own lock. A body still running after its lock was cleared, for example by
 * {@link #clearPlayerLocks(UUID)}, therefore cannot free the lock a later call took, even when the
 * same player made both.
 * <p>
 * <b>Lifetime (as of 7.10.1):</b> once the framework has taken charge of a command body, its lock is
 * held until that body returns or throws, will never run, or its executor unloads. The player
 * quitting does not release it; see {@link #savePlayerData(UUID)}.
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
     * Inner maps gain and lose entries only inside this map's atomic operations, so one that is dropped as
     * empty can never be one that another call has just locked. Not a {@code @PlayerCache} field: the
     * quit cleanup would remove the locks of bodies that are still running.
     */
    private final Map<UUID, Map<String, HeldLock>> senderLocks = new ConcurrentHashMap<>();

    /** Server-wide locks: method key -> the lock held on it. */
    private final Map<String, HeldLock> serverLocks = new ConcurrentHashMap<>();

    /**
     * Always empty. {@link PlayerCacheManager} calls {@link #savePlayerData(UUID)} once per quit for
     * each field marked like this one, and that method picks the locks a quit releases.
     */
    @PlayerCache(saveBeforeRemove = true)
    @SuppressWarnings("PMD.UnusedPrivateField") // read reflectively by PlayerCacheManager
    private final Set<UUID> quitCallback = ConcurrentHashMap.newKeySet();

    /**
     * Calls that asked this validator for a lock, whether or not they got one. {@link
     * #releaseLock(CommandContext)} uses it to tell such a call from a context a third party built
     * only to release. Weak, so an entry goes with the last context of its call.
     */
    private final Set<Object> askingCalls =
            Collections.newSetFromMap(Collections.synchronizedMap(new WeakHashMap<>()));

    /**
     * A lock and its owner.
     *
     * @param playerId the holding player
     * @param call     the command call that acquired it
     * @param runner   the executor in charge of the call's body, which releases the lock when the body
     *                 is done; {@code null} until then
     */
    record HeldLock(UUID playerId, Object call, @Nullable Object runner) { }

    /**
     * True once this instance has registered with the live {@link
     * PlayerCacheManager} for its quit callback (GEN-08, D-03). Set lazily from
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
     * the argument-count check, or parameter parsing -- or whose accepted body was cancelled before it
     * started, or refused with a {@link com.ultikits.ultitools.exceptions.Refusal}. Before 6.3.0 nothing released it on a refusal, and the lock stayed held until the
     * player quit (#568).
     *
     * @param context the command context
     * @since 6.3.0
     */
    @Override
    public void onRefused(CommandContext context) {
        releaseLock(context);
    }

    /**
     * Holds the lock of {@code call}, if it has one, until {@code runner} is done with the call's body:
     * from here on the player quitting does not release it. The caller must make sure that
     * {@link #onComplete} or {@link #onRefused} follows, or {@link #releaseLocksOf(Object)} at unload.
     *
     * @param call   the call's {@link CommandContext#callIdentity()}
     * @param runner the executor in charge of the body
     * @since 7.10.1
     */
    @ApiStatus.Internal
    public final void holdUntilDone(Object call, Object runner) {
        if (!askingCalls.contains(call)) {
            return;
        }
        UnaryOperator<HeldLock> hold = lock ->
                lock.call().equals(call) ? new HeldLock(lock.playerId(), call, runner) : lock;
        senderLocks.values().forEach(locks -> locks.replaceAll((method, lock) -> hold.apply(lock)));
        serverLocks.replaceAll((method, lock) -> hold.apply(lock));
    }

    /**
     * Releases the locks whose bodies {@code runner} is in charge of, for its unload. Other executors
     * sharing this validator keep theirs.
     *
     * @param runner the executor being unloaded
     * @since 7.10.1
     */
    @ApiStatus.Internal
    @SuppressWarnings("PMD.CompareObjectsWithEquals") // the same executor instance; an executor may define equals
    public final void releaseLocksOf(Object runner) {
        removeLocks(lock -> lock.runner() == runner);
    }

    private void removeLocks(Predicate<HeldLock> released) {
        for (UUID holder : senderLocks.keySet()) {
            senderLocks.computeIfPresent(holder, (id, locks) -> {
                locks.values().removeIf(released);
                return locks.isEmpty() ? null : locks;
            });
        }
        serverLocks.values().removeIf(released);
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
     * for the quitting player.
     * <p>
     * As of 7.10.1 this keeps the lock of every call whose body the framework is running or has
     * queued; that lock is released when the body is done. It releases the player's other locks:
     * those taken by calling this validator directly, and those of a call whose executor overrides
     * {@code executeCommand} and has not passed the call and its validation result on to the framework.
     * Nothing else is certain to release them. Before 7.10.1 it released every lock of the player.
     *
     * @param playerId the UUID of the player quitting
     * @since 6.3.0
     */
    @Override
    public void savePlayerData(UUID playerId) {
        removeLocks(lock -> lock.playerId().equals(playerId) && lock.runner() == null);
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
            HeldLock lock = requestedLock(context);
            AtomicBoolean acquired = new AtomicBoolean();
            senderLocks.compute(context.getPlayer().getUniqueId(), (id, held) -> {
                Map<String, HeldLock> locks = held == null ? new ConcurrentHashMap<>() : held;
                acquired.set(locks.putIfAbsent(methodKey, lock) == null);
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
            return serverLocks.putIfAbsent(methodKey, requestedLock(context)) == null;
        }
        
        return true;
    }

    private HeldLock requestedLock(CommandContext context) {
        Object call = context.callIdentity();
        askingCalls.add(call);
        return new HeldLock(context.getPlayer().getUniqueId(), call, null);
    }
    
    /**
     * Releases a lock after command execution.
     * Should be called after command execution completes (success or failure). As of 6.3.0 this
     * is also the method {@link #onComplete(CommandContext, boolean)} calls -- see the
     * class-level acquire-then-execute note.
     * <p>
     * As of 7.9.0 only the lock this call acquired is released (#1795). Contexts derived from the
     * acquiring one ({@code toBuilder}, {@code withParsedParams}, {@code withMatchedMethod}) belong
     * to the same call and, as of 7.10.1, release its lock even when they name another player or method. A context whose call never asked this validator for a lock, such as one
     * built separately just to release, still releases whatever lock its player holds on the method,
     * as before 7.9.0. Pass the acquiring context to be exact.
     *
     * @param context the command context
     */
    public void releaseLock(CommandContext context) {
        Object call = context.callIdentity();
        if (askingCalls.contains(call)) {
            removeLocks(lock -> lock.call().equals(call));
            return;
        }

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
        if (limit.value() == UsageLimit.LimitType.SENDER) {
            senderLocks.computeIfPresent(playerId, (id, locks) -> {
                locks.remove(methodKey);
                return locks.isEmpty() ? null : locks;
            });
        } else if (limit.value() == UsageLimit.LimitType.ALL) {
            // Ownership-gated, atomic conditional removal (Pitfall 5 / T-05-03): no other
            // sender may release an ALL-scope lock.
            serverLocks.computeIfPresent(methodKey, (key, lock) ->
                    lock.playerId().equals(playerId) ? null : lock);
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
     * Clears all locks for a player, whoever acquired them, including those of command bodies that
     * are still running. The next call can then run alongside such a body.
     * <p>
     * As of 7.10.1 the framework no longer calls this when the player quits, and a quit listener
     * should not either. Use it to free a player whose command body never returns.
     *
     * @param playerId the player's UUID
     */
    public void clearPlayerLocks(UUID playerId) {
        removeLocks(lock -> lock.playerId().equals(playerId));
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
        Map<String, HeldLock> locks = senderLocks.get(playerId);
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
