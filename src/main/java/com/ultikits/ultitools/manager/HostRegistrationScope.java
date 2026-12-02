package com.ultikits.ultitools.manager;

import org.jetbrains.annotations.ApiStatus;

/** The current loading host, shared by registries that accept author registrations. */
@ApiStatus.Internal
public final class HostRegistrationScope {
    private static final ScopedValue<HostRegistrationScope> CURRENT = ScopedValue.newInstance();
    private final String name;
    private final Object token;
    private final RegistrationLedger ledger;

    private HostRegistrationScope(PluginHost host, RegistrationLedger ledger) {
        this.name = host.name();
        this.token = host.ownerToken();
        this.ledger = ledger;
    }

    public String name() { return name; }

    public Object token() { return token; }

    public void onRollback(Runnable reverseOperation) {
        ledger.push(reverseOperation);
    }

    public static HostRegistrationScope current() {
        return CURRENT.isBound() ? CURRENT.get() : null;
    }

    static <T, X extends Throwable> T call(PluginHost host, RegistrationLedger ledger,
            ScopedValue.CallableOp<T, X> operation) throws X {
        return ScopedValue.where(CURRENT, new HostRegistrationScope(host, ledger)).call(operation);
    }
}
