package com.ultikits.ultitools.testkit.server;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

import static java.nio.file.StandardOpenOption.APPEND;
import static java.nio.file.StandardOpenOption.CREATE;

/** Owns the child from launch until a verified exit, even if JUnit teardown is not reached. */
final class ServerProcess {
    private static final Pattern READY = Pattern.compile("^(?:\\[[^\\]\\r\\n]*INFO]\\s*:\\s*)?Done \\(");
    private static final Duration FORCE_TIMEOUT = Duration.ofSeconds(5);

    private final Path log;
    private final int probeTimeoutSeconds;
    private final Thread shutdownHook;
    private final CompletableFuture<Void> ready = new CompletableFuture<>();
    private final ConcurrentHashMap<String, CompletableFuture<ProbeReply>> pending = new ConcurrentHashMap<>();
    private final Object consoleLock = new Object();
    private volatile boolean outputEnded;
    private long earlierLines;
    private final AtomicBoolean stopped = new AtomicBoolean();
    private Process process;
    private boolean shutdownRequested;
    private Thread output;
    private IOException logFailure;

    private ServerProcess(Path log, int probeTimeoutSeconds) {
        this.log = log;
        this.probeTimeoutSeconds = probeTimeoutSeconds;
        this.shutdownHook = new Thread(this::onJvmShutdown, "ultitools-testkit-paper-shutdown");
    }

    static ServerProcess start(ProcessBuilder builder, Path log, Duration timeout, int probeTimeoutSeconds) {
        var server = new ServerProcess(log, probeTimeoutSeconds);
        // The hook and launch share a monitor, so shutdown cannot miss a child still being created.
        Runtime.getRuntime().addShutdownHook(server.shutdownHook);
        try {
            server.launch(builder);
            server.awaitReady(timeout);
            return server;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw server.cleanUp(ServerDiagnostic.INTERRUPTED.failure("Interrupted while starting Paper.", interrupted), List.of());
        } catch (IOException failure) {
            throw server.cleanUp(ServerDiagnostic.SERVER_IO.failure("Could not launch Paper; log: " + log, failure), List.of());
        } catch (RuntimeException | Error failure) {
            server.cleanUp(failure, List.of());
            if (!server.onlyWroteLauncherConfiguration(builder.directory().toPath())) {
                throw failure;
            }
        }
        try {
            Files.writeString(log, "----- UltiTools test kit: the launcher ended before the server began; starting it again -----"
                    + System.lineSeparator(), CREATE, APPEND);
        } catch (IOException unwritable) {
            throw ServerDiagnostic.SERVER_IO.failure("Could not write to " + log, unwritable);
        }
        return start(builder, log, timeout, probeTimeoutSeconds);
    }

    /**
     * Some launchers write their configuration on the first start in a directory and exit, so that the operator can read
     * it. The server itself creates {@code logs} before it loads plugins. A second launch has earlier lines in the log.
     */
    private boolean onlyWroteLauncherConfiguration(Path directory) {
        return earlierLines == 0 && !process.isAlive() && process.exitValue() == 0 && Files.notExists(directory.resolve("logs"));
    }

    private synchronized void launch(ProcessBuilder builder) throws IOException {
        if (shutdownRequested) {
            throw new IOException("The test JVM is shutting down");
        }
        // Line numbers refer to the whole transcript, which an earlier process of this run may have begun.
        earlierLines = Files.exists(log) ? Files.readAllLines(log).size() : 0;
        process = builder.redirectErrorStream(true).start();
        output = Thread.ofVirtual().name("ultitools-testkit-paper-output").start(this::copyOutput);
    }

    private void awaitReady(Duration timeout) throws InterruptedException {
        try {
            ready.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
            if (!process.isAlive()) {
                throw exited("during startup");
            }
        } catch (TimeoutException timeoutReached) {
            throw ServerDiagnostic.START_TIMEOUT.failure("No Paper readiness line after " + timeout + "; log: " + log);
        } catch (ExecutionException failure) {
            Throwable cause = failure.getCause();
            if (cause instanceof ServerDiagnostic.Failure diagnostic) {
                throw diagnostic;
            }
            throw ServerDiagnostic.SERVER_IO.failure("Could not read Paper startup output; log: " + log, cause);
        }
    }

