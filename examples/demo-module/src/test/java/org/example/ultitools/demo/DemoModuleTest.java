package org.example.ultitools.demo;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.entities.WhereCondition;
import com.ultikits.ultitools.testkit.UltiToolsTest;
import com.ultikits.ultitools.text.Messages;

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

@UltiToolsTest(DemoModule.class)
class DemoModuleTest {
    @Autowired
    private DemoModule module;

    @Autowired
    private GreetingService greetings;

    @Autowired
    private Messages messages;

    @Test
    void bindsTypedConfigFromTheModuleResource() {
        assertThat(module.getConfig(DemoConfig.class).greeting()).isEqualTo("Welcome");
    }

    @Test
    void scansServiceAndInjectsItsModuleDependency() {
        assertThat(greetings.greeting()).isEqualTo("Welcome");
    }

    @Test
    void commandAndServiceClassesAllowSubclassBasedAdvice() {
        assertThat(List.of(GreetCommand.class, GreetingService.class))
                .allSatisfy(type -> assertThat(Modifier.isFinal(type.getModifiers())).as(type.getSimpleName()).isFalse());
    }

    @Test
    void dispatchesCommandPersistsGreetingAndRendersTheTypedArgument(ServerMock server) {
        var player = server.addPlayer("Morgan");
        var records = module.getDataOperator(GreetingRecord.class);
        var recipient = WhereCondition.eq("recipient", "Casey");
        assertThat(records.getAll(recipient)).isEmpty();
        // Discard join messages to check only the reply to this command.
        while (player.nextComponentMessage() != null) {
            // Drain the queue.
        }
        assertThat(server.dispatchCommand(player, "ultidemo greet Casey")).isTrue();
        assertThat(player.nextComponentMessage()).isNotNull().satisfies(reply ->
                assertThat(PlainTextComponentSerializer.plainText().serialize(reply)).isEqualTo("Welcome, Casey!"));
        assertThat(records.getAll(recipient)).extracting(GreetingRecord::getRecipient).containsExactly("Casey");
    }

    @Test
    void rendersTheWithdrawalConfirmationInEnglishAndChinese() {
        var key = messages.key("purchase.bought");
        var plainText = PlainTextComponentSerializer.plainText();
        assertThat(List.of(plainText.serialize(messages.render(key, Locale.ENGLISH)),
                plainText.serialize(messages.render(key, Locale.CHINESE))))
                .containsExactly("Charged 10 economy units.", "已扣款 10 单位。");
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
}
