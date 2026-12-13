package com.ultikits.ultitools.aop;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.ultikits.ultitools.annotations.Transactional;
import com.ultikits.ultitools.interfaces.TransactionManager;

class TransactionFailureTest {

    @Transactional
    public void save() {
        // The mock supplies the failure, so only the transaction annotation is needed.
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void rollbackFailurePreservesApplicationException(boolean sameFailure) throws Throwable {
        TransactionManager manager = mock(TransactionManager.class);
        MethodInvocation invocation = mock(MethodInvocation.class);
        when(invocation.getMethod()).thenReturn(getClass().getMethod("save"));
        RuntimeException application = new IllegalStateException("save failed");
        Throwable rollback = sameFailure ? application : new AssertionError("rollback failed");
        when(invocation.proceed()).thenThrow(application);
        doThrow(rollback).when(manager).rollback();

        Throwable thrown = assertThrows(Throwable.class, () -> new TransactionInterceptor(manager).invoke(invocation));

        assertSame(application, thrown);
        assertArrayEquals(sameFailure ? new Throwable[0] : new Throwable[]{rollback}, thrown.getSuppressed());
        verify(manager).rollback();
        verify(manager, never()).commit();
    }

    @ParameterizedTest
    @CsvSource({"rollback, false", "rollback, true", "noRollback, false", "noRollback, true"})
    void missingRuleFailsBeforeBegin(String method, boolean joined) throws Throwable {
        // Load the annotated service without its optional exception dependency.
        Class<?> service = new ClassLoader(getClass().getClassLoader()) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (name.equals(OptionalFailure.class.getName())) {
                    throw new ClassNotFoundException(name);
                }
                return super.loadClass(name, resolve);
            }

            Class<?> loadService() throws IOException {
                try (var input = RuleService.class.getResourceAsStream("RuleService.class")) {
                    byte[] bytes = input.readAllBytes();
                    return defineClass(null, bytes, 0, bytes.length);
                }
            }
        }.loadService();

        TransactionManager manager = mock(TransactionManager.class);
        when(manager.hasActiveTransaction()).thenReturn(joined);
        MethodInvocation invocation = mock(MethodInvocation.class);
        when(invocation.getMethod()).thenReturn(service.getMethod(method));
        when(invocation.proceed()).thenThrow(new IllegalStateException());

        TypeNotPresentException failure = assertThrows(TypeNotPresentException.class,
                () -> new TransactionInterceptor(manager).invoke(invocation));
        assertEquals(OptionalFailure.class.getName(), failure.typeName());
        verify(manager, never()).begin();
        verify(invocation, never()).proceed();
    }
}

class OptionalFailure extends RuntimeException {
}

class RuleService {
    @Transactional(rollbackFor = OptionalFailure.class)
    public void rollback() {
        // The interceptor must resolve rollbackFor before this method can run.
    }

    @Transactional(noRollbackFor = OptionalFailure.class)
    public void noRollback() {
        // The interceptor must resolve noRollbackFor before this method can run.
    }
}
