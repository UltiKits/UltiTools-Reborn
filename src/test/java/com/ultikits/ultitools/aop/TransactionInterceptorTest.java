package com.ultikits.ultitools.aop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sqlite.SQLiteDataSource;

import com.ultikits.ultitools.annotations.Isolation;
import com.ultikits.ultitools.annotations.Propagation;
import com.ultikits.ultitools.annotations.Transactional;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.UnexpectedRollbackException;
import com.ultikits.ultitools.interfaces.JdbcTransactionManager;
import com.ultikits.ultitools.interfaces.TransactionManager;
import com.ultikits.ultitools.manager.DataSourceTransactionManager;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

/**
 * Unit tests for TransactionInterceptor.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("TransactionInterceptor Tests")
@SuppressWarnings("PMD.UnusedLocalVariable") // Some test variables exist for context clarity
class TransactionInterceptorTest {

    @Mock
    private JdbcTransactionManager transactionManager;

    @Mock
    private MethodInvocation mockInvocation;

    private TransactionInterceptor interceptor;

    private static class UnprintableFailure extends RuntimeException {
        @Override
        public String getMessage() {
            return "shop: " + getCause().getMessage();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void unprintableFailureRollsBack(boolean joined, @TempDir Path directory) throws Throwable {
        SQLiteDataSource source = new SQLiteDataSource();
        source.setUrl("jdbc:sqlite:" + directory.resolve("rollback.db"));
        DataSourceTransactionManager manager = new DataSourceTransactionManager(source);
        TransactionInterceptor advice = new TransactionInterceptor(manager);
        try (Connection observer = source.getConnection(); Statement query = observer.createStatement()) {
            query.execute("CREATE TABLE writes (id INTEGER)");
            UnprintableFailure failure = new UnprintableFailure();
            Method required = PropagationService.class.getMethod("required");
            when(mockInvocation.getMethod()).thenReturn(required);
            when(mockInvocation.proceed()).thenAnswer(call -> {
                try (Statement write = manager.getConnection().createStatement()) {
                    write.executeUpdate("INSERT INTO writes VALUES (1)");
                }
                throw failure;
            });

            if (joined) {
                MethodInvocation outer = mock(MethodInvocation.class);
                when(outer.getMethod()).thenReturn(required);
                when(outer.proceed()).thenAnswer(call -> {
                    assertSame(failure, assertThrows(Throwable.class, () -> advice.invoke(mockInvocation)));
                    return null;
                });
                assertThrows(UnexpectedRollbackException.class, () -> advice.invoke(outer));
            } else {
                assertSame(failure, assertThrows(Throwable.class, () -> advice.invoke(mockInvocation)));
            }

            assertThat(manager.hasActiveTransaction()).isFalse();
            try (Connection next = manager.getConnection(); Statement write = next.createStatement()) {
                write.executeUpdate("INSERT INTO writes VALUES (2)");
            }
            try (ResultSet rows = query.executeQuery("SELECT id FROM writes")) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getInt(1)).isEqualTo(2);
                assertThat(rows.next()).isFalse();
            }
        }
    }

    @Test
    void unprintableFailureDuringSettingsStillRollsBack() throws Throwable {
        UnprintableFailure failure = new UnprintableFailure();
        when(mockInvocation.getMethod()).thenReturn(TransactionSettingsService.class.getMethod("withTimeout"));
        doThrow(failure).when(transactionManager).setTimeout(30);

        assertSame(failure, assertThrows(Throwable.class, () -> interceptor.invoke(mockInvocation)));
        verify(transactionManager).rollback();
        verify(mockInvocation, never()).proceed();
    }

    // Test classes with various @Transactional configurations
    public static class NonTransactionalService {
        public String action() {
            return "result";
        }
    }

    public static class BasicTransactionalService {
        @Transactional
        public String save() {
            return "saved";
        }

        public String nonTransactional() {
            return "non-tx";
        }
    }

    public static class PropagationService {
        @Transactional(propagation = Propagation.REQUIRED)
        public String required() {
            return "required";
        }

        @Transactional(propagation = Propagation.REQUIRES_NEW)
        public String requiresNew() {
            return "requires_new";
        }

        @Transactional(propagation = Propagation.SUPPORTS)
        public String supports() {
            return "supports";
        }

        @Transactional(propagation = Propagation.MANDATORY)
        public String mandatory() {
            return "mandatory";
        }

        @Transactional(propagation = Propagation.NOT_SUPPORTED)
        public String notSupported() {
            return "not_supported";
        }

        @Transactional(propagation = Propagation.NEVER)
        public String never() {
            return "never";
        }
    }

    public static class TransactionSettingsService {
        @Transactional(isolation = Isolation.SERIALIZABLE)
        public String withIsolation() {
            return "isolated";
        }

        @Transactional(readOnly = true)
        public String readOnly() {
            return "read";
        }

        @Transactional(timeout = 30)
        public String withTimeout() {
            return "timeout";
        }

        @Transactional(isolation = Isolation.REPEATABLE_READ, readOnly = true, timeout = 60)
        public String withAllSettings() {
            return "all_settings";
        }
    }

    /**
     * REQUIRES_NEW methods that also declare a transaction setting, for
     * {@link SettingsFailureCleanupTests}. Top level for the Java 8 / JUnit 5 {@code @Nested}
     * reason documented on {@link SelfInvocationBean}.
     */
    public static class SettingsFailureService {
        @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.SERIALIZABLE)
        public String requiresNewWithIsolation() {
            return "requires_new_isolated";
        }

        @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
        public String requiresNewReadOnly() {
            return "requires_new_read";
        }
    }

    public static class RollbackService {
        @Transactional
        public String defaultRollback() {
            return "default";
        }

        @Transactional(rollbackFor = {IllegalArgumentException.class})
        public String rollbackFor() {
            return "rollback_for";
        }

        @Transactional(noRollbackFor = {RuntimeException.class})
        public String noRollbackFor() {
            return "no_rollback";
        }

        @Transactional(rollbackFor = {Exception.class}, noRollbackFor = {IllegalStateException.class})
        public String mixedRollback() {
            return "mixed";
        }
    }

    @Transactional
    public static class ClassLevelTransactionalService {
        public String method1() {
            return "method1";
        }

        public String method2() {
            return "method2";
        }
    }

    /**
     * Fixture for {@link SelfInvocationAndExternalCallTests}. Un-annotated {@code outerCallsInner()}
     * self-invokes annotated {@code inner()}, mirroring {@link AopSelfInvocationFixture}'s shape:
     * the caller method is never overridden by the proxy, so its call to {@code this.inner()} is a
     * plain virtual dispatch that must still resolve to the proxy's override. Declared at the
     * top level (not inside the {@code @Nested} class) because JUnit 5 {@code @Nested} classes are
     * non-static inner classes, and a {@code static} member class cannot be declared inside one on
     * this project's Java 8 target.
     */
    public static class SelfInvocationBean {
        private final TransactionManager txManager;

        public SelfInvocationBean(TransactionManager txManager) {
            this.txManager = txManager;
        }

        public void outerCallsInner() {
            inner();
        }

        @Transactional
        @SuppressWarnings("PMD.AvoidThrowingRawExceptionTypes")
        public void inner() {
            write(1);
            throw new RuntimeException("boom - self-invocation");
        }

        @Transactional
        @SuppressWarnings("PMD.AvoidThrowingRawExceptionTypes")
        public void external() {
            write(2);
            throw new RuntimeException("boom - external call");
        }

        /** Negative control: not @Transactional, so its write must survive the throw. */
        @SuppressWarnings("PMD.AvoidThrowingRawExceptionTypes")
        public void plainWriteThenThrow() {
            write(3);
            throw new RuntimeException("boom - not transactional");
        }

        @SuppressWarnings("PMD.AvoidThrowingRawExceptionTypes")
        private void write(int id) {
            try (Statement st = ((JdbcTransactionManager) txManager).getConnection().createStatement()) {
                st.execute("INSERT INTO tx_test (id) VALUES (" + id + ")");
            } catch (SQLException e) {
                throw new RuntimeException(e);
            }
        }
    }

    /**
     * Marker exception standing in for {@code Transactional.java}'s own
     * {@code rollbackFor = {BusinessException.class}} javadoc example (D-06).
     */
    public static class BusinessException extends Exception {
        public BusinessException(String message) {
            super(message);
        }
    }

    /**
     * Fixture for {@link RollbackRuleCombinationTests} (D-06/D-07): additive {@code rollbackFor}
     * plus the shallowest-inheritance-depth tiebreak against {@code noRollbackFor}, each case
     * proven through both an external call and a self-invocation call (WIRE-13). Declared at the
     * top level for the same Java 8 / JUnit 5 {@code @Nested} reason documented on
     * {@link SelfInvocationBean}.
     */
    public static class RollbackRuleBean {
        private final TransactionManager txManager;

        public RollbackRuleBean(TransactionManager txManager) {
            this.txManager = txManager;
        }

        // --- D-06: an unmatched rollbackFor no longer commits; it falls through to the default. ---

        @Transactional(rollbackFor = BusinessException.class)
        @SuppressWarnings("PMD.AvoidThrowingNullPointerException")
        public void unmatchedRollbackForExternal() {
            write(101);
            throw new NullPointerException("boom - unmatched rollbackFor, external");
        }

        public void outerCallsUnmatchedRollbackFor() {
            unmatchedRollbackForSelf();
        }

        @Transactional(rollbackFor = BusinessException.class)
        @SuppressWarnings("PMD.AvoidThrowingNullPointerException")
        public void unmatchedRollbackForSelf() {
            write(102);
            throw new NullPointerException("boom - unmatched rollbackFor, self-invocation");
        }

        // --- D-07: a narrower rollbackFor rule wins over a broader noRollbackFor rule. ---

        @Transactional(noRollbackFor = Exception.class, rollbackFor = IllegalStateException.class)
        public void narrowerRollbackForWinsExternal() {
            write(103);
            throw new IllegalStateException("boom - narrower rollbackFor wins, external");
        }

        public void outerCallsNarrowerRollbackForWins() {
            narrowerRollbackForWinsSelf();
        }

        @Transactional(noRollbackFor = Exception.class, rollbackFor = IllegalStateException.class)
        public void narrowerRollbackForWinsSelf() {
            write(104);
            throw new IllegalStateException("boom - narrower rollbackFor wins, self-invocation");
        }

        // --- D-07 mirror: a narrower noRollbackFor rule wins over a broader rollbackFor rule. ---

        @Transactional(rollbackFor = Exception.class, noRollbackFor = IllegalStateException.class)
        public void narrowerNoRollbackForWinsExternal() {
            write(109);
            throw new IllegalStateException("boom - narrower noRollbackFor wins, external");
        }

        public void outerCallsNarrowerNoRollbackForWins() {
            narrowerNoRollbackForWinsSelf();
        }

        @Transactional(rollbackFor = Exception.class, noRollbackFor = IllegalStateException.class)
        public void narrowerNoRollbackForWinsSelf() {
            write(110);
            throw new IllegalStateException("boom - narrower noRollbackFor wins, self-invocation");
        }

        // --- Sole noRollbackFor rule (no rollbackFor configured) still commits, unaffected. ---

        @Transactional(noRollbackFor = IllegalStateException.class)
        public void soleNoRollbackForCommitsExternal() {
            write(105);
            throw new IllegalStateException("boom - sole noRollbackFor commits, external");
        }

        public void outerCallsSoleNoRollbackForCommits() {
            soleNoRollbackForCommitsSelf();
        }

        @Transactional(noRollbackFor = IllegalStateException.class)
        public void soleNoRollbackForCommitsSelf() {
            write(106);
            throw new IllegalStateException("boom - sole noRollbackFor commits, self-invocation");
        }

        // --- D-07: an exact-depth tie (same class in both arrays) favors rollback. ---

        @Transactional(rollbackFor = IllegalStateException.class, noRollbackFor = IllegalStateException.class)
        public void exactTieRollsBackExternal() {
            write(107);
            throw new IllegalStateException("boom - exact-depth tie rolls back, external");
        }

        public void outerCallsExactTieRollsBack() {
            exactTieRollsBackSelf();
        }

        @Transactional(rollbackFor = IllegalStateException.class, noRollbackFor = IllegalStateException.class)
        public void exactTieRollsBackSelf() {
            write(108);
            throw new IllegalStateException("boom - exact-depth tie rolls back, self-invocation");
        }

        private void write(int id) {
            try (Statement st = ((JdbcTransactionManager) txManager).getConnection().createStatement()) {
                st.execute("INSERT INTO tx_test (id) VALUES (" + id + ")");
            } catch (SQLException e) {
                throw new RuntimeException(e);
            }
        }
    }

    /**
     * Fixture for {@link PropagationSuspendResumeTests} (D-09): real suspend/resume around
     * {@code REQUIRES_NEW} and {@code NOT_SUPPORTED}, each proven through both an external call
     * and a self-invocation call. Declared at the top level for the same Java 8 / JUnit 5
     * {@code @Nested} reason documented on {@link SelfInvocationBean}. Exposes the raw
     * {@link DataSourceTransactionManager} (rather than the {@link TransactionManager} interface,
     * like the other fixtures in this file) because the tests need {@link
     * DataSourceTransactionManager#getConnection()} and {@link
     * DataSourceTransactionManager#getTransactionDepth()} directly.
     */
    public static class PropagationBean {
        private final DataSourceTransactionManager txManager;

        volatile Connection capturedOuterConnectionBeforeInner;
        volatile Connection capturedOuterConnectionAfterInner;

        public PropagationBean(DataSourceTransactionManager txManager) {
            this.txManager = txManager;
        }

        /**
         * Outer REQUIRED transaction that self-invokes a REQUIRES_NEW method whose body throws.
         * The inner failure must not strand the suspended outer frame, nor mark it rollback-only -
         * the outer keeps writing and commits normally afterwards.
         */
        @Transactional
        public void outerRequiredThenSelfInvokesRequiresNewThatFails() {
            capturedOuterConnectionBeforeInner = ((JdbcTransactionManager) txManager).getConnection();
            write(1);
            try {
                innerRequiresNewFailsSelf();
            } catch (RuntimeException ignored) {
                // The inner REQUIRES_NEW transaction's own failure and rollback must not
                // propagate into the outer transaction's state.
            }
            capturedOuterConnectionAfterInner = ((JdbcTransactionManager) txManager).getConnection();
            write(2);
        }

        @Transactional(propagation = Propagation.REQUIRES_NEW)
        @SuppressWarnings("PMD.AvoidThrowingRawExceptionTypes")
        public void innerRequiresNewFailsSelf() {
            write(99);
            throw new RuntimeException("boom - inner REQUIRES_NEW, self-invocation");
        }

        /**
         * Outer REQUIRED transaction that self-invokes a REQUIRES_NEW method that succeeds -
         * the self-invocation counterpart of {@link #requiresNewExternalSucceeds()}, pairing with
         * it so connection-identity preservation is proven both ways even on the non-throwing path.
         */
        @Transactional
        public void outerRequiredThenSelfInvokesRequiresNewThatSucceeds() {
            capturedOuterConnectionBeforeInner = ((JdbcTransactionManager) txManager).getConnection();
            write(5);
            innerRequiresNewSucceedsSelf();
            capturedOuterConnectionAfterInner = ((JdbcTransactionManager) txManager).getConnection();
            write(6);
        }

        @Transactional(propagation = Propagation.REQUIRES_NEW)
        public void innerRequiresNewSucceedsSelf() {
            write(98);
        }

        /** Externally-called REQUIRES_NEW method that writes and returns normally. */
        @Transactional(propagation = Propagation.REQUIRES_NEW)
        public void requiresNewExternalSucceeds() {
            write(100);
        }

        /** Externally-called REQUIRES_NEW method whose body throws. */
        @Transactional(propagation = Propagation.REQUIRES_NEW)
        @SuppressWarnings("PMD.AvoidThrowingRawExceptionTypes")
        public void requiresNewExternalFails() {
            write(101);
            throw new RuntimeException("boom - external REQUIRES_NEW");
        }

        /**
         * Outer REQUIRED transaction that self-invokes a NOT_SUPPORTED write, then itself throws
         * so the outer rolls back. The NOT_SUPPORTED write must survive the outer's rollback.
         */
        @Transactional
        @SuppressWarnings("PMD.AvoidThrowingRawExceptionTypes")
        public void outerRequiredThenSelfInvokesNotSupportedThenFails() {
            write(4);
            innerNotSupportedWriteSelf();
            throw new RuntimeException("boom - outer rolls back after NOT_SUPPORTED write, self-invocation");
        }

        @Transactional(propagation = Propagation.NOT_SUPPORTED)
        public void innerNotSupportedWriteSelf() {
            write(102);
        }

        /** Externally-called NOT_SUPPORTED write. */
        @Transactional(propagation = Propagation.NOT_SUPPORTED)
        public void notSupportedExternalWrite() {
            write(103);
        }

        private void write(int id) {
            try (Statement st = ((JdbcTransactionManager) txManager).getConnection().createStatement()) {
                st.execute("INSERT INTO tx_test (id) VALUES (" + id + ")");
            } catch (SQLException e) {
                throw new RuntimeException(e);
            }
        }
    }

    @BeforeEach
    void setUp() {
        interceptor = new TransactionInterceptor(transactionManager);
    }

    @Nested
    @DisplayName("Constructor Tests")
    class ConstructorTests {

        @Test
        @DisplayName("Should create interceptor with transaction manager")
        void shouldCreateInterceptorWithTransactionManager() {
            TransactionInterceptor ti = new TransactionInterceptor(transactionManager);
            assertNotNull(ti);
        }
    }

    @Nested
    @DisplayName("Non-Transactional Method Tests")
    class NonTransactionalMethodTests {

        @Test
        @DisplayName("Should proceed without transaction for non-annotated method")
        void shouldProceedWithoutTransactionForNonAnnotatedMethod() throws Throwable {
            Method method = NonTransactionalService.class.getMethod("action");
            Object target = new NonTransactionalService();

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenReturn("result");

            Object result = interceptor.invoke(mockInvocation);

            assertEquals("result", result);
            verify(transactionManager, never()).begin();
            verify(transactionManager, never()).commit();
        }
    }

    @Nested
    @DisplayName("REQUIRED Propagation Tests")
    class RequiredPropagationTests {

        @Test
        @DisplayName("Should start new transaction when none exists")
        void shouldStartNewTransactionWhenNoneExists() throws Throwable {
            Method method = PropagationService.class.getMethod("required");
            Object target = new PropagationService();

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenReturn("required");
            when(transactionManager.hasActiveTransaction()).thenReturn(false);

            Object result = interceptor.invoke(mockInvocation);

            assertEquals("required", result);
            verify(transactionManager).begin();
            verify(transactionManager).commit();
        }

        @Test
        @DisplayName("Should join an existing transaction in a participation scope: begin(), proceed(), commit() "
                + "(20.4-DECISIONS.md Question 9 A)")
        void shouldJoinExistingTransaction() throws Throwable {
            Method method = PropagationService.class.getMethod("required");

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenReturn("required");
            when(transactionManager.hasActiveTransaction()).thenReturn(true);

            Object result = interceptor.invoke(mockInvocation);

            assertEquals("required", result);
            InOrder order = inOrder(transactionManager, mockInvocation);
            order.verify(transactionManager).begin();
            order.verify(mockInvocation).proceed();
            order.verify(transactionManager).commit();
            verify(transactionManager, never()).rollback();
        }

        @Test
        @DisplayName("A joined method whose body fails marks the transaction: begin() then rollback(), never "
                + "commit(), and the body's exception is rethrown as the same instance (Question 9 A)")
        void shouldMarkTheJoinedTransactionWhenTheBodyFails() throws Throwable {
            Method method = PropagationService.class.getMethod("required");
            IllegalStateException failure = new IllegalStateException("joined body fails");

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenThrow(failure);
            when(transactionManager.hasActiveTransaction()).thenReturn(true);

            Throwable thrown = assertThrows(IllegalStateException.class, () -> interceptor.invoke(mockInvocation));

            assertSame(failure, thrown);
            InOrder order = inOrder(transactionManager);
            order.verify(transactionManager).begin();
            order.verify(transactionManager).rollback();
            verify(transactionManager, times(1)).begin();
            verify(transactionManager, times(1)).rollback();
            verify(transactionManager, never()).commit();
        }
    }

    @Nested
    @DisplayName("REQUIRES_NEW Propagation Tests")
    class RequiresNewPropagationTests {

        @Test
        @DisplayName("Should always create new transaction, suspending and resuming around it (D-09)")
        void shouldAlwaysCreateNewTransaction() throws Throwable {
            Method method = PropagationService.class.getMethod("requiresNew");
            Object target = new PropagationService();

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenReturn("requires_new");

            Object result = interceptor.invoke(mockInvocation);

            assertEquals("requires_new", result);
            verify(transactionManager).suspend();
            verify(transactionManager).begin();
            verify(transactionManager).commit();
            verify(transactionManager).resume(null);
        }

        @Test
        @DisplayName("Should suspend the existing transaction, create a genuinely new one, and resume "
                + "the suspended handle (D-09)")
        void shouldCreateNewTransactionEvenWhenOneExists() throws Throwable {
            Method method = PropagationService.class.getMethod("requiresNew");
            Object target = new PropagationService();
            Object suspendedHandle = new Object();

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenReturn("requires_new");
            when(transactionManager.hasActiveTransaction()).thenReturn(true);
            when(transactionManager.suspend()).thenReturn(suspendedHandle);

            interceptor.invoke(mockInvocation);

            verify(transactionManager).suspend();
            verify(transactionManager).begin();
            verify(transactionManager).commit();
            verify(transactionManager).resume(suspendedHandle);
        }

        @Test
        @DisplayName("D-09: an inner REQUIRES_NEW failure still resumes the suspended handle, via a "
                + "finally, so no frame is stranded")
        void shouldResumeSuspendedTransactionWhenInnerThrows() throws Throwable {
            Method method = PropagationService.class.getMethod("requiresNew");
            Object target = new PropagationService();
            Object suspendedHandle = new Object();

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenThrow(new RuntimeException("inner boom"));
            when(transactionManager.suspend()).thenReturn(suspendedHandle);

            assertThrows(RuntimeException.class, () -> interceptor.invoke(mockInvocation));

            verify(transactionManager).rollback();
            verify(transactionManager).resume(suspendedHandle);
        }
    }

    @Nested
    @DisplayName("SUPPORTS Propagation Tests")
    class SupportsPropagationTests {

        @Test
        @DisplayName("Should proceed without creating transaction")
        void shouldProceedWithoutCreatingTransaction() throws Throwable {
            Method method = PropagationService.class.getMethod("supports");
            Object target = new PropagationService();

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenReturn("supports");
            when(transactionManager.hasActiveTransaction()).thenReturn(false);

            Object result = interceptor.invoke(mockInvocation);

            assertEquals("supports", result);
            verify(transactionManager, never()).begin();
        }

        @Test
        @DisplayName("Should join an existing transaction in a participation scope: begin(), proceed(), commit() "
                + "(Question 9 A)")
        void shouldJoinExistingTransactionIfPresent() throws Throwable {
            Method method = PropagationService.class.getMethod("supports");

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenReturn("supports");
            when(transactionManager.hasActiveTransaction()).thenReturn(true);

            Object result = interceptor.invoke(mockInvocation);

            assertEquals("supports", result);
            InOrder order = inOrder(transactionManager, mockInvocation);
            order.verify(transactionManager).begin();
            order.verify(mockInvocation).proceed();
            order.verify(transactionManager).commit();
            verify(transactionManager, never()).rollback();
        }
    }

    @Nested
    @DisplayName("MANDATORY Propagation Tests")
    class MandatoryPropagationTests {

        @Test
        @DisplayName("Should throw when no transaction exists")
        void shouldThrowWhenNoTransactionExists() throws Throwable {
            Method method = PropagationService.class.getMethod("mandatory");
            Object target = new PropagationService();

            when(mockInvocation.getMethod()).thenReturn(method);
            when(transactionManager.hasActiveTransaction()).thenReturn(false);

            IllegalStateException ex = assertThrows(IllegalStateException.class,
                    () -> interceptor.invoke(mockInvocation));
            assertTrue(ex.getMessage().contains("MANDATORY"));
        }

        @Test
        @DisplayName("Should proceed when transaction exists, in a participation scope: begin(), proceed(), "
                + "commit() (Question 9 A)")
        void shouldProceedWhenTransactionExists() throws Throwable {
            Method method = PropagationService.class.getMethod("mandatory");

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenReturn("mandatory");
            when(transactionManager.hasActiveTransaction()).thenReturn(true);

            Object result = interceptor.invoke(mockInvocation);

            assertEquals("mandatory", result);
            InOrder order = inOrder(transactionManager, mockInvocation);
            order.verify(transactionManager).begin();
            order.verify(mockInvocation).proceed();
            order.verify(transactionManager).commit();
            verify(transactionManager, never()).rollback();
        }
    }

    /**
     * Spring's regular participation (20.4-DECISIONS.md Question 9 A): REQUIRED, SUPPORTS and
     * MANDATORY inside an active transaction run in a begin/commit-or-rollback scope; the joined
     * method's own rules decide between rollback() (the mark) and commit().
     */
    @Nested
    @DisplayName("Participation in an existing transaction (20.4-13)")
    class ParticipationTests {

        @Test
        @DisplayName("A joined SUPPORTS failure calls rollback() once and never commit()")
        void joinedSupportsFailureMarksTheTransaction() throws Throwable {
            Method method = PropagationService.class.getMethod("supports");
            IllegalStateException failure = new IllegalStateException("joined SUPPORTS body fails");

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenThrow(failure);
            when(transactionManager.hasActiveTransaction()).thenReturn(true);

            Throwable thrown = assertThrows(IllegalStateException.class, () -> interceptor.invoke(mockInvocation));

            assertSame(failure, thrown);
            verify(transactionManager, times(1)).rollback();
            verify(transactionManager, never()).commit();
        }

        @Test
        @DisplayName("A joined MANDATORY failure calls rollback() once and never commit()")
        void joinedMandatoryFailureMarksTheTransaction() throws Throwable {
            Method method = PropagationService.class.getMethod("mandatory");
            IllegalStateException failure = new IllegalStateException("joined MANDATORY body fails");

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenThrow(failure);
            when(transactionManager.hasActiveTransaction()).thenReturn(true);

            Throwable thrown = assertThrows(IllegalStateException.class, () -> interceptor.invoke(mockInvocation));

            assertSame(failure, thrown);
            verify(transactionManager, times(1)).rollback();
            verify(transactionManager, never()).commit();
        }

        @Test
        @DisplayName("A joined failure its rules do not accept (noRollbackFor) calls commit() once, never rollback(), "
                + "and rethrows the same instance")
        void joinedFailureItsRulesDoNotAcceptLeavesTheTransactionCommittable() throws Throwable {
            Method method = RollbackService.class.getMethod("noRollbackFor");
            IllegalStateException failure = new IllegalStateException("joined body fails with a noRollbackFor type");

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenThrow(failure);
            when(transactionManager.hasActiveTransaction()).thenReturn(true);

            Throwable thrown = assertThrows(IllegalStateException.class, () -> interceptor.invoke(mockInvocation));

            assertSame(failure, thrown);
            verify(transactionManager, times(1)).commit();
            verify(transactionManager, never()).rollback();
        }

        @Test
        @DisplayName("A participating rollback() that throws leaves the body's exception rethrown, with the rollback "
                + "failure as suppressed")
        void participatingRollbackFailureIsSuppressedOnTheBodyException() throws Throwable {
            Method method = PropagationService.class.getMethod("required");
            IllegalStateException failure = new IllegalStateException("joined body fails");
            IllegalStateException rollbackFailure = new IllegalStateException("rollback fails");

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenThrow(failure);
            when(transactionManager.hasActiveTransaction()).thenReturn(true);
            doThrow(rollbackFailure).when(transactionManager).rollback();

            Throwable thrown = assertThrows(IllegalStateException.class, () -> interceptor.invoke(mockInvocation));

            assertSame(failure, thrown);
            assertThat(thrown.getSuppressed()).containsExactly(rollbackFailure);
        }

        @Test
        @DisplayName("A joined method's isolation, read-only and timeout settings are not applied")
        void joinedMethodSettingsAreNotApplied() throws Throwable {
            Method method = TransactionSettingsService.class.getMethod("withAllSettings");

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenReturn("all_settings");
            when(transactionManager.hasActiveTransaction()).thenReturn(true);

            Object result = interceptor.invoke(mockInvocation);

            assertEquals("all_settings", result);
            verify(transactionManager, never()).setIsolationLevel(anyInt());
            verify(transactionManager, never()).setReadOnly(anyBoolean());
            verify(transactionManager, never()).setTimeout(anyInt());
        }
    }

    /**
     * The outermost commit runs after the body's failure handler, as in Spring's
     * {@code TransactionAspectSupport.invokeWithinTransaction}: a failing commit is never followed by
     * a second completion call, and an application exception it overrides stays attached as
     * suppressed (20.4-13).
     */
    @Nested
    @DisplayName("A new transaction completes once (20.4-13)")
    class SingleCompletionTests {

        @Test
        @DisplayName("A commit() that throws UnexpectedRollbackException reaches the caller; commit() ran once and "
                + "rollback() never")
        void failingCommitIsNotFollowedByARollback() throws Throwable {
            Method method = PropagationService.class.getMethod("required");
            UnexpectedRollbackException commitFailure = UnexpectedRollbackException.markedBy("a test scope");

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenReturn("required");
            when(transactionManager.hasActiveTransaction()).thenReturn(false);
            doThrow(commitFailure).when(transactionManager).commit();

            Throwable thrown = assertThrows(UnexpectedRollbackException.class,
                    () -> interceptor.invoke(mockInvocation));

            assertSame(commitFailure, thrown);
            verify(transactionManager, times(1)).commit();
            verify(transactionManager, never()).rollback();
        }

        @Test
        @DisplayName("A commit-despite-exception whose commit() throws reaches the caller as the commit failure, "
                + "carrying the body's exception as suppressed; rollback() never runs")
        void commitDespiteExceptionFailureKeepsTheBodyExceptionAsSuppressed() throws Throwable {
            Method method = RollbackService.class.getMethod("noRollbackFor");
            IllegalStateException bodyFailure = new IllegalStateException("body fails with a noRollbackFor type");
            UnexpectedRollbackException commitFailure = UnexpectedRollbackException.markedBy("a test scope");

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenThrow(bodyFailure);
            when(transactionManager.hasActiveTransaction()).thenReturn(false);
            doThrow(commitFailure).when(transactionManager).commit();

            Throwable thrown = assertThrows(UnexpectedRollbackException.class,
                    () -> interceptor.invoke(mockInvocation));

            assertSame(commitFailure, thrown);
            assertThat(thrown.getSuppressed()).containsExactly(bodyFailure);
            verify(transactionManager, never()).rollback();
        }
    }

    @Nested
    @DisplayName("NOT_SUPPORTED Propagation Tests")
    class NotSupportedPropagationTests {

        @Test
        @DisplayName("Should proceed without transaction, suspending and resuming around it (D-09)")
        void shouldProceedWithoutTransaction() throws Throwable {
            Method method = PropagationService.class.getMethod("notSupported");
            Object target = new PropagationService();

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenReturn("not_supported");

            Object result = interceptor.invoke(mockInvocation);

            assertEquals("not_supported", result);
            verify(transactionManager, never()).begin();
            verify(transactionManager).suspend();
            verify(transactionManager).resume(null);
        }

        @Test
        @DisplayName("Should suspend an existing transaction and resume the suspended handle "
                + "afterwards (D-09)")
        void shouldSuspendAndResumeExistingTransaction() throws Throwable {
            Method method = PropagationService.class.getMethod("notSupported");
            Object target = new PropagationService();
            Object suspendedHandle = new Object();

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenReturn("not_supported");
            when(transactionManager.hasActiveTransaction()).thenReturn(true);
            when(transactionManager.suspend()).thenReturn(suspendedHandle);

            interceptor.invoke(mockInvocation);

            verify(transactionManager, never()).begin();
            verify(transactionManager).suspend();
            verify(transactionManager).resume(suspendedHandle);
        }
    }

    @Nested
    @DisplayName("NEVER Propagation Tests")
    class NeverPropagationTests {

        @Test
        @DisplayName("Should throw when transaction exists")
        void shouldThrowWhenTransactionExists() throws Throwable {
            Method method = PropagationService.class.getMethod("never");
            Object target = new PropagationService();

            when(mockInvocation.getMethod()).thenReturn(method);
            when(transactionManager.hasActiveTransaction()).thenReturn(true);

            IllegalStateException ex = assertThrows(IllegalStateException.class,
                    () -> interceptor.invoke(mockInvocation));
            assertTrue(ex.getMessage().contains("NEVER"));
        }

        @Test
        @DisplayName("Should proceed when no transaction exists")
        void shouldProceedWhenNoTransactionExists() throws Throwable {
            Method method = PropagationService.class.getMethod("never");
            Object target = new PropagationService();

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenReturn("never");
            when(transactionManager.hasActiveTransaction()).thenReturn(false);

            Object result = interceptor.invoke(mockInvocation);

            assertEquals("never", result);
        }
    }

    @Nested
    @DisplayName("Propagation enum tests (D-09)")
    class PropagationEnumTests {

        @Test
        @DisplayName("Propagation has exactly six constants, matching Jakarta Transactions 2.0's "
                + "TxType - NESTED is removed")
        void hasExactlySixConstants() {
            assertThat(Propagation.values()).hasSize(6);
            assertThat(Propagation.values()).containsExactlyInAnyOrder(
                    Propagation.REQUIRED, Propagation.REQUIRES_NEW, Propagation.SUPPORTS,
                    Propagation.NOT_SUPPORTED, Propagation.MANDATORY, Propagation.NEVER);
        }
    }

    @Nested
    @DisplayName("Transaction Settings Tests")
    class TransactionSettingsTests {

        @Test
        @DisplayName("Should set isolation level")
        void shouldSetIsolationLevel() throws Throwable {
            Method method = TransactionSettingsService.class.getMethod("withIsolation");
            Object target = new TransactionSettingsService();

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenReturn("isolated");
            when(transactionManager.hasActiveTransaction()).thenReturn(false);

            interceptor.invoke(mockInvocation);

            verify(transactionManager).setIsolationLevel(Isolation.SERIALIZABLE.getLevel());
        }

        @Test
        @DisplayName("Should set read only")
        void shouldSetReadOnly() throws Throwable {
            Method method = TransactionSettingsService.class.getMethod("readOnly");
            Object target = new TransactionSettingsService();

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenReturn("read");
            when(transactionManager.hasActiveTransaction()).thenReturn(false);

            interceptor.invoke(mockInvocation);

            verify(transactionManager).setReadOnly(true);
        }

        @Test
        @DisplayName("Should set timeout")
        void shouldSetTimeout() throws Throwable {
            Method method = TransactionSettingsService.class.getMethod("withTimeout");
            Object target = new TransactionSettingsService();

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenReturn("timeout");
            when(transactionManager.hasActiveTransaction()).thenReturn(false);

            interceptor.invoke(mockInvocation);

            verify(transactionManager).setTimeout(30);
        }

        @Test
        @DisplayName("Should apply all settings")
        void shouldApplyAllSettings() throws Throwable {
            Method method = TransactionSettingsService.class.getMethod("withAllSettings");
            Object target = new TransactionSettingsService();

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenReturn("all_settings");
            when(transactionManager.hasActiveTransaction()).thenReturn(false);

            interceptor.invoke(mockInvocation);

            verify(transactionManager).setIsolationLevel(Isolation.REPEATABLE_READ.getLevel());
            verify(transactionManager).setReadOnly(true);
            verify(transactionManager).setTimeout(60);
        }

        @Test
        @DisplayName("Should not set default isolation level")
        void shouldNotSetDefaultIsolationLevel() throws Throwable {
            Method method = BasicTransactionalService.class.getMethod("save");
            Object target = new BasicTransactionalService();

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenReturn("saved");
            when(transactionManager.hasActiveTransaction()).thenReturn(false);

            interceptor.invoke(mockInvocation);

            verify(transactionManager, never()).setIsolationLevel(anyInt());
        }
    }

    @Nested
    @DisplayName("Rollback Tests")
    class RollbackTests {

        @Test
        @DisplayName("Should rollback on RuntimeException by default")
        void shouldRollbackOnRuntimeExceptionByDefault() throws Throwable {
            Method method = RollbackService.class.getMethod("defaultRollback");
            Object target = new RollbackService();

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenThrow(new RuntimeException("Error"));
            when(transactionManager.hasActiveTransaction()).thenReturn(false);

            assertThrows(RuntimeException.class, () -> interceptor.invoke(mockInvocation));

            verify(transactionManager).rollback();
            verify(transactionManager, never()).commit();
        }

        @Test
        @DisplayName("Should rollback on Error by default")
        void shouldRollbackOnErrorByDefault() throws Throwable {
            Method method = RollbackService.class.getMethod("defaultRollback");
            Object target = new RollbackService();

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenThrow(new Error("Error"));
            when(transactionManager.hasActiveTransaction()).thenReturn(false);

            assertThrows(Error.class, () -> interceptor.invoke(mockInvocation));

            verify(transactionManager).rollback();
        }

        @Test
        @DisplayName("Should commit for checked exception by default")
        void shouldCommitForCheckedExceptionByDefault() throws Throwable {
            Method method = RollbackService.class.getMethod("defaultRollback");
            Object target = new RollbackService();

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenThrow(new Exception("Checked"));
            when(transactionManager.hasActiveTransaction()).thenReturn(false);

            assertThrows(Exception.class, () -> interceptor.invoke(mockInvocation));

            verify(transactionManager).commit();
            verify(transactionManager, never()).rollback();
        }

        @Test
        @DisplayName("Should rollback for rollbackFor exception")
        void shouldRollbackForRollbackForException() throws Throwable {
            Method method = RollbackService.class.getMethod("rollbackFor");
            Object target = new RollbackService();

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenThrow(new IllegalArgumentException("Error"));
            when(transactionManager.hasActiveTransaction()).thenReturn(false);

            assertThrows(IllegalArgumentException.class, () -> interceptor.invoke(mockInvocation));

            verify(transactionManager).rollback();
        }

        @Test
        @DisplayName("D-06: an unmatched rollbackFor now falls through to the RuntimeException/Error "
                + "default and rolls back, instead of committing")
        void shouldRollbackForNonMatchingRollbackForExceptionViaDefaultFallthrough() throws Throwable {
            Method method = RollbackService.class.getMethod("rollbackFor");
            Object target = new RollbackService();

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenThrow(new NullPointerException("Error"));
            when(transactionManager.hasActiveTransaction()).thenReturn(false);

            assertThrows(NullPointerException.class, () -> interceptor.invoke(mockInvocation));

            verify(transactionManager).rollback();
            verify(transactionManager, never()).commit();
        }

        @Test
        @DisplayName("Should commit for noRollbackFor exception")
        void shouldCommitForNoRollbackForException() throws Throwable {
            Method method = RollbackService.class.getMethod("noRollbackFor");
            Object target = new RollbackService();

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenThrow(new RuntimeException("Error"));
            when(transactionManager.hasActiveTransaction()).thenReturn(false);

            assertThrows(RuntimeException.class, () -> interceptor.invoke(mockInvocation));

            verify(transactionManager).commit();
            verify(transactionManager, never()).rollback();
        }

        @Test
        @DisplayName("Should respect noRollbackFor over rollbackFor")
        void shouldRespectNoRollbackForOverRollbackFor() throws Throwable {
            Method method = RollbackService.class.getMethod("mixedRollback");
            Object target = new RollbackService();

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenThrow(new IllegalStateException("Error"));
            when(transactionManager.hasActiveTransaction()).thenReturn(false);

            assertThrows(IllegalStateException.class, () -> interceptor.invoke(mockInvocation));

            verify(transactionManager).commit();
        }

        @Test
        @DisplayName("Should rollback for rollbackFor when not in noRollbackFor")
        void shouldRollbackForRollbackForWhenNotInNoRollbackFor() throws Throwable {
            Method method = RollbackService.class.getMethod("mixedRollback");
            Object target = new RollbackService();

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenThrow(new IllegalArgumentException("Error"));
            when(transactionManager.hasActiveTransaction()).thenReturn(false);

            assertThrows(IllegalArgumentException.class, () -> interceptor.invoke(mockInvocation));

            verify(transactionManager).rollback();
        }
    }

    @Nested
    @DisplayName("Class-Level Annotation Tests")
    class ClassLevelAnnotationTests {

        @Test
        @DisplayName("Should use class-level annotation")
        void shouldUseClassLevelAnnotation() throws Throwable {
            Method method = ClassLevelTransactionalService.class.getMethod("method1");
            Object target = new ClassLevelTransactionalService();

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenReturn("method1");
            when(transactionManager.hasActiveTransaction()).thenReturn(false);

            Object result = interceptor.invoke(mockInvocation);

            assertEquals("method1", result);
            verify(transactionManager).begin();
            verify(transactionManager).commit();
        }

        @Test
        @DisplayName("Should apply class-level annotation to all methods")
        void shouldApplyClassLevelAnnotationToAllMethods() throws Throwable {
            Method method1 = ClassLevelTransactionalService.class.getMethod("method1");
            Method method2 = ClassLevelTransactionalService.class.getMethod("method2");
            Object target = new ClassLevelTransactionalService();

            when(mockInvocation.getMethod()).thenReturn(method1, method2);
            when(mockInvocation.proceed()).thenReturn("method1", "method2");
            when(transactionManager.hasActiveTransaction()).thenReturn(false);

            interceptor.invoke(mockInvocation);
            interceptor.invoke(mockInvocation);

            verify(transactionManager, times(2)).begin();
            verify(transactionManager, times(2)).commit();
        }
    }

    @Nested
    @DisplayName("Commit/Rollback Behavior Tests")
    class CommitRollbackBehaviorTests {

        @Test
        @DisplayName("Should commit on success")
        void shouldCommitOnSuccess() throws Throwable {
            Method method = BasicTransactionalService.class.getMethod("save");
            Object target = new BasicTransactionalService();

            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenReturn("saved");
            when(transactionManager.hasActiveTransaction()).thenReturn(false);

            Object result = interceptor.invoke(mockInvocation);

            assertEquals("saved", result);
            verify(transactionManager).begin();
            verify(transactionManager).commit();
            verify(transactionManager, never()).rollback();
        }

        @Test
        @DisplayName("Should rethrow exception after rollback")
        void shouldRethrowExceptionAfterRollback() throws Throwable {
            Method method = BasicTransactionalService.class.getMethod("save");
            Object target = new BasicTransactionalService();

            RuntimeException original = new RuntimeException("Original error");
            when(mockInvocation.getMethod()).thenReturn(method);
            when(mockInvocation.proceed()).thenThrow(original);
            when(transactionManager.hasActiveTransaction()).thenReturn(false);

            RuntimeException thrown = assertThrows(RuntimeException.class,
                    () -> interceptor.invoke(mockInvocation));

            assertSame(original, thrown);
            verify(transactionManager).rollback();
        }
    }

    /**
     * WIRE-15: the same rollback must be observed whether a {@code @Transactional} method is
     * reached by an external caller or by self-invocation from another method on the same bean.
     * Self-invocation <b>is</b> intercepted in this codebase - the ByteBuddy subclass proxy is
     * the bean, not a delegate wrapper - re-verified in Phase 1 against the four pre-existing
     * {@code shouldInterceptSelfInvocation} tests ({@link AopActivationTest},
     * {@link ProxyFactoryTest}, {@link AopProxyResolverTest}, {@code SimpleContainerAopTest}).
     * <p>
     * Unlike the rest of this file, these cases build a real {@link AopProxyResolver}-generated
     * proxy over a real {@link DataSourceTransactionManager} bound to an in-memory H2
     * {@link DataSource} - a mocked {@link TransactionManager} cannot distinguish self-invocation
     * from an external call (the interceptor's own {@code invoke()} body is identical either way;
     * only the proxy's dispatch differs), so only a real proxy + real JDBC connection can pin this.
     */
    @Nested
    @DisplayName("外部调用与自调用的回滚一致性（WIRE-15）")
    class SelfInvocationAndExternalCallTests {

        private DataSource h2DataSource;
        private DataSourceTransactionManager realManager;
        private AopProxyResolver resolver;

        @BeforeEach
        void setUp() throws Exception {
            HikariConfig config = new HikariConfig();
            config.setJdbcUrl("jdbc:h2:mem:txinterceptorselfinvoke" + System.nanoTime()
                    + ";DB_CLOSE_DELAY=-1;MODE=MySQL");
            config.setUsername("sa");
            // Deliberately no setPassword(): see TransactionalRollbackEndToEndTest's identical
            // comment - the in-memory DB has no credential to hardcode.
            h2DataSource = new HikariDataSource(config);
            try (Connection conn = h2DataSource.getConnection();
                    Statement st = conn.createStatement()) {
                st.execute("CREATE TABLE tx_test (id INT PRIMARY KEY)");
            }

            realManager = new DataSourceTransactionManager(h2DataSource);
            TransactionInterceptor realInterceptor = new TransactionInterceptor(realManager);
            resolver = new AopProxyResolver();
            resolver.addAdvisor(AopAdvisor.forAnnotation(Transactional.class, realInterceptor, 100));
        }

        @AfterEach
        void tearDown() {
            if (h2DataSource instanceof HikariDataSource) {
                ((HikariDataSource) h2DataSource).close();
            }
        }

        private int countRows() throws SQLException {
            try (Connection conn = h2DataSource.getConnection();
                    Statement st = conn.createStatement();
                    ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM tx_test")) {
                rs.next();
                return rs.getInt(1);
            }
        }

        private SelfInvocationBean newProxiedBean() throws ReflectiveOperationException {
            Class<?> proxyClass = resolver.resolve(SelfInvocationBean.class);
            return (SelfInvocationBean) proxyClass
                    .getDeclaredConstructor(TransactionManager.class)
                    .newInstance(realManager);
        }

        @Test
        @DisplayName("Should intercept self-invocation and roll back the same as an external call")
        void shouldInterceptSelfInvocation() throws Exception {
            SelfInvocationBean bean = newProxiedBean();

            assertThrows(RuntimeException.class, bean::outerCallsInner);

            assertThat(countRows()).isZero();
        }

        @Test
        @DisplayName("Should roll back identically when @Transactional is reached by an external call")
        void shouldRollBackOnExternalCall() throws Exception {
            SelfInvocationBean bean = newProxiedBean();

            assertThrows(RuntimeException.class, bean::external);

            assertThat(countRows()).isZero();
        }

        @Test
        @DisplayName("Negative control: a non-@Transactional write survives the throw, proving the "
                + "rollback above came from the interceptor, not an ambient rollback")
        void shouldCommitNonTransactionalWriteDespiteThrow() throws Exception {
            SelfInvocationBean bean = newProxiedBean();

            assertThrows(RuntimeException.class, bean::plainWriteThenThrow);

            assertThat(countRows()).isEqualTo(1);
        }
    }

    /**
     * D-06/D-07: additive {@code rollbackFor} plus the shallowest-inheritance-depth tiebreak
     * against {@code noRollbackFor}, each case proven through both an external call and a
     * self-invocation call (WIRE-13). Same real-proxy-plus-real-JDBC rationale as
     * {@link SelfInvocationAndExternalCallTests} - a mocked {@link TransactionManager} cannot
     * distinguish self-invocation from an external call.
     */
    @Nested
    @DisplayName("D-06/D-07: additive rollbackFor with shallowest-depth tiebreak（WIRE-13）")
    class RollbackRuleCombinationTests {

        private DataSource h2DataSource;
        private DataSourceTransactionManager realManager;
        private AopProxyResolver resolver;

        @BeforeEach
        void setUp() throws Exception {
            HikariConfig config = new HikariConfig();
            config.setJdbcUrl("jdbc:h2:mem:txinterceptorrollbackrule" + System.nanoTime()
                    + ";DB_CLOSE_DELAY=-1;MODE=MySQL");
            config.setUsername("sa");
            // Deliberately no setPassword(): see TransactionalRollbackEndToEndTest's identical
            // comment - the in-memory DB has no credential to hardcode.
            h2DataSource = new HikariDataSource(config);
            try (Connection conn = h2DataSource.getConnection();
                    Statement st = conn.createStatement()) {
                st.execute("CREATE TABLE tx_test (id INT PRIMARY KEY)");
            }

            realManager = new DataSourceTransactionManager(h2DataSource);
            TransactionInterceptor realInterceptor = new TransactionInterceptor(realManager);
            resolver = new AopProxyResolver();
            resolver.addAdvisor(AopAdvisor.forAnnotation(Transactional.class, realInterceptor, 100));
        }

        @AfterEach
        void tearDown() {
            if (h2DataSource instanceof HikariDataSource) {
                ((HikariDataSource) h2DataSource).close();
            }
        }

        private int countRows() throws SQLException {
            try (Connection conn = h2DataSource.getConnection();
                    Statement st = conn.createStatement();
                    ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM tx_test")) {
                rs.next();
                return rs.getInt(1);
            }
        }

        private RollbackRuleBean newProxiedBean() throws ReflectiveOperationException {
            Class<?> proxyClass = resolver.resolve(RollbackRuleBean.class);
            return (RollbackRuleBean) proxyClass
                    .getDeclaredConstructor(TransactionManager.class)
                    .newInstance(realManager);
        }

        @Test
        @DisplayName("D-06: unmatched rollbackFor rolls back on the RuntimeException default (external)")
        void unmatchedRollbackForRollsBackExternal() throws Exception {
            RollbackRuleBean bean = newProxiedBean();

            assertThrows(NullPointerException.class, bean::unmatchedRollbackForExternal);

            assertThat(countRows()).isZero();
        }

        @Test
        @DisplayName("D-06: unmatched rollbackFor rolls back on the RuntimeException default (self-invocation)")
        void unmatchedRollbackForRollsBackSelfInvocation() throws Exception {
            RollbackRuleBean bean = newProxiedBean();

            assertThrows(NullPointerException.class, bean::outerCallsUnmatchedRollbackFor);

            assertThat(countRows()).isZero();
        }

        @Test
        @DisplayName("D-07: a narrower rollbackFor wins over a broader noRollbackFor (external)")
        void narrowerRollbackForWinsExternal() throws Exception {
            RollbackRuleBean bean = newProxiedBean();

            assertThrows(IllegalStateException.class, bean::narrowerRollbackForWinsExternal);

            assertThat(countRows()).isZero();
        }

        @Test
        @DisplayName("D-07: a narrower rollbackFor wins over a broader noRollbackFor (self-invocation)")
        void narrowerRollbackForWinsSelfInvocation() throws Exception {
            RollbackRuleBean bean = newProxiedBean();

            assertThrows(IllegalStateException.class, bean::outerCallsNarrowerRollbackForWins);

            assertThat(countRows()).isZero();
        }

        @Test
        @DisplayName("D-07 mirror: a narrower noRollbackFor wins over a broader rollbackFor (external)")
        void narrowerNoRollbackForWinsExternal() throws Exception {
            RollbackRuleBean bean = newProxiedBean();

            assertThrows(IllegalStateException.class, bean::narrowerNoRollbackForWinsExternal);

            assertThat(countRows()).isEqualTo(1);
        }

        @Test
        @DisplayName("D-07 mirror: a narrower noRollbackFor wins over a broader rollbackFor (self-invocation)")
        void narrowerNoRollbackForWinsSelfInvocation() throws Exception {
            RollbackRuleBean bean = newProxiedBean();

            assertThrows(IllegalStateException.class, bean::outerCallsNarrowerNoRollbackForWins);

            assertThat(countRows()).isEqualTo(1);
        }

        @Test
        @DisplayName("A sole noRollbackFor rule still commits, unaffected by D-06 (external)")
        void soleNoRollbackForStillCommitsExternal() throws Exception {
            RollbackRuleBean bean = newProxiedBean();

            assertThrows(IllegalStateException.class, bean::soleNoRollbackForCommitsExternal);

            assertThat(countRows()).isEqualTo(1);
        }

        @Test
        @DisplayName("A sole noRollbackFor rule still commits, unaffected by D-06 (self-invocation)")
        void soleNoRollbackForStillCommitsSelfInvocation() throws Exception {
            RollbackRuleBean bean = newProxiedBean();

            assertThrows(IllegalStateException.class, bean::outerCallsSoleNoRollbackForCommits);

            assertThat(countRows()).isEqualTo(1);
        }

        @Test
        @DisplayName("D-07: an exact-depth tie between rollbackFor and noRollbackFor favors rollback (external)")
        void exactDepthTieFavorsRollbackExternal() throws Exception {
            RollbackRuleBean bean = newProxiedBean();

            assertThrows(IllegalStateException.class, bean::exactTieRollsBackExternal);

            assertThat(countRows()).isZero();
        }

        @Test
        @DisplayName("D-07: an exact-depth tie between rollbackFor and noRollbackFor favors rollback "
                + "(self-invocation)")
        void exactDepthTieFavorsRollbackSelfInvocation() throws Exception {
            RollbackRuleBean bean = newProxiedBean();

            assertThrows(IllegalStateException.class, bean::outerCallsExactTieRollsBack);

            assertThat(countRows()).isZero();
        }
    }

    /**
     * D-09: real suspend/resume around {@code REQUIRES_NEW} and {@code NOT_SUPPORTED}, each proven
     * through both an external call and a self-invocation call. "External call" here means the
     * call site is outside {@link PropagationBean} entirely - the test itself, standing in for a
     * caller on a thread that already has a transaction active from elsewhere - dispatched
     * directly onto the proxy, exactly the same distinction {@link SelfInvocationAndExternalCallTests}
     * draws between {@code external()} and {@code outerCallsInner()}.
     */
    @Nested
    @DisplayName("D-09: real suspend/resume for REQUIRES_NEW and NOT_SUPPORTED")
    class PropagationSuspendResumeTests {

        private DataSource h2DataSource;
        private DataSourceTransactionManager realManager;
        private AopProxyResolver resolver;

        @BeforeEach
        void setUp() throws Exception {
            HikariConfig config = new HikariConfig();
            config.setJdbcUrl("jdbc:h2:mem:txinterceptorpropagation" + System.nanoTime()
                    + ";DB_CLOSE_DELAY=-1;MODE=MySQL");
            config.setUsername("sa");
            // Deliberately no setPassword(): see TransactionalRollbackEndToEndTest's identical
            // comment - the in-memory DB has no credential to hardcode.
            h2DataSource = new HikariDataSource(config);
            try (Connection conn = h2DataSource.getConnection();
                    Statement st = conn.createStatement()) {
                st.execute("CREATE TABLE tx_test (id INT PRIMARY KEY)");
            }

            realManager = new DataSourceTransactionManager(h2DataSource);
            TransactionInterceptor realInterceptor = new TransactionInterceptor(realManager);
            resolver = new AopProxyResolver();
            resolver.addAdvisor(AopAdvisor.forAnnotation(Transactional.class, realInterceptor, 100));
        }

        @AfterEach
        void tearDown() {
            if (h2DataSource instanceof HikariDataSource) {
                ((HikariDataSource) h2DataSource).close();
            }
        }

        private int countRows() throws SQLException {
            try (Connection conn = h2DataSource.getConnection();
                    Statement st = conn.createStatement();
                    ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM tx_test")) {
                rs.next();
                return rs.getInt(1);
            }
        }

        private boolean rowExists(int id) throws SQLException {
            try (Connection conn = h2DataSource.getConnection();
                    Statement st = conn.createStatement();
                    ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM tx_test WHERE id = " + id)) {
                rs.next();
                return rs.getInt(1) > 0;
            }
        }

        private PropagationBean newProxiedBean() throws ReflectiveOperationException {
            Class<?> proxyClass = resolver.resolve(PropagationBean.class);
            return (PropagationBean) proxyClass
                    .getDeclaredConstructor(DataSourceTransactionManager.class)
                    .newInstance(realManager);
        }

        @Test
        @DisplayName("REQUIRES_NEW (self-invocation): suspends the outer transaction, restores the "
                + "same Connection afterwards, and an inner failure does not mark the outer "
                + "rollback-only")
        void requiresNewSelfInvocationSuspendsAndRestoresConnectionIdentity() throws Exception {
            PropagationBean bean = newProxiedBean();

            bean.outerRequiredThenSelfInvokesRequiresNewThatFails();

            assertThat(bean.capturedOuterConnectionAfterInner)
                    .isSameAs(bean.capturedOuterConnectionBeforeInner);
            // Outer's own writes (1, 2) committed; inner's write (99) rolled back independently.
            assertThat(countRows()).isEqualTo(2);
            assertThat(rowExists(1)).isTrue();
            assertThat(rowExists(2)).isTrue();
            assertThat(rowExists(99)).isFalse();

            // No suspended frame left behind: a fresh begin() on this thread reports depth 1.
            realManager.begin();
            assertThat(realManager.getTransactionDepth()).isEqualTo(1);
            realManager.rollback();
        }

        @Test
        @DisplayName("REQUIRES_NEW (self-invocation): a successful inner transaction still "
                + "preserves outer Connection identity")
        void requiresNewSelfInvocationSuccessPreservesConnectionIdentity() throws Exception {
            PropagationBean bean = newProxiedBean();

            bean.outerRequiredThenSelfInvokesRequiresNewThatSucceeds();

            assertThat(bean.capturedOuterConnectionAfterInner)
                    .isSameAs(bean.capturedOuterConnectionBeforeInner);
            // Outer's writes (5, 6) and the inner's own write (98) all committed independently.
            assertThat(countRows()).isEqualTo(3);
            assertThat(rowExists(5)).isTrue();
            assertThat(rowExists(6)).isTrue();
            assertThat(rowExists(98)).isTrue();

            realManager.begin();
            assertThat(realManager.getTransactionDepth()).isEqualTo(1);
            realManager.rollback();
        }

        @Test
        @DisplayName("REQUIRES_NEW (external call): suspends and restores the outer transaction, "
                + "preserving Connection identity")
        void requiresNewExternalCallSuspendsAndRestoresConnectionIdentity() throws Exception {
            PropagationBean bean = newProxiedBean();

            realManager.begin(); // simulates a transaction already active from an external caller
            Connection before = realManager.getConnection();

            bean.requiresNewExternalSucceeds(); // external call: outside PropagationBean entirely

            Connection after = realManager.getConnection();
            assertThat(after).isSameAs(before);
            assertThat(realManager.getTransactionDepth()).isEqualTo(1);

            realManager.commit();
            // Only the REQUIRES_NEW transaction's own write (100), already committed independently.
            assertThat(countRows()).isEqualTo(1);
            assertThat(rowExists(100)).isTrue();
        }

        @Test
        @DisplayName("REQUIRES_NEW (external call): an inner failure does not strand the suspended "
                + "outer frame or mark it rollback-only")
        void requiresNewExternalCallFailureDoesNotStrandOrMarkOuterRollbackOnly() throws Exception {
            PropagationBean bean = newProxiedBean();

            realManager.begin();
            Connection before = realManager.getConnection();

            assertThrows(RuntimeException.class, bean::requiresNewExternalFails);

            Connection after = realManager.getConnection();
            assertThat(after).isSameAs(before);
            assertThat(realManager.getTransactionDepth()).isEqualTo(1);

            // The outer must still be committable - the inner failure must not have marked it
            // rollback-only.
            assertThatCode(realManager::commit).doesNotThrowAnyException();
            // Row 101 was written inside the failed inner REQUIRES_NEW and rolled back with it.
            assertThat(countRows()).isZero();

            realManager.begin();
            assertThat(realManager.getTransactionDepth()).isEqualTo(1);
            realManager.rollback();
        }

        @Test
        @DisplayName("NOT_SUPPORTED (self-invocation): a write made with no active transaction "
                + "survives the outer transaction's rollback")
        void notSupportedSelfInvocationWriteSurvivesOuterRollback() throws Exception {
            PropagationBean bean = newProxiedBean();

            assertThrows(RuntimeException.class,
                    bean::outerRequiredThenSelfInvokesNotSupportedThenFails);

            // Row 4 (outer's own write) rolled back with the outer transaction; row 102
            // (NOT_SUPPORTED write) executed with no active transaction and survives.
            assertThat(countRows()).isEqualTo(1);
            assertThat(rowExists(102)).isTrue();
            assertThat(rowExists(4)).isFalse();
        }

        @Test
        @DisplayName("NOT_SUPPORTED (external call): a write made with no active transaction "
                + "survives a separately-active outer transaction's rollback")
        void notSupportedExternalCallWriteSurvivesOuterRollback() throws Exception {
            PropagationBean bean = newProxiedBean();

            realManager.begin();
            try (Statement st = realManager.getConnection().createStatement()) {
                st.execute("INSERT INTO tx_test (id) VALUES (5)");
            }

            bean.notSupportedExternalWrite(); // external call: outside PropagationBean entirely

            assertThat(realManager.getTransactionDepth()).isEqualTo(1);
            realManager.rollback();

            assertThat(countRows()).isEqualTo(1);
            assertThat(rowExists(103)).isTrue();
            assertThat(rowExists(5)).isFalse();

            realManager.begin();
            assertThat(realManager.getTransactionDepth()).isEqualTo(1);
            realManager.rollback();
        }
    }

    /**
     * C04: a transaction setting (isolation, read-only, timeout) that fails after {@code begin()}
     * must not strand the transaction that invocation began. The interceptor rolls that
     * transaction back, rethrows the settings failure, and leaves no active context on the
     * thread, so the next REQUIRED call begins and commits its own transaction instead of joining
     * a leaked one.
     */
    @Nested
    @DisplayName("C04: a failed transaction setting rolls back the transaction it began")
    class SettingsFailureCleanupTests {

        @Test
        @DisplayName("REQUIRED on a real JDBC manager: a refused isolation level rolls back and "
                + "releases the connection, and the next REQUIRED call begins and commits its own")
        void requiredSettingsFailureRollsBackAndNextCallBeginsFresh() throws Throwable {
            DataSource dataSource = mock(DataSource.class);
            Connection firstConnection = mock(Connection.class);
            Connection secondConnection = mock(Connection.class);
            when(dataSource.getConnection()).thenReturn(firstConnection, secondConnection);
            SQLException refused = new SQLException("isolation level refused");
            doThrow(refused).when(firstConnection)
                    .setTransactionIsolation(Isolation.SERIALIZABLE.getLevel());
            DataSourceTransactionManager realManager = new DataSourceTransactionManager(dataSource);
            TransactionInterceptor realInterceptor = new TransactionInterceptor(realManager);

            MethodInvocation failing = mock(MethodInvocation.class);
            when(failing.getMethod())
                    .thenReturn(TransactionSettingsService.class.getMethod("withIsolation"));

            DataAccessException thrown = assertThrows(DataAccessException.class,
                    () -> realInterceptor.invoke(failing));

            assertThat(thrown.getCause()).isSameAs(refused);
            verify(failing, never()).proceed();
            assertThat(realManager.hasActiveTransaction())
                    .as("no transaction context may remain active after a settings failure")
                    .isFalse();
            verify(firstConnection).rollback();
            verify(firstConnection).close();
            verify(firstConnection, never()).commit();

            MethodInvocation next = mock(MethodInvocation.class);
            when(next.getMethod()).thenReturn(PropagationService.class.getMethod("required"));
            when(next.proceed()).thenReturn("next");

            assertThat(realInterceptor.invoke(next)).isEqualTo("next");

            verify(secondConnection).setAutoCommit(false);
            verify(secondConnection).commit();
            verify(secondConnection).close();
            assertThat(realManager.hasActiveTransaction()).isFalse();
        }

        @Test
        @DisplayName("REQUIRES_NEW on a real JDBC manager: a refused inner isolation level rolls "
                + "back and releases the inner connection, and the resumed outer transaction "
                + "commits normally")
        void requiresNewSettingsFailureRollsBackInnerAndResumesOuter() throws Throwable {
            DataSource dataSource = mock(DataSource.class);
            Connection outerConnection = mock(Connection.class);
            Connection innerConnection = mock(Connection.class);
            when(dataSource.getConnection()).thenReturn(outerConnection, innerConnection);
            doThrow(new SQLException("isolation level refused")).when(innerConnection)
                    .setTransactionIsolation(Isolation.SERIALIZABLE.getLevel());
            DataSourceTransactionManager realManager = new DataSourceTransactionManager(dataSource);
            TransactionInterceptor realInterceptor = new TransactionInterceptor(realManager);

            realManager.begin(); // the outer transaction, active on this thread

            MethodInvocation inner = mock(MethodInvocation.class);
            when(inner.getMethod())
                    .thenReturn(SettingsFailureService.class.getMethod("requiresNewWithIsolation"));

            assertThrows(DataAccessException.class, () -> realInterceptor.invoke(inner));

            verify(inner, never()).proceed();
            verify(innerConnection).rollback();
            verify(innerConnection).close();
            verify(innerConnection, never()).commit();

            assertThat(realManager.hasActiveTransaction()).isTrue();
            assertThat(realManager.getConnection()).isSameAs(outerConnection);
            assertThat(realManager.getTransactionDepth()).isEqualTo(1);

            realManager.commit();

            verify(outerConnection).commit();
            verify(outerConnection, never()).rollback();
            verify(outerConnection).close();
            assertThat(realManager.hasActiveTransaction()).isFalse();
        }

        @Test
        @DisplayName("REQUIRED: the settings failure is rethrown unchanged, with a failing "
                + "rollback attached as suppressed")
        void requiredSettingsFailureSurvivesRollbackFailure() throws Throwable {
            IllegalStateException settingsFailure = new IllegalStateException("read-only refused");
            IllegalStateException rollbackFailure = new IllegalStateException("rollback failed");
            when(mockInvocation.getMethod())
                    .thenReturn(TransactionSettingsService.class.getMethod("readOnly"));
            doThrow(settingsFailure).when(transactionManager).setReadOnly(true);
            doThrow(rollbackFailure).when(transactionManager).rollback();

            Throwable thrown = assertThrows(Throwable.class, () -> interceptor.invoke(mockInvocation));

            assertThat(thrown).isSameAs(settingsFailure);
            assertThat(thrown.getSuppressed()).containsExactly(rollbackFailure);
            verify(transactionManager, times(1)).rollback();
            verify(transactionManager, never()).commit();
            verify(mockInvocation, never()).proceed();
        }

        @Test
        @DisplayName("REQUIRES_NEW: the settings failure survives a failing rollback, and the "
                + "suspended handle is still resumed after the inner cleanup")
        void requiresNewSettingsFailureSurvivesRollbackFailureAndResumes() throws Throwable {
            IllegalStateException settingsFailure = new IllegalStateException("read-only refused");
            IllegalStateException rollbackFailure = new IllegalStateException("rollback failed");
            Object suspendedHandle = new Object();
            when(mockInvocation.getMethod())
                    .thenReturn(SettingsFailureService.class.getMethod("requiresNewReadOnly"));
            when(transactionManager.suspend()).thenReturn(suspendedHandle);
            doThrow(settingsFailure).when(transactionManager).setReadOnly(true);
            doThrow(rollbackFailure).when(transactionManager).rollback();

            Throwable thrown = assertThrows(Throwable.class, () -> interceptor.invoke(mockInvocation));

            assertThat(thrown).isSameAs(settingsFailure);
            assertThat(thrown.getSuppressed()).containsExactly(rollbackFailure);
            InOrder order = inOrder(transactionManager);
            order.verify(transactionManager).suspend();
            order.verify(transactionManager).begin();
            order.verify(transactionManager).rollback();
            order.verify(transactionManager).resume(suspendedHandle);
            verify(transactionManager, times(1)).rollback();
            verify(transactionManager, never()).commit();
            verify(mockInvocation, never()).proceed();
        }

        @Test
        @DisplayName("A failing isolation setting leads to exactly one rollback and no commit")
        void isolationFailureRollsBackOnce() throws Throwable {
            DataAccessException settingsFailure = new DataAccessException("isolation refused");
            doThrow(settingsFailure).when(transactionManager)
                    .setIsolationLevel(Isolation.SERIALIZABLE.getLevel());

            assertSettingFailureRollsBackOnce("withIsolation", settingsFailure);
        }

        @Test
        @DisplayName("A failing read-only setting leads to exactly one rollback and no commit")
        void readOnlyFailureRollsBackOnce() throws Throwable {
            UnsupportedOperationException settingsFailure =
                    new UnsupportedOperationException("read-only refused");
            doThrow(settingsFailure).when(transactionManager).setReadOnly(true);

            assertSettingFailureRollsBackOnce("readOnly", settingsFailure);
        }

        @Test
        @DisplayName("A failing timeout setting leads to exactly one rollback and no commit")
        void timeoutFailureRollsBackOnce() throws Throwable {
            IllegalArgumentException settingsFailure = new IllegalArgumentException("timeout refused");
            doThrow(settingsFailure).when(transactionManager).setTimeout(30);

            assertSettingFailureRollsBackOnce("withTimeout", settingsFailure);
        }

        @Test
        @DisplayName("A lifecycle-only manager (not JDBC, not JSON) refuses isolation and read-only "
                + "with UnsupportedOperationException naming JdbcTransactionManager, then rolls back once")
        void lifecycleOnlyManagerRefusesJdbcSettings() throws Throwable {
            for (String fixture : new String[] {"withIsolation", "readOnly"}) {
                TransactionManager lifecycleOnly = mock(TransactionManager.class);
                TransactionInterceptor plain = new TransactionInterceptor(lifecycleOnly);
                MethodInvocation invocation = mock(MethodInvocation.class);
                when(invocation.getMethod()).thenReturn(TransactionSettingsService.class.getMethod(fixture));

                Throwable thrown = assertThrows(Throwable.class, () -> plain.invoke(invocation));

                assertThat(thrown).as(fixture).isInstanceOf(UnsupportedOperationException.class)
                        .hasMessageContaining(JdbcTransactionManager.class.getName());
                verify(lifecycleOnly).begin();
                verify(lifecycleOnly, times(1)).rollback();
                verify(lifecycleOnly, never()).commit();
                verify(invocation, never()).proceed();
            }
        }

        private void assertSettingFailureRollsBackOnce(String fixtureMethod,
                RuntimeException settingsFailure) throws Throwable {
            when(mockInvocation.getMethod())
                    .thenReturn(TransactionSettingsService.class.getMethod(fixtureMethod));

            Throwable thrown = assertThrows(Throwable.class, () -> interceptor.invoke(mockInvocation));

            assertThat(thrown).isSameAs(settingsFailure);
            verify(transactionManager).begin();
            verify(transactionManager, times(1)).rollback();
            verify(transactionManager, never()).commit();
            verify(mockInvocation, never()).proceed();
        }
    }
}
