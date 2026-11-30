package org.example.ultitools.demo;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.testkit.UltiToolsTest;

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

@UltiToolsTest(DemoModule.class)
class DemoModuleTest {
    @Autowired
    private DemoModule module;

    @Test
    void bindsTypedConfigFromTheModuleResource() {
        assertThat(module.getConfig(DemoConfig.class).greeting()).isEqualTo("Welcome");
    }

    @Test
    void scansServiceAndInjectsItsModuleDependency() {
        assertThat(greetingService().greeting()).isEqualTo("Welcome");
    }

    @Test
    void dispatchesCommandAndRendersMessageWithTheTypedArgument(ServerMock server) {
        var player = server.addPlayer("Morgan");
        // Discard join messages to check only the reply to this command.
        while (player.nextComponentMessage() != null) {
            // Drain the queue.
        }
        assertThat(server.dispatchCommand(player, "ultidemo greet Casey")).isTrue();
        assertThat(player.nextComponentMessage()).isNotNull().satisfies(reply ->
                assertThat(PlainTextComponentSerializer.plainText().serialize(reply)).isEqualTo("Welcome, Casey!"));
    }

    @Test
    void roundTripsARowThroughTheDefaultSQLiteBackend(ServerMock server) {
        var framework = server.getPluginManager().getPlugin("UltiTools");
        assertThat(framework.getConfig().getString("datasource.type")).isEqualTo("sqlite");
        var records = module.getDataOperator(GreetingRecord.class);
        var record = new GreetingRecord("SQLite recipient");
        record.setId("round-trip");
        records.insert(record);
        assertThat(records.getById(record.getId())).isNotNull().satisfies(row -> {
            assertThat(row.getId()).isEqualTo(record.getId());
            assertThat(row.getRecipient()).isEqualTo("SQLite recipient");
        });
    }

    @Test
    void runsTheScheduledTaskOnSuccessiveIntervals(ServerMock server) {
        var greetings = greetingService();
        int initialCount = greetings.heartbeatCount();
        server.getScheduler().performTicks(10);
        assertThat(greetings.heartbeatCount()).isEqualTo(initialCount + 1);
        server.getScheduler().performTicks(10);
        assertThat(greetings.heartbeatCount()).isEqualTo(initialCount + 2);
    }

    @Test
    void registersABukkitListenerThatWelcomesAJoiningPlayer(ServerMock server) {
        var player = server.addPlayer("Taylor");
        assertThat(player.nextComponentMessage()).isNotNull().satisfies(reply ->
                assertThat(PlainTextComponentSerializer.plainText().serialize(reply)).isEqualTo("Welcome, Taylor!"));
    }

    private GreetingService greetingService() {
        var greetings = module.getContext().getBean(GreetingService.class);
        assertThat(greetings).as("auto-discovered GreetingService").isNotNull();
        return greetings;
    }
}
