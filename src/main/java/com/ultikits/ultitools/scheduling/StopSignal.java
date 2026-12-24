package com.ultikits.ultitools.scheduling;

/**
 * Tells one run of a {@code @Scheduled} method that it should stop. Declare it as the method's only
 * parameter, and check it between units of work:
 * <pre>{@code
 * @Scheduled(period = 6000, async = true)
 * public void saveAll(StopSignal stop) {
 *     for (Account account : accounts) {
 *         if (stop.isCancelled()) {
 *             return;
 *         }
 *         save(account);
 *     }
 * }
 * }</pre>
 * The framework never interrupts a run; a method that ignores the signal finishes as before. As this
 * is a functional interface, a test can call the method directly with {@code () -> false}.
 *
 * @since 7.10.0
 */
@FunctionalInterface
public interface StopSignal {
    /**
     * Returns whether this run should stop: the module was unloaded, the external plugin
     * disconnected, the server is stopping, or a reload turned the task's
     * {@code @Scheduled(enabledKey = ...)} off. Once {@code true} for a run it stays {@code true},
     * even if the setting is turned on again. Safe to call from any thread.
     *
     * <p>On unload it changes before {@code @PreDestroy} methods run and before data access is
     * released. The framework does not wait for the run to end.
     */
    boolean isCancelled();
}
