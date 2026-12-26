package com.ultikits.ultitools.abstracts.data;

import com.ultikits.ultitools.abstracts.command.CommandTestExtension;
import org.junit.jupiter.api.extension.ExtendWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.scheduling.TaskHandle;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockito.MockedStatic;
import org.mockito.stubbing.Answer;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.annotations.command.AsyncCommand;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdTarget;
import com.ultikits.ultitools.annotations.command.RunAsync;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;

/**
 * Unit tests for BaseDataEntity and AuditableDataEntity.
 */
@DisplayName("Data Entity Tests")
@ExtendWith(CommandTestExtension.class)
public class DataEntityTest {

    @AfterEach
    void tearDown() {
        // Always clear current user after each test
        AuditableDataEntity.clearCurrentUser();
        CountingAuditableEntity.resetCounters();
    }

    @Nested
    @DisplayName("BaseDataEntity Tests")
    class BaseDataEntityTests {

        @Test
        @DisplayName("Should create entity with UUID ID")
        void shouldCreateWithUuidId() {
            TestEntity entity = new TestEntity();
            UUID id = UUID.randomUUID();
            entity.setId(id);
            
            assertEquals(id, entity.getId());
        }

        @Test
        @DisplayName("Should create entity with Long ID")
        void shouldCreateWithLongId() {
            TestLongEntity entity = new TestLongEntity();
            entity.setId(123L);
            
            assertEquals(123L, entity.getId());
        }

        @Test
        @DisplayName("Should call onCreate hook")
        void shouldCallOnCreateHook() {
            TestEntity entity = new TestEntity();
            entity.onCreate();
            
            assertTrue(entity.isOnCreateCalled());
        }

        @Test
        @DisplayName("Should call onUpdate hook")
        void shouldCallOnUpdateHook() {
            TestEntity entity = new TestEntity();
            entity.onUpdate();
            
            assertTrue(entity.isOnUpdateCalled());
        }

        @Test
        @DisplayName("Should call onDelete hook")
        void shouldCallOnDeleteHook() {
            TestEntity entity = new TestEntity();
            entity.onDelete();
            
            assertTrue(entity.isOnDeleteCalled());
        }

        @Test
        @DisplayName("Should call onLoad hook")
        void shouldCallOnLoadHook() {
            TestEntity entity = new TestEntity();
            entity.onLoad();
            
            assertTrue(entity.isOnLoadCalled());
        }

        @Test
        @DisplayName("Should pass validation when valid")
        void shouldPassValidation() {
            TestEntity entity = new TestEntity();
            entity.setName("ValidName");
            
            assertTrue(entity.validate());
        }

        @Test
        @DisplayName("Should fail validation when invalid")
        void shouldFailValidation() {
            TestEntity entity = new TestEntity();
            entity.setName(null);
            
            assertFalse(entity.validate());
        }

        @Test
        @DisplayName("Should track if entity is new")
        void shouldTrackIsNew() {
            TestEntity entity = new TestEntity();
            assertTrue(entity.isNew());
            
            entity.setId(UUID.randomUUID());
            assertFalse(entity.isNew());
        }
        
        @Test
        @DisplayName("Should return empty validation errors list by default")
        void shouldReturnEmptyValidationErrorsByDefault() {
            SimpleEntity entity = new SimpleEntity();
            
            List<String> errors = entity.getValidationErrors();
            
            assertNotNull(errors);
            assertTrue(errors.isEmpty());
        }
        
        @Test
        @DisplayName("Should return custom validation errors when overridden")
        void shouldReturnCustomValidationErrors() {
            TestEntity entity = new TestEntity();
            entity.setName(null);
            
            List<String> errors = entity.getValidationErrors();
            
            assertNotNull(errors);
            assertFalse(errors.isEmpty());
            assertTrue(errors.contains("Name is required"));
        }
        
        @Test
        @DisplayName("Should validate returns true by default")
        void shouldValidateReturnsTrueByDefault() {
            SimpleEntity entity = new SimpleEntity();
            
            assertTrue(entity.validate());
        }
        
        @Test
        @DisplayName("Should copy entity without ID")
        void shouldCopyEntityWithoutId() {
            CloneableEntity entity = new CloneableEntity();
            entity.setId(UUID.randomUUID());
            entity.setName("TestName");
            entity.setValue(42);
            
            CloneableEntity copy = entity.copyWithoutId();
            
            assertNotNull(copy);
            assertNull(copy.getId());
            assertEquals("TestName", copy.getName());
            assertEquals(42, copy.getValue());
            assertNotSame(entity, copy);
        }
        
