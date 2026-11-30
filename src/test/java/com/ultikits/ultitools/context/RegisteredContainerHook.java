package com.ultikits.ultitools.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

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
        assertThatIllegalArgumentException().isThrownBy(() -> Runtime.getRuntime().addShutdownHook(hook));
        return hook;
    }
}
