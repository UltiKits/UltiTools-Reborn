package com.ultikits.ultitools.utils;

import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.catalogue;
import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.moduleJar;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.abstracts.command.CommandMessageTestSupport;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.abstracts.command.CommandTestExtension;
import com.ultikits.ultitools.listeners.PendingChangesJoinListener;
import com.ultikits.ultitools.scheduling.TaskContext;
import java.io.File;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.bukkit.event.player.PlayerJoinEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockito.ArgumentCaptor;

@ExtendWith(CommandTestExtension.class)
class PendingChangesJoinListenerTest {
    @TempDir File root;
    private ServerMock server;
    private ModuleFileTransactions transactions;
    private PendingChangesJoinListener listener;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        var owner = MockBukkit.createMockPlugin();
        TaskContext entity = CommandRuntime.scheduler().entity(mock(PlayerMock.class));
        when(entity.runLater(eq(Duration.ofMillis(50)), any(Runnable.class))).thenAnswer(invocation -> {
            server.getScheduler().runTaskLater(owner, invocation.getArgument(1, Runnable.class), 1);
            return null;
        });
        when(CommandRuntime.scheduler().async().supply(any())).thenAnswer(call ->
                CompletableFuture.completedFuture(call.getArgument(0, Supplier.class).get()));
        transactions = new ModuleFileTransactions(ModuleUpdateFixtures.dataFolderIn(root));
        listener = new PendingChangesJoinListener(transactions);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @ParameterizedTest
    @CsvSource({"zh-CN, zh-CN", "en-US, en-US", "en-US, zh-CN", "zh-CN, en-US"})
    void pendingNoticeUsesTheLocaleAtDelivery(String atJoin, String atDelivery) {
        var op = player(true);
        stage("1.0");
        var workers = queueReads();
        op.setLocale(Locale.forLanguageTag(atJoin));
        listener.onPlayerJoin(new PlayerJoinEvent(op, "joined"));
        workers.remove().run();
        assertThat(op.nextMessage()).isNull();

        // The snapshot is ready and the entity task is queued. Only delivery is left.
        Locale locale = Locale.forLanguageTag(atDelivery);
        op.setLocale(locale);
        server.getScheduler().performOneTick();
        String expected = CommandMessageTestSupport.bundledJoinNotice(UpmKeys.PENDING_NOTICE_WAITING, locale, 1);
        assertThat(expected).contains("1", "/upm pending");
        assertThat(CommandMessageTestSupport.plain(op.nextComponentMessage())).isEqualTo(expected);
        assertThat(op.nextMessage()).isNull();
    }

    @Test
    void joinDefersBothLockedReads() {
        var journal = spy(transactions);
        listener = new PendingChangesJoinListener(journal);
        var op = player(true);
        stage("1.0");
        var workers = queueReads();
        var other = player(true);
        join(op);
        join(other);
        assertThat(workers).hasSize(1);
        verify(journal, never()).pendingSnapshot();
        verify(journal, never()).startOutcomes();
        workers.remove().run();
        other.setOp(false);
        assertThat(other.nextMessage()).isNull();
        assertThat(op.nextMessage()).isNull();
        server.getScheduler().performOneTick();
        assertThat(other.nextMessage()).isNull();
        assertThat(op.nextMessage()).contains("1 module change(s) are waiting for a restart");
    }

    @Test
    void joinAfterRevocationCannotReuseAnEarlierSnapshot() {
        var journal = spy(transactions);
        listener = new PendingChangesJoinListener(journal);
        var first = player(true);
        var later = player(true);
        stage("1.0");
        var workers = queueReads();
        doAnswer(call -> {
            var snapshot = call.callRealMethod();
            new PendingChanges(transactions).revokeByModule("Demo");
            listener.onPlayerJoin(new PlayerJoinEvent(later, "joined"));
            return snapshot;
        }).doCallRealMethod().when(journal).pendingSnapshot();

        join(first);
        workers.remove().run();
        assertThat(new PendingChanges(transactions).list()).isEmpty();
        if (!workers.isEmpty()) {
            workers.remove().run();
        }
        server.getScheduler().performOneTick();
        assertThat(later.nextMessage()).isNull();
        verify(journal, times(2)).pendingSnapshot();
    }