        @Test
        @DisplayName("GATE-05 group two (08-21): should throw DataAccessException when clone not supported")
        void shouldThrowWhenCloneNotSupported() {
            NonCloneableEntity entity = new NonCloneableEntity();
            entity.setId(UUID.randomUUID());

            // GATE-05 group two (08-21): tightened from RuntimeException to the typed
            // DataAccessException this site now throws, plus its carried ErrorCode and cause.
            DataAccessException exception = assertThrows(DataAccessException.class,
                    () -> entity.copyWithoutId());
            assertEquals(ErrorCode.DATA_OPERATION_FAILED, exception.getErrorCode());
            assertNotNull(exception.getCause());
        }
        
        @Test
        @DisplayName("Should use ID for equals and hashCode")
        void shouldUseIdForEqualsAndHashCode() {
            UUID id = UUID.randomUUID();
            TestEntity entity1 = new TestEntity();
            entity1.setId(id);
            entity1.setName("Name1");
            
            TestEntity entity2 = new TestEntity();
            entity2.setId(id);
            entity2.setName("Name2");  // Different name, same ID
            
            assertEquals(entity1, entity2);
            assertEquals(entity1.hashCode(), entity2.hashCode());
        }
        
        @Test
        @DisplayName("Should not be equal with different IDs")
        void shouldNotBeEqualWithDifferentIds() {
            TestEntity entity1 = new TestEntity();
            entity1.setId(UUID.randomUUID());
            
            TestEntity entity2 = new TestEntity();
            entity2.setId(UUID.randomUUID());
            
            assertFalse(entity1.equals(entity2));
        }
    }

    @Nested
    @DisplayName("AuditableDataEntity Tests")
    class AuditableDataEntityTests {

        @Test
        @DisplayName("Should set audit fields on create")
        void shouldSetAuditFieldsOnCreate() {
            TestAuditableEntity entity = new TestAuditableEntity();
            
            // Simulate setting current user
            UUID testUserId = UUID.randomUUID();
            AuditableDataEntity.setCurrentUser(testUserId);
            try {
                entity.onCreate();
                
                assertNotNull(entity.getCreatedAt());
                assertEquals(testUserId, entity.getCreatedBy());
            } finally {
                AuditableDataEntity.clearCurrentUser();
            }
        }

        @Test
        @DisplayName("Should set audit fields on update")
        void shouldSetAuditFieldsOnUpdate() {
            TestAuditableEntity entity = new TestAuditableEntity();
            
            UUID testUserId = UUID.randomUUID();
            AuditableDataEntity.setCurrentUser(testUserId);
            try {
                entity.onUpdate();
                
                assertNotNull(entity.getUpdatedAt());
                assertEquals(testUserId, entity.getUpdatedBy());
            } finally {
                AuditableDataEntity.clearCurrentUser();
            }
        }

        @Test
        @DisplayName("Should use null user when none set")
        void shouldUseNullUserWhenNoneSet() {
            TestAuditableEntity entity = new TestAuditableEntity();
            
            entity.onCreate();
            
            // When no user is set, createdBy should be null
            assertNull(entity.getCreatedBy());
        }
        
        @Test
        @DisplayName("Should update audit fields on update without user")
        void shouldUpdateAuditFieldsWithoutUser() {
            TestAuditableEntity entity = new TestAuditableEntity();
            
            entity.onUpdate();
            
            assertNotNull(entity.getUpdatedAt());
            assertNull(entity.getUpdatedBy());
        }
        
        @Test
        @DisplayName("Should return null age when not persisted")
        void shouldReturnNullAgeWhenNotPersisted() {
            TestAuditableEntity entity = new TestAuditableEntity();
            
            assertNull(entity.getAge());
        }
        
        @Test
        @DisplayName("Should return age when created")
        void shouldReturnAgeWhenCreated() throws InterruptedException {
            TestAuditableEntity entity = new TestAuditableEntity();
            entity.onCreate();
            
            // Wait a tiny bit to ensure duration is positive
            Thread.sleep(10);
            
            java.time.Duration age = entity.getAge();
            
            assertNotNull(age);
            assertTrue(age.toMillis() >= 10);
        }
        
