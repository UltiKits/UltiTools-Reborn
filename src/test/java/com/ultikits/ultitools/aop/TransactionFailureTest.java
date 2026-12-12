package com.ultikits.ultitools.aop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.ultikits.ultitools.annotations.Transactional;
import com.ultikits.ultitools.interfaces.TransactionManager;

class TransactionFailureTest {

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

            Class<?> loadService() throws java.io.IOException {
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
    }

    @Transactional(noRollbackFor = OptionalFailure.class)
    public void noRollback() {
    }
}
