package com.ultikits.ultitools.manager;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.UltiToolsException;
import com.ultikits.ultitools.utils.ModuleIds;
import com.ultikits.ultitools.utils.ResourceHashSidecar;
import com.ultikits.ultitools.websocket.SensitiveCommandRegistry;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.jetbrains.annotations.ApiStatus;

/**
 * Collects, deduplicates, and rate-limits error reports before they reach the WebSocket.
 * <p>
 * Three-layer protection against DB bloat:
 * 1. Deduplication by exception fingerprint and normalized module identifier within a 5-minute window by default
 * 2. At most 10 distinct groups per batch cycle by default
 * 3. Sampling after 10 total occurrences in the same group by default
 * <p>
 * Unattributed reports with the same fingerprint share a group. Bean and executor classes can inform
 * module attribution but do not independently distinguish groups.
 * <p>
 * Configuration warnings use the plugin logger without a throwable. The error handler
 * only captures SEVERE records with a throwable. Capture and delivery diagnostics keep
 * using System.err to avoid calling the logger directly from inside its own handler.
 * <p>
 * On Paper, System.err does not bypass the logger: {@code SysoutCatcher} re-logs a plugin's
 * System.err line through that plugin's logger, so it can reach {@code SystemLogHandler} (#584).
 * That is safe here because of where the diagnostics run: {@link #reportError} is called from
 * {@code SystemLogHandler} (inside its same-thread re-entry guard, which drops the re-logged copy),
 * from command execution, the cooldown validator, the declarative GUI scheduler and the AOP exception
 * interceptor. Configuration is loaded at start-up and reload, and queue drops are logged on
 * rejection or after draining, at most once per second. Only the log handler can run on a
 * thread holding a lock of the log stream, and there the re-entry guard drops the copy before the
 * transmitter is reached (and {@code UltiPanelLogTransmitter} never takes its batch lock on a thread
 * holding the drain lock); from every other caller the line at worst reaches the stream as an
 * ordinary line.
 *
 * @since 6.2.3
 */
@ApiStatus.Internal
public class ErrorReportCollector {

    private static final int MAX_QUEUE_SIZE = 200;
    private static final int MAX_MESSAGE_LENGTH = 500;
    private static final int MAX_STACK_TRACE_LENGTH = 2048;
    private static final int MAX_STACK_FRAMES = 20;
    private static final int FINGERPRINT_STACK_FRAMES = 3;
    private static final long BYTES_PER_MB = 1024L * 1024L;
    private static final long QUEUE_DROP_LOG_INTERVAL = TimeUnit.SECONDS.toNanos(1);
    private static final Object UNSCOPED = new Object();

    private static final String CONFIG_PREFIX = "ultipanel.logging.error-reporting.";
    private final Set<String> startupWarnings = new HashSet<>();

    // Config values (volatile for cross-thread visibility)
    private volatile boolean enabled = true;
    private volatile int dedupWindowSeconds = 300;
    private volatile int maxErrorsPerBatch = 10;
    private volatile int sampleAfterCount = 10;
    private volatile double sampleRate = 0.1;

    // Dedup map: fingerprint + module identifier -> ErrorReport (reset every dedup window)
    private final ConcurrentHashMap<String, ErrorReport> dedupMap = new ConcurrentHashMap<>();

    // Repeats of drained groups wait for the next window and share the queue bound.
    private final Map<String, ErrorReport> deferred = new LinkedHashMap<>();

    // Queue of unique errors ready to be drained
    private final ConcurrentLinkedQueue<ErrorReport> errorQueue = new ConcurrentLinkedQueue<>();
    private final AtomicLong queueDrops = new AtomicLong();
    private final AtomicLong lastQueueDropLog = new AtomicLong(Long.MIN_VALUE);
    private final LongSupplier nanoTime;
    private final Supplier<Object> cloudScope;
    private final Object reportsLock = new Object();
    private final Deque<ErrorReport> pendingDelivery = new ArrayDeque<>();
    private final AtomicBoolean sending = new AtomicBoolean();
    private Object pendingScope;

    // Lifetime occurrence counter per fingerprint and module (never reset, used for sampling)
    private final ConcurrentHashMap<String, AtomicInteger> lifetimeCounters = new ConcurrentHashMap<>();

    // Scheduler for dedup window reset
    private ScheduledExecutorService scheduler;
    private ScheduledFuture<?> dedupReset;

    /** Creates a collector with a monotonic clock for queue-drop diagnostics. */
    public ErrorReportCollector() {
        this(System::nanoTime);
    }

    ErrorReportCollector(LongSupplier nanoTime) {
        this(nanoTime, () -> UNSCOPED);
    }