        @Test
        @DisplayName("Should return null time since update when not updated")
        void shouldReturnNullTimeSinceUpdateWhenNotUpdated() {
            TestAuditableEntity entity = new TestAuditableEntity();
            
            assertNull(entity.getTimeSinceUpdate());
        }
        
        @Test
        @DisplayName("Should return time since update when updated")
        void shouldReturnTimeSinceUpdateWhenUpdated() throws InterruptedException {
            TestAuditableEntity entity = new TestAuditableEntity();
            entity.onUpdate();
            
            Thread.sleep(10);
            
            java.time.Duration timeSinceUpdate = entity.getTimeSinceUpdate();
            
            assertNotNull(timeSinceUpdate);
            assertTrue(timeSinceUpdate.toMillis() >= 10);
        }
        
        @Test
        @DisplayName("Should return false for wasModified when not persisted")
        void shouldReturnFalseWasModifiedWhenNotPersisted() {
            TestAuditableEntity entity = new TestAuditableEntity();
            
            assertFalse(entity.wasModified());
        }
        
        @Test
        @DisplayName("Should return false for wasModified when only created")
        void shouldReturnFalseWasModifiedWhenOnlyCreated() {
            TestAuditableEntity entity = new TestAuditableEntity();
            entity.onCreate();
            
            // Right after creation, updatedAt == createdAt
            assertFalse(entity.wasModified());
        }
        
        @Test
        @DisplayName("Should return true for wasModified after update")
        void shouldReturnTrueWasModifiedAfterUpdate() throws InterruptedException {
            TestAuditableEntity entity = new TestAuditableEntity();
            entity.onCreate();
            
            // Wait to ensure different timestamps
            Thread.sleep(10);
            
            entity.onUpdate();
            
            assertTrue(entity.wasModified());
        }
        
        @Test
        @DisplayName("Should return false for wasModified when createdAt is null")
        void shouldReturnFalseWasModifiedWhenCreatedAtNull() {
            TestAuditableEntity entity = new TestAuditableEntity();
            // Only set updatedAt manually
            entity.onUpdate();
            
            // createdAt is null, so wasModified should return false
            assertFalse(entity.wasModified());
        }
        
        @Test
        @DisplayName("Should return false for wasModified when updatedAt is null")
        void shouldReturnFalseWasModifiedWhenUpdatedAtNull() {
            TestAuditableEntity entity = new TestAuditableEntity();
            // Set createdAt manually via reflection
            entity.setCreatedAt(LocalDateTime.now());
            
            // updatedAt is null, so wasModified should return false
            assertFalse(entity.wasModified());
        }
        
        @Test
        @DisplayName("Should get current user from ThreadLocal")
        void shouldGetCurrentUserFromThreadLocal() {
            UUID testUserId = UUID.randomUUID();
            AuditableDataEntity.setCurrentUser(testUserId);
            
            TestAuditableEntity entity = new TestAuditableEntity();
            UUID currentUser = entity.getCurrentUserForTest();
            
            assertEquals(testUserId, currentUser);
        }
        
        @Test
        @DisplayName("Should clear current user")
        void shouldClearCurrentUser() {
            UUID testUserId = UUID.randomUUID();
            AuditableDataEntity.setCurrentUser(testUserId);
            AuditableDataEntity.clearCurrentUser();

            TestAuditableEntity entity = new TestAuditableEntity();
            assertNull(entity.getCurrentUserForTest());
        }
    }

    /**
     * 02-08 Task 3 (T-02-REP-1 / T-02-EOP-4 / T-02-REP-4): pins
     * {@code BaseCommandExecutor}'s current-user wrapper contract by dispatching real
     * {@code onCommand(...)} calls through a mocked {@link BukkitScheduler} that runs the
     * scheduled {@link Runnable} on a thread distinct from the calling thread -- joined before
     * returning. As of #541 a synchronous body is scheduled only when {@code onCommand} is off the
     * primary thread, which is what {@code dispatch} drives ({@code Bukkit.isPrimaryThread()} is
     * false under the static mock); {@code dispatchOnPrimaryThread} drives the inline path. This deliberately defeats a wrapper placed around the *scheduling* call: a
     * {@code ThreadLocal} write made on the calling thread is invisible from a genuinely
     * different thread, so only a wrapper placed inside the handler's own {@code run()} can pass
     * these tests. See the plan's read_first note on this exact trap and 02-08-PLAN.md's
     * cross-phase notice about {@code BaseCommandExecutor.java} being Phase 5's file.
     */
    @Nested
    @DisplayName("BaseCommandExecutor current-user wrapper tests")
    @Timeout(30)
    class CurrentUserCommandWrapperTests {
        private static final long HANDLER_WAIT_NANOS = TimeUnit.SECONDS.toNanos(12);

