package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.annotations.PlayerCache;
import com.ultikits.ultitools.annotations.PlayerCacheSaver;
import com.ultikits.ultitools.annotations.Scheduled;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.exceptions.PluginModuleException;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

@DisplayName("PlayerCacheManager Tests")
class PlayerCacheManagerTest {

    private PlayerCacheManager manager;

    @BeforeEach
    void setUp() {
        manager = new PlayerCacheManager();
    }

    static class TestService {
        @PlayerCache
        final Map<UUID, String> nameCache = new ConcurrentHashMap<>();

        final Map<UUID, Long> notAnnotated = new ConcurrentHashMap<>();
    }

    static class SavingService implements PlayerCacheSaver {
        @PlayerCache(saveBeforeRemove = true)
        final Map<UUID, String> dataCache = new ConcurrentHashMap<>();
        boolean saveCalled = false;
        UUID savedPlayer = null;

        @Override
        public void savePlayerData(UUID playerId) {
            saveCalled = true;
            savedPlayer = playerId;
        }
    }

    static class MissingSaverService extends TestService {
        @PlayerCache(saveBeforeRemove = true)
        final Map<UUID, String> unsavedCache = new HashMap<>();
    }

    static class MissingSaverChild extends MissingSaverService {
    }

    static class SavingChild extends MissingSaverService implements PlayerCacheSaver {
        UUID savedPlayer;
        boolean entryPresentDuringSave;

        @Override
        public void savePlayerData(UUID playerId) {
            savedPlayer = playerId;
            entryPresentDuringSave = unsavedCache.containsKey(playerId);
        }
    }

    static class BaseWithCache {
        @PlayerCache
        protected final Map<UUID, String> inheritedCache = new HashMap<>();
    }

    static class ChildBean extends BaseWithCache {
        @PlayerCache
        protected final Map<UUID, String> ownCache = new HashMap<>();
    }

    static class ShadowBase {
        @PlayerCache
        private final Map<UUID, String> cache = new HashMap<>();
    }

    static class ShadowChild extends ShadowBase {
        @PlayerCache
        protected final Map<UUID, String> cache = new HashMap<>();
    }

    static class SetCacheService {
        @PlayerCache
        final Set<UUID> notifiedPlayers = new HashSet<>();

        final Set<UUID> notAnnotatedSet = new HashSet<>();
    }

    static class ValueMapService {
        @PlayerCache
        final Map<String, UUID> serverLocks = new HashMap<>();

        final Map<String, UUID> notAnnotatedValueMap = new HashMap<>();
    }

    static class NestedKeyMapService {
        @PlayerCache
        final Map<UUID, Map<String, Long>> cooldowns = new HashMap<>();
    }

    static class UnsupportedShapeService {
        @PlayerCache
        final Map<String, String> badShape = new HashMap<>();
    }

    static class ValidatorLikeService {
        @PlayerCache
        final Map<UUID, String> state = new HashMap<>();
    }

    static class ExpiringService implements PlayerCacheManager.ExpiringPlayerCache {
        @PlayerCache
        final Map<UUID, String> state = new HashMap<>();
        int sweepCount = 0;

        @Override
        public void sweepExpired() {
            sweepCount++;
        }
    }

    static class NonExpiringService {
        @PlayerCache
        final Map<UUID, String> state = new HashMap<>();
    }

    static class ThrowingExpiringService implements PlayerCacheManager.ExpiringPlayerCache {
        @PlayerCache
        final Map<UUID, String> state = new HashMap<>();

        @Override
        public void sweepExpired() {
            throw new IllegalStateException("boom -- this participant always fails");
        }
    }

    static class ErrorExpiringService implements PlayerCacheManager.ExpiringPlayerCache {
        @PlayerCache
        final Map<UUID, String> state = new HashMap<>();

        @Override
        public void sweepExpired() {
            throw new NoClassDefFoundError("com/example/module/Gone");
        }
    }

    static class ExpiringWithDataService implements PlayerCacheManager.ExpiringPlayerCache {
        @PlayerCache
        final Map<UUID, Long> expiryTimestamps = new HashMap<>();

        @Override
        public void sweepExpired() {
            long now = System.currentTimeMillis();
            expiryTimestamps.values().removeIf(ts -> ts < now);
        }
    }

    static class CountingSavingService implements PlayerCacheSaver {
        @PlayerCache(saveBeforeRemove = true)
        final Map<UUID, String> state = new HashMap<>();
        int saveCount = 0;

        @Override
        public void savePlayerData(UUID playerId) {
            saveCount++;
        }
    }

    /**
     * Stubs {@link UltiTools#getInstance()} to return a mock whose
     * {@code getPluginManager().getPlayerCacheManager()} chain resolves to the given manager.
     * Mirrors the workaround {@code PluginManagerRegisterInstanceOrderingTest} and
     * {@code CooldownValidatorTest} both use for the same "UltiTools is a final JavaPlugin"
     * problem.
     */
    private static MockedStatic<UltiTools> stubLiveManager(PlayerCacheManager liveManager) {
        UltiTools mockUltiTools = mock(UltiTools.class);
        PluginManager mockPluginManager = mock(PluginManager.class);
        when(mockPluginManager.getPlayerCacheManager()).thenReturn(liveManager);
        when(mockUltiTools.getPluginManager()).thenReturn(mockPluginManager);

        MockedStatic<UltiTools> ultiToolsStatic = mockStatic(UltiTools.class);
        ultiToolsStatic.when(UltiTools::getInstance).thenReturn(mockUltiTools);
        return ultiToolsStatic;
    }

