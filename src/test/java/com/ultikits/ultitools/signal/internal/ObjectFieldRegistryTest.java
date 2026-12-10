package com.ultikits.ultitools.signal.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Object field registry")
class ObjectFieldRegistryTest {

    @Test
    void identityLookupDoesNotUseUserEquals() {
        EqualObject first = new EqualObject();
        EqualObject second = new EqualObject();
        ObjectFieldObserver firstObserver = new ObjectFieldObserver();
        ObjectFieldObserver secondObserver = new ObjectFieldObserver();
        try {
            ObjectFieldRegistry.register(first, firstObserver);
            ObjectFieldRegistry.register(second, secondObserver);

            assertThat(ObjectFieldRegistry.find(first)).isSameAs(firstObserver);
            assertThat(ObjectFieldRegistry.find(second)).isSameAs(secondObserver);
            assertThat(ObjectFieldRegistry.find(new EqualObject())).isNull();

            ObjectFieldRegistry.unregister(first);
            assertThat(ObjectFieldRegistry.find(first)).isNull();
            assertThat(ObjectFieldRegistry.find(second)).isSameAs(secondObserver);
        } finally {
            ObjectFieldRegistry.unregister(first);
            ObjectFieldRegistry.unregister(second);
        }
    }

    @Test
    void registeringTheSameProxyAgainReplacesTheObserver() {
        EqualObject proxy = new EqualObject();
        ObjectFieldObserver first = new ObjectFieldObserver();
        ObjectFieldObserver second = new ObjectFieldObserver();
        try {
            ObjectFieldRegistry.register(proxy, first);
            ObjectFieldRegistry.register(proxy, second);

            assertThat(ObjectFieldRegistry.find(proxy)).isSameAs(second);
        } finally {
            ObjectFieldRegistry.unregister(proxy);
        }
    }

    private static final class EqualObject {

        @Override
        public boolean equals(Object other) {
            return other instanceof EqualObject;
        }

        @Override
        public int hashCode() {
            return 1;
        }
    }
}