        private Command mockCommand;
        private UUID postRunState;

        @org.junit.jupiter.api.BeforeEach
        void setUpCommand() {
            mockCommand = mock(Command.class);
            when(mockCommand.getName()).thenReturn("probe");
        }

        private UltiTools stubUltiTools() {
            UltiTools mockUltiTools = mock(UltiTools.class);
            return mockUltiTools;
        }

        private TaskHandle runOnNewThreadCapturingPostState(Runnable r)
                throws InterruptedException, ExecutionException {
            return runOnNewThread(() -> {
                try {
                    r.run();
                } finally {
                    postRunState = AuditableDataEntity.getCurrentUser();
                }
            });
        }

        private TaskHandle runOnNewThread(Runnable r) throws InterruptedException, ExecutionException {
            FutureTask<Void> handler = new FutureTask<>(() -> runWithMockedPlugin(r), null);
            Thread worker = Thread.ofPlatform().daemon().name("current-user-handler").start(handler);
            try (WorkerCleanup cleanup = () -> {
                handler.cancel(true);
                assertTrue(worker.join(Duration.ofSeconds(4)), "Timed out waiting for the command handler to terminate");
            }) {
                awaitCompletion(handler, HANDLER_WAIT_NANOS, "the command handler to finish");
            }
            return CommandTestExtension.acceptedTask();
        }

        @FunctionalInterface
        private interface WorkerCleanup extends AutoCloseable {
            @Override
            void close() throws InterruptedException;
        }

        private void awaitCompletion(Future<?> completion, long remainingNanos, String description)
                throws InterruptedException, ExecutionException {
            try {
                completion.get(remainingNanos, TimeUnit.NANOSECONDS);
            } catch (TimeoutException failure) {
                throw new AssertionError("Timed out waiting for " + description, failure);
            }
        }

        private void stopAndAwait(ExecutorService workers, String description) throws InterruptedException {
            workers.shutdownNow();
            assertTrue(workers.awaitTermination(6, TimeUnit.SECONDS), "Timed out waiting for " + description);
        }

        private void runWithMockedPlugin(Runnable r) {
            // Static mocks are thread-scoped; the error-report path needs the plugin on the handler thread.
            try (MockedStatic<UltiTools> inner = mockStatic(UltiTools.class)) {
                UltiTools plugin = stubUltiTools();
                inner.when(UltiTools::getInstance).thenReturn(plugin);
                r.run();
            }
        }

        /**
         * Like {@link #dispatch}, but with {@code Bukkit.isPrimaryThread()} true: the path every
         * command a player, the console, a command block or the panel dispatches takes on a real
         * server (#541). {@link #dispatch} leaves it false and so drives the off-primary-thread
         * path, where the body is still handed to {@code runTask}.
         */
        private void dispatchOnPrimaryThread(BaseCommandExecutor executor, CommandSender sender, String[] args) {
            Scheduler mockScheduler = CommandRuntime.scheduler();
            when(mockScheduler.global().run(any(Runnable.class)))
                    .thenAnswer(inv -> runOnNewThreadCapturingPostState(inv.getArgument(0)));

            when(mockScheduler.global().isCurrentThread()).thenReturn(true);
            dispatchWithThreadLocalMocks(executor, sender, args);
        }

        private void dispatch(BaseCommandExecutor executor, CommandSender sender, String[] args) {
            stubOffThreadScheduler(inv -> runOnNewThreadCapturingPostState(inv.getArgument(0)));
            dispatchWithThreadLocalMocks(executor, sender, args);
        }

        private void stubOffThreadScheduler(Answer<TaskHandle> submit) {
            Scheduler mockScheduler = CommandRuntime.scheduler();
            when(mockScheduler.global().run(any(Runnable.class))).thenAnswer(submit);
            when(mockScheduler.async().run(any(Runnable.class))).thenAnswer(submit);
            when(mockScheduler.global().isCurrentThread()).thenReturn(false);
        }