    @Nested
    @DisplayName("Bean Registration")
    class Registration {
        @Test
        @DisplayName("Registers bean with @PlayerCache field")
        void registersBeanWithAnnotation() {
            TestService service = new TestService();
            manager.registerBean(service);
            assertThat(manager.getTrackedBeanCount()).isEqualTo(1);
        }

        @Test
        @DisplayName("Refuses save-before-remove without a saver before tracking any fields")
        void refusesSaveBeforeRemoveWithoutSaver() {
            MissingSaverService service = new MissingSaverService();
            TestService healthy = new TestService();
            UUID playerId = UUID.randomUUID();
            service.nameCache.put(playerId, "cached");
            service.unsavedCache.put(playerId, "unsaved");
            healthy.nameCache.put(playerId, "healthy");
            manager.registerBean(healthy);

            assertThatThrownBy(() -> manager.registerBean(service))
                    .isInstanceOfSatisfying(PluginModuleException.class,
                            failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.INVALID_ARGUMENT))
                    .hasMessageContaining(MissingSaverService.class.getName())
                    .hasMessageContaining("unsavedCache")
                    .hasMessageContaining("saveBeforeRemove")
                    .hasMessageContaining("PlayerCacheSaver");

            assertThat(manager.getTrackedBeanCount()).isEqualTo(1);
            manager.onPlayerQuit(playerId);
            assertThat(service.nameCache).containsKey(playerId);
            assertThat(service.unsavedCache).containsKey(playerId);
            assertThat(healthy.nameCache).doesNotContainKey(playerId);
        }

