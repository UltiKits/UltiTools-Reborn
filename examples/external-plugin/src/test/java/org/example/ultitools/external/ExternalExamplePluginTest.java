package org.example.ultitools.external;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.testkit.UltiToolsTest;
import com.ultikits.ultitools.testkit.log.CapturedLog;

@UltiToolsTest(externalPlugins = ExternalExamplePlugin.class)
class ExternalExamplePluginTest {
    @Test
    void connectsWhenEnabled(ServerMock server, CapturedLog log) {
        var plugin = assertInstanceOf(ExternalExamplePlugin.class,
                server.getPluginManager().getPlugin("ExternalExamplePlugin"));
        assertTrue(plugin.isEnabled());
        assertTrue(UltiToolsAPI.isConnected(plugin));
        log.assertNoWarnings();
    }
}
