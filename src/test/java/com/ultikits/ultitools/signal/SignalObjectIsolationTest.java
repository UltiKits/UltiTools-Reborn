package com.ultikits.ultitools.signal;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.ultikits.signal.fixtures.IsolatedCounter;

@DisplayName("Object-valued signal cross-class-loader observation")
class SignalObjectIsolationTest {

    @Test
    void observesAnObjectLoadedByAForeignClassLoader() throws Exception {
        URL classesRoot = IsolatedCounter.class.getProtectionDomain().getCodeSource().getLocation();
        try (URLClassLoader isolated = new URLClassLoader(
                new URL[]{classesRoot}, ClassLoader.getSystemClassLoader().getParent())) {
            Class<?> target = isolated.loadClass(IsolatedCounter.class.getName());
            Object original = target.getDeclaredConstructor().newInstance();

            Method mutable = Signal.class.getMethod("mutable", Object.class);
            @SuppressWarnings("unchecked")
            MutableSignal<Object> signal = (MutableSignal<Object>) mutable.invoke(null, original);
            List<Object> observed = new ArrayList<>();
            signal.subscribe(observed::add);

            Object proxy = signal.get();
            assertThat(proxy.getClass().getClassLoader()).isSameAs(isolated);
            assertThat(target.isInstance(proxy)).isTrue();

            target.getMethod("setValue", int.class).invoke(proxy, 7);

            assertThat(observed).hasSize(2);
            assertThat(target.getMethod("value").invoke(observed.get(1))).isEqualTo(7);
        }
    }
}