    private void copyOutput() {
        try (var input = process.inputReader(); var file = Files.newBufferedWriter(log, CREATE, APPEND)) {
            String line;
            long lineNumber = earlierLines;
            while ((line = input.readLine()) != null) {
                file.write(line);
                file.newLine();
                file.flush();
                lineNumber++;
                if (!pending.isEmpty()) {
                    var marker = ProbeProtocol.REPLY.matcher(line);
                    if (marker.matches()) {
                        var result = pending.get(marker.group(1));
                        if (result != null) {
                            result.complete(new ProbeReply("OK".equals(marker.group(2)), marker.group(3), lineNumber));
                        }
                    }
                }
                if (!ready.isDone() && READY.matcher(line).find()) {
                    ready.complete(null);
                }
            }
            if (!ready.isDone()) {
                // The stdout pipe can close just before the JDK observes process exit.
                ready.completeExceptionally(process.waitFor(1, TimeUnit.SECONDS) ? exited("before readiness")
                        : ServerDiagnostic.SERVER_IO.failure("Paper closed its output before readiness; log: " + log));
            }
        } catch (IOException failure) {
            logFailure = failure;
            ready.completeExceptionally(failure);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            ready.completeExceptionally(interrupted);
        } finally {
            outputEnded = true;
            var failure = new IOException("Paper console output closed before the probe replied", logFailure);
            pending.values().forEach(result -> result.completeExceptionally(failure));
        }
    }

