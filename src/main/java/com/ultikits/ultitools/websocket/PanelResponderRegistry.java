package com.ultikits.ultitools.websocket;

import java.lang.invoke.MethodHandles;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.logging.Logger;

import org.jetbrains.annotations.ApiStatus;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.exceptions.PluginModuleException;
import com.ultikits.ultitools.manager.PluginManager;
import com.ultikits.ultitools.utils.ModuleIds;
import com.ultikits.ultitools.utils.PluginInitiationUtils;

/**
 * The single-owner registry a module uses to claim a request/response responder for a panel
 * message type the framework itself does not own (WIRE-16, D-26/D-27).
 * <p>
 * A module owns at most one responder per message type. Ownership is decided against exactly one
 * source of truth for the framework's own types — {@link PluginInitiationUtils#isFrameworkOwnedType},
 * which as of 6.3.1 answers from the UltiCloud protocol v2 message registry — so a module can never
 * silently take over {@code command.execute} or any other message type of the framework's protocol;
 * that check runs before the module-owner check, and both refusals throw a typed
 * {@link PluginModuleException} naming the offender rather than a raw {@code RuntimeException}.
 * <p>
 * A module-owned type ({@code <module>.<action>}) is served by the protocol v2 {@code module.request}
 * handler, which looks the type up in this registry, not through a second dispatch mechanism
 * (01-CONTEXT D-10/D-11). The protocol v1 inbound dispatch that used to consult it was removed in 6.3.1.
 * <p>
 * Deliberately does not require a {@code <module>:<type>} namespace prefix — D-26 rejected that as a
 * cross-repository protocol convention the panel would also have to honour, rather than an in-repo
 * check the framework can enforce alone.
 *
 * <h2>Result shapes</h2>
 * A responder answers with a future of any {@link JsonElement}: an object, an array, a primitive,
 * or "no content". The future completing with Java {@code null} or with {@link JsonNull} means
 * "answered successfully, no content", and {@link #dispatch} then settles with
 * {@link JsonNull#INSTANCE}; it never settles successfully with a Java {@code null}. Only a
 * responder that returns no future at all ({@code null} instead of a future), throws, or whose
 * future completes exceptionally fails the request. Over UltiCloud protocol v2 the result becomes
 * the {@code data} of an {@code ok} {@code module.response} unchanged, including {@code data: null}.
 * A responder written against 6.3.0, typed {@code Function<JsonObject, CompletableFuture<JsonObject>>},
 * keeps compiling and behaving as before, except that completing with {@code null} is now a success
 * with no content rather than a failure.
 *
 * <h2>Scheduling contract for responders</h2>
 * <ul>
 *   <li><b>Thread.</b> A responder is called on one of this registry's own worker threads — never
 *       the server main thread, and never the thread reading the panel connection, so a slow call
 *       does not hold up other panel messages or the connection's heartbeat. A responder that uses
 *       Bukkit API schedules that part onto the main thread itself (for example with
 *       the framework's global scheduler context) and completes its future from there.</li>
 *   <li><b>Deadline.</b> One deadline of {@link #RESPONDER_TIMEOUT_MILLIS} starts when the request
 *       is admitted ({@link #dispatch} is called) and covers waiting for a worker, the call itself
 *       and the returned future. When it passes, the request fails with a timeout error; a result
 *       that arrives later is dropped and produces no second reply.</li>
 *   <li><b>Bounds.</b> At most {@link #RESPONDER_WORKER_THREADS} calls run at once and at most
 *       {@link #RESPONDER_QUEUE_CAPACITY} admitted requests wait for a worker; a request beyond that
 *       is refused at once with an error reply naming its type and module. Known limitation: if
 *       the admitting thread stalls for longer than the deadline between starting a request's
 *       deadline and queueing the request, while every worker is blocked, the already-expired
 *       request is queued afterwards and holds one queue slot until a worker frees, so a later
 *       request can be refused as if the queue were full; no wrong reply is sent.</li>
 *   <li><b>Concurrency.</b> Responders may therefore run concurrently — up to
 *       {@link #RESPONDER_WORKER_THREADS} at once, including several calls of the same responder —
 *       and may finish out of request order, so a responder must be thread-safe.</li>
 *   <li><b>No interruption.</b> A call that blocks past its deadline keeps its worker until it
 *       returns; the framework never interrupts it, so uninterruptible database or disk I/O in
 *       module code is never cut off midway.</li>
 *   <li><b>Context.</b> The call sees the context class loader of the thread that admitted the
 *       request and this registry's registration scope ({@link #beginRegistrationScope}) of that
 *       thread, and nothing else: no other {@link ThreadLocal}, no transaction and no
 *       audited-entity user is carried. The worker's own values are restored after every call, so
 *       nothing one module's call leaves behind reaches the next call. Worker threads are created
 *       lazily on the thread that admits a request (the panel connection's reader thread), so each
 *       copies that thread's {@link InheritableThreadLocal} values once, at creation; the
 *       framework declares none.</li>
 *   <li><b>Data.</b> The responder receives its own copy of the request's {@code data}, taken when
 *       the request is admitted; it may change that copy freely, and its changes reach neither the
 *       caller's object nor the {@code PanelMessageEvent} published for the request.</li>
 *   <li><b>Ownership.</b> The responder registered when the request was admitted handles it, even
 *       if the type is reassigned or the owning module unloads before the call runs; a module
 *       unloading while one of its requests is still waiting or running can therefore see that
 *       call.</li>
 *   <li><b>Shutdown.</b> {@link #shutdown()} settles every admitted request with a failure, runs no
 *       request that has not started when it begins (including one a worker takes from the queue
 *       while it is in progress) and interrupts no running call.</li>
 *   <li><b>Callbacks.</b> A callback attached to the future {@link #dispatch} returns (the
 *       framework's reply is one) runs on whichever thread settles that future — a worker, the
 *       deadline timer, a module's own thread or the thread calling {@link #shutdown()} — or at
 *       once on the attaching thread when the future is already settled.</li>
 * </ul>
 *
 * @since 6.3.0
 */