    @Test
    void failedBatchWarnsOnceAndTheNextJoinRetries() {
        var journal = spy(transactions);
        listener = new PendingChangesJoinListener(journal);
        var failure = new IllegalStateException("Cannot read startup outcomes");
        doThrow(failure).doCallRealMethod().when(journal).startOutcomes();
        stage("1.0");
        var workers = queueReads();
        var op = player(true);
        var logger = Logger.getLogger(PendingChangesJoinListener.class.getName());
        var handler = mock(Handler.class);
        logger.addHandler(handler);
        try {
            join(op);
            join(player(true));
            assertThat(workers).hasSize(1);
            workers.remove().run();
            server.getScheduler().performOneTick();
            assertThat(op.nextMessage()).isNull();

            join(op);
            workers.remove().run();
            server.getScheduler().performOneTick();
            assertThat(op.nextMessage()).contains("1 module change(s) are waiting for a restart");
            var warning = ArgumentCaptor.forClass(LogRecord.class);
            verify(handler).publish(warning.capture());
            assertThat(warning.getValue().getLevel()).isEqualTo(Level.WARNING);
            assertThat(warning.getValue().getThrown()).hasRootCause(failure);
        } finally {
            logger.removeHandler(handler);
        }
    }

    private ArrayDeque<Runnable> queueReads() {
        var workers = new ArrayDeque<Runnable>();
        var async = CommandRuntime.scheduler().async();
        doAnswer(call -> CompletableFuture.supplyAsync(
                call.getArgument(0, Supplier.class), workers::add)).when(async).supply(any());
        return workers;
    }

    @Test
    void emptyListDoesNotMarkTheOperatorAndNonOperatorsNeverReceiveANotice() {
        var op = player(true);
        var guest = player(false);
        join(op);
        assertThat(op.nextMessage()).isNull();
        stage("1.0");
        join(guest);
        assertThat(guest.nextMessage()).isNull();
        join(op);
        assertThat(op.nextMessage()).contains("1 module change(s) are waiting for a restart");
    }

    @Test
    void onlyAdditionOrReplacementEnablesANewNoticeOnAJoin() {
        var op = player(true);
        stage("1.0");
        listener.onPlayerJoin(new PlayerJoinEvent(op, "joined"));
        assertThat(op.nextMessage()).isNull();
        server.getScheduler().performOneTick();
        assertThat(op.nextMessage()).contains("1 module change(s) are waiting for a restart");
        join(op);
        assertThat(op.nextMessage()).isNull();
        stage("1.1");
        server.getScheduler().performOneTick();
        assertThat(op.nextMessage()).isNull();
        join(op);
        assertThat(op.nextMessage()).contains("1 module change(s) are waiting for a restart");
        assertThat(op.nextMessage()).isNull();
        assertThat(new PendingChanges(transactions).revokeByModule("Demo").outcome())
                .isEqualTo(PendingChanges.RevokeResult.Outcome.REVOKED);
        join(op);
        assertThat(op.nextMessage()).isNull();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void includesTheStartOutcomeOnFirstJoinButNotAfterANewPendingChange(boolean loaded) {
        stage("1.0");
        transactions.applyBeforeLoad();
        var jar = new File(ModuleFileTransactions.modulesFolder(ModuleUpdateFixtures.dataFolderIn(root)), "demo-1.0.jar");
        transactions.observeAfterLoad(loaded ? List.of(ModuleUpdateFixtures.loadedModule("Demo", "1.0", "demo"))
                : List.of(), ignored -> jar);
        var op = player(true);
        join(op);
        assertThat(op.nextMessage()).contains(loaded ? "1 module change(s) took effect"
                : "1 module change(s) were restored or need attention");
        stage("1.1");
        join(op);
        assertThat(op.nextMessage()).contains("1 module change(s) are waiting for a restart");
        assertThat(op.nextMessage()).isNull();
    }

    private PlayerMock player(boolean op) {
        var player = server.addPlayer();
        player.setOp(op);
        player.setLocale(Locale.ENGLISH);
        return player;
    }

    private void join(PlayerMock player) {
        listener.onPlayerJoin(new PlayerJoinEvent(player, "joined"));
        server.getScheduler().performOneTick();
    }

    private void stage(String version) {
        var result = transactions.stageChange("demo", version, "Demo", null, List::of, ignored -> null,
                catalogue("demo", version), (url, name, folder) -> moduleJar(new File(folder, name), "Demo", version, "demo"), null);
        assertThat(result.getOutcome()).isIn(ModuleFileTransactions.StageResult.Outcome.QUEUED_INSTALL,
                ModuleFileTransactions.StageResult.Outcome.REPLACED_INSTALL);
    }
}