        private void dispatchWithThreadLocalMocks(BaseCommandExecutor executor, CommandSender sender, String[] args) {
            try (MockedStatic<Bukkit> bukkitMock = mockStatic(Bukkit.class)) {
                runWithMockedPlugin(() -> com.ultikits.ultitools.command.engine.CommandTestSupport.dispatch(
                        executor, sender, mockCommand, "probe", args));
            }
        }

        /**
         * #541 (maintainer's answer of 2026-09-29): on the primary thread a synchronous body runs
         * inline, at dispatch, so it observes its sender's UUID on the dispatching thread itself --
         * and that thread carries no current-user entry once {@code onCommand} returns. Before
         * 6.3.0 the body was deferred one tick and ran on whatever thread the scheduler chose; the
         * scheduler seam here still hands deferred work to a separate thread, so a body that is
         * wrongly deferred is caught by the thread assertion.
         */
        @Test
        @DisplayName("Player-sourced sync command on the primary thread observes the player's UUID inline, on the dispatching thread")
        void playerSyncCommandObservesUuidOnHandlerThread() {
            CurrentUserProbeExecutor executor = new CurrentUserProbeExecutor();
            Player player = mock(Player.class);
            UUID uuid = UUID.randomUUID();
            when(player.getUniqueId()).thenReturn(uuid);

            dispatchOnPrimaryThread(executor, player, new String[]{});

            assertTrue(executor.invoked, "the probe handler should have run before onCommand returned");
            assertEquals(uuid, executor.observedDuringHandler);
            assertEquals(Thread.currentThread(), executor.executionThread,
                    "on the primary thread the body runs inline, on the dispatching thread");
            assertNull(AuditableDataEntity.getCurrentUser(),
                    "the dispatching thread must carry no current-user entry after the command returns");
        }

        @Test
        @DisplayName("Console-sourced sync command leaves the current user unset (SQL NULL, not a placeholder)")
        void consoleSyncCommandLeavesUserUnset() {
            CurrentUserProbeExecutor executor = new CurrentUserProbeExecutor();
            CommandSender console = mock(CommandSender.class);

            dispatch(executor, console, new String[]{});

            assertTrue(executor.invoked);
            assertNull(executor.observedDuringHandler);
        }

        @Test
        @DisplayName("@AsyncCommand handler observes the player's UUID on its own dedicated thread")
        void asyncCommandObservesUuidOnHandlerThread() {
            CurrentUserProbeExecutor executor = new CurrentUserProbeExecutor();
            Player player = mock(Player.class);
            UUID uuid = UUID.randomUUID();
            when(player.getUniqueId()).thenReturn(uuid);

            dispatch(executor, player, new String[]{"async"});

            assertTrue(executor.invoked);
            assertEquals(uuid, executor.observedDuringHandler);
        }

        @Test
        @DisplayName("@RunAsync handler observes the player's UUID on its own dedicated thread")
        void runAsyncCommandObservesUuidOnHandlerThread() {
            CurrentUserProbeExecutor executor = new CurrentUserProbeExecutor();
            Player player = mock(Player.class);
            UUID uuid = UUID.randomUUID();
            when(player.getUniqueId()).thenReturn(uuid);

            dispatch(executor, player, new String[]{"runasync"});

            assertTrue(executor.invoked);
            assertEquals(uuid, executor.observedDuringHandler);
        }

        @Test
        @DisplayName("ThreadLocal holds no value on the handler's own thread after it returns normally")
        void threadLocalClearedAfterNormalReturn() {
            CurrentUserProbeExecutor executor = new CurrentUserProbeExecutor();
            Player player = mock(Player.class);
            when(player.getUniqueId()).thenReturn(UUID.randomUUID());

            dispatch(executor, player, new String[]{});

            assertTrue(executor.invoked);
            assertNull(postRunState,
                    "clearCurrentUser() must run on the handler's own thread before it finishes");
        }

        @Test
        @DisplayName("ThreadLocal holds no value on the handler's own thread even when the handler throws")
        void threadLocalClearedAfterHandlerThrows() {
            CurrentUserProbeExecutor executor = new CurrentUserProbeExecutor();
            executor.throwOnInvoke = true;
            Player player = mock(Player.class);
            UUID uuid = UUID.randomUUID();
            when(player.getUniqueId()).thenReturn(uuid);

            dispatch(executor, player, new String[]{});

            assertTrue(executor.invoked, "the handler ran (and observed its user) before throwing");
            assertEquals(uuid, executor.observedDuringHandler);
            assertNull(postRunState,
                    "clearCurrentUser() must still run in a finally even though the handler threw");
        }