public class PanelResponderRegistry {

    private static final Logger LOGGER = Logger.getLogger(PanelResponderRegistry.class.getName());

    /**
     * The one deadline every admitted request gets (D-27), counted from admission — the moment
     * {@link #dispatch} is called — and covering the wait for a worker, the responder's call and
     * its returned future. One deadline, applied in exactly one place, so no responder and no
     * caller implements its own. 3 seconds: long enough for a responder doing real database or disk
     * work, short enough that a human operator watching the panel does not start to think it froze.
     * A call still running when the deadline passes is not interrupted; its later result is
     * dropped. Package-private (not private) so tests can bound their own waits without duplicating
     * this value.
     */
    static final long RESPONDER_TIMEOUT_MILLIS = 3000L;

    /** How many responder calls run at once, each on its own registry-owned worker thread. */
    static final int RESPONDER_WORKER_THREADS = 4;

    /** How many admitted requests may wait for a free worker before a request is refused. */
    static final int RESPONDER_QUEUE_CAPACITY = 64;

    /** How long an idle worker thread is kept before it ends, so an idle registry holds no worker. */
    private static final long WORKER_KEEP_ALIVE_SECONDS = 30L;

    /**
     * Pairs a responder function with the module name (and, when recorded, the module instance)
     * that registered it. Never exposed outside this class — {@link #hasResponder(String)},
     * {@link #unregisterAll(String)}, {@link #unregisterByOwnerInstance(UltiToolsPlugin)} and
     * {@link #releaseForSupersede(UltiToolsPlugin)} are the only externally visible views of what this
     * map holds.
     */
    private final Map<String, ResponderEntry> responders = new ConcurrentHashMap<>();

    /**
     * Holds only the deadline tasks: each admitted request's deadline is scheduled here the moment
     * {@link #dispatch} admits it. A dedicated single-thread pool, separate from {@link #workers},
     * so a responder call that blocks can never delay a deadline. {@code
     * setRemoveOnCancelPolicy(true)} makes a cancelled deadline — the fast path, when the request
     * settles before its deadline — leave the queue synchronously inside {@code cancel()}, rather
     * than lingering until its scheduled time.
     */
    private final ScheduledThreadPoolExecutor timeoutScheduler = createTimeoutScheduler();

    /**
     * The deadline, in milliseconds, every admitted request gets; {@link #RESPONDER_TIMEOUT_MILLIS}
     * outside tests.
     */
    private final long deadlineMillis;

    /**
     * Runs responder calls, separate from {@link #timeoutScheduler} so a blocked call can never
     * delay a deadline. Bounded threads, a bounded queue and an abort policy; invocations are handed
     * over with {@code execute}, never {@code submit}, so a deadline can take a not-yet-started
     * invocation back out of the queue with {@link ThreadPoolExecutor#remove(Runnable)}.
     */
    private final ThreadPoolExecutor workers;

    /** How many admitted requests may wait for a free worker; named in a refusal. */
    private final int queueCapacity;

    /**
     * Every admitted request whose outcome has not settled yet; {@link #shutdown()} settles them.
     * An invocation leaves this set through the completion hook registered at admission.
     */
    private final Set<Invocation> admitted = ConcurrentHashMap.newKeySet();

    /**
     * Set first thing in {@link #shutdown()}; a request admitted afterwards fails at once, and a
     * worker reading it at the start of a call settles that request instead of running it.
     */
    private volatile boolean shutDown;

    /**
     * The module instance the framework is loading on this thread, if any (#506): set by
     * {@link #beginRegistrationScope(UltiToolsPlugin)} while a module's container refreshes and its
     * {@code registerSelf()} runs, and recorded on every responder registered meanwhile without an
     * explicit owner instance.
     */
    private final ThreadLocal<Object> registrationScopeOwner = new ThreadLocal<>();

    /**
     * Creates a registry with the shipped deadline ({@link #RESPONDER_TIMEOUT_MILLIS}) and worker
     * bounds ({@link #RESPONDER_WORKER_THREADS}, {@link #RESPONDER_QUEUE_CAPACITY}).
     */
    public PanelResponderRegistry() {
        this(RESPONDER_TIMEOUT_MILLIS, RESPONDER_WORKER_THREADS, RESPONDER_QUEUE_CAPACITY);
    }

    /**
     * Test seam: a registry with its own deadline and worker bounds.
     *
     * @param deadlineMillis the deadline every admitted request gets, in milliseconds
     * @param workerThreads  how many responder calls run at once
     * @param queueCapacity  how many admitted requests may wait for a free worker
     */
    PanelResponderRegistry(long deadlineMillis, int workerThreads, int queueCapacity) {
        this.deadlineMillis = deadlineMillis;
        this.queueCapacity = queueCapacity;
        this.workers = createWorkers(workerThreads, queueCapacity);
    }

