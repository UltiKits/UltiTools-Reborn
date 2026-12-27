package com.ultikits.ultitools.text.internal;

import com.ultikits.ultitools.exceptions.Refusal;
import com.ultikits.ultitools.text.Messages;
import java.lang.reflect.InvocationTargetException;
import java.util.Objects;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Stream;
import net.kyori.adventure.audience.Audience;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** Recognizes a {@link Refusal} and answers whoever asked. */
@ApiStatus.Internal
public final class Refusals {
    private static final Logger LOGGER = Logger.getLogger(Refusals.class.getName());

    private Refusals() { /* Static helper only. */ }

    /** Finds a refusal inside the wrappers of reflection and futures, not inside an exception of the author's. */
    public static @Nullable Refusal find(Throwable failure) {
        Throwable current = failure;
        while (current instanceof InvocationTargetException || current instanceof CompletionException
                || current instanceof ExecutionException) {
            current = current.getCause();
        }
        return current instanceof Refusal refusal ? refusal : null;
    }

    /**
     * Sends a refusal's sentence, and never throws because it cannot be sent, for example after a shutdown.
     * @return whether {@code failure} was a refusal and is dealt with
     */
    public static boolean reply(Supplier<Messages> messages, Audience asker, Throwable failure) {
        Refusal refusal = find(failure);
        if (refusal == null) return false;
        // A cleanup may have attached its own failure to the refusal or to a wrapper; it must not be lost.
        if (Stream.iterate(failure, Objects::nonNull, Throwable::getCause)
                .anyMatch(layer -> layer.getSuppressed().length > 0)) {
            LOGGER.log(Level.WARNING, "Another failure happened while a request was refused", failure);
        }
        try {
            messages.get().send(asker, refusal.getText());
        } catch (RuntimeException unavailable) {
            LOGGER.warning("Could not send a refusal (" + refusal.getMessage() + "): " + unavailable);
        }
        return true;
    }
}