    /** Creates a collector whose pending state belongs to the current cloud identity. */
    public ErrorReportCollector(Supplier<Object> cloudScope) {
        this(System::nanoTime, cloudScope);
    }

    private ErrorReportCollector(LongSupplier nanoTime, Supplier<Object> cloudScope) {
        this.nanoTime = nanoTime;
        this.cloudScope = cloudScope;
    }

    /**
     * Initialize the collector and start the dedup window reset scheduler.
     */
    public synchronized void init() {
        shutdown();
        loadConfiguration();
        startupWarnings.clear();
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "ErrorReportCollector-DedupReset");
            t.setDaemon(true);
            return t;
        });
        scheduleDedupReset();
    }

    /**
     * Shutdown the collector.
     */
    public synchronized void shutdown() {
        if (scheduler != null) {
            dedupReset.cancel(false);
            scheduler.shutdown();
            scheduler = null;
            dedupReset = null;
        }
    }

    private void scheduleDedupReset() {
        if (dedupReset != null) {
            dedupReset.cancel(false);
        }
        dedupReset = scheduler.scheduleAtFixedRate(this::resetDedupWindow,
                dedupWindowSeconds, dedupWindowSeconds, TimeUnit.SECONDS);
    }

    /**
     * Load configuration from UltiTools config.yml.
     */
    public synchronized void loadConfiguration() {
        try {
            UltiTools instance = UltiTools.getInstance();
            if (instance == null) return;

            Integer newDedupWindow = integerSetting(instance, "dedup-window-seconds", 300, dedupWindowSeconds, 1);
            Integer batch = integerSetting(instance, "max-errors-per-batch", 10, maxErrorsPerBatch, 1);
            Integer threshold = integerSetting(instance, "sample-after-count", 10, sampleAfterCount, 0);
            String rateKey = CONFIG_PREFIX + "sample-rate";
            Object rawRate = instance.getConfig().get(rateKey, 0.1);
            double rate = rawRate instanceof Number number ? number.doubleValue() : Double.NaN;
            if (!Double.isFinite(rate) || rate < 0 || rate > 1) {
                warnInvalid(instance, rateKey, rawRate, "between 0 and 1", sampleRate);
                rate = sampleRate;
            }
            if (newDedupWindow == null) {
                return; // Reject the entire reload if the scheduler cannot use the requested window.
            }
            enabled = instance.getConfig().getBoolean(CONFIG_PREFIX + "enabled", true);
            if (batch != null) {
                maxErrorsPerBatch = batch;
            }
            if (threshold != null) {
                sampleAfterCount = threshold;
            }
            sampleRate = rate;
            if (newDedupWindow != dedupWindowSeconds) {
                dedupWindowSeconds = newDedupWindow;
                if (scheduler != null) {
                    scheduleDedupReset();
                }
            }
        } catch (Exception e) {
            System.err.println("[UltiPanel] ErrorReportCollector: Failed to load config: " + e.getMessage());
        }
    }

    private Integer integerSetting(UltiTools instance, String name, int defaultValue, int previous, int minimum) {
        String key = CONFIG_PREFIX + name;
        // Bukkit getInt silently substitutes the default for text and narrows large YAML integers.
        Object raw = instance.getConfig().get(key, defaultValue);
        if (raw instanceof Integer || raw instanceof Long || raw instanceof Short || raw instanceof Byte
                || (raw instanceof BigInteger integer && integer.bitLength() <= 31)) {
            long value = ((Number) raw).longValue();
            if (value >= minimum && value <= Integer.MAX_VALUE) {
                return (int) value;
            }
        }
        warnInvalid(instance, key, raw, minimum == 0 ? "a non-negative integer" : "a positive integer", previous);
        return null;
    }

    private void warnInvalid(UltiTools instance, String key, Object value, String requirement, Number previous) {
        String warning = "[UltiPanel] ErrorReportCollector: " + key + "=" + value
                + " must be " + requirement + ", using " + previous;
        // Early capture and init read the same settings before the scheduler starts.
        if (scheduler != null || startupWarnings.add(warning)) {
            instance.getLogger().warning(warning);
        }
    }

    /**
     * Report an error. Thread-safe. Returns immediately if disabled.
     *
     * @param throwable  the exception
     * @param moduleName which UltiTools module caused it (e.g., "ExampleShop")
     * @param ctx        trigger context (who/what caused this)
     */
    public void reportError(Throwable throwable, String moduleName, TriggerContext ctx) {
        Object scope = cloudScope.get();
        if (enabled && throwable != null && scope != null) {
            reportResolvedError(throwable, moduleName, moduleIdentifierOf(moduleName), ctx, scope);
        }
    }

    /**
     * Reports a command or bean failure using its concrete class's JAR to identify its module.
     * Proxy classes are unwrapped before comparing canonical code-source files with the main classes
     * of currently loaded modules. A JAR lookup failure for a module candidate skips that candidate
     * without caching the result. If the source JAR lookup fails, the report is unattributed and the
     * lookup is not cached. Otherwise, results from a lookup without failures are reused until the
     * loaded module set changes. A non-JAR, ambiguous or unmatched source is unattributed.
     * Neither a shared class loader nor a shared package implies ownership; this method never guesses
     * from a class name, command description or stack trace. Reporting is best effort, as for
     * {@link #reportError(Throwable, String, TriggerContext)}.
     *
     * @param throwable the exception
     * @param sourceClass the concrete command executor or bean class, possibly null or proxied
     * @param ctx the trigger context
     * @since 6.5.0
     */
    public void reportErrorFromClass(Throwable throwable, Class<?> sourceClass, TriggerContext ctx) {
        Object scope = cloudScope.get();
        if (!enabled || throwable == null || scope == null) {
            return;
        }
        try {
            UltiTools instance = UltiTools.getInstance();
            PluginManager modules = instance == null ? null : instance.getPluginManager();
            PluginManager.ErrorReportOrigin origin = modules == null ? PluginManager.ErrorReportOrigin.UNATTRIBUTED
                    : modules.errorReportOrigin(sourceClass);
            reportResolvedError(throwable, origin.name(), origin.identifier(), ctx, scope);
        } catch (RuntimeException unavailable) {
            reportResolvedError(throwable, null, null, ctx, scope);
        }
    }

    private void reportResolvedError(Throwable failure, String moduleName, String moduleId, TriggerContext ctx,
                                     Object scope) {
        if (!enabled) return;

        Throwable throwable = Diagnostic.originalFailure(failure);
        try {
            String fingerprint = computeFingerprint(throwable);
            String key = groupKeyOf(fingerprint, moduleId);
            synchronized (reportsLock) {
                if (sameScope(scope, refreshScope())) {
                    enqueue(throwable, moduleName, moduleId, ctx, fingerprint, key);
                }
            }
        } catch (Exception e) {
            System.err.println("[UltiPanel] ErrorReportCollector: Failed to report error: " + e.getMessage());
        }
    }

    private void enqueue(Throwable throwable, String moduleName, String moduleId, TriggerContext ctx,
                         String fingerprint, String key) {
        // Layer 3: Sampling — after N total occurrences per module and error, only accept 1 in M
        int totalCount = lifetimeCounters.computeIfAbsent(key, unused -> new AtomicInteger()).incrementAndGet();
        if (totalCount > sampleAfterCount && ThreadLocalRandom.current().nextDouble() >= sampleRate) {
            return;
        }

        // Layer 1: Fingerprint and module dedup within window
        ErrorReport existing = dedupMap.get(key);
        if (existing != null && !existing.drained) {
            existing.incrementCount();
            return;
        }

        if (errorQueue.size() + pendingDelivery.size() + deferred.size() >= MAX_QUEUE_SIZE) {
            queueDrops.incrementAndGet();
            logQueueDrops();
            return;
        }

        ErrorReport report = createReport(throwable, fingerprint, moduleName, moduleId, ctx);
        dedupMap.put(key, report);
        if (existing == null) {
            errorQueue.offer(report);
        } else {
            deferred.put(key, report);
        }
    }

    private Object refreshScope() {
        Object scope = cloudScope.get();
        if (!sameScope(scope, pendingScope)) {
            int discarded = errorQueue.size() + pendingDelivery.size() + deferred.size();
            errorQueue.clear();
            pendingDelivery.clear();
            deferred.clear();
            dedupMap.clear();
            lifetimeCounters.clear();
            queueDrops.set(0);
            lastQueueDropLog.set(Long.MIN_VALUE);
            pendingScope = scope;
            if (discarded > 0) {
                System.err.println("[UltiPanel] ErrorReportCollector: Discarded " + discarded
                        + " unsent error reports because the cloud link changed or was cleared");
            }
        }
        return scope;
    }

    /** Relinking the same server still creates a different scope token. */
    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    private static boolean sameScope(Object first, Object second) {
        return first == second;
    }

    /**
     * Drain errors into a JsonArray for batch_update.
     * Layer 2: returns at most maxErrorsPerBatch, sorted by count descending.
     * Performs a final dedup pass to merge entries with the same fingerprint and module identifier.
     *
     * @param max maximum number of errors to drain
     * @return JsonArray of error reports
     */
    public JsonArray drainErrors(int max) {
        JsonArray result = new JsonArray();
        for (ErrorReport report : drainReports(max)) {
            result.add(report.toJson());
        }
        return result;
    }

    /**
     * Drains the pending reports as v2 {@code error.report} payloads (plan 22-22, S-55), with the same limit, merge and
     * order as {@link #drainErrors(int)}. Each payload is built by {@link AgentEventEncoders#errorReport} from
     * {@link ErrorReport#view()}, so the message, stack trace and trigger detail are redacted exactly as the v1 report
     * is. Attributed reports hash the fingerprint and module identifier together; unattributed fingerprints keep
     * their legacy value, padded to eight hex digits. A report the encoder cannot make valid is dropped.
     * Repeats after a drain accumulate separately for delivery in the next deduplication window.
     *
     * @param max the most payloads to return
     * @return the payloads, most frequent first; empty while error reporting is off
     */
    List<JsonObject> drainErrorReportPayloads(int max) {
        List<JsonObject> payloads = new ArrayList<>();
        for (ErrorReport report : drainReports(max)) {
            JsonObject payload = AgentEventEncoders.errorReport(report.view());
            if (payload != null) {
                payloads.add(payload);
            }
        }
        return payloads;
    }

    private List<ErrorReport> drainReports(int max) {
        synchronized (reportsLock) {
            Object scope = refreshScope();
            if (!enabled || scope == null) {
                return Collections.emptyList();
            }
            List<ErrorReport> reports = drainBatch(max);
            reports.forEach(this::rememberDelivery);
            return reports;
        }
    }

    /** Retains unhanded reports ahead of new batches without holding the queue lock across socket calls. */
    void sendPendingReports(int max, Object connectionScope, Predicate<JsonObject> handOff) {
        if (!sending.compareAndSet(false, true)) {
            return;
        }
        try {
            for (ErrorReport report : prepareDelivery(max, connectionScope)) {
                synchronized (reportsLock) {
                    if (!matchesConnection(connectionScope) || pendingDelivery.peekFirst() != report) {
                        return;
                    }
                }
                JsonObject payload = AgentEventEncoders.errorReport(report.view());
                if (payload != null && !handOff.test(payload)) {
                    return;
                }
                synchronized (reportsLock) {
                    if (pendingDelivery.peekFirst() == report) {
                        pendingDelivery.removeFirst();
                        if (payload != null) {
                            rememberDelivery(report);
                        }
                    }
                }
            }
        } finally {
            sending.set(false);
        }
    }

    private void rememberDelivery(ErrorReport report) {
        String key = groupKeyOf(report.fingerprint, report.moduleId);
        dedupMap.computeIfAbsent(key, unused -> {
            // Another reset can clear the index even for a newer report still waiting in the queue.
            for (ErrorReport queued : errorQueue) {
                if (queued.fingerprint.equals(report.fingerprint) && Objects.equals(queued.moduleId, report.moduleId)) {
                    return queued;
                }
            }
            return report;
        });
    }

    private List<ErrorReport> prepareDelivery(int max, Object connectionScope) {
        synchronized (reportsLock) {
            int limit = Math.min(max, maxErrorsPerBatch);
            if (!matchesConnection(connectionScope) || limit <= 0) {
                return List.of();
            }
            if (pendingDelivery.isEmpty()) {
                pendingDelivery.addAll(drainBatch(limit));
            } else {
                mergePendingRepeats();
            }
            return pendingDelivery.stream().limit(limit).toList();
        }
    }

    // A refused handoff left the batch unsent. Reunite repeats on either side of a reset.
    private void mergePendingRepeats() {
        Map<String, ErrorReport> retries = new HashMap<>();
        for (ErrorReport retry : pendingDelivery) {
            String key = groupKeyOf(retry.fingerprint, retry.moduleId);
            retries.put(key, retry);
            ErrorReport repeat = deferred.remove(key);
            if (repeat != null) {
                retry.mergeFrom(repeat);
            }
        }
        for (var it = errorQueue.iterator(); it.hasNext();) {
            ErrorReport queued = it.next();
            ErrorReport retry = retries.get(groupKeyOf(queued.fingerprint, queued.moduleId));
            if (retry != null) {
                retry.mergeFrom(queued);
                it.remove();
            }
        }
        dedupMap.putAll(retries);
    }

    private boolean matchesConnection(Object connectionScope) {
        Object scope = refreshScope();
        return enabled && scope != null && (sameScope(scope, connectionScope) || sameScope(scope, UNSCOPED));
    }

    private List<ErrorReport> drainBatch(int max) {
        int limit = Math.min(max, maxErrorsPerBatch);
        List<ErrorReport> drained = new ArrayList<>();
        ErrorReport report;
        while (drained.size() < limit * 2 && (report = errorQueue.poll()) != null) {
            drained.add(report);
        }

        if (drained.isEmpty()) {
            logQueueDrops();
            return Collections.emptyList();
        }

        // Final dedup pass — merge only entries with the same fingerprint and module
        Map<String, ErrorReport> merged = new HashMap<>();
        for (ErrorReport r : drained) {
            String key = groupKeyOf(r.getFingerprint(), r.moduleId);
            ErrorReport existing = merged.get(key);
            if (existing != null) {
                existing.mergeFrom(r);
                dedupMap.replace(key, r, existing);
            } else {
                merged.put(key, r);
            }
        }

        // Sort by count descending (most frequent first)
        List<ErrorReport> sorted = new ArrayList<>(merged.values());
        Collections.sort(sorted, (a, b) -> Integer.compare(b.getCount(), a.getCount()));

        // Take at most limit
        List<ErrorReport> result = new ArrayList<>(sorted.subList(0, Math.min(limit, sorted.size())));

        // Freeze counts under reportsLock before encoding or handing off outside the lock.
        for (ErrorReport selected : result) {
            selected.drained = true;
        }

        // Put remaining back into queue
        for (int i = limit; i < sorted.size(); i++) {
            if (errorQueue.size() < MAX_QUEUE_SIZE) {
                errorQueue.offer(sorted.get(i));
            } else {
                queueDrops.incrementAndGet();
            }
        }

        logQueueDrops();
        return result;
    }

    private void logQueueDrops() {
        if (queueDrops.get() == 0) {
            return;
        }
        long now = nanoTime.getAsLong();
        long previous = lastQueueDropLog.get();
        if ((previous != Long.MIN_VALUE && now - previous < QUEUE_DROP_LOG_INTERVAL)
                || !lastQueueDropLog.compareAndSet(previous, now)) {
            return;
        }
        long dropped = queueDrops.getAndSet(0);
        if (dropped > 0) {
            System.err.println("[UltiPanel] ErrorReportCollector: Dropped " + dropped
                    + " error reports because the queue was full");
        }
    }

    /**
     * Reset the dedup window — allows the same error to be reported again.
     */
    private void resetDedupWindow() {
        synchronized (reportsLock) {
            refreshScope();
            dedupMap.clear();
            errorQueue.addAll(deferred.values());
            dedupMap.putAll(deferred);
            deferred.clear();
            logQueueDrops();
        }
    }

    /**
     * @param throwable an exception
     * @return the exception-shape fingerprint; unattributed panel reports use this value padded to eight hex digits,
     *         while attributed reports also hash in their module identifier
     */
    static String fingerprintOf(Throwable throwable) {
        return computeFingerprint(throwable);
    }

    /** The normalized module identifier scopes all aggregation; null is the unattributed bucket. */
    private static String groupKeyOf(String fingerprint, String moduleId) {
        return fingerprint + '\u0000' + (moduleId == null ? "" : moduleId);
    }

    /**
     * Compute a fingerprint for dedup: hash of (exception class + top N stack frame method:line).
     */
    private static String computeFingerprint(Throwable throwable) {
        StringBuilder sb = new StringBuilder();
        sb.append(throwable.getClass().getName());

        StackTraceElement[] frames = throwable.getStackTrace();
        int count = Math.min(FINGERPRINT_STACK_FRAMES, frames.length);
        for (int i = 0; i < count; i++) {
            sb.append('|');
            sb.append(frames[i].getMethodName());
            sb.append(':');
            sb.append(frames[i].getLineNumber());
        }

        return Integer.toHexString(sb.toString().hashCode());
    }

    /**
     * Create an ErrorReport from a throwable.
     */
    private ErrorReport createReport(Throwable throwable, String fingerprint,
                                     String moduleName, String moduleId, TriggerContext ctx) {
        ErrorReport report = new ErrorReport();
        report.fingerprint = fingerprint;
        report.timestamp = System.currentTimeMillis();
        report.firstSeenAt = report.timestamp;
        report.lastSeenAt = report.timestamp;
        report.count = new AtomicInteger(1);
        report.exceptionType = throwable.getClass().getName();

        // Error code from UltiToolsException
        if (throwable instanceof UltiToolsException) {
            report.errorCode = ((UltiToolsException) throwable).getErrorCode().getFormattedCode();
        } else {
            report.errorCode = "UNKNOWN";
        }

        report.message = formatMessage(throwable);
        // An operator may only read the message, so keep the guidance there when it fits.
        report.stackTrace = formatStackTrace(throwable, Diagnostic.readRendered(report.message) != null);

        // Module name, and the module's UltiCloud identifier for the v2 report
        report.moduleName = moduleName;
        report.moduleId = moduleId;

        // Determine if this is a framework-internal error
        report.isFramework = computeIsFramework(throwable, moduleName);

        // Class and method from top stack frame
        StackTraceElement[] frames = throwable.getStackTrace();
        if (frames.length > 0) {
            String fullClassName = frames[0].getClassName();
            int lastDot = fullClassName.lastIndexOf('.');
            report.className = lastDot >= 0 ? fullClassName.substring(lastDot + 1) : fullClassName;
            report.methodName = frames[0].getMethodName();
        }

        // Trigger context
        if (ctx != null) {
            report.triggerType = ctx.getTriggerType().name();
            report.triggerDetail = ctx.getTriggerDetail();
            report.playerName = ctx.getPlayerName();
            report.playerUUID = ctx.getPlayerUUID();
        }

        // Server state
        captureServerState(report);

        return report;
    }

    /**
     * Capture current server state (TPS, memory, player count).
     */
    private void captureServerState(ErrorReport report) {
        try {
            Runtime runtime = Runtime.getRuntime();
            long maxMem = runtime.maxMemory();
            long usedMem = runtime.totalMemory() - runtime.freeMemory();
            report.serverMemoryPct = maxMem > 0
                    ? Math.round((double) usedMem / maxMem * 10000.0) / 100.0
                    : 0;
            report.memUsedMb = usedMem / BYTES_PER_MB;
            report.memMaxMb = maxMem > 0 && maxMem != Long.MAX_VALUE ? maxMem / BYTES_PER_MB : -1;

            UltiTools instance = UltiTools.getInstance();
            if (instance != null) {
                try {
                    report.playerCount = instance.getServer().getOnlinePlayers().size();
                } catch (Exception ignored) {
                    report.playerCount = -1;
                }

                // TPS from ServerMonitorManager if available
                ServerMonitorManager smm = instance.getServerMonitorManager();
                if (smm != null) {
                    try {
                        report.serverTPS = smm.getCurrentTPS();
                    } catch (Exception ignored) {
                        report.serverTPS = -1;
                    }
                }
            }
        } catch (Exception e) {
            // Never log from here
            report.serverTPS = -1;
            report.serverMemoryPct = -1;
            report.playerCount = -1;
            report.memUsedMb = -1;
            report.memMaxMb = -1;
        }
    }

    private static String formatMessage(Throwable throwable) {
        String message = throwable.getMessage();
        if (message == null) {
            return throwable.getClass().getSimpleName();
        }
        if (message.length() <= MAX_MESSAGE_LENGTH) {
            return message;
        }
        Diagnostic diagnostic = Diagnostic.readRendered(message);
        if (diagnostic == null) {
            return AgentEventEncoders.cut(message, MAX_MESSAGE_LENGTH);
        }
        // Truncate the occurrence rather than publishing a partial fix or documentation link.
        int occurrenceLimit = MAX_MESSAGE_LENGTH - (message.length() - diagnostic.whatHappened().length());
        String occurrence = AgentEventEncoders.cut(diagnostic.whatHappened(), Math.max(0, occurrenceLimit));
        return occurrence.isBlank() ? AgentEventEncoders.cut(diagnostic.headline(), MAX_MESSAGE_LENGTH)
                : new Diagnostic(diagnostic.code(), occurrence).render();
    }

    /**
     * Format stack trace to string, truncated to MAX_STACK_TRACE_LENGTH.
     */
    private String formatStackTrace(Throwable throwable, boolean guidanceInMessage) {
        try {
            StringWriter sw = new StringWriter();
            PrintWriter pw = new PrintWriter(sw);

            // Print just the top N frames
            pw.println(guidanceInMessage ? Diagnostic.compactStackHeading(throwable) : throwable.toString());
            StackTraceElement[] frames = throwable.getStackTrace();
            int count = Math.min(MAX_STACK_FRAMES, frames.length);
            for (int i = 0; i < count; i++) {
                pw.println("\tat " + frames[i]);
            }
            if (frames.length > count) {
                pw.println("\t... " + (frames.length - count) + " more");
            }

            // Include cause if present
            Throwable cause = throwable.getCause();
            if (cause != null) {
                boolean shown = guidanceInMessage || Diagnostic.readRendered(throwable.getMessage()) != null;
                pw.println("Caused by: " + (shown ? Diagnostic.compactStackHeading(cause) : cause.toString()));
                StackTraceElement[] causeFrames = cause.getStackTrace();
                int causeCount = Math.min(5, causeFrames.length);
                for (int i = 0; i < causeCount; i++) {
                    pw.println("\tat " + causeFrames[i]);
                }
                if (causeFrames.length > causeCount) {
                    pw.println("\t... " + (causeFrames.length - causeCount) + " more");
                }
            }

            pw.flush();
            return AgentEventEncoders.cut(sw.toString(), MAX_STACK_TRACE_LENGTH);
        } catch (Exception e) {
            return guidanceInMessage ? Diagnostic.compactStackHeading(throwable)
                    : throwable.getClass().getName() + ": " + throwable.getMessage();
        }
    }

    /**
     * Determine whether an error originates from the UltiTools framework itself
     * (as opposed to a plugin module loaded by the framework).
     * <p>
     * A framework error satisfies BOTH:
     * 1. The top stack frame's class is in the com.ultikits.ultitools package.
     * 2. The module name indicates the framework (null, empty, or "UltiTools").
     */
    private boolean computeIsFramework(Throwable throwable, String moduleName) {
        boolean moduleIsFramework = (moduleName == null || moduleName.isEmpty()
                || "UltiTools".equals(moduleName));

        if (!moduleIsFramework) {
            return false;
        }

        StackTraceElement[] frames = throwable.getStackTrace();
        if (frames.length == 0) {
            return true;
        }
        String topClass = frames[0].getClassName();
        return topClass.startsWith("com.ultikits.ultitools.");
    }

    /**
     * The UltiCloud identifier of the loaded module a report names (22-26 fix round, backend contract
     * answer of 2026-10-27): the server groups an {@code error.report} to a module by matching its
     * {@code moduleName} against the catalogue identifier, so the v2 report carries the module's
     * normalized identifier ({@link ModuleIds}), never free text. As of 6.5.0 this falls back to a
     * valid normalized plugin.yml name when the identify-string is missing or invalid. A name is attributed to a
     * loaded module when it equals that module's name or identify-string, ignoring case; anything
     * else -- the framework itself, a Bukkit plugin, the server, a command description, a bean name --
     * gives {@code null}, which the contract allows. Never throws.
     *
     * @param moduleName the name a producer passed, possibly {@code null}
     * @return the identifier, or {@code null} when the report is not attributable to a loaded module
     */
    @SuppressWarnings("PMD.AvoidCatchingGenericException") // a report must never fail over attribution
    static String moduleIdentifierOf(String moduleName) {
        if (moduleName == null || moduleName.trim().isEmpty()) {
            return null;
        }
        try {
            UltiTools instance = UltiTools.getInstance();
            PluginManager modules = instance == null ? null : instance.getPluginManager();
            List<UltiToolsPlugin> loaded = modules == null ? null : modules.getPluginList();
            if (loaded == null) {
                return null;
            }
            String name = moduleName.trim();
            for (UltiToolsPlugin module : loaded) {
                if (module != null && (name.equalsIgnoreCase(module.getPluginName())
                        || name.equalsIgnoreCase(module.getIdentifyString()))) {
                    return ModuleIds.of(module);
                }
            }
        } catch (RuntimeException unavailable) {
            return null;
        }
        return null;
    }

    /**
     * Redacts registered commands' arguments from a field bound for UltiCloud. Without a framework
     * instance nothing can have been registered, so the text is returned unchanged.
     */
    private static String redact(String text) {
        UltiTools instance = UltiTools.getInstance();
        SensitiveCommandRegistry registry = instance == null ? null : instance.getSensitiveCommandRegistry();
        return registry == null ? text : registry.redactText(text);
    }

    /**
     * Check if error reporting is enabled.
     *
     * @return true if enabled
     */
    public boolean isEnabled() {
        return enabled;
    }

    // ========== Inner class ==========

    /**
     * Error report data structure.
     */
    static class ErrorReport {
        String fingerprint;
        String errorCode;
        String message;
        String stackTrace;
        String moduleName;
        /** The module's UltiCloud identifier for the v2 report, or {@code null}; see {@link #moduleIdentifierOf}. */
        String moduleId;
        String className;
        String methodName;
        String triggerType;
        String triggerDetail;
        String playerName;
        String playerUUID;
        double serverTPS;
        double serverMemoryPct;
        int playerCount;
        long timestamp;
        AtomicInteger count;
        private boolean drained;
        boolean isFramework;
        /** The exception's binary class name, for the v2 report. */
        String exceptionType;
        /** Used heap in megabytes when the report was created, or -1. */
        long memUsedMb = -1;
        /** Maximum heap in megabytes, or -1 when unknown. */
        long memMaxMb = -1;
        /** When the group was first seen, in milliseconds. */
        volatile long firstSeenAt;
        /** When the group was last counted, in milliseconds. */
        volatile long lastSeenAt;

        String getFingerprint() {
            return fingerprint;
        }

        int getCount() {
            return count.get();
        }

        void incrementCount() {
            count.incrementAndGet();
            lastSeenAt = System.currentTimeMillis();
        }

        /**
         * Merge another report into this one (sum counts, keep latest context).
         */
        void mergeFrom(ErrorReport other) {
            count.addAndGet(other.getCount());
            firstSeenAt = Math.min(firstSeenAt, other.firstSeenAt);
            lastSeenAt = Math.max(lastSeenAt, other.lastSeenAt);
            if (other.timestamp > this.timestamp) {
                this.timestamp = other.timestamp;
                this.triggerDetail = other.triggerDetail;
                this.playerName = other.playerName;
                this.playerUUID = other.playerUUID;
                this.serverTPS = other.serverTPS;
                this.serverMemoryPct = other.serverMemoryPct;
                this.playerCount = other.playerCount;
            }
        }

        /**
         * The report's values for the v2 {@code error.report} encoder, field by field (plan 22-22): the raw group key
         * as fingerprint for unattributed reports (the encoder pads it), its SHA-256 with the module identifier
         * for attributed reports, the exception class, the redacted message, stack trace and trigger
         * detail, the module's UltiCloud identifier ({@code null} when the report names no loaded module), the
         * trigger type name, the player name, {@code className.methodName} of the top frame as location, and the server snapshot with every unknown value ({@code -1}) as {@code null}.
         *
         * @return a view over this report
         */
        AgentEventEncoders.ErrorReportView view() {
            // The gateway groups by server and fingerprint alone. Scope attributed reports without
            // changing legacy unattributed fingerprints or the frozen hexadecimal wire schema.
            final String wireFingerprint = moduleId == null ? fingerprint
                    : ResourceHashSidecar.sha256(groupKeyOf(fingerprint, moduleId).getBytes(StandardCharsets.UTF_8));
            final String redactedMessage = redact(message);
            final String redactedStackTrace = redact(stackTrace);
            final String redactedDetail = redact(triggerDetail);
            return new AgentEventEncoders.ErrorReportView() {
                @Override public String fingerprint() { return wireFingerprint; }
                @Override public String exceptionType() { return exceptionType; }
                @Override public String message() { return redactedMessage; }
                @Override public String stackTrace() { return redactedStackTrace; }
                @Override public String moduleName() { return moduleId; }
                @Override public String triggerKind() { return triggerType; }
                @Override public String triggerDetail() { return redactedDetail; }
                @Override public String playerName() { return playerName; }
                @Override public String location() {
                    return className == null ? null : className + "." + methodName;
                }
                @Override public Double tps() { return serverTPS < 0 ? null : serverTPS; }
                @Override public Long memUsedMb() { return memUsedMb < 0 ? null : memUsedMb; }
                @Override public Long memMaxMb() { return memMaxMb < 0 ? null : memMaxMb; }
                @Override public Long onlinePlayers() { return playerCount < 0 ? null : (long) playerCount; }
                @Override public int occurrences() { return count.get(); }
                @Override public long firstSeenAt() { return firstSeenAt; }
                @Override public long lastSeenAt() { return lastSeenAt; }
            };
        }

        /**
         * Serialises the report for UltiCloud. {@code message}, {@code stackTrace} and
         * {@code triggerDetail} pass through {@link SensitiveCommandRegistry#redactText} here, at
         * serialisation time only: this report and its fingerprint keep the original text, so
         * de-duplication groups exactly as before and nothing local changes. A trigger detail may
         * carry a whole command line ({@link TriggerContext#command}), and an exception message or
         * stack trace may quote one.
         */
        JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("fingerprint", fingerprint);
            json.addProperty("errorCode", errorCode);
            json.addProperty("message", redact(message));
            json.addProperty("stackTrace", redact(stackTrace));
            json.addProperty("moduleName", moduleName);
            json.addProperty("className", className);
            json.addProperty("methodName", methodName);
            json.addProperty("triggerType", triggerType);
            json.addProperty("triggerDetail", redact(triggerDetail));
            json.addProperty("playerName", playerName);
            json.addProperty("playerUUID", playerUUID);
            json.addProperty("serverTPS", serverTPS);
            json.addProperty("serverMemoryPct", serverMemoryPct);
            json.addProperty("playerCount", playerCount);
            json.addProperty("occurrenceCount", count.get());
            json.addProperty("timestamp", timestamp);
            json.addProperty("isFramework", isFramework);
            return json;
        }
    }
}
