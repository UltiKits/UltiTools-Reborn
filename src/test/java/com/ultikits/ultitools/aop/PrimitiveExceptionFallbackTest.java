package com.ultikits.ultitools.aop;

import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.ultikits.ultitools.annotations.ExceptionCatch;
import com.ultikits.ultitools.context.SimpleContainer;

class PrimitiveExceptionFallbackTest {

    @Test
    void nullFallbacksFailWhenProxyUnboxesPrimitiveReturn() throws ReflectiveOperationException {
        SimpleContainer container = new SimpleContainer();
        ExceptionHandler nullHandler = (exception, target, method, args) -> null;
        container.registerSingleton("nullHandler", nullHandler);
        ProxyFactory factory = new ProxyFactory(List.of(new ExceptionInterceptor(List.of(nullHandler), container)));
        PrimitiveTarget target = factory.createProxyClass(PrimitiveTarget.class, Set.of(
                PrimitiveTarget.class.getMethod("fromNamedHandler"),
                PrimitiveTarget.class.getMethod("fromGlobalHandler"),
                PrimitiveTarget.class.getMethod("fromDefaultValue")))
                .getDeclaredConstructor().newInstance();

        assertThrows(NullPointerException.class, target::fromNamedHandler, "named handler's null");
        assertThrows(NullPointerException.class, target::fromGlobalHandler, "global handler's null");
        assertThrows(NullPointerException.class, target::fromDefaultValue, "defaultValue = null");
    }

    public static class PrimitiveTarget {
        @ExceptionCatch(handler = "nullHandler", defaultValue = "23", silent = true)
        public int fromNamedHandler() {
            throw new IllegalStateException("named handler");
        }

        @ExceptionCatch(value = IllegalArgumentException.class, defaultValue = "23", silent = true)
        public int fromGlobalHandler() {
            throw new IllegalStateException("global handler");
        }

        @ExceptionCatch(defaultValue = "null", silent = true)
        public int fromDefaultValue() {
            throw new IllegalStateException("default value");
        }
    }
}
