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
        return layers(failure).dropWhile(layer -> layer instanceof InvocationTargetException
                        || layer instanceof CompletionException || layer instanceof ExecutionException)
                .findFirst().filter(Refusal.class::isInstance).map(Refusal.class::cast).orElse(null);
    }

    /** A failure and its causes; limited, because exceptions can be each other's cause. */
    private static Stream<Throwable> layers(Throwable failure) {
        return Stream.iterate(failure, Objects::nonNull, Throwable::getCause).limit(32);
    }

    /**
     * Sends a refusal's sentence, and never throws because it cannot be sent, for example after a shutdown.
     * @return whether {@code failure} was a refusal and is dealt with
     */
    public static boolean reply(Supplier<Messages> messages, Audience asker, Throwable failure) {
        return reply(messages, asker, failure, null);
    }

    /** Keeps the original reply and optionally transforms only the logged failures.
     * @since 7.16.0 */
    @ApiStatus.Experimental
    public static boolean reply(Supplier<Messages> messages, Audience asker, Throwable failure,
                                @Nullable java.util.function.UnaryOperator<Throwable> diagnostic) {
        Refusal refusal = find(failure);
        if (refusal == null) return false;
        // A cleanup may have attached its own failure to the refusal or to a wrapper; it must not be lost.
        if (layers(failure).anyMatch(layer -> layer.getSuppressed().length > 0)) {
            LOGGER.log(Level.WARNING, "Another failure happened while a request was refused",
                    diagnostic == null ? failure : diagnostic.apply(failure));
        }
        try {
            messages.get().send(asker, refusal.getText());
        } catch (RuntimeException unavailable) {
            if (diagnostic != null) LOGGER.log(Level.WARNING, "Could not send a refusal", diagnostic.apply(unavailable));
            else LOGGER.warning("Could not send a refusal (" + refusal.getMessage() + "): " + unavailable);
        }
        return true;
    }
}