        @Test
        @DisplayName("A thread reused for a second dispatch does not retain the first dispatch's user")
        void reusedThreadDoesNotLeakBetweenDispatches() throws Exception {
            ExecutorService pooledWorker =
                    Executors.newSingleThreadExecutor(r -> new Thread(r, "gsd-02-08-pooled-worker"));
            try (WorkerCleanup cleanup = () -> stopAndAwait(pooledWorker, "the reused command worker to terminate")) {
                CurrentUserProbeExecutor executorA = new CurrentUserProbeExecutor();
                Player playerA = mock(Player.class);
                UUID uuidA = UUID.randomUUID();
                when(playerA.getUniqueId()).thenReturn(uuidA);
                dispatchOnPool(pooledWorker, executorA, playerA, new String[]{});
                assertEquals(uuidA, executorA.observedDuringHandler);

                CurrentUserProbeExecutor executorB = new CurrentUserProbeExecutor();
                CommandSender console = mock(CommandSender.class);
                dispatchOnPool(pooledWorker, executorB, console, new String[]{});

                assertTrue(executorB.invoked);
                assertNull(executorB.observedDuringHandler,
                        "the pooled thread must not carry executorA's user into executorB's dispatch");
            }
        }

        private void dispatchOnPool(ExecutorService pool, BaseCommandExecutor executor, CommandSender sender,
                                     String[] args) {
            stubOffThreadScheduler(inv -> {
                Runnable r = inv.getArgument(0);
                awaitCompletion(pool.submit(() -> runWithMockedPlugin(r)), HANDLER_WAIT_NANOS,
                        "the pooled command handler to finish");
                return CommandTestExtension.acceptedTask();
            });
            dispatchWithThreadLocalMocks(executor, sender, args);
        }

        @Test
        @DisplayName("Two concurrent command dispatches on different threads do not observe each other's user")
        void concurrentDispatchesDoNotObserveEachOthersUser() throws Exception {
            CyclicBarrier overlap = new CyclicBarrier(2);
            CurrentUserProbeExecutor executorA = new CurrentUserProbeExecutor();
            executorA.overlap = overlap;
            CurrentUserProbeExecutor executorB = new CurrentUserProbeExecutor();
            executorB.overlap = overlap;

            Player playerA = mock(Player.class);
            UUID uuidA = UUID.randomUUID();
            when(playerA.getUniqueId()).thenReturn(uuidA);
            Player playerB = mock(Player.class);
            UUID uuidB = UUID.randomUUID();
            when(playerB.getUniqueId()).thenReturn(uuidB);

            // Stub the shared mock once, before either dispatcher invokes it.
            stubOffThreadScheduler(inv -> runOnNewThread(inv.getArgument(0)));
            ExecutorService dispatchers = Executors.newFixedThreadPool(2,
                    Thread.ofPlatform().daemon().name("current-user-dispatch-", 0).factory());
            try (WorkerCleanup cleanup = () -> stopAndAwait(dispatchers, "both command dispatchers to terminate")) {
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(18);
                Future<?> dispatchA = dispatchers.submit(() -> dispatchWithThreadLocalMocks(executorA, playerA, new String[]{}));
                Future<?> dispatchB = dispatchers.submit(() -> dispatchWithThreadLocalMocks(executorB, playerB, new String[]{}));
                awaitCompletion(dispatchA, deadline - System.nanoTime(), "player A's command dispatch");
                awaitCompletion(dispatchB, deadline - System.nanoTime(), "player B's command dispatch");
            }

            executorA.assertOverlapCompleted();
            executorB.assertOverlapCompleted();
            assertEquals(uuidA, executorA.observedDuringHandler);
            assertEquals(uuidB, executorB.observedDuringHandler);
            assertNotEquals(executorA.observedDuringHandler, executorB.observedDuringHandler);
            assertNotSame(executorA.executionThread, executorB.executionThread);
        }
    }

    // Test implementations
    
    static class TestEntity extends BaseDataEntity<UUID> implements Cloneable {
        private String name = "default";
        private boolean onCreateCalled = false;
        private boolean onUpdateCalled = false;
        private boolean onDeleteCalled = false;
        private boolean onLoadCalled = false;
        
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        
        public boolean isOnCreateCalled() { return onCreateCalled; }
        public boolean isOnUpdateCalled() { return onUpdateCalled; }
        public boolean isOnDeleteCalled() { return onDeleteCalled; }
        public boolean isOnLoadCalled() { return onLoadCalled; }
        