    private static ScheduledThreadPoolExecutor createTimeoutScheduler() {
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1, r -> {
            Thread thread = new Thread(r, "UltiTools-PanelResponderRegistry-Timeout");
            thread.setDaemon(true);
            return thread;
        });
        executor.setRemoveOnCancelPolicy(true);
        return executor;
    }

    private static ThreadPoolExecutor createWorkers(int workerThreads, int queueCapacity) {
        AtomicInteger sequence = new AtomicInteger();
        // The framework's own loader, not the dispatching thread's: an idle worker must never pin a
        // module's class loader across a reload.
        ClassLoader frameworkLoader = PanelResponderRegistry.class.getClassLoader();
        ThreadPoolExecutor executor = new ThreadPoolExecutor(workerThreads, workerThreads,
                WORKER_KEEP_ALIVE_SECONDS, TimeUnit.SECONDS, new ArrayBlockingQueue<>(queueCapacity), r -> {
                    Thread thread = new Thread(r, "UltiTools-PanelResponderRegistry-Worker-" + sequence.incrementAndGet());
                    thread.setDaemon(true);
                    thread.setContextClassLoader(frameworkLoader);
                    return thread;
                }, new ThreadPoolExecutor.AbortPolicy());
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    /**
     * Registers {@code responder} as the single owner of {@code messageType}.
     * <p>
     * Validates all three arguments first. Then checks
     * {@link PluginInitiationUtils#isFrameworkOwnedType(String)} before checking module ownership —
     * deliberately in that order, so a module attempting {@code command.execute} is told the
     * framework owns it, not that some other module does. Finally uses an atomic
     * {@code putIfAbsent}-shaped check so a collision — with the framework, with another module, or
     * with the same module registering twice — always throws rather than silently displacing an
     * existing registration.
     * <p>
     * {@code responder} is called on one of this registry's worker threads, never the server main
     * thread, within one deadline of {@link #RESPONDER_TIMEOUT_MILLIS} from admission, and possibly
     * concurrently with itself and other responders (up to {@link #RESPONDER_WORKER_THREADS} calls
     * at once, finishing out of request order), so it must be thread-safe; Bukkit API work belongs
     * on the main thread, scheduled by the responder itself. See the class documentation for the
     * full scheduling contract.
     *
     * <h4>UltiCloud protocol v2 module types</h4>
     * <p>A module that answers UltiCloud protocol v2 {@code module.request} messages registers its
     * responder under {@code <prefix>.<action>}, where the prefix is either the module's own name
     * lower-cased (as in 6.3.0) or its UltiCloud module identifier. UltiCloud addresses the module by
     * its identifier: its {@code identify-string}, lower-case ({@link ModuleIds}), which for some
     * modules differs from the name. The v2 bridge takes {@code module} and {@code action} from the
     * request payload and dispatches only to a responder of the module whose identifier equals {@code
     * module} and registered under {@code <module>.<action>} or {@code <its name lower-cased>.<action>};
     * any other request is answered {@code module_not_found} and never dispatched (D-25, contract
     * answer 11). An action therefore needs no namespace of its own: the module is the namespace. The
     * identifier is taken from the recorded module instance (see {@code ownerModule}); a responder with
     * no instance recorded or listed, or whose module declares no usable identify-string, keeps the
     * 6.3.0 behaviour: its owner name lower-cased stands for the identifier.</p>
     *
     * @param messageType the exact message type string this responder will serve, matched by
     *                    {@code String.equals} — no case folding, no Unicode normalization
     * @param responder   the responder function, invoked with the inbound message's {@code data}
     *                    and returning a {@link CompletableFuture} that resolves the reply: any
     *                    {@link JsonElement} (object, array or primitive), or {@code null} /
     *                    {@link JsonNull} for "answered, no content"; see "Result shapes" in the
     *                    class documentation. Returning {@code null} instead of a future is a
     *                    failure
     * @param ownerModule the name of the module registering this responder. The responder is
     *                    recorded against a module instance (#506, #562 item 1): the module the
     *                    framework is loading on this thread, if any; otherwise the copy listed as
     *                    loaded under {@code ownerModule} (the first listed when more than one is);
     *                    otherwise none, and it is filed under the name only. Prefer {@link
     *                    #registerResponder(String, Function, String, UltiToolsPlugin)} when the
     *                    module instance is at hand
     * @throws IllegalArgumentException if {@code messageType} or {@code ownerModule} is
     *                                   {@code null}/empty, or {@code responder} is {@code null}
     * @throws PluginModuleException    if the framework already owns {@code messageType}, or
     *                                   another registration (including the same module's own
     *                                   prior registration) already claims it
     */
    public void registerResponder(String messageType,
            Function<JsonObject, ? extends CompletableFuture<? extends JsonElement>> responder, String ownerModule) {
        registerResponder(messageType, responder, ownerModule, null);
    }

    /**
     * Same as {@link #registerResponder(String, Function, String)}, and additionally records the
     * module instance that owns the responder (#506), so {@link
     * #unregisterByOwnerInstance(UltiToolsPlugin)} releases exactly that instance's responders
     * whatever name they were filed under. Two copies of one module share a name; only the instance
     * tells a superseded copy's responders from its replacement's.
     * <p>
     * {@code responder} is called on one of this registry's worker threads under the same
     * scheduling contract as {@link #registerResponder(String, Function, String)}: a deadline from
     * admission, possibly concurrent calls finishing out of order, so it must be thread-safe.
     *
     * @param messageType   the exact message type string this responder will serve
     * @param responder     the responder function; its result shapes are those of {@link
     *                      #registerResponder(String, Function, String)}
     * @param ownerModule   the name of the module registering this responder
     * @param ownerInstance the module instance registering it; {@code null} records the module the
     *                      framework is loading on this thread, if any (see {@link
     *                      #beginRegistrationScope(UltiToolsPlugin)}), otherwise the copy listed as
     *                      loaded under {@code ownerModule} ({@link
     *                      PluginManager#findRegistrationOwner(String)}), which is exactly {@link
     *                      #registerResponder(String, Function, String)}
     * @throws IllegalArgumentException if {@code messageType} or {@code ownerModule} is
     *                                   {@code null}/empty, or {@code responder} is {@code null}
     * @throws PluginModuleException    if the framework already owns {@code messageType}, or
     *                                   another registration already claims it
     * @since 6.3.0
     */
    public void registerResponder(String messageType,
            Function<JsonObject, ? extends CompletableFuture<? extends JsonElement>> responder, String ownerModule,
            UltiToolsPlugin ownerInstance) {
        if (messageType == null || messageType.isEmpty()) {
            throw new IllegalArgumentException("messageType must not be null or empty");
        }
        if (responder == null) {
            throw new IllegalArgumentException("responder must not be null");
        }
        if (ownerModule == null || ownerModule.isEmpty()) {
            throw new IllegalArgumentException("ownerModule must not be null or empty");
        }
        if (PluginInitiationUtils.isFrameworkOwnedType(messageType)) {
            throw PluginModuleException.responderTypeOwnedByFramework(messageType);
        }
        if (PluginManager.recordScopedRegistration(MethodHandles.lookup(), (owner, token) -> {
            var entry = addResponder(messageType, responder, ownerModule, ownerInstance != null ? ownerInstance : token);
            return () -> responders.remove(messageType, entry);
        }, null)) {
            return;
        }
        Object recordedOwner = ownerInstance != null ? ownerInstance : registrationScopeOwner.get();
        if (recordedOwner == null) {
            recordedOwner = listedCopyNamed(ownerModule);
        }
        addResponder(messageType, responder, ownerModule, recordedOwner);
    }

    private ResponderEntry addResponder(String messageType,
            Function<JsonObject, ? extends CompletableFuture<? extends JsonElement>> responder,
            String ownerModule, Object recordedOwner) {
        var entry = new ResponderEntry(responder, ownerModule, recordedOwner);
        ResponderEntry existing = responders.putIfAbsent(messageType, entry);
        if (existing != null) {
            throw PluginModuleException.responderTypeAlreadyOwned(messageType, existing.ownerModule);
        }
        return entry;
    }

    /**
     * The copy listed as loaded under {@code moduleName}, which a registration made by name outside
     * every load scope belongs to (#562 item 1); {@code null} before the framework is running.
     */
    private static UltiToolsPlugin listedCopyNamed(String moduleName) {
        UltiTools framework = UltiTools.getInstance();
        PluginManager modules = framework == null ? null : framework.getPluginManager();
        return modules == null ? null : modules.findRegistrationOwner(moduleName);
    }

    /**
     * Removes every responder {@code moduleName} owns — the mirror of
     * {@code EventBus.unregisterAll(String)}'s one-{@code String}-parameter void signature and
     * iterate-and-remove-by-owner shape, placed adjacent to the two existing
     * {@code eventBus.unregisterAll(...)} call sites in {@code PluginManager} rather than a new
     * lifecycle mechanism.
     * <p>
     * A module that registered nothing is a no-op: nothing is removed and nothing is thrown.
     * {@code moduleName == null} is also a no-op.
     * External plugins using the name-based registration API are still cleaned up by name on
     * disconnect, before that name becomes available for another {@code UltiToolsAPI.connect}.
     *
     * @param moduleName the module whose responders should be removed, possibly {@code null}
     */
    public void unregisterAll(String moduleName) {
        if (moduleName == null) {
            return;
        }
        responders.values().removeIf(entry -> moduleName.equals(entry.ownerModule));
    }

    /**
     * Removes every responder registered with {@code ownerInstance} as its owner (#506), whatever
     * module name it was filed under. A responder registered with a name only is not matched here;
     * {@link #unregisterAll(String)} releases those.
     *
     * @param ownerInstance the module instance being unloaded; {@code null} is a no-op
     * @since 6.3.0
     */
    public void unregisterByOwnerInstance(UltiToolsPlugin ownerInstance) {
        if (ownerInstance == null) {
            return;
        }
        removeRespondersByOwner(ownerInstance);
    }

    private void removeRespondersByOwner(Object ownerInstance) {
        responders.values().removeIf(entry -> entry.ownerInstance == ownerInstance);
    }

    private Object captureRegistrationOwner() {
        var owner = new AtomicReference<>();
        if (PluginManager.recordScopedRegistration(MethodHandles.lookup(), (name, token) -> {
            owner.set(token);
            return () -> removeRespondersByOwner(token);
        }, null)) {
            return owner.get();
        }
        return registrationScopeOwner.get();
    }

    /**
     * Releases every responder recorded against {@code ownerInstance} and returns the action that
     * gives them back (#562). {@code PluginManager} calls this for a loaded copy of a module just
     * before a newer copy of the same module builds its container and runs {@code registerSelf()},
     * so the newer copy can claim the message types the older copy held: while both copies exist,
     * a type belongs to exactly one of them, and the older copy holds none of its types while the
     * newer copy registers. If loading fails before the new copy's {@code registerSelf()}
     * returns {@code true}, the framework releases the failed copy's registrations and runs the
     * returned action to put each responder back under its type. Once the hook returns {@code true},
     * the framework discards the action and unloads the old copy. A later resource, command or
     * listener registration failure can leave both copies unloaded. Running the action more than
     * once restores nothing more.
     * <p>
     * Each responder is removed only while it is still the exact registration this call matched,
     * and put back only while its type is free: a type another registration claimed in between
     * keeps that registration, and one WARNING names the type and the module that lost it -- a
     * copy never takes over, or keeps, a type another copy holds. Intended for {@code
     * PluginManager} only.
     *
     * @param ownerInstance the loaded copy being superseded; {@code null} releases nothing
     * @return the action that restores what this call released
     * @since 6.3.0
     */
    @ApiStatus.Internal
    public Runnable releaseForSupersede(UltiToolsPlugin ownerInstance) {
        Map<String, ResponderEntry> released = new LinkedHashMap<>();
        if (ownerInstance != null) {
            for (Map.Entry<String, ResponderEntry> registered : responders.entrySet()) {
                ResponderEntry entry = registered.getValue();
                // remove(key, value) is atomic and compares by identity (ResponderEntry keeps
                // Object#equals): a type registered again in the meantime is left alone.
                if (entry.ownerInstance == ownerInstance && responders.remove(registered.getKey(), entry)) {
                    released.put(registered.getKey(), entry);
                }
            }
        }
        AtomicBoolean pending = new AtomicBoolean(true);
        return () -> {
            if (pending.compareAndSet(true, false)) {
                restore(released);
            }
        };
    }

    private void restore(Map<String, ResponderEntry> released) {
        for (Map.Entry<String, ResponderEntry> entry : released.entrySet()) {
            ResponderEntry existing = responders.putIfAbsent(entry.getKey(), entry.getValue());
            if (existing != null && existing != entry.getValue()) {
                LOGGER.warning(String.format("Panel responder type '%s' was claimed by module '%s' while module '%s'"
                        + " was being replaced; it stays with '%s', and '%s' no longer answers it.",
                        entry.getKey(), existing.ownerModule, entry.getValue().ownerModule, existing.ownerModule,
                        entry.getValue().ownerModule));
            }
        }
    }

    /**
     * Attributes every responder registered on this thread, until {@link #endRegistrationScope()},
     * to {@code owner} when the registration names no owner instance itself (#506). The framework
     * opens this scope while it loads a module -- around its container refresh and its
     * {@code registerSelf()} -- so a responder a module registers while it loads, through {@link
     * #registerResponder(String, Function, String)}, is released with that module instance.
     * Intended for {@code PluginManager} only. Scopes do not nest.
     *
     * @param owner the module instance being loaded
     * @since 6.3.0
     */
    public void beginRegistrationScope(UltiToolsPlugin owner) {
        if (owner != null) {
            registrationScopeOwner.set(owner);
        } else {
            registrationScopeOwner.remove();
        }
    }

    /**
     * Ends the scope started by {@link #beginRegistrationScope(UltiToolsPlugin)} on this thread.
     *
     * @since 6.3.0
     */
    public void endRegistrationScope() {
        registrationScopeOwner.remove();
    }

    /**
     * Whether a responder is currently registered for the exact string {@code messageType}.
     *
     * @param messageType the message type to check, possibly {@code null}
     * @return {@code true} if a responder owns this exact type
     */
    public boolean hasResponder(String messageType) {
        return messageType != null && responders.containsKey(messageType);
    }

    /**
     * The module name owning the responder registered for the exact string {@code messageType}, as
     * the registration recorded it. A read-only view of the ownership a dispatch of this type would
     * use, so a caller can decide whether a request may reach it before admitting it.
     *
     * @param messageType the message type to look up, possibly {@code null}
     * @return the owner module name, or {@code null} when no responder owns this exact type
     * @since 6.3.1
     */
    public String ownerModuleOf(String messageType) {
        ResponderEntry entry = messageType == null ? null : responders.get(messageType);
        return entry == null ? null : entry.ownerModule;
    }

    /**
     * The UltiCloud module identifier of the module that owns responders under {@code ownerModule}
     * (22-26 fix round): the identify-string of the recorded module instance, or of the copy listed
     * as loaded under that name, lower-cased ({@link ModuleIds#of(UltiToolsPlugin)}); when neither
     * gives one, the owner name itself through the same derivation, as in 6.3.0. Internal, not for
     * module use.
     *
     * @param ownerModule an owner module name as {@link #ownerModules()} lists it
     * @return the identifier, or {@code null} when the module owns no responder or none can be derived
     * @since 6.3.1
     */
    @ApiStatus.Internal
    public String moduleIdentifierOf(String ownerModule) {
        if (ownerModule == null) {
            return null;
        }
        String fallback = null;
        for (ResponderEntry entry : responders.values()) {
            if (ownerModule.equals(entry.ownerModule)) {
                String id = identifierOf(entry);
                if (entry.ownerInstance != null && id != null) {
                    return id;
                }
                if (fallback == null) {
                    fallback = id;
                }
            }
        }
        return fallback;
    }

    /**
     * The registered message type a UltiCloud {@code module.request} for {@code moduleIdentifier}
     * and {@code action} is dispatched to (22-26 fix round), or {@code null} when there is none: the
     * type {@code <moduleIdentifier>.<action>}, or {@code <owner name lower-cased>.<action>} as 6.3.0
     * registered it, and only when the module owning that responder has {@code moduleIdentifier} as
     * its identifier ({@link #moduleIdentifierOf(String)}). The identifier form wins when both exist.
     * Compared lower-case. Internal, not for module use.
     *
     * @param moduleIdentifier the request's {@code module}
     * @param action           the request's {@code action}
     * @return the type to dispatch, or {@code null} when no responder of that module serves the action
     * @since 6.3.1
     */
    @ApiStatus.Internal
    public String moduleRequestType(String moduleIdentifier, String action) {
        if (moduleIdentifier == null || action == null) {
            return null;
        }
        String id = moduleIdentifier.toLowerCase(java.util.Locale.ROOT);
        String direct = id + "." + action;
        ResponderEntry exact = responders.get(direct);
        if (exact != null && id.equals(identifierOf(exact))) {
            return direct;
        }
        for (Map.Entry<String, ResponderEntry> registered : responders.entrySet()) {
            ResponderEntry entry = registered.getValue();
            String legacy = entry.ownerModule.toLowerCase(java.util.Locale.ROOT) + "." + action;
            if (registered.getKey().equals(legacy) && id.equals(identifierOf(entry))) {
                return legacy;
            }
        }
        return null;
    }

    /** The identifier of an entry's module; see {@link #moduleIdentifierOf(String)}. */
    private static String identifierOf(ResponderEntry entry) {
        UltiToolsPlugin owner = entry.ownerInstance instanceof UltiToolsPlugin module ? module
                : entry.ownerInstance == null ? listedCopyNamed(entry.ownerModule) : null;
        String id = ModuleIds.of(owner);
        return id != null ? id : ModuleIds.of(entry.ownerModule);
    }

    /**
     * The distinct module names owning at least one registered responder, in ascending name order.
     * A read-only snapshot: later registrations and removals do not change the returned list. One
     * name appears once however many types the module owns, and a module with no responder at the
     * moment of the call does not appear at all.
     *
     * @return an unmodifiable list of owner module names; empty when no responder is registered
     * @since 6.3.1
     */
    public List<String> ownerModules() {
        Set<String> names = new TreeSet<>();
        for (ResponderEntry entry : responders.values()) {
            names.add(entry.ownerModule);
        }
        return Collections.unmodifiableList(new ArrayList<>(names));
    }

    /**
     * Admits a request for {@code messageType}'s registered responder and returns its outcome at
     * once, without waiting for the responder: admission captures the responder registered now
     * (and its owner), a copy of {@code data}, the calling thread's context class loader and this
     * registry's registration scope on the calling thread, starts the request's one deadline of
     * {@link #RESPONDER_TIMEOUT_MILLIS}, and queues the call for a worker thread. The returned future
     * settles exactly once — the single reply-shape point every outcome routes through (D-27):
     * <ul>
     *   <li>the responder's future completes with a {@link JsonElement} other than {@link JsonNull}
     *       — that value, whatever its shape (object, array or primitive);</li>
     *   <li>the responder's future completes with {@code null} or {@link JsonNull} — {@link
     *       JsonNull#INSTANCE}, a success with no content;</li>
     *   <li>the responder throws, including a checked exception thrown sneakily or a linkage error
     *       from a closed module class loader — that throwable;</li>
     *   <li>the responder returns {@code null} instead of a future — an explicit {@link
     *       IllegalStateException} naming the type and owning module;</li>
     *   <li>the responder's future completes exceptionally — that exception, relayed;</li>
     *   <li>the deadline passes while the request waits, runs or awaits its future — {@link
     *       PluginModuleException#responderTimedOut(String, String, long)} naming the owner
     *       admitted with the request; a request still waiting is taken out of the queue and never
     *       runs, and a later result is dropped;</li>
     *   <li>{@link #RESPONDER_WORKER_THREADS} calls are running and {@link
     *       #RESPONDER_QUEUE_CAPACITY} requests are waiting — at once, a {@link
     *       java.util.concurrent.RejectedExecutionException} naming the type, the owning module and
     *       the bound;</li>
     *   <li>the registry is shut down, before or after admission — a {@link
     *       java.util.concurrent.RejectedExecutionException} stating so;</li>
     *   <li>the caller cancels the returned future — cancelled; a request still waiting leaves the
     *       queue and never runs.</li>
     * </ul>
     * Every settlement frees the request's queue slot and deadline. This method never throws.
     * Callbacks attached to the returned future run on whichever thread settles it, or at once on
     * the attaching thread if it is already settled.
     *
     * @param messageType the message type to dispatch, expected to already have a registered
     *                     responder ({@link #hasResponder(String)})
     * @param data         the inbound message's {@code data} object, possibly {@code null}; the
     *                     responder receives a copy taken when this method is called, so its
     *                     changes never reach {@code data}
     * @param requestId    the request's correlation id — not used by {@code dispatch} itself, but
     *                     accepted so the call site does not have to separately track it; reserved
     *                     for the caller assembling the outbound reply
     * @return a future that always settles — successfully with the responder's result, never a
     *         Java {@code null} ({@link JsonNull#INSTANCE} for "no content"), or exceptionally with
     *         a failure describing what went wrong
     */
    public CompletableFuture<JsonElement> dispatch(String messageType, JsonObject data, String requestId) {
        return dispatch(messageType, data, requestId, null);
    }

    /**
     * {@link #dispatch(String, JsonObject, String)}, also telling the caller when the module's work
     * for the request has ended (22-23 second verification): {@code workEnded} runs exactly once,
     * after the responder call returned and the future it returned completed, or as soon as the
     * request settles without the responder having started (no responder, the queue full, the
     * registry shut down, the deadline or a cancel while it waited). Unlike the returned future it
     * does not run at the deadline while the responder is still running. It never runs for a
     * responder whose future never completes. It runs on whichever thread ends the work; a
     * {@code workEnded} that throws is ignored. Internal, not for module use.
     *
     * @param messageType see {@link #dispatch(String, JsonObject, String)}
     * @param data        see {@link #dispatch(String, JsonObject, String)}
     * @param requestId   see {@link #dispatch(String, JsonObject, String)}
     * @param workEnded   runs once when the module's work for this request has ended; {@code null} for none
     * @return see {@link #dispatch(String, JsonObject, String)}
     * @since 6.3.1
     */
    @ApiStatus.Internal
    public CompletableFuture<JsonElement> dispatch(String messageType, JsonObject data, String requestId,
            Runnable workEnded) {
        CompletableFuture<JsonElement> outcome = new CompletableFuture<>();
        ResponderEntry entry = responders.get(messageType);
        if (entry == null) {
            outcome.completeExceptionally(
                    new IllegalStateException("No responder registered for '" + messageType + "'"));
            runQuietly(workEnded);
            return outcome;
        }

        // A copy taken now, on the admitting thread: the responder runs on a worker and may change
        // its data freely, while the caller keeps reading its own object (for example to publish a
        // PanelMessageEvent of the request as received).
        JsonObject requestData = data == null ? null : data.deepCopy();
        Invocation invocation = new Invocation(messageType, entry, requestData, outcome, workEnded);
        admitted.add(invocation);
        // Any settlement, including a caller's cancel, frees the queue slot and the deadline.
        outcome.whenComplete((value, failure) -> invocation.release());
        if (shutDown) {
            invocation.settle(null, invocation.shutDownFailure());
            return outcome;
        }
        try {
            invocation.deadline = timeoutScheduler.schedule(invocation::expire, deadlineMillis, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException timerStopped) {
            invocation.settle(null, invocation.shutDownFailure());
            return outcome;
        }
        try {
            workers.execute(invocation);
        } catch (RejectedExecutionException refused) {
            // Not chained: the executor's message names internal objects and would reach the panel.
            invocation.settle(null, workers.isShutdown() ? invocation.shutDownFailure() : invocation.refusal());
        }
        return outcome;
    }

    // PMD.AvoidCatchingGenericException: a caller's completion hook must never break a settlement.
    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    private static void runQuietly(Runnable hook) {
        if (hook == null) {
            return;
        }
        try {
            hook.run();
        } catch (RuntimeException ignored) {
            LOGGER.fine("A panel responder completion hook failed.");
        }
    }

    /**
     * Test-only accessor for how many timeout tasks are still queued. Proves the fast path in
     * {@link #dispatch} leaves nothing pending, rather than merely proving a reply arrived.
     *
     * @return the number of scheduled-but-not-yet-run-or-cancelled timeout tasks
     */
    int pendingTimeoutTaskCountForTesting() {
        return timeoutScheduler.getQueue().size();
    }

    /**
     * Test-only accessor for whether {@link #timeoutScheduler} has been shut down — proves
     * {@link #shutdown()} actually stops the dedicated timeout thread (WR-01), rather than merely
     * proving the method exists and does not throw.
     *
     * @return {@code true} if {@link #timeoutScheduler} has been shut down
     */
    boolean isTimeoutSchedulerShutdownForTesting() {
        return timeoutScheduler.isShutdown();
    }

    /**
     * Test-only accessor for whether {@link #workers} has been shut down.
     *
     * @return {@code true} if the worker executor has been shut down
     */
    boolean isWorkerPoolShutdownForTesting() {
        return workers.isShutdown();
    }

    /**
     * Test-only accessor for how many admitted invocations are waiting for a free worker.
     *
     * @return the number of queued, not-yet-started invocations
     */
    int queuedInvocationCountForTesting() {
        return workers.getQueue().size();
    }

    /**
     * Shuts this registry down: stops the deadline timer and the workers and
     * settles every admitted request.
     * <p>
     * Both executors are owned by this instance — nothing else shares or stops them — so without
     * this call a plugin {@code /reload} (which constructs a fresh {@link PanelResponderRegistry} on
     * every {@code onEnable}) would leak their threads for the life of the process. The deadline
     * timer is stopped with {@link ScheduledThreadPoolExecutor#shutdownNow()}: it holds only
     * deadline tasks, and every request they belong to is settled here anyway. Requests still
     * waiting for a worker are taken out of the queue and never run; a request a worker takes
     * after this method began, before the queue is emptied, is settled with the same failure by
     * that worker instead of being run. The workers are stopped with
     * the graceful {@link ThreadPoolExecutor#shutdown()}, never {@code shutdownNow()}: a running
     * module call is not interrupted, it returns on its own daemon thread and its result is
     * dropped. Every admitted request not yet settled fails with a {@link
     * java.util.concurrent.RejectedExecutionException} stating that the registry shut down before
     * its responder completed, and a request admitted afterwards fails the same way at once.
     */
    public void shutdown() {
        shutDown = true;
        timeoutScheduler.shutdownNow();
        workers.getQueue().clear();
        // shutdown(), never shutdownNow(): a running module call is not interrupted.
        workers.shutdown();
        for (Invocation invocation : admitted) {
            invocation.settle(null, invocation.shutDownFailure());
        }
    }

    /**
     * An immutable pairing of a responder function with the module name that registered it and,
     * when the registration named one, the module instance (#506).
     */
    private static final class ResponderEntry {
        private final Function<JsonObject, ? extends CompletableFuture<? extends JsonElement>> responder;
        private final String ownerModule;
        private final Object ownerInstance;

        private ResponderEntry(Function<JsonObject, ? extends CompletableFuture<? extends JsonElement>> responder,
                String ownerModule, Object ownerInstance) {
            this.responder = responder;
            this.ownerModule = ownerModule;
            this.ownerInstance = ownerInstance;
        }
    }

    /**
     * One admitted request: the responder entry captured at admission, its deadline and its
     * outcome. Runs on a worker; every settlement goes through {@link #settle}.
     */
    private final class Invocation implements Runnable {
        private final String messageType;
        private final ResponderEntry entry;
        private final JsonObject data;
        private final CompletableFuture<JsonElement> outcome;
        /** The admitting thread's context class loader, installed for the call. */
        private final ClassLoader admittingLoader;
        /** This registry's registration scope on the admitting thread, possibly {@code null}. */
        private final Object admittingScope;
        private volatile ScheduledFuture<?> deadline;
        /** Runs once when the module's work ends; see {@link #dispatch(String, JsonObject, String, Runnable)}. */
        private final Runnable workEnded;
        /** Set by whichever comes first: a worker starting the call, or a settlement before it started. */
        private final AtomicBoolean claimed = new AtomicBoolean();
        private final AtomicBoolean ended = new AtomicBoolean();

        private Invocation(String messageType, ResponderEntry entry, JsonObject data,
                CompletableFuture<JsonElement> outcome, Runnable workEnded) {
            this.messageType = messageType;
            this.entry = entry;
            this.data = data;
            this.outcome = outcome;
            this.workEnded = workEnded;
            this.admittingLoader = Thread.currentThread().getContextClassLoader();
            this.admittingScope = captureRegistrationOwner();
        }

        @Override
        public void run() {
            if (!claimed.compareAndSet(false, true)) {
                // Settled before it started; release() ended the work.
                return;
            }
            if (outcome.isDone()) {
                endWork();
                return;
            }
            // The start of a call. shutdown() writes its volatile flag before it does anything else,
            // so a worker that reaches this read after shutdown began always sees it -- including a
            // worker that took this request from the queue before shutdown emptied it -- and settles
            // the request instead of running it. A call that passed this read before shutdown began
            // has started; it runs to the end and its result is dropped.
            if (shutDown) {
                settle(null, shutDownFailure());
                endWork();
                return;
            }
            CompletableFuture<? extends JsonElement> responderFuture = null;
            boolean returned = false;
            try {
                responderFuture = callResponder();
                returned = true;
            } finally {
                if (!returned) {
                    // callResponder rethrew an Error after settling the request.
                    endWork();
                }
            }
            if (responderFuture == null) {
                endWork();
                return;
            }
            responderFuture.whenComplete((value, throwable) -> {
                try {
                    if (throwable != null) {
                        settle(null, throwable);
                    } else {
                        // "Answered, no content": Java null and JsonNull both settle as JsonNull, so no
                        // consumer ever sees a Java null for a successful outcome.
                        settle(value == null ? JsonNull.INSTANCE : value, null);
                    }
                } finally {
                    endWork();
                }
            });
        }

        /** Runs {@link #workEnded} once. */
        private void endWork() {
            if (ended.compareAndSet(false, true)) {
                runQuietly(workEnded);
            }
        }

        /**
         * Calls the responder at the framework's boundary to module code: whatever the call throws
         * becomes this request's outcome instead of being lost in the worker. Returns {@code null}
         * when the outcome is already settled here.
         */
        // PMD.AvoidCatchingGenericException: this is the boundary to module code; any exception,
        // including a checked one thrown sneakily, must become the request's outcome.
        @SuppressWarnings("PMD.AvoidCatchingGenericException")
        private CompletableFuture<? extends JsonElement> callResponder() {
            CompletableFuture<? extends JsonElement> responderFuture;
            Thread worker = Thread.currentThread();
            ClassLoader savedLoader = worker.getContextClassLoader();
            Object savedScope = registrationScopeOwner.get();
            worker.setContextClassLoader(admittingLoader);
            installScope(admittingScope);
            try {
                responderFuture = entry.responder.apply(data);
            } catch (Exception | LinkageError e) {
                settle(null, e);
                return null;
            } catch (Error e) {
                settle(null, e);
                throw e;
            } finally {
                worker.setContextClassLoader(savedLoader);
                installScope(savedScope);
            }
            if (responderFuture == null) {
                settle(null, new IllegalStateException("Responder for '" + messageType
                        + "' (owned by module '" + entry.ownerModule + "') returned null"));
            }
            return responderFuture;
        }

        /** Sets this registry's registration scope on the current thread; {@code null} removes it. */
        private void installScope(Object scope) {
            if (scope != null) {
                registrationScopeOwner.set(scope);
            } else {
                registrationScopeOwner.remove();
            }
        }

        /** The completion hook: frees the queue slot and the deadline, and stops tracking. */
        private void release() {
            workers.remove(this);
            ScheduledFuture<?> task = deadline;
            if (task != null) {
                task.cancel(false);
            }
            admitted.remove(this);
            if (claimed.compareAndSet(false, true)) {
                // Settled before a worker started it: the responder never runs.
                endWork();
            }
        }

        private RejectedExecutionException refusal() {
            return new RejectedExecutionException("Panel responder for '" + messageType + "' (owned by module '"
                    + entry.ownerModule + "') was refused: " + workers.getMaximumPoolSize()
                    + " responder calls are running and " + queueCapacity + " requests are waiting.");
        }

        private RejectedExecutionException shutDownFailure() {
            return new RejectedExecutionException("The panel responder registry shut down before the responder for '"
                    + messageType + "' (owned by module '" + entry.ownerModule + "') completed.");
        }

        /** The deadline action: take a not-yet-started invocation back, then fail the outcome. */
        // PMD.UnusedPrivateMethod: false positive; dispatch() schedules it as invocation::expire.
        @SuppressWarnings("PMD.UnusedPrivateMethod")
        private void expire() {
            workers.remove(this);
            settle(null, PluginModuleException.responderTimedOut(messageType, entry.ownerModule, deadlineMillis));
        }

        /**
         * The one settle path. Cancels the deadline before completing the outcome: a
         * {@link CompletableFuture} runs later-registered dependents first, so a caller waiting on
         * the outcome must find the deadline already gone. A second settlement is a no-op.
         */
        private void settle(JsonElement value, Throwable failure) {
            ScheduledFuture<?> task = deadline;
            if (task != null) {
                task.cancel(false);
            }
            if (failure != null) {
                outcome.completeExceptionally(failure);
            } else {
                outcome.complete(value);
            }
        }
    }
}
