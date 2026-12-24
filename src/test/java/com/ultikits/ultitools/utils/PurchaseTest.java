package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.scheduling.NotRunReason;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.TaskContext;
import com.ultikits.ultitools.scheduling.TaskHandle;
import com.ultikits.ultitools.scheduling.internal.PaperBackend;
import com.ultikits.ultitools.scheduling.internal.PaperSchedulerEngine;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import net.milkbowl.vault.economy.EconomyResponse.ResponseType;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.ServicePriority;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

@Timeout(30)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class PurchaseTest {
    private final List<LogRecord> logged = new ArrayList<>();
    private final List<String> events = new ArrayList<>();
    private ServerMock server;
    private Plugin vault;
    private PlayerMock player;
    private Economy economy;
    private double balance = 100;
    private PaperSchedulerEngine engine;
    private Scheduler scheduler;

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock();
        Logger logger = recordingLogger();
        TestHelper.mockUltiToolsInstance(ultiTools -> when(ultiTools.getLogger()).thenReturn(logger));
        EconomyUtils.reset();
        vault = MockBukkit.createMockPlugin("Vault");
        player = server.addPlayer("Buyer");
        economy = register("Main Economy", ServicePriority.Normal);
        engine = new PaperSchedulerEngine(vault, logger, PaperBackend.live(vault));
        scheduler = engine.newOwner("Shop");
    }

    @AfterEach
    void tearDown() {
        EconomyUtils.reset();
        MockBukkitHelper.safeUnmock();
    }

    @Test
    void chargesAtOnceAndDeliversOnceOnTheNextTick() {
        CompletableFuture<PurchaseResult> result = buy(FailedDelivery.REFUND, () -> events.add("delivered"));
        assertThat(balance).isEqualTo(70);
        assertThat(events).isEmpty();
        assertThat(result).isNotDone();

        server.getScheduler().performTicks(5);
        assertThat(result).isCompletedWithValue(PurchaseResult.DELIVERED);
        assertThat(events).containsExactly("delivered");
        assertThat(balance).isEqualTo(70);
        engine.retire(scheduler);
        assertThat(balance).isEqualTo(70);
        assertThat(logged).isEmpty();
    }

    @Test
    void declinesWithoutTakingOrDeliveringAnything() {
        balance = 29;
        assertDeclined();
        balance = 100;
        when(economy.withdrawPlayer(any(OfflinePlayer.class), anyDouble()))
                .thenReturn(new EconomyResponse(0, 100, ResponseType.FAILURE, "frozen"));
        assertDeclined();
        assertThat(balance).isEqualTo(100);
        assertThat(logged).isEmpty();

        server.getServicesManager().unregisterAll(vault);
        assertDeclined();
        assertThat(messages()).singleElement().asString().contains("no economy provider is registered");
    }

    @Test
    void failingBalanceCheckIsDeclinedAndLogged() {
        when(economy.has(any(OfflinePlayer.class), anyDouble())).thenThrow(new IllegalStateException("database down"));
        assertDeclined();
        verify(economy, never()).withdrawPlayer(any(OfflinePlayer.class), anyDouble());
        assertThat(messages()).singleElement().asString()
                .contains("'Shop'", "Buyer", player.getUniqueId().toString(), "30.0", "Nothing was taken");
        assertThat(logged.getFirst().getThrown()).hasMessage("database down");
    }

    @Test
    void exceptionWhileChargingIsUnknownAndNeitherDeliveredNorRefunded() {
        when(economy.withdrawPlayer(any(OfflinePlayer.class), anyDouble())).thenAnswer(call -> {
            balance -= 30;
            throw new NoSuchMethodError("listener after the balance changed");
        });
        CompletableFuture<PurchaseResult> result = buy(FailedDelivery.REFUND, () -> events.add("delivered"));
        assertThat(result).isCompletedWithValue(PurchaseResult.CHARGE_UNKNOWN);
        server.getScheduler().performTicks(5);
        assertThat(events).isEmpty();
        verify(economy, never()).depositPlayer(any(OfflinePlayer.class), anyDouble());
        assertThat(messages()).singleElement().asString()
                .contains("'Shop'", "Buyer", player.getUniqueId().toString(), "30.0", "may or may not", "'Main Economy'");
        assertThat(logged.getFirst().getThrown()).isInstanceOf(NoSuchMethodError.class);
    }

    @ParameterizedTest
    @EnumSource(FailedDelivery.class)
    void unloadBeforeTheDeliveryRefundsOnceWhateverTheFailureChoiceIs(FailedDelivery onFailure) {
        CompletableFuture<PurchaseResult> result = buy(onFailure, () -> events.add("delivered"));
        engine.retire(scheduler);
        assertThat(result).isCompletedWithValue(PurchaseResult.REFUNDED);
        engine.retire(scheduler);
        server.getScheduler().performTicks(5);
        assertThat(events).isEmpty();
        assertThat(balance).isEqualTo(100);
        verify(economy, times(1)).depositPlayer(any(OfflinePlayer.class), anyDouble());

        assertThat(buy(onFailure, () -> events.add("delivered"))).isCompletedWithValue(PurchaseResult.REFUNDED);
        assertThat(balance).isEqualTo(100);
        assertThat(logged).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(NotRunReason.class)
    void everyReasonForNotRunningIsRefunded(NotRunReason reason) {
        AtomicReference<Consumer<? super NotRunReason>> otherwise = new AtomicReference<>();
        Runnable[] task = new Runnable[1];
        useContext((body, callback) -> {
            task[0] = body;
            otherwise.set(callback);
        });
        CompletableFuture<PurchaseResult> result = buy(FailedDelivery.KEEP_CHARGE, () -> events.add("delivered"));
        assertThat(result).isNotDone();
        otherwise.get().accept(reason);
        assertThat(result).isCompletedWithValue(PurchaseResult.REFUNDED);
        // Even a scheduler that breaks its promise can neither deliver nor refund a second time.
        task[0].run();
        otherwise.get().accept(reason);
        assertThat(events).isEmpty();
        assertThat(balance).isEqualTo(100);
    }

    @ParameterizedTest
    @EnumSource(FailedDelivery.class)
    void playerWhoDiedIsRefundedEvenThoughPaperStillRunsTheTaskDuringTheDeathAnimation(FailedDelivery onFailure) {
        // MockBukkit retires the task of a dead player and Paper does not yet, so run the body directly.
        Runnable[] task = new Runnable[1];
        useContext((body, callback) -> task[0] = body);
        CompletableFuture<PurchaseResult> result = buy(onFailure, () -> events.add("delivered"));
        player.setHealth(0);
        task[0].run();
        assertThat(result).isCompletedWithValue(PurchaseResult.REFUNDED);
        assertThat(events).isEmpty();
        assertThat(balance).isEqualTo(100);
        assertThat(logged).isEmpty();
    }

    @Test
    void failedDeliveryIsRefundedOnlyIfTheCallerChoseThat() {
        CompletableFuture<PurchaseResult> refunded = buy(FailedDelivery.REFUND, () -> {
            throw new IllegalStateException("half way");
        });
        server.getScheduler().performTicks(1);
        assertThat(refunded).isCompletedWithValue(PurchaseResult.REFUNDED);
        assertThat(balance).isEqualTo(100);

        CompletableFuture<PurchaseResult> kept = buy(FailedDelivery.KEEP_CHARGE, () -> {
            throw new NoClassDefFoundError("half way");
        });
        server.getScheduler().performTicks(1);
        assertThat(kept).isCompletedWithValue(PurchaseResult.DELIVERY_FAILED);
        assertThat(balance).isEqualTo(70);
        // The scheduler reports both with the owner's name.
        assertThat(messages()).hasSize(2).allMatch(message -> message.contains("Error executing scheduled task of Shop"));
    }

    @Test
    void refusedOrFailingRefundIsReportedOnceAndNotRetried() {
        when(economy.depositPlayer(any(OfflinePlayer.class), anyDouble()))
                .thenReturn(new EconomyResponse(0, 70, ResponseType.FAILURE, "frozen"))
                .thenThrow(new IllegalStateException("database down"));
        for (String problem : List.of("the economy refused the deposit", "the economy failed with an exception")) {
            logged.clear();
            Scheduler owner = engine.newOwner("Shop");
            CompletableFuture<PurchaseResult> result = buy(owner, FailedDelivery.REFUND, () -> events.add("delivered"));
            engine.retire(owner);
            assertThat(result).isCompletedWithValue(PurchaseResult.REFUND_UNCONFIRMED);
            assertThat(messages()).singleElement().asString().contains("'Shop'", "Buyer",
                    player.getUniqueId().toString(), "30.0", problem, "OWNER_UNLOADED", "'Main Economy'");
        }
        assertThat(logged.getFirst().getThrown()).hasMessage("database down");
        verify(economy, times(2)).depositPlayer(any(OfflinePlayer.class), anyDouble());
    }

    @Test
    void refundNeverReachesAnotherOrADisabledEconomy() {
        Economy fallback = register("Fallback Economy", ServicePriority.Lowest);
        CompletableFuture<PurchaseResult> result = buy(FailedDelivery.REFUND, () -> events.add("delivered"));
        server.getServicesManager().unregister(Economy.class, economy);
        engine.retire(scheduler);
        assertThat(result).isCompletedWithValue(PurchaseResult.REFUND_UNCONFIRMED);
        verify(fallback, never()).depositPlayer(any(OfflinePlayer.class), anyDouble());
        assertThat(messages()).singleElement().asString().contains("active economy is now 'Fallback Economy'",
                "Check the balance in 'Main Economy'");

        server.getServicesManager().unregister(Economy.class, fallback);
        economy = register("Main Economy", ServicePriority.Normal);
        logged.clear();
        Scheduler second = engine.newOwner("Shop");
        result = buy(second, FailedDelivery.REFUND, () -> events.add("delivered"));
        when(economy.isEnabled()).thenReturn(false);
        engine.retire(second);
        assertThat(result).isCompletedWithValue(PurchaseResult.REFUND_UNCONFIRMED);
        verify(economy, never()).depositPlayer(any(OfflinePlayer.class), anyDouble());

        server.getServicesManager().unregisterAll(vault);
        economy = register("Main Economy", ServicePriority.Normal);
        logged.clear();
        Scheduler third = engine.newOwner("Shop");
        result = buy(third, FailedDelivery.REFUND, () -> events.add("delivered"));
        server.getServicesManager().unregisterAll(vault);
        engine.retire(third);
        assertThat(result).isCompletedWithValue(PurchaseResult.REFUND_UNCONFIRMED);
        assertThat(messages()).singleElement().asString().contains("active economy is now none");
    }

    @Test
    void refundNeverReachesAnotherPluginsEconomyOfTheSameName() {
        Economy other = register("Main Economy", ServicePriority.Lowest, MockBukkit.createMockPlugin("OtherBank"));
        CompletableFuture<PurchaseResult> result = buy(FailedDelivery.REFUND, () -> events.add("delivered"));
        server.getServicesManager().unregister(Economy.class, economy);
        engine.retire(scheduler);
        assertThat(result).isCompletedWithValue(PurchaseResult.REFUND_UNCONFIRMED);
        verify(other, never()).depositPlayer(any(OfflinePlayer.class), anyDouble());
        assertThat(messages()).singleElement().asString()
                .contains("active economy is now 'Main Economy' (registered by OtherBank)",
                        "Check the balance in 'Main Economy' (registered by Vault)");
    }

    @Test
    void largeAmountsAreLoggedInFull() {
        balance = 20_000_000;
        CompletionStage<PurchaseResult> stage = EconomyUtils.purchase(scheduler, player, 10_000_000,
                FailedDelivery.REFUND, () -> events.add("delivered"));
        server.getServicesManager().unregister(Economy.class, economy);
        engine.retire(scheduler);
        assertThat(stage.toCompletableFuture()).isCompletedWithValue(PurchaseResult.REFUND_UNCONFIRMED);
        assertThat(messages()).singleElement().asString().contains("the refund of 10000000 to Buyer");
    }

    @Test
    void submissionThatThrowsIsRefundedBeforeTheExceptionReachesTheCaller() {
        useContext((body, callback) -> {
            throw new UnsupportedOperationException("runOrElse");
        });
        assertThatThrownBy(() -> buy(FailedDelivery.KEEP_CHARGE, () -> events.add("delivered")))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThat(balance).isEqualTo(100);
    }

    @Test
    void economyIsNeverCalledOffTheServerThread() throws Exception {
        AtomicReference<Throwable> refused = new AtomicReference<>();
        onOtherThread(() -> {
            try {
                buy(FailedDelivery.REFUND, () -> events.add("delivered"));
            } catch (IllegalStateException failure) {
                refused.set(failure);
            }
        });
        assertThat(refused.get()).hasMessage("A purchase must start on the server thread");
        assertThat(balance).isEqualTo(100);

        CompletableFuture<PurchaseResult> result = buy(FailedDelivery.REFUND, () -> events.add("delivered"));
        onOtherThread(() -> engine.retire(scheduler));
        assertThat(result).isCompletedWithValue(PurchaseResult.REFUND_UNCONFIRMED);
        verify(economy, never()).depositPlayer(any(OfflinePlayer.class), anyDouble());
        assertThat(messages()).singleElement().asString().contains("off the server thread");
    }

    @ParameterizedTest
    @ValueSource(doubles = {0, -1, Double.NaN, Double.POSITIVE_INFINITY})
    void pricesThatCannotBeChargedAreRejected(double price) {
        assertThatThrownBy(() -> EconomyUtils.purchase(scheduler, player, price, FailedDelivery.REFUND, () -> { }))
                .isInstanceOf(IllegalArgumentException.class);
        verify(economy, never()).withdrawPlayer(any(OfflinePlayer.class), anyDouble());
    }

    private void assertDeclined() {
        CompletableFuture<PurchaseResult> result = buy(FailedDelivery.REFUND, () -> events.add("delivered"));
        assertThat(result).isCompletedWithValue(PurchaseResult.DECLINED);
        server.getScheduler().performTicks(5);
        assertThat(events).isEmpty();
        verify(economy, never()).depositPlayer(any(OfflinePlayer.class), anyDouble());
    }

    private CompletableFuture<PurchaseResult> buy(FailedDelivery onFailure, Runnable delivery) {
        return buy(scheduler, onFailure, delivery);
    }

    private CompletableFuture<PurchaseResult> buy(Scheduler owner, FailedDelivery onFailure, Runnable delivery) {
        CompletionStage<PurchaseResult> stage = EconomyUtils.purchase(owner, player, 30, onFailure, delivery);
        return stage.toCompletableFuture();
    }

    private interface Submission {
        void submit(Runnable body, Consumer<? super NotRunReason> otherwise);
    }

    private void useContext(Submission submission) {
        TaskContext context = mock(TaskContext.class);
        when(context.runOrElse(any(), any())).thenAnswer(call -> {
            submission.submit(call.getArgument(0), call.getArgument(1));
            return mock(TaskHandle.class);
        });
        scheduler = mock(Scheduler.class);
        when(scheduler.owner()).thenReturn("Shop");
        when(scheduler.entity(player)).thenReturn(context);
    }

    private Economy register(String name, ServicePriority priority) {
        return register(name, priority, vault);
    }

    private Economy register(String name, ServicePriority priority, Plugin owner) {
        Economy created = mock(Economy.class);
        when(created.getName()).thenReturn(name);
        when(created.isEnabled()).thenReturn(true);
        when(created.has(any(OfflinePlayer.class), anyDouble()))
                .thenAnswer(call -> balance >= call.<Double>getArgument(1));
        when(created.withdrawPlayer(any(OfflinePlayer.class), anyDouble())).thenAnswer(call -> move(-call.<Double>getArgument(1)));
        when(created.depositPlayer(any(OfflinePlayer.class), anyDouble())).thenAnswer(call -> move(call.getArgument(1)));
        server.getServicesManager().register(Economy.class, created, owner, priority);
        return created;
    }

    private EconomyResponse move(double amount) {
        balance += amount;
        return new EconomyResponse(Math.abs(amount), balance, ResponseType.SUCCESS, null);
    }

    private List<String> messages() {
        return logged.stream().map(LogRecord::getMessage).toList();
    }

    private Logger recordingLogger() {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                logged.add(record);
            }

            @Override
            public void flush() {
                // Nothing is buffered.
            }

            @Override
            public void close() {
                // Nothing to release.
            }
        });
        return logger;
    }

    private static void onOtherThread(Runnable action) throws InterruptedException {
        Thread thread = new Thread(action);
        thread.start();
        thread.join();
    }
}
