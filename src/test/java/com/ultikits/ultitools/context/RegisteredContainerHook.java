package com.ultikits.ultitools.context;

import static org.assertj.core.api.Assertions.assertThat;

import com.ultikits.ultitools.utils.ReflectionUtil;

/** The field identifies the candidate thread; only the JVM answers whether it is registered. */
public final class RegisteredContainerHook {
    private RegisteredContainerHook() { }

    static Thread candidate(SimpleContainer container) {
        return (Thread) ReflectionUtil.getFieldValue(container, "shutdownHook");
    }

    public static Thread capture(SimpleContainer container) {
        Thread hook = candidate(container);
        assertThat(hook).as("container hook").isNotNull();
        try {
            Runtime.getRuntime().addShutdownHook(hook);
        } catch (IllegalArgumentException alreadyRegistered) {
            return hook;
        }
        Runtime.getRuntime().removeShutdownHook(hook);
        throw new AssertionError("The container's hook was not registered");
    }

    /** Test teardown, including cases where capture or the production close failed. */
    public static void closeAndRemove(SimpleContainer container, Thread captured) {
        Thread pending = null;
        try {
            pending = candidate(container);
        } finally {
            try {
                container.close();
            } finally {
                if (pending != null) { Runtime.getRuntime().removeShutdownHook(pending); }
                if (captured != null) { Runtime.getRuntime().removeShutdownHook(captured); }
            }
        }
    }
}