        @Override
        public void onCreate() {
            super.onCreate();
            this.onCreateCalled = true;
        }
        
        @Override
        public void onUpdate() {
            super.onUpdate();
            this.onUpdateCalled = true;
        }
        
        @Override
        public void onDelete() {
            super.onDelete();
            this.onDeleteCalled = true;
        }
        
        @Override
        public void onLoad() {
            super.onLoad();
            this.onLoadCalled = true;
        }
        
        @Override
        public boolean validate() {
            return name != null && !name.isEmpty();
        }
        
        @Override
        public List<String> getValidationErrors() {
            List<String> errors = new ArrayList<>();
            if (name == null || name.isEmpty()) {
                errors.add("Name is required");
            }
            return errors;
        }
    }
    
    static class TestLongEntity extends BaseDataEntity<Long> {
        private String value;
        
        public String getValue() { return value; }
        public void setValue(String value) { this.value = value; }
    }
    
    static class TestAuditableEntity extends AuditableDataEntity<UUID> {
        private String data;
        
        public String getData() { return data; }
        public void setData(String data) { this.data = data; }
        
        // Expose protected method for testing
        public UUID getCurrentUserForTest() {
            return AuditableDataEntity.getCurrentUser();
        }
        
        // Allow setting createdAt for testing
        public void setCreatedAt(LocalDateTime createdAt) {
            super.setCreatedAt(createdAt);
        }
    }
    
    /**
     * Simple entity without custom validation (uses default implementations).
     */
    static class SimpleEntity extends BaseDataEntity<UUID> {
        // Uses default validate() and getValidationErrors()
    }
    
    /**
     * Entity that supports cloning.
     */
    static class CloneableEntity extends BaseDataEntity<UUID> implements Cloneable {
        private String name;
        private int value;
        
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        
        public int getValue() { return value; }
        public void setValue(int value) { this.value = value; }
        
        @Override
        protected Object clone() throws CloneNotSupportedException {
            return super.clone();
        }
    }
    
    /**
     * Entity that does not support cloning (throws exception).
     */
    static class NonCloneableEntity extends BaseDataEntity<UUID> {
        @Override
        protected Object clone() throws CloneNotSupportedException {
            throw new CloneNotSupportedException("Cloning not supported");
        }
    }

    /**
     * Counting fixture shared by {@code SQLiteDataOperatorTest} and
     * {@code SimpleJsonDataOperatorTest} (02-08 Task 1) so both backends assert the same
     * hook-firing counts and order against the same entity shape.
     * <p>
     * Counters and order lists are {@code static} rather than per-instance: the relational
     * backend deserializes every returned row into a brand-new instance via Gson
     * ({@code AbstractRelationalDataOperator#getListHandler()}), which never runs a
     * constructor parameter through the object -- only its no-arg constructor and field
     * initializers -- so a shared list reference handed in via a constructor would be null on
     * every entity Gson produces. Static state is safe here because this project's Surefire
     * configuration has no {@code <parallel>} element (sequential test-class execution is the
     * default), and every consuming test calls {@link #resetCounters()} in its own
     * {@code @BeforeEach}/{@code @AfterEach}.
     */
    @Table("counting_auditable_entity")
    public static class CountingAuditableEntity extends AuditableDataEntity<String> {

        @Column(value = "label", type = "VARCHAR(255)")
        private String label;

        private static final AtomicInteger ON_CREATE_COUNT = new AtomicInteger();
        private static final AtomicInteger ON_UPDATE_COUNT = new AtomicInteger();
        private static final AtomicInteger ON_DELETE_COUNT = new AtomicInteger();
        private static final AtomicInteger ON_LOAD_COUNT = new AtomicInteger();

        private static final List<String> ON_CREATE_ORDER = Collections.synchronizedList(new ArrayList<>());
        private static final List<String> ON_UPDATE_ORDER = Collections.synchronizedList(new ArrayList<>());
        private static final List<String> ON_DELETE_ORDER = Collections.synchronizedList(new ArrayList<>());
        private static final List<String> ON_LOAD_ORDER = Collections.synchronizedList(new ArrayList<>());

        public String getLabel() {
            return label;
        }

        public void setLabel(String label) {
            this.label = label;
        }

