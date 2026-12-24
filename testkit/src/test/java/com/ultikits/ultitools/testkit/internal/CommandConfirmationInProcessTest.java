package com.ultikits.ultitools.testkit.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.testkit.UltiToolsTest;

import fixture.external.ExternalFixturePlugin;
import fixture.inprocess.FixtureModule;

/** {@code @CmdConfirm} declared by a module and by a connected external plugin, using only the public API. */
@UltiToolsTest(value = FixtureModule.class, externalPlugins = ExternalFixturePlugin.class)
class CommandConfirmationInProcessTest {
    @Test
    void moduleCommandAsksInTheFrameworksWords(ServerMock server) {
        assertRunsWhenRepeated(server, "kitfixture reset", "Run /kitfixture reset?", "Greetings reset");
    }

    @Test
    void externalPluginCommandAsksInItsOwnWords(ServerMock server) {
        assertRunsWhenRepeated(server, "kitexternal wipe alpha", "Really wipe? /kitexternal wipe alpha", "Wiped alpha");
    }

    private static void assertRunsWhenRepeated(ServerMock server, String command, String question, String done) {
        var console = server.getConsoleSender();
        while (console.nextMessage() != null) { /* Drop what start-up printed. */ }
        assertThat(server.dispatchCommand(console, command)).isTrue();
        assertThat(console.nextMessage()).contains(question);
        assertThat(console.nextMessage()).contains("Repeat the same command within 30 seconds");
        assertThat(console.nextMessage()).isNull();
        // A repeat in the same tick would only ask again.
        server.getScheduler().performOneTick();
        assertThat(server.dispatchCommand(console, command)).isTrue();
        assertThat(console.nextMessage()).isEqualTo(done);
        assertThat(console.nextMessage()).isNull();
    }
}
