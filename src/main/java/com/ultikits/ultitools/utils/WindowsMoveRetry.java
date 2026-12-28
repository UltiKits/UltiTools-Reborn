package com.ultikits.ultitools.utils;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileSystemException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.jetbrains.annotations.ApiStatus;

/**
 * One move's bounded retry budget. Callers revalidate their destination after each pause.
 * @since 7.15.0
 */
@ApiStatus.Internal
public final class WindowsMoveRetry {
    private static final long[] PAUSES_MILLIS = {10L, 20L, 40L, 80L};
    private final List<IOException> earlier = new ArrayList<>();

    public static boolean enabled(String osName) {
        return osName != null && osName.startsWith("Windows");
    }

    /** Returns only after a retryable failure and its pause. */
    public void pauseOrThrow(IOException failure, Runnable onRetry) throws IOException {
        if (earlier.size() == PAUSES_MILLIS.length
                || !(failure instanceof AccessDeniedException || failure.getClass() == FileSystemException.class)) {
            throw withSuppressed(failure);
        }
        onRetry.run();
        try {
            TimeUnit.MILLISECONDS.sleep(PAUSES_MILLIS[earlier.size()]);
            earlier.add(failure);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw withSuppressed(failure);
        }
    }

    @SuppressWarnings("PMD.CompareObjectsWithEquals") // Throwable forbids self-suppression by identity.
    private IOException withSuppressed(IOException last) {
        for (IOException each : earlier) {
            if (each != last) { last.addSuppressed(each); }
        }
        return last;
    }
}
