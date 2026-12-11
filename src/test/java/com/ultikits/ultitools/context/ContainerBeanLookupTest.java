package com.ultikits.ultitools.context;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.ultikits.ultitools.context.SimpleContainerAmbiguityTest.Greeter;
import com.ultikits.ultitools.context.SimpleContainerAmbiguityTest.HighPriorityGreeter;

class ContainerBeanLookupTest {
    @Test
    @DisplayName("A single assignable candidate resolves without error")
    void singleCandidateResolves() {
        SimpleContainer container = new SimpleContainer();
        container.registerBean(HighPriorityGreeter.class);
        container.refresh();

        Greeter bean = new ContainerBeanLookup(container).getBean(Greeter.class);

        assertNotNull(bean);
        assertEquals("high", bean.greet());
    }

    @Test
    void exactTypeLookupUsesOverriddenNamedLookup() {
        var expected = new HighPriorityGreeter();
        var container = new SimpleContainer() {
            @Override
            public <T> T getBean(String name, Class<T> type) {
                assertEquals("highPriorityGreeter", name);
                return type.cast(expected);
            }
        };
        container.registerBean(HighPriorityGreeter.class);

        assertSame(expected, container.getBean(HighPriorityGreeter.class));
    }
}
