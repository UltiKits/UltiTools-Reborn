package com.ultikits.ultitools.utils;

import static com.ultikits.ultitools.UltiToolsStartupMessagesTest.runStartup;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.UltiTools;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.logging.Level;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The startup callback must still initialize the identity, even on an unlinked test boot. */
@Isolated
class StartupIdentityTest {
    @TempDir Path directory;
    private Path current;
    private Path messages;
    private UltiTools plugin;

    @BeforeEach
    void useTemporaryLocations() {
        current = directory.resolve("current.json");
        messages = directory.resolve("messages");
        CredentialStore.setTargetPathForTesting(current);
        CredentialStore.setOldLocationForTesting(directory.resolve("absent-old.json"));
        plugin = mock(UltiTools.class);
        when(plugin.isTestBoot()).thenReturn(true);
    }

    @AfterEach
    void restoreLocations() {
        CredentialStore.clearOldLocationForTesting();
        CredentialStore.clearTargetPathForTesting();
    }

    @Test
    void startupCreatesIdentityBeforeTestBootCheckAndPreservesItOnNextRun() throws Exception {
        when(plugin.isTestBoot()).thenAnswer(call -> {
            assertThat(Files.isRegularFile(current)).as("identity exists before the test-boot check").isTrue();
            return true;
        });
        runStartup(plugin, "en", false, messages);
        assertStoredUuidFormat();
        byte[] first = Files.readAllBytes(current);
        runStartup(plugin, "en", false, messages);
        assertThat(Arrays.equals(first, Files.readAllBytes(current))).as("second startup keeps the file bytes").isTrue();
    }

    @Test
    void startupLeavesAnExistingIdentityAndOtherFieldsByteIdentical() throws Exception {
        Files.writeString(current, "{ \"uuid\": \"ababcdcdababcdcdababcdcdababcdcd\", \"other\": 3 }\n");
        byte[] before = Files.readAllBytes(current);
        var output = runStartup(plugin, "en", false, messages);
        assertThat(Arrays.equals(before, Files.readAllBytes(current))).as("existing identity is not rewritten").isTrue();
        assertThat(output.records().stream().anyMatch(r -> r.getLevel() == Level.WARNING)).isFalse();
    }

    @Test
    void startupAddsMissingUuidWithoutReplacingOtherFields() throws Exception {
        Files.writeString(current, "{\"other\": \"fixture\"}");
        runStartup(plugin, "en", false, messages);
        assertStoredUuidFormat();
        assertThat("fixture".equals(CredentialStore.read().data().get("other"))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void unreadableDocumentKeepsItsBytesAndWarnsOnce(String code) throws Exception {
        Files.writeString(current, "{\"uuid\":");
        byte[] before = Files.readAllBytes(current);
        var output = runStartup(plugin, code, false, messages);
        assertThat(Arrays.equals(before, Files.readAllBytes(current))).as("unreadable document stays untouched").isTrue();
        String reason = CredentialStore.read().failureMessage();
        String prefix = "en".equals(code) ? "Could not obtain the server UUID!" : "获取服务器UUID失败！";
        var warnings = output.records().stream().filter(r -> r.getLevel() == Level.WARNING).toList();
        assertThat(warnings.size()).as("one warning").isOne();
        boolean exactText = (prefix + reason).equals(warnings.getFirst().getMessage());
        assertThat(exactText).as("localized warning includes the IOException message").isTrue();
    }

    private static void assertStoredUuidFormat() {
        Object value = CredentialStore.read().data().get("uuid");
        boolean valid = value instanceof String uuid && uuid.matches("[0-9a-f]{32}");
        assertThat(valid).as("stored UUID has 32 lowercase hexadecimal digits").isTrue();
    }
}