    ProbeReply query(String operation, String value) {
        String id = UUID.randomUUID().toString();
        var result = new CompletableFuture<ProbeReply>();
        pending.put(id, result);
        String context = "Probe operation " + operation + "; log: " + log;
        try {
            if (outputEnded || stopped.get()) {
                throw new IOException("Paper's console is closed");
            }
            send(ProbeProtocol.COMMAND + " " + id + " " + operation + " " + ProbeProtocol.encode(value));
            return result.get(probeTimeoutSeconds, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw ServerDiagnostic.INTERRUPTED.failure("Interrupted waiting for " + context, interrupted);
        } catch (TimeoutException timeout) {
            String unit = probeTimeoutSeconds == 1 ? " second" : " seconds";
            throw ServerDiagnostic.PROBE.failure(context + " (no reply within " + probeTimeoutSeconds + unit + ").", timeout);
        } catch (ExecutionException failure) {
            throw ServerDiagnostic.PROBE.failure(context, failure.getCause());
        } catch (IOException failure) {
            throw ServerDiagnostic.PROBE.failure(context, failure);
        } finally {
            pending.remove(id);
        }
    }

    private void send(String command) throws IOException {
        synchronized (consoleLock) {
            var console = process.outputWriter();
            console.write(command);
            console.write('\n');
            console.flush();
        }
    }

    record ProbeReply(boolean ok, String payload, long lineNumber) {
        String decoded() {
            return ProbeProtocol.decode(payload);
        }
    }

    long pid() {
        return process.pid();
    }

    void stop(Duration timeout) {
        if (!stopped.compareAndSet(false, true)) {
            return;
        }
        List<ProcessHandle> descendants = List.of();
        try {
            descendants = process.descendants().toList();
            if (hasExited()) {
                throw exitedOnItsOwn("before stop was requested");
            }
            send("stop");
            if (!process.waitFor(timeout.toNanos(), TimeUnit.NANOSECONDS)) {
                throw ServerDiagnostic.STOP_TIMEOUT.failure("Paper did not exit within " + timeout + " of stop; log: " + log);
            }
            if (process.exitValue() != 0) {
                throw exited("during shutdown");
            }
            requireCompleteLog();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw cleanUp(ServerDiagnostic.INTERRUPTED.failure("Interrupted while stopping Paper; log: " + log, interrupted), descendants);
        } catch (IOException failure) {
            throw cleanUp(ServerDiagnostic.SERVER_IO.failure("Could not send stop to Paper; log: " + log, failure), descendants);
        } catch (RuntimeException | Error failure) {
            cleanUp(failure, descendants);
            throw failure;
        }
        forceAndDetach(descendants);
    }

    /** Ends the process without a chance to clean up. Everything it printed before is still in the log. */
    void kill() {
        if (hasExited()) {
            stopped.set(true);
            throw cleanUp(exitedOnItsOwn("before kill was requested"), List.of());
        }
        release();
    }

    /** Frees everything this process may still hold, so that another one can use its directory and its log. */
    void release() {
        stopped.set(true);
        // Not Process.destroyForcibly(), which also closes the output that is still being copied.
        forceAndDetach(List.of());
        requireCompleteLog();
    }

    /** Whether the process ended, allowing for its output to close just before the JDK observes the exit. */
    boolean hasExited() {
        try {
            return !process.isAlive() || outputEnded && process.waitFor(FORCE_TIMEOUT.toNanos(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return !process.isAlive();
        }
    }

    int exitCode() {
        return process.exitValue();
    }

    private void requireCompleteLog() {
        awaitOutput();
        if (output.isAlive()) {
            throw ServerDiagnostic.SERVER_IO.failure("Paper exited but its console log did not close: " + log);
        }
        if (logFailure != null) {
            throw ServerDiagnostic.SERVER_IO.failure("Could not capture the complete Paper console log: " + log, logFailure);
        }
    }

    private void awaitOutput() {
        boolean interrupted = Thread.interrupted();
        try {
            output.join(FORCE_TIMEOUT);
        } catch (InterruptedException again) {
            interrupted = true;
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private ServerDiagnostic.Failure exited(String when) {
        return ServerDiagnostic.EXIT.failure(describeExit(when));
    }

    private ServerDiagnostic.Failure exitedOnItsOwn(String when) {
        return ServerDiagnostic.EXIT.failureWithFix(describeExit(when), "If a test command ended the server on purpose,"
                + " call start() next. Otherwise inspect console.log and fix the reported server error.");
    }

    private String describeExit(String when) {
        return "Paper exited " + when + " (exit code " + process.exitValue() + "); log: " + log;
    }

    private <T extends Throwable> T cleanUp(T primary, List<ProcessHandle> descendants) {
        try {
            forceAndDetach(descendants);
        } catch (RuntimeException cleanup) {
            primary.addSuppressed(cleanup);
        }
        return primary;
    }

    private void forceAndDetach(List<ProcessHandle> descendants) {
        if (process != null) {
            forceAndWait(process, descendants);
            awaitOutput();
        }
        try {
            Runtime.getRuntime().removeShutdownHook(shutdownHook);
        } catch (IllegalStateException ignored) {
            // The JVM is already running the same process guard.
        }
    }

    private void onJvmShutdown() {
        Process child;
        synchronized (this) {
            shutdownRequested = true;
            child = process;
        }
        if (child != null) {
            forceAndWait(child, List.of());
        }
    }

    private static void forceAndWait(Process child, Collection<ProcessHandle> observedDescendants) {
        var owned = new LinkedHashSet<>(observedDescendants);
        owned.addAll(child.descendants().toList());
        // Stop the parent too; only handles belonging to this launch are targeted.
        owned.addFirst(child.toHandle());
        owned.forEach(handle -> {
            if (handle.isAlive()) {
                handle.destroyForcibly();
            }
        });
        boolean interrupted = Thread.interrupted();
        try {
            long deadline = System.nanoTime() + FORCE_TIMEOUT.toNanos();
            while (true) {
                List<Long> alive = owned.stream().filter(ProcessHandle::isAlive).map(ProcessHandle::pid).toList();
                if (alive.isEmpty()) {
                    return;
                }
                if (System.nanoTime() - deadline >= 0) {
                    throw ServerDiagnostic.PROCESS_LEAK.failure("Process IDs still alive after forced shutdown: " + alive);
                }
                try {
                    Thread.sleep(20);
                } catch (InterruptedException retry) {
                    interrupted = true;
                }
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
