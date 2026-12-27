package com.ultikits.ultitools.aop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.ultikits.ultitools.annotations.ExceptionCatch;
import com.ultikits.ultitools.annotations.Transactional;
import com.ultikits.ultitools.exceptions.Refusal;
import com.ultikits.ultitools.interfaces.TransactionManager;
import com.ultikits.ultitools.text.Text;
import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** What the framework's own advice does with a {@link Refusal} that a service throws. */
class RefusalInterceptionTest {
    private static final Refusal NO = Refusal.of(Text.plain("no"));

    /** An advised service, as an author writes it. */
    public static class Homes {
        @ExceptionCatch
        public Object caughtByDefault() { throw NO; }

        @ExceptionCatch(silent = true, defaultValue = "true")
        public boolean silent() { throw NO; }

        @ExceptionCatch
        public Object joined() { return CompletableFuture.failedFuture(NO).join(); }

        @ExceptionCatch
        public Object broken() { throw new IllegalStateException("broken"); }

        @ExceptionCatch
        public Object wrappedByTheAuthor() { throw new IllegalStateException("broken", NO); }

        @ExceptionCatch(value = {IllegalStateException.class, Refusal.class}, silent = true, defaultValue = "false")
        public boolean named() { throw NO; }

        @ExceptionCatch(Refusal.class)
        public Object namedButJoined() { return CompletableFuture.failedFuture(NO).join(); }

        @ExceptionCatch({CompletionException.class, Refusal.class})
        public Object namedWithItsWrapper() { return CompletableFuture.failedFuture(NO).join(); }

        @Transactional
        public void rolledBack() { throw NO; }

        @Transactional(noRollbackFor = Refusal.class)
        public void kept() { throw NO; }
    }

    @Test
    void exceptionCatchLetsARefusalPass() {
        var homes = advised(new ExceptionInterceptor(), ExceptionCatch.class);

        assertThatThrownBy(homes::caughtByDefault).isSameAs(NO);
        assertThatThrownBy(homes::silent).isSameAs(NO);
        assertThatThrownBy(homes::joined).isInstanceOf(CompletionException.class).hasCause(NO);
    }

    @Test
    void exceptionCatchCatchesARefusalItNamesAndEveryOtherFailure() {
        var homes = advised(new ExceptionInterceptor(), ExceptionCatch.class);

        assertThat(homes.named()).isFalse();
        assertThatThrownBy(homes::namedButJoined).isInstanceOf(CompletionException.class).hasCause(NO);
        assertThat(homes.namedWithItsWrapper()).isNull();
        assertThat(homes.broken()).isNull();
        assertThat(homes.wrappedByTheAuthor()).isNull();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aTransactionRollsBackUnlessToldOtherwise(boolean rollback) {
        var transactions = mock(TransactionManager.class);
        var homes = advised(new TransactionInterceptor(transactions), Transactional.class);

        assertThatThrownBy(rollback ? homes::rolledBack : homes::kept).isSameAs(NO);

        verify(transactions, rollback ? org.mockito.Mockito.times(1) : never()).rollback();
        verify(transactions, rollback ? never() : org.mockito.Mockito.times(1)).commit();
    }

    /** A real proxy, as the container creates it for a service with the annotation. */
    private static Homes advised(MethodInterceptor advice, Class<? extends Annotation> annotation) {
        Set<Method> methods = Arrays.stream(Homes.class.getDeclaredMethods())
                .filter(method -> method.isAnnotationPresent(annotation)).collect(Collectors.toSet());
        try {
            return new ProxyFactory(List.of(advice)).createProxyClass(Homes.class, methods)
                    .getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }
}