        public static void resetCounters() {
            ON_CREATE_COUNT.set(0);
            ON_UPDATE_COUNT.set(0);
            ON_DELETE_COUNT.set(0);
            ON_LOAD_COUNT.set(0);
            ON_CREATE_ORDER.clear();
            ON_UPDATE_ORDER.clear();
            ON_DELETE_ORDER.clear();
            ON_LOAD_ORDER.clear();
        }

        public static int onCreateCount() {
            return ON_CREATE_COUNT.get();
        }

        public static int onUpdateCount() {
            return ON_UPDATE_COUNT.get();
        }

        public static int onDeleteCount() {
            return ON_DELETE_COUNT.get();
        }

        public static int onLoadCount() {
            return ON_LOAD_COUNT.get();
        }

        public static List<String> onCreateOrder() {
            return new ArrayList<>(ON_CREATE_ORDER);
        }

        public static List<String> onUpdateOrder() {
            return new ArrayList<>(ON_UPDATE_ORDER);
        }

        public static List<String> onDeleteOrder() {
            return new ArrayList<>(ON_DELETE_ORDER);
        }

        public static List<String> onLoadOrder() {
            return new ArrayList<>(ON_LOAD_ORDER);
        }

        @Override
        public void onCreate() {
            super.onCreate();
            ON_CREATE_COUNT.incrementAndGet();
            ON_CREATE_ORDER.add(getId());
        }

        @Override
        public void onUpdate() {
            super.onUpdate();
            ON_UPDATE_COUNT.incrementAndGet();
            ON_UPDATE_ORDER.add(getId());
        }

        @Override
        public void onDelete() {
            super.onDelete();
            ON_DELETE_COUNT.incrementAndGet();
            ON_DELETE_ORDER.add(getId());
        }

        @Override
        public void onLoad() {
            super.onLoad();
            ON_LOAD_COUNT.incrementAndGet();
            ON_LOAD_ORDER.add(getId());
        }
    }

    /**
     * 02-08 Task 3 fixture: a minimal {@code BaseCommandExecutor} whose handler records
     * {@link AuditableDataEntity#getCurrentUser()} as observed from inside the invocation, plus
     * the thread it ran on. {@code overlap} keeps both audit scopes active while the concurrent
     * handlers read their user.
     */
    @CmdTarget(CmdTarget.CmdTargetType.BOTH)
    @CmdExecutor(alias = {"probe"})
    public static class CurrentUserProbeExecutor extends BaseCommandExecutor {
        volatile UUID observedDuringHandler;
        volatile boolean invoked;
        volatile Thread executionThread;
        volatile boolean throwOnInvoke;
        CyclicBarrier overlap;
        private AssertionError overlapFailure;

        @Override
        protected void handleHelp(CommandSender sender) {
            // Not exercised by these tests.
        }

        @SuppressWarnings("PMD.AvoidThrowingRawExceptionTypes")
        private void probeBody() throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
            if (!awaitOverlap(deadline, "both handlers to enter their audit scopes")) {
                return;
            }
            UUID observed = AuditableDataEntity.getCurrentUser();
            if (!awaitOverlap(deadline, "both handlers to read their audit users before restoring their scopes")) {
                return;
            }
            observedDuringHandler = observed;
            invoked = true;
            executionThread = Thread.currentThread();
            if (throwOnInvoke) {
                throw new RuntimeException("boom - 02-08 current-user wrapper test");
            }
        }

        private boolean awaitOverlap(long deadline, String description) throws InterruptedException {
            if (overlap == null) {
                return true;
            }
            try {
                overlap.await(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
                return true;
            } catch (BrokenBarrierException | TimeoutException failure) {
                // Command dispatch catches handler exceptions. Surface the failure on the test thread.
                overlapFailure = new AssertionError("Command handler barrier failed waiting for " + description, failure);
                return false;
            }
        }

        private void assertOverlapCompleted() {
            if (overlapFailure != null) {
                throw overlapFailure;
            }
        }

        @CmdMapping(format = "")
        public void probe(CommandSender sender) throws InterruptedException {
            probeBody();
        }

        @CmdMapping(format = "async")
        @AsyncCommand(showProcessing = false, timeout = 0)
        public void probeAsync(CommandSender sender) throws InterruptedException {
            probeBody();
        }

        @CmdMapping(format = "runasync")
        @RunAsync
        public void probeRunAsync(CommandSender sender) throws InterruptedException {
            probeBody();
        }
    }
}
