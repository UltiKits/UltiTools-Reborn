package org.example.ultitools.demo;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.testkit.UltiToolsTest;
import com.ultikits.ultitools.testkit.beans.BeanOverrides;
import com.ultikits.ultitools.testkit.beans.ConfigureTestBeans;

@UltiToolsTest(DemoModule.class)
class DemoOverridesTest {
    private static final RecordingGreetings STAND_IN = new RecordingGreetings();

    @ConfigureTestBeans
    static void replaceGreetingActions(BeanOverrides beans) {
        beans.replace(DemoModule.class, GreetingActions.class, STAND_IN);
    }

    @Test
    void commandAndPlayerJoinReachTheReplacement(ServerMock server) {
        var player = server.addPlayer("Morgan");
        assertThat(STAND_IN.greetings).containsExactly(new GreetingCall(player, "Morgan"));

        assertThat(server.dispatchCommand(player, "ultidemo greet Casey")).isTrue();
        assertThat(STAND_IN.greetings).containsExactly(new GreetingCall(player, "Morgan"),
                new GreetingCall(player, "Casey"));
        assertThat(STAND_IN.recordedRecipients).containsExactly("Casey");
    }

    private static final class RecordingGreetings implements GreetingActions {
        private final List<GreetingCall> greetings = new ArrayList<>();
        private final List<String> recordedRecipients = new ArrayList<>();

        @Override
        public void greet(CommandSender sender, String recipient) {
            greetings.add(new GreetingCall(sender, recipient));
        }

        @Override
        public String recordGreeting(String recipient) {
            recordedRecipients.add(recipient);
            return "test-greeting";
        }
    }

    private record GreetingCall(CommandSender sender, String recipient) { }
}