        @Test
        @DisplayName("Refuses inherited save declarations and names both bean and declaring class")
        void refusesInheritedSaveBeforeRemoveWithoutSaver() {
            assertThatThrownBy(() -> manager.registerBean(new MissingSaverChild()))
                    .isInstanceOfSatisfying(PluginModuleException.class,
                            failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.INVALID_ARGUMENT))
                    .hasMessageContaining(MissingSaverChild.class.getName())
                    .hasMessageContaining(MissingSaverService.class.getName())
                    .hasMessageContaining("unsavedCache")
                    .hasMessageContaining("PlayerCacheSaver");
            assertThat(manager.getTrackedBeanCount()).isZero();
        }

        @Test
        @DisplayName("Accepts inherited save fields when the concrete bean supplies the saver")
        void acceptsInheritedSaveWhenChildImplementsSaver() {
            SavingChild service = new SavingChild();
            UUID playerId = UUID.randomUUID();
            service.unsavedCache.put(playerId, "unsaved");
            manager.registerBean(service);

            manager.onPlayerQuit(playerId);

            assertThat(service.savedPlayer).isEqualTo(playerId);
            assertThat(service.entryPresentDuringSave).isTrue();
            assertThat(service.unsavedCache).doesNotContainKey(playerId);
        }

        @Test
        @DisplayName("The live registration entry point also refuses a missing saver")
        void liveRegistrationRefusesMissingSaver() {
            try (MockedStatic<UltiTools> ignored = stubLiveManager(manager)) {
                assertThatThrownBy(() -> PlayerCacheManager.tryRegister(new MissingSaverService()))
                        .isInstanceOfSatisfying(PluginModuleException.class,
                                failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.INVALID_ARGUMENT))
                        .hasMessageContaining("unsavedCache")
                        .hasMessageContaining("PlayerCacheSaver");
            }
            assertThat(manager.getTrackedBeanCount()).isZero();
        }

        @Test
        @DisplayName("Ignores bean without @PlayerCache fields")
        void ignoresBeanWithoutAnnotation() {
            Object plainBean = new Object();
            manager.registerBean(plainBean);
            assertThat(manager.getTrackedBeanCount()).isEqualTo(0);
        }
    }

    @Nested
    @DisplayName("Player Quit Cleanup")
    class Cleanup {
        @Test
        void aBeanWithSeveralSaveMarkedFieldsIsStillCleanedFieldByField() {
            class TwoCaches implements PlayerCacheSaver {
                @PlayerCache(saveBeforeRemove = true) final Map<UUID, String> first = new HashMap<>();
                @PlayerCache(saveBeforeRemove = true) final Map<UUID, String> second = new HashMap<>();
                int calls;
                int writes;

                @Override public void savePlayerData(UUID id) {
                    calls++;
                    if (first.containsKey(id) && second.containsKey(id)) writes++;
                }
            }
            var bean = new TwoCaches();
            var player = UUID.randomUUID();
            bean.first.put(player, "first");
            bean.second.put(player, "second");
            manager.registerBean(bean);
            manager.onPlayerQuit(player);
            assertThat(bean.calls).isEqualTo(2);
            assertThat(bean.writes).isOne();
            assertThat(bean.first).isEmpty();
            assertThat(bean.second).isEmpty();
        }

        @Test
        @DisplayName("Removes player UUID from annotated map on quit")
        void removesFromAnnotatedMap() {
            TestService service = new TestService();
            UUID playerUuid = UUID.randomUUID();
            service.nameCache.put(playerUuid, "Alice");
            service.notAnnotated.put(playerUuid, 100L);

            manager.registerBean(service);
            manager.onPlayerQuit(playerUuid);

            assertThat(service.nameCache).doesNotContainKey(playerUuid);
            assertThat(service.notAnnotated).containsKey(playerUuid);
        }

        @Test
        @DisplayName("Calls savePlayerData before removing when saveBeforeRemove=true")
        void callsSaveBeforeRemove() {
            SavingService service = new SavingService();
            UUID playerUuid = UUID.randomUUID();
            service.dataCache.put(playerUuid, "data");

            manager.registerBean(service);
            manager.onPlayerQuit(playerUuid);

            assertThat(service.saveCalled).isTrue();
            assertThat(service.savedPlayer).isEqualTo(playerUuid);
            assertThat(service.dataCache).doesNotContainKey(playerUuid);
        }

        @Test
        @DisplayName("Does not call savePlayerData when saveBeforeRemove=false")
        void doesNotCallSaveForDefault() {
            TestService service = new TestService();
            UUID playerUuid = UUID.randomUUID();
            service.nameCache.put(playerUuid, "Bob");

            manager.registerBean(service);
            manager.onPlayerQuit(playerUuid);

            assertThat(service.nameCache).doesNotContainKey(playerUuid);
        }
    }

    @Nested
    @DisplayName("Unregistration")
    class Unregistration {
        @Test
        @DisplayName("Unregisters bean and stops tracking")
        void unregisterBean() {
            TestService service = new TestService();
            manager.registerBean(service);
            assertThat(manager.getTrackedBeanCount()).isEqualTo(1);

            manager.unregisterBean(service);
            assertThat(manager.getTrackedBeanCount()).isEqualTo(0);
        }
    }

    @Nested
    @DisplayName("Inherited field scanning")
    class InheritedFields {

        @Test
        @DisplayName("Should track @PlayerCache fields declared on a superclass")
        void shouldTrackInheritedField() {
            PlayerCacheManager testManager = new PlayerCacheManager();
            ChildBean bean = new ChildBean();
            UUID player = UUID.randomUUID();
            bean.inheritedCache.put(player, "inherited");
            bean.ownCache.put(player, "own");

            testManager.registerBean(bean);
            testManager.onPlayerQuit(player);

            assertThat(bean.ownCache).isEmpty();
            assertThat(bean.inheritedCache).isEmpty();
        }

        @Test
        @DisplayName("Should count a bean once even when fields come from several levels")
        void shouldCountBeanOnce() {
            PlayerCacheManager testManager = new PlayerCacheManager();
            testManager.registerBean(new ChildBean());
            assertThat(testManager.getTrackedBeanCount()).isEqualTo(1);
        }
    }

    @Nested
    @DisplayName("Field shadowing (same-name fields in hierarchy)")
    class FieldShadowing {

        @Test
        @DisplayName("Should clean both parent and child @PlayerCache fields when shadowed by same name")
        @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
        void shouldCleanBothShadowedFields() throws NoSuchFieldException, IllegalAccessException {
            PlayerCacheManager testManager = new PlayerCacheManager();
            ShadowChild bean = new ShadowChild();
            UUID player = UUID.randomUUID();

            // Access parent's private field via reflection to populate both caches
            Field baseField = ShadowBase.class.getDeclaredField("cache");
            baseField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<UUID, String> parentCache = (Map<UUID, String>) baseField.get(bean);
            parentCache.put(player, "parent");

            // Access child's field to populate its cache
            Field childField = ShadowChild.class.getDeclaredField("cache");
            childField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<UUID, String> childCache = (Map<UUID, String>) childField.get(bean);
            childCache.put(player, "child");

            testManager.registerBean(bean);
            testManager.onPlayerQuit(player);

            // Both maps must be empty; if de-duplication by field name is added, parent cache
            // would not be cleaned
            assertThat(parentCache).withFailMessage("parent cache (from ShadowBase) must be cleaned").isEmpty();
            assertThat(childCache).withFailMessage("child cache (from ShadowChild) must be cleaned").isEmpty();
        }
    }

    @Nested
    @DisplayName("Field shape support (D-03)")
    class FieldShapeSupport {

        @Test
        @DisplayName("Sweeps a @PlayerCache Set<UUID> field on quit")
        void sweepsSetOfUuid() {
            SetCacheService service = new SetCacheService();
            UUID playerUuid = UUID.randomUUID();
            UUID otherUuid = UUID.randomUUID();
            service.notifiedPlayers.add(playerUuid);
            service.notifiedPlayers.add(otherUuid);
            service.notAnnotatedSet.add(playerUuid);

            manager.registerBean(service);
            manager.onPlayerQuit(playerUuid);

            assertThat(service.notifiedPlayers).doesNotContain(playerUuid).contains(otherUuid);
            assertThat(service.notAnnotatedSet).contains(playerUuid);
        }

        @Test
        @DisplayName("Sweeps a @PlayerCache value-side Map<String, UUID> field on quit, leaving other players' entries")
        void sweepsValueSideUuidMap() {
            ValueMapService service = new ValueMapService();
            UUID playerUuid = UUID.randomUUID();
            UUID otherUuid = UUID.randomUUID();
            service.serverLocks.put("cmd.teleport", playerUuid);
            service.serverLocks.put("cmd.home", otherUuid);
            service.notAnnotatedValueMap.put("cmd.teleport", playerUuid);

            manager.registerBean(service);
            manager.onPlayerQuit(playerUuid);

            assertThat(service.serverLocks).doesNotContainValue(playerUuid);
            assertThat(service.serverLocks).containsValue(otherUuid);
            assertThat(service.notAnnotatedValueMap).containsValue(playerUuid);
        }

        @Test
        @DisplayName("Existing key-side Map<UUID, ?> sweep still removes the quitting player's entry (no regression)")
        void keepsKeySideMapBehavior() {
            TestService service = new TestService();
            UUID playerUuid = UUID.randomUUID();
            service.nameCache.put(playerUuid, "Alice");

            manager.registerBean(service);
            manager.onPlayerQuit(playerUuid);

            assertThat(service.nameCache).doesNotContainKey(playerUuid);
        }

        @Test
        @DisplayName("Sweeps a nested Map<UUID, Map<String, Long>> field's outer entry wholesale")
        void sweepsNestedKeySideMap() {
            NestedKeyMapService service = new NestedKeyMapService();
            UUID playerUuid = UUID.randomUUID();
            Map<String, Long> inner = new HashMap<>();
            inner.put("cmd.home", System.currentTimeMillis() + 60_000L);
            service.cooldowns.put(playerUuid, inner);

            manager.registerBean(service);
            manager.onPlayerQuit(playerUuid);

            assertThat(service.cooldowns).doesNotContainKey(playerUuid);
        }

        @Test
        @DisplayName("Refuses registration of an unsupported @PlayerCache field shape, naming class/field/supported shapes")
        void refusesUnsupportedFieldShape() {
            UnsupportedShapeService service = new UnsupportedShapeService();

            assertThatThrownBy(() -> manager.registerBean(service))
                    .isInstanceOf(PluginModuleException.class)
                    .hasMessageContaining(UnsupportedShapeService.class.getName())
                    .hasMessageContaining("badShape")
                    .hasMessageContaining("Map<UUID")
                    .hasMessageContaining("Set<UUID");

            assertThat(manager.getTrackedBeanCount()).isEqualTo(0);
        }

        @Test
        @DisplayName("Leaves an unannotated field untouched on quit regardless of its shape")
        void leavesUnannotatedFieldsUntouched() {
            SetCacheService setService = new SetCacheService();
            ValueMapService valueMapService = new ValueMapService();
            UUID playerUuid = UUID.randomUUID();
            setService.notAnnotatedSet.add(playerUuid);
            valueMapService.notAnnotatedValueMap.put("cmd.teleport", playerUuid);

            manager.registerBean(setService);
            manager.registerBean(valueMapService);
            manager.onPlayerQuit(playerUuid);

            assertThat(setService.notAnnotatedSet).contains(playerUuid);
            assertThat(valueMapService.notAnnotatedValueMap).containsValue(playerUuid);
        }
    }

    @Nested
    @DisplayName("Non-bean instance registration (D-03)")
    class NonBeanRegistration {

        @Test
        @DisplayName("tryRegister registers a new-ed, non-bean object; it is swept on quit")
        void tryRegisterRegistersAndSweeps() {
            ValidatorLikeService service = new ValidatorLikeService();
            UUID playerUuid = UUID.randomUUID();
            service.state.put(playerUuid, "value");

            try (MockedStatic<UltiTools> ignored = stubLiveManager(manager)) {
                PlayerCacheManager.tryRegister(service);
            }

            assertThat(manager.getTrackedBeanCount()).isEqualTo(1);
            manager.onPlayerQuit(playerUuid);
            assertThat(service.state).doesNotContainKey(playerUuid);
        }

        @Test
        @DisplayName("tryRegister does not throw when UltiTools.getInstance() is null; a bare new MyCommand() must not fail")
        void tryRegisterToleratesNullCoreInstance() {
            ValidatorLikeService service = new ValidatorLikeService();

            try (MockedStatic<UltiTools> ultiToolsStatic = mockStatic(UltiTools.class)) {
                ultiToolsStatic.when(UltiTools::getInstance).thenReturn(null);

                assertThatCode(() -> PlayerCacheManager.tryRegister(service))
                        .doesNotThrowAnyException();
            }

            // Nothing reachable from this test was touched -- the outer per-test manager was
            // never given to the static resolver, so it must still show zero tracked beans.
            assertThat(manager.getTrackedBeanCount()).isEqualTo(0);
        }

        @Test
        @DisplayName("A registration attempt made while the core plugin was unavailable succeeds on a later attempt")
        void tryRegisterSucceedsOnLaterAttemptOnceAvailable() {
            ValidatorLikeService service = new ValidatorLikeService();

            try (MockedStatic<UltiTools> ultiToolsStatic = mockStatic(UltiTools.class)) {
                ultiToolsStatic.when(UltiTools::getInstance).thenReturn(null);
                PlayerCacheManager.tryRegister(service);
            }
            assertThat(manager.getTrackedBeanCount()).isEqualTo(0);

            try (MockedStatic<UltiTools> ignored = stubLiveManager(manager)) {
                PlayerCacheManager.tryRegister(service);
            }
            assertThat(manager.getTrackedBeanCount()).isEqualTo(1);
        }

        @Test
        @DisplayName("Registering the same instance twice yields one tracked entry and one sweep per quit")
        void tryRegisterIsIdempotentPerInstance() {
            CountingSavingService service = new CountingSavingService();
            UUID playerUuid = UUID.randomUUID();
            service.state.put(playerUuid, "value");

            try (MockedStatic<UltiTools> ignored = stubLiveManager(manager)) {
                PlayerCacheManager.tryRegister(service);
                PlayerCacheManager.tryRegister(service);
            }

            assertThat(manager.getTrackedBeanCount()).isEqualTo(1);
            manager.onPlayerQuit(playerUuid);
            assertThat(service.saveCount)
                    .withFailMessage("savePlayerData must fire exactly once per quit, not once per duplicate registration")
                    .isEqualTo(1);
        }

        @Test
        @DisplayName("tryUnregister stops sweeping and releases the reference")
        void tryUnregisterReleasesReference() {
            ValidatorLikeService service = new ValidatorLikeService();
            UUID playerUuid = UUID.randomUUID();
            service.state.put(playerUuid, "value");
            int baseline = manager.getTrackedBeanCount();

            try (MockedStatic<UltiTools> ignored = stubLiveManager(manager)) {
                PlayerCacheManager.tryRegister(service);
                assertThat(manager.getTrackedBeanCount()).isEqualTo(baseline + 1);

                PlayerCacheManager.tryUnregister(service);
            }

            assertThat(manager.getTrackedBeanCount()).isEqualTo(baseline);
            manager.onPlayerQuit(playerUuid);
            assertThat(service.state)
                    .withFailMessage("an unregistered instance must not be swept on a later quit")
                    .containsKey(playerUuid);
        }

        @Test
        @DisplayName("Two distinct instances of the same class are tracked and unregistered independently")
        void distinctInstancesAreTrackedIndependently() {
            ValidatorLikeService first = new ValidatorLikeService();
            ValidatorLikeService second = new ValidatorLikeService();
            UUID playerUuid = UUID.randomUUID();
            first.state.put(playerUuid, "first");
            second.state.put(playerUuid, "second");

            try (MockedStatic<UltiTools> ignored = stubLiveManager(manager)) {
                PlayerCacheManager.tryRegister(first);
                PlayerCacheManager.tryRegister(second);
                assertThat(manager.getTrackedBeanCount()).isEqualTo(2);

                PlayerCacheManager.tryUnregister(first);
            }

            assertThat(manager.getTrackedBeanCount()).isEqualTo(1);
            manager.onPlayerQuit(playerUuid);
            assertThat(first.state)
                    .withFailMessage("unregistering one instance must not affect the other")
                    .containsKey(playerUuid);
            assertThat(second.state).doesNotContainKey(playerUuid);
        }
    }

    @Nested
    @DisplayName("Time-based expiry sweep on @Scheduled (D-03)")
    class ExpirySweep {

        @Test
        @DisplayName("Invokes a registered ExpiringPlayerCache's hook with no player online and no quit event")
        void invokesRegisteredExpiryHook() {
            ExpiringService service = new ExpiringService();
            manager.registerBean(service);

            manager.sweepExpiredEntries();

            assertThat(service.sweepCount).isEqualTo(1);
        }

        @Test
        @DisplayName("Does not disturb a registered object that exposes no expiry hook")
        void leavesNonExpiringObjectUndisturbed() {
            NonExpiringService service = new NonExpiringService();
            UUID playerUuid = UUID.randomUUID();
            service.state.put(playerUuid, "value");
            manager.registerBean(service);

            manager.sweepExpiredEntries();

            assertThat(service.state).containsKey(playerUuid);
        }

        @Test
        @DisplayName("One participant's hook throwing does not prevent the others from running in the same pass")
        void isolatesOneParticipantsFailure() {
            ThrowingExpiringService failing = new ThrowingExpiringService();
            ExpiringService healthy = new ExpiringService();
            manager.registerBean(failing);
            manager.registerBean(healthy);

            assertThatCode(() -> manager.sweepExpiredEntries()).doesNotThrowAnyException();

            assertThat(healthy.sweepCount).isEqualTo(1);
        }

        @Test
        @DisplayName("One participant's hook throwing an Error does not prevent the others from running (#643 class sweep)")
        void isolatesOneParticipantsError() {
            ErrorExpiringService failing = new ErrorExpiringService();
            ExpiringService healthy = new ExpiringService();
            manager.registerBean(failing);
            manager.registerBean(healthy);

            assertThatCode(() -> manager.sweepExpiredEntries()).doesNotThrowAnyException();

            assertThat(healthy.sweepCount).isEqualTo(1);
        }

        @Test
        @DisplayName("Running the sweep twice with no intervening state change is idempotent")
        void isIdempotentAcrossConsecutivePasses() {
            ExpiringWithDataService service = new ExpiringWithDataService();
            UUID expired = UUID.randomUUID();
            UUID stillValid = UUID.randomUUID();
            service.expiryTimestamps.put(expired, System.currentTimeMillis() - 60_000L);
            service.expiryTimestamps.put(stillValid, System.currentTimeMillis() + 60_000L);
            manager.registerBean(service);

            manager.sweepExpiredEntries();
            assertThat(service.expiryTimestamps).doesNotContainKey(expired).containsKey(stillValid);

            assertThatCode(() -> manager.sweepExpiredEntries()).doesNotThrowAnyException();
            assertThat(service.expiryTimestamps)
                    .withFailMessage("a second pass must remove nothing further")
                    .doesNotContainKey(expired)
                    .containsKey(stillValid);
        }

        @Test
        @DisplayName("An object unregistered between two passes is not visited by the second")
        void skipsAnObjectUnregisteredBetweenPasses() {
            ExpiringService service = new ExpiringService();
            manager.registerBean(service);

            manager.sweepExpiredEntries();
            assertThat(service.sweepCount).isEqualTo(1);

            manager.unregisterBean(service);
            manager.sweepExpiredEntries();

            assertThat(service.sweepCount)
                    .withFailMessage("an unregistered object must not be visited by a later pass")
                    .isEqualTo(1);
        }

        @Test
        @DisplayName("sweepExpiredEntries is a void, no-arg @Scheduled method")
        void isProperlyScheduled() throws NoSuchMethodException {
            Method method = PlayerCacheManager.class.getDeclaredMethod("sweepExpiredEntries");

            assertThat(method.getReturnType()).isEqualTo(void.class);
            assertThat(method.getParameterCount()).isEqualTo(0);

            Scheduled scheduled = method.getAnnotation(Scheduled.class);
            assertThat(scheduled)
                    .withFailMessage("sweepExpiredEntries must be driven by the framework's own @Scheduled mechanism")
                    .isNotNull();
            assertThat(scheduled.period())
                    .withFailMessage("period must be a positive, repeating interval, not a one-shot delayed task")
                    .isPositive();
        }
    }

    /**
     * Throws a checked exception without declaring it, as Lombok {@code @SneakyThrows} or a
     * Kotlin saver does.
     */
    @SuppressWarnings("unchecked")
    static <T extends Throwable> void sneakyThrow(Throwable failure) throws T {
        throw (T) failure;
    }

    /** A saver that throws an undeclared checked IOException. */
    static class SneakySaverService implements PlayerCacheSaver {
        @PlayerCache(saveBeforeRemove = true)
        final Map<UUID, String> sessionCache = new HashMap<>();

        @Override
        public void savePlayerData(UUID playerId) {
            PlayerCacheManagerTest.<RuntimeException>sneakyThrow(new IOException("disk full"));
        }
    }

    /** A field whose map throws an undeclared checked IOException on removal. */
    static class SneakyRemovalService {
        @PlayerCache
        final Map<UUID, String> cache = new HashMap<UUID, String>() {
            private static final long serialVersionUID = 1L;

            @Override
            public String remove(Object key) {
                PlayerCacheManagerTest.<RuntimeException>sneakyThrow(new IOException("disk full"));
                return null;
            }
        };
    }

    /** A saver that runs a hook during its save, to register or unregister tracked objects. */
    static class ReentrantSaverService implements PlayerCacheSaver {
        @PlayerCache(saveBeforeRemove = true)
        final Map<UUID, String> state = new HashMap<>();
        Runnable onSave = () -> { };

        @Override
        public void savePlayerData(UUID playerId) {
            onSave.run();
        }
    }

    /** A saver whose save always fails, as a module's database write does when the store is down. */
    static class FailingSaverService implements PlayerCacheSaver {
        @PlayerCache(saveBeforeRemove = true)
        final Map<UUID, String> sessionCache = new HashMap<>();
        int saveAttempts = 0;

        @Override
        public void savePlayerData(UUID playerId) {
            saveAttempts++;
            throw new IllegalStateException("database unavailable");
        }
    }

    /** A saver whose save fails with an Error, as a module whose classes are gone does. */
    static class ErrorSaverService implements PlayerCacheSaver {
        @PlayerCache(saveBeforeRemove = true)
        final Map<UUID, String> sessionCache = new HashMap<>();

        @Override
        public void savePlayerData(UUID playerId) {
            throw new NoClassDefFoundError("com/example/module/Gone");
        }
    }

    /** One bean, two save-before-remove fields, so its saver runs (and fails) once per field. */
    static class TwoFieldFailingSaverService implements PlayerCacheSaver {
        @PlayerCache(saveBeforeRemove = true)
        final Map<UUID, String> first = new HashMap<>();
        @PlayerCache(saveBeforeRemove = true)
        final Set<UUID> second = new HashSet<>();

        @Override
        public void savePlayerData(UUID playerId) {
            throw new IllegalStateException("database unavailable");
        }
    }

    /** A field whose map refuses removal, so the sweep itself throws. */
    static class UnremovableCacheService {
        @PlayerCache
        Map<UUID, String> frozen = new HashMap<>();
    }

    @Nested
    @DisplayName("Player quit cleanup isolates one entry's failure (#643)")
    class QuitIsolation {

        private final List<LogRecord> records = new ArrayList<>();
        private Logger managerLogger;
        private Handler capture;

        @BeforeEach
        void captureLog() {
            managerLogger = Logger.getLogger(PlayerCacheManager.class.getName());
            capture = new Handler() {
                @Override
                public void publish(LogRecord logRecord) {
                    records.add(logRecord);
                }

                @Override
                public void flush() {
                    // nothing buffered
                }

                @Override
                public void close() {
                    // nothing to release
                }
            };
            managerLogger.addHandler(capture);
        }

        @AfterEach
        void releaseLog() {
            managerLogger.removeHandler(capture);
        }

        private List<LogRecord> failureRecords() {
            List<LogRecord> failures = new ArrayList<>();
            for (LogRecord logRecord : records) {
                if (logRecord.getLevel().intValue() >= Level.WARNING.intValue()) {
                    failures.add(logRecord);
                }
            }
            return failures;
        }

        @Test
        @DisplayName("A throwing saver does not stop the save and sweep of every later bean")
        void laterBeansAreStillSavedAndSwept() {
            FailingSaverService failing = new FailingSaverService();
            SavingService saving = new SavingService();
            TestService plain = new TestService();
            UUID quitting = UUID.randomUUID();
            UUID stayer = UUID.randomUUID();
            failing.sessionCache.put(quitting, "a");
            failing.sessionCache.put(stayer, "keep");
            saving.dataCache.put(quitting, "b");
            plain.nameCache.put(quitting, "c");
            plain.nameCache.put(stayer, "keep");
            manager.registerBean(failing);
            manager.registerBean(saving);
            manager.registerBean(plain);

            assertThatCode(() -> manager.onPlayerQuit(quitting)).doesNotThrowAnyException();

            assertThat(failing.saveAttempts).isEqualTo(1);
            assertThat(saving.saveCalled).isTrue();
            assertThat(saving.savedPlayer).isEqualTo(quitting);
            assertThat(saving.dataCache).doesNotContainKey(quitting);
            assertThat(plain.nameCache).doesNotContainKey(quitting).containsKey(stayer);
        }

        @Test
        @DisplayName("The failing field's own entry is removed anyway: save-before-remove orders, it does not condition")
        void failingFieldEntryIsStillRemoved() {
            FailingSaverService failing = new FailingSaverService();
            UUID quitting = UUID.randomUUID();
            UUID stayer = UUID.randomUUID();
            failing.sessionCache.put(quitting, "a");
            failing.sessionCache.put(stayer, "keep");
            manager.registerBean(failing);

            manager.onPlayerQuit(quitting);

            assertThat(failing.sessionCache).doesNotContainKey(quitting).containsKey(stayer);
        }

        @Test
        @DisplayName("A throwing saver logs one WARNING naming the bean class, the field and the player")
        void failureIsLoggedOnceWithBeanFieldAndPlayer() {
            FailingSaverService failing = new FailingSaverService();
            UUID quitting = UUID.randomUUID();
            failing.sessionCache.put(quitting, "a");
            manager.registerBean(failing);

            manager.onPlayerQuit(quitting);

            List<LogRecord> failures = failureRecords();
            assertThat(failures).hasSize(1);
            LogRecord logged = failures.get(0);
            assertThat(logged.getLevel()).isEqualTo(Level.WARNING);
            assertThat(logged.getMessage())
                    .contains(FailingSaverService.class.getName())
                    .contains("sessionCache")
                    .contains(quitting.toString());
            assertThat(logged.getThrown()).isInstanceOf(IllegalStateException.class)
                    .hasMessage("database unavailable");
        }

        @Test
        @DisplayName("Every save-before-remove field of a bean whose saver throws is still swept")
        void everyFieldOfAFailingBeanIsSwept() {
            TwoFieldFailingSaverService failing = new TwoFieldFailingSaverService();
            UUID quitting = UUID.randomUUID();
            failing.first.put(quitting, "a");
            failing.second.add(quitting);
            manager.registerBean(failing);

            assertThatCode(() -> manager.onPlayerQuit(quitting)).doesNotThrowAnyException();

            assertThat(failing.first).doesNotContainKey(quitting);
            assertThat(failing.second).doesNotContain(quitting);
            assertThat(failureRecords()).hasSize(2);
        }

        @Test
        @DisplayName("A sweep that throws does not stop the sweep of every later bean")
        void throwingSweepIsIsolated() {
            UnremovableCacheService unremovable = new UnremovableCacheService();
            UUID quitting = UUID.randomUUID();
            Map<UUID, String> frozen = new HashMap<>();
            frozen.put(quitting, "a");
            unremovable.frozen = Collections.unmodifiableMap(frozen);
            TestService plain = new TestService();
            plain.nameCache.put(quitting, "c");
            manager.registerBean(unremovable);
            manager.registerBean(plain);

            assertThatCode(() -> manager.onPlayerQuit(quitting)).doesNotThrowAnyException();

            assertThat(plain.nameCache).doesNotContainKey(quitting);
            List<LogRecord> failures = failureRecords();
            assertThat(failures).hasSize(1);
            assertThat(failures.get(0).getMessage())
                    .contains(UnremovableCacheService.class.getName())
                    .contains("frozen")
                    .contains(quitting.toString());
            assertThat(failures.get(0).getThrown()).isInstanceOf(UnsupportedOperationException.class);
        }

        @Test
        @DisplayName("An Error from a saver is contained like an exception, as module unload steps contain it")
        void errorFromSaverIsIsolated() {
            ErrorSaverService failing = new ErrorSaverService();
            TestService plain = new TestService();
            UUID quitting = UUID.randomUUID();
            failing.sessionCache.put(quitting, "a");
            plain.nameCache.put(quitting, "c");
            manager.registerBean(failing);
            manager.registerBean(plain);

            assertThatCode(() -> manager.onPlayerQuit(quitting)).doesNotThrowAnyException();

            assertThat(failing.sessionCache).doesNotContainKey(quitting);
            assertThat(plain.nameCache).doesNotContainKey(quitting);
            assertThat(failureRecords()).hasSize(1);
            assertThat(failureRecords().get(0).getThrown()).isInstanceOf(NoClassDefFoundError.class);
        }

        @Test
        @DisplayName("An undeclared checked exception from a saver is contained and later beans are still swept")
        void sneakyCheckedExceptionFromSaverIsIsolated() {
            SneakySaverService sneaky = new SneakySaverService();
            TestService plain = new TestService();
            UUID quitting = UUID.randomUUID();
            sneaky.sessionCache.put(quitting, "a");
            plain.nameCache.put(quitting, "c");
            manager.registerBean(sneaky);
            manager.registerBean(plain);

            assertThatCode(() -> manager.onPlayerQuit(quitting)).doesNotThrowAnyException();

            assertThat(sneaky.sessionCache).doesNotContainKey(quitting);
            assertThat(plain.nameCache).doesNotContainKey(quitting);
            List<LogRecord> failures = failureRecords();
            assertThat(failures).hasSize(1);
            assertThat(failures.get(0).getThrown()).isInstanceOf(IOException.class).hasMessage("disk full");
        }

        @Test
        @DisplayName("An undeclared checked exception from a removal is contained and later beans are still swept")
        void sneakyCheckedExceptionFromRemovalIsIsolated() {
            SneakyRemovalService sneaky = new SneakyRemovalService();
            TestService plain = new TestService();
            UUID quitting = UUID.randomUUID();
            plain.nameCache.put(quitting, "c");
            manager.registerBean(sneaky);
            manager.registerBean(plain);

            assertThatCode(() -> manager.onPlayerQuit(quitting)).doesNotThrowAnyException();

            assertThat(plain.nameCache).doesNotContainKey(quitting);
            List<LogRecord> failures = failureRecords();
            assertThat(failures).hasSize(1);
            assertThat(failures.get(0).getThrown()).isInstanceOf(IOException.class);
        }

        @Test
        @DisplayName("A saver that registers a bean during the quit does not stop the sweep of later beans")
        void registrationDuringQuitIsTolerated() {
            ReentrantSaverService reentrant = new ReentrantSaverService();
            TestService plain = new TestService();
            TestService late = new TestService();
            reentrant.onSave = () -> manager.registerBean(late);
            UUID quitting = UUID.randomUUID();
            reentrant.state.put(quitting, "a");
            plain.nameCache.put(quitting, "c");
            manager.registerBean(reentrant);
            manager.registerBean(plain);

            assertThatCode(() -> manager.onPlayerQuit(quitting)).doesNotThrowAnyException();

            assertThat(reentrant.state).doesNotContainKey(quitting);
            assertThat(plain.nameCache).doesNotContainKey(quitting);
            assertThat(manager.getTrackedBeanCount()).isEqualTo(3);
            assertThat(failureRecords()).isEmpty();
        }

        @Test
        @DisplayName("A saver that unregisters a bean during the quit does not stop the sweep of later beans")
        void unregistrationDuringQuitIsTolerated() {
            ReentrantSaverService reentrant = new ReentrantSaverService();
            TestService removed = new TestService();
            TestService plain = new TestService();
            reentrant.onSave = () -> manager.unregisterBean(removed);
            UUID quitting = UUID.randomUUID();
            reentrant.state.put(quitting, "a");
            plain.nameCache.put(quitting, "c");
            manager.registerBean(reentrant);
            manager.registerBean(removed);
            manager.registerBean(plain);

            assertThatCode(() -> manager.onPlayerQuit(quitting)).doesNotThrowAnyException();

            assertThat(plain.nameCache).doesNotContainKey(quitting);
            assertThat(manager.getTrackedBeanCount()).isEqualTo(2);
            assertThat(failureRecords()).isEmpty();
        }

        @Test
        @DisplayName("A quit with no failure logs nothing at WARNING or above")
        void cleanQuitLogsNothing() {
            SavingService saving = new SavingService();
            UUID quitting = UUID.randomUUID();
            saving.dataCache.put(quitting, "b");
            manager.registerBean(saving);

            manager.onPlayerQuit(quitting);

            assertThat(saving.dataCache).doesNotContainKey(quitting);
            assertThat(failureRecords()).isEmpty();
        }
    }
}
