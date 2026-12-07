package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import com.ultikits.ultitools.UltiTools;

class CloudCredentialRejectionOrderTest {
    @TempDir
    Path tempDir;

    private final Logger logger = Logger.getAnonymousLogger();
    private final CloudReconnectStateMachineTest.AgentRuntime runtime =
            new CloudReconnectStateMachineTest.AgentRuntime();
    private MockedStatic<UltiTools> pluginSingleton;
    private CloudSession session;

    @BeforeEach
    void setUp() {
        CloudTestAccess.useTemporaryCredentials(tempDir);
        logger.setUseParentHandlers(false);
        logger.setLevel(Level.ALL);
        UltiTools plugin = mock(UltiTools.class);
        when(plugin.getLogger()).thenReturn(logger);
        when(plugin.getDescription()).thenReturn(new PluginDescriptionFile(
                "UltiTools", "7.0.0", UltiTools.class.getName()));
        pluginSingleton = mockStatic(UltiTools.class, CALLS_REAL_METHODS);
        pluginSingleton.when(UltiTools::getInstance).thenReturn(plugin);
        runtime.install();
        session = CloudSession.current();
        assertThat(session.commitCredential(credential("Rejected"))).isTrue();
        assertThat(session.cloudOutbox()).isNotNull();
        assertThat(session.commandDedupe()).isNotNull();
        session.startConnection();
        runtime.runDue();
    }

    @AfterEach
    void tearDown() {
        try {
            CloudTestAccess.reset();
        } finally {
            if (pluginSingleton != null) {
                pluginSingleton.close();
            }
        }
    }

    @Test
    void deletedCredentialDoesNotBlockLoginAtTheNotice() {
        assertRejectionNotice("The saved credential was deleted.", null);
        assertThat(ServerCredentialStore.load()).isNull();
    }

    @Test
    void replacementOnDiskIsTheOnlyCredentialLoginSeesAtTheNotice() {
        ServerCredential replacement = credential("Replacement");
        ServerCredentialStore.save(replacement);

        assertRejectionNotice("holds a different credential, so it was kept.", replacement.getCredentialId());
        assertThat(ServerCredentialStore.load().getCredentialId()).isEqualTo(replacement.getCredentialId());
    }

    @Test
    void failedDeletionStillClearsMemoryBeforeTheNotice() throws Exception {
        Path stored = tempDir.resolve(CredentialStore.CREDENTIAL_FILE_NAME);
        String unreadable = "{ invalid JSON";
        Files.writeString(stored, unreadable);

        assertRejectionNotice("the saved credential could not be deleted.", null);
        assertThat(Files.readString(stored)).isEqualTo(unreadable);
    }

    @Test
    void bufferedStateDeletionFailureDoesNotSuppressTheRejectionNotice() {
        assertThat(session.cloudStateStore()).isNotNull();
        var store = mock(CloudStateStore.class);
        when(store.detachAndDelete()).thenThrow(new IllegalStateException("state file could not be deleted"));
        ReflectionUtil.setFieldValue(session, "cloudState", store);

        assertRejectionNotice("The saved credential was deleted.", null);

        verify(store).detachAndDelete();
    }

    @Test
    void replacementCredentialNoticeDirectsTheOperatorToRestart() {
        ServerCredentialStore.save(credential("Replacement"));

        assertThat(captureWarning(() -> runtime.last().close(4401)))
                .contains("different credential, so it was kept", "restart")
                .doesNotContain("/ulticloud reconnect");
    }

    @Test
    void supersededNoticeDoesNotOfferLoginWhileTheCredentialIsHeld() throws Exception {
        var listener = CloudReconnectStateMachineTest.listenerOf(session);

        assertThat(captureWarning(listener::onSuperseded))
                .contains("only one server uses this credential", "restart")
                .doesNotContain("/ulticloud login");
        assertThat(session.hasCredential()).isTrue();
    }

    private String captureWarning(Runnable action) {
        List<String> messages = new ArrayList<>();
        Handler handler = new Handler() {
            @Override public void publish(LogRecord record) {
                if (Level.WARNING.equals(record.getLevel())) {
                    messages.add(record.getMessage());
                }
            }
            @Override public void flush() { /* No buffer. */ }
            @Override public void close() { /* No owned resource. */ }
        };
        logger.addHandler(handler);
        try {
            action.run();
        } finally {
            logger.removeHandler(handler);
        }
        assertThat(messages).hasSize(1);
        return messages.getFirst();
    }

    private void assertRejectionNotice(String messageFragment, String expectedLinkedCredentialId) {
        List<NoticeState> observed = new ArrayList<>();
        Handler handler = new Handler() {
            @Override public void publish(LogRecord record) {
                if (Level.WARNING.equals(record.getLevel()) && record.getMessage().contains(messageFragment)) {
                    var linked = CloudAuthManager.linkedCredential(session);
                    observed.add(new NoticeState(Thread.currentThread(), session.hasCredential(),
                            session.cloudOutbox() != null || session.commandDedupe() != null
                                    || session.cloudStateStore() != null,
                            linked == null ? null : linked.getCredentialId()));
                }
            }
            @Override public void flush() {
                // Nothing is buffered: each record is inspected as it is published.
            }
            @Override public void close() {
                // No resource to release.
            }
        };
        logger.addHandler(handler);
        try {
            runtime.last().close(4401);
        } finally {
            logger.removeHandler(handler);
        }
        assertThat(observed).as("session state at the one rejection notice")
                .containsExactly(new NoticeState(Thread.currentThread(), false, false, expectedLinkedCredentialId));
    }

    private static ServerCredential credential(String name) {
        return new ServerCredential("ucs_TEST_" + name, "cred-" + name, HandshakeEndToEndTest.SERVER_ID, 43L, name, 1L);
    }

    private record NoticeState(Thread publisher, boolean hasCredential, boolean hasBufferedState,
                               String linkedCredentialId) { }
}
