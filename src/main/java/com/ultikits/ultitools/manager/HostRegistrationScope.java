package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.api.ExternalPluginAdapter;
import com.ultikits.ultitools.compat.ScopedValue;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import org.jetbrains.annotations.ApiStatus;

/** The current loading host, shared by registries that accept author registrations. */
@ApiStatus.Internal
final class HostRegistrationScope {
    private static final ScopedValue<HostRegistrationScope> CURRENT = ScopedValue.newInstance();
    private final String name;
    private final Object token;
    private final RegistrationLedger ledger;
    private final Thread assemblyThread = Thread.currentThread();
    private Runnable releaseExternalCompleters;

    HostRegistrationScope(PluginHost host, RegistrationLedger ledger) {
        this.name = host.name();
        this.token = host.ownerToken();
        this.ledger = ledger;
    }

    Runnable releaseExternalCompleters() {
        return releaseExternalCompleters;
    }

    static boolean record(String step, BiFunction<String, Object, Runnable> registration,
            Consumer<Object> clearCompleters) {
        if (!CURRENT.isBound() || CURRENT.get().assemblyThread != Thread.currentThread()) {
            return false;
        }
        var scope = CURRENT.get();
        Runnable undo = registration.apply(scope.name, scope.token);
        if (clearCompleters == null) {
            scope.ledger.push(step, undo);
        } else {
            scope.ledger.pushForRollback(undo);
        }
        if (clearCompleters != null && scope.releaseExternalCompleters == null
                && scope.token instanceof ExternalPluginAdapter) {
            Object token = scope.token;
            scope.releaseExternalCompleters = () -> clearCompleters.accept(token);
        }
        return true;
    }

    <T, X extends Throwable> T call(ScopedValue.CallableOp<T, X> operation) throws X {
        return ScopedValue.where(CURRENT, this).call(operation);
    }
}
