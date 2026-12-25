package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.util.Set;
import java.util.function.Consumer;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.contract.ContractSchemas;
import com.ultikits.ultitools.entities.Capability;
import com.ultikits.ultitools.websocket.SensitiveCommandRegistry;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;

/**
 * The {@code formatted} version of a panel command's output (contract 2.4.0, {@code commands:formatted}), read from
 * the {@code command.result} frame the in-process gateway received.
 */
@Timeout(120)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class FormattedCommandOutputEndToEndTest {

    private static final String SECRET = "Zq81-hunter-Zq82";

    @TempDir
    Path temp;

    private ServerMock server;
    private V2StubSession session;
    private final SensitiveCommandRegistry registry = new SensitiveCommandRegistry();

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock(spy(new ServerMock()));
        doAnswer(invocation -> {
            Consumer<? super Component> feedback = invocation.getArgument(0);
            CommandSender sender = mock(CommandSender.class);
            doAnswer(message -> {
                feedback.accept(message.getArgument(0));
                return null;
            }).when(sender).sendMessage(any(Component.class));
            return sender;
        }).when(server).createCommandSender(any());
        session = new V2StubSession(temp, server).realCommands();
        session.config().set(Capability.COMMANDS.getConfigPath(), true);
    }

    @AfterEach
    void tearDown() throws Exception {
        try {
            session.close();
        } finally {
            MockBukkitHelper.safeUnmock();
        }
    }

    @Test
    void aColouredListArrivesWithItsColoursHoverAndClick() throws Exception {
        register("homes", sender -> {
            sender.sendMessage(Component.text("Homes: ", NamedTextColor.GOLD, TextDecoration.BOLD)
                    .append(Component.text("base", NamedTextColor.GREEN)
                            .decoration(TextDecoration.BOLD, false)));
            sender.sendMessage(Component.text("[next]").hoverEvent(HoverEvent.showText(Component.text("Page 2")))
                    .clickEvent(ClickEvent.runCommand("/homes 2")));
        });
        start();

        JsonObject data = run("homes");

        assertThat(data.get("output")).isEqualTo(JsonParser.parseString("[\"Homes: base\",\"[next]\"]"));
        assertThat(data.get("formatted")).isEqualTo(JsonParser.parseString("""
                [[{"text":"Homes: ","color":"#ffaa00","bold":true},{"text":"base","color":"#55ff55"}],
                 [{"text":"[next]","hover":"Page 2","click":{"action":"run_command","value":"/homes 2"}}]]"""));
    }

    @Test
    void aGatewayThatDoesNotAcceptTheCapabilityGetsOnlyThePlainLines() throws Exception {
        register("homes", sender -> sender.sendMessage(Component.text("base", NamedTextColor.GREEN)));
        session.refuse("commands:formatted");
        start();

        JsonObject data = run("homes");

        assertThat(session.stub().gateway().received("hello").get(0).toString()).contains("\"commands:formatted\"");
        assertThat(data.keySet()).containsExactlyInAnyOrder("output", "truncated", "executionMs");
        assertThat(data.get("output")).isEqualTo(JsonParser.parseString("[\"base\"]"));
    }

    @Test
    void aSensitiveArgumentIsInNoPartOfTheFrameAndAnUnregisteredCommandShowsItEverywhere() throws Exception {
        registry.register("logadmin");
        for (String name : new String[]{"logadmin", "openadmin"}) {
            register(name, sender -> {
                sender.sendMessage(Component.text("set " + SECRET.substring(0, 7), NamedTextColor.RED)
                        .append(Component.text(SECRET.substring(7) + " done", NamedTextColor.BLUE)));
                sender.sendMessage(Component.text("hover").hoverEvent(HoverEvent.showText(
                        Component.text("h " + SECRET))));
                sender.sendMessage(Component.text("click").clickEvent(ClickEvent.suggestCommand("/login " + SECRET)));
                sender.sendMessage(Component.text("open").clickEvent(
                        ClickEvent.openUrl("https://example.com/" + SECRET)));
            });
        }
        start();

        String shown = run("openadmin " + SECRET).toString();
        assertThat(shown.split(SECRET, -1)).as("plain line, hover, two clicks; split across two segments").hasSize(5);
        assertThat(shown).contains(SECRET.substring(0, 7) + "\"").contains("\"" + SECRET.substring(7) + " done\"");

        JsonObject data = run("logadmin " + SECRET);
        assertThat(data.toString()).doesNotContain(SECRET, SECRET.substring(0, 7), SECRET.substring(7));
        assertThat(data.getAsJsonArray("output").get(0).getAsString()).isEqualTo("set *** done");
        assertThat(data.get("formatted")).isEqualTo(JsonParser.parseString("""
                [[{"text":"set ***","color":"#ff5555"},{"text":" done","color":"#5555ff"}],
                 [{"text":"hover","hover":"h ***"}],
                 [{"text":"click","click":{"action":"suggest_command","value":"/login ***"}}],
                 [{"text":"open","click":{"action":"open_url","value":"https://example.com/***"}}]]"""));
    }

    @Test
    void aCommandBehindExecuteRunHidesOnlyTheArgumentsOfTheRegisteredOne() throws Exception {
        registry.register("logadmin");
        register("execute", sender -> sender.sendMessage(Component.text("execute run logadmin " + SECRET,
                NamedTextColor.RED)));
        start();
        // The shipped blocklist refuses "execute".
        UltiTools.getInstance().getCommandExecutionManager().setBlockedCommands(Set.of());

        JsonObject data = run("execute run logadmin " + SECRET);

        assertThat(data.get("output")).isEqualTo(JsonParser.parseString("[\"execute run logadmin ***\"]"));
        assertThat(data.get("formatted")).isEqualTo(JsonParser.parseString(
                "[[{\"text\":\"execute run logadmin ***\",\"color\":\"#ff5555\"}]]"));
    }

    @Test
    void aThousandLinesThatFitKeepTheirColours() throws Exception {
        register("rows", sender -> {
            for (int i = 1; i <= 1000; i++) {
                sender.sendMessage(Component.text("row " + i, NamedTextColor.GREEN));
            }
        });
        start();

        JsonObject data = run("rows");

        assertThat(data.getAsJsonArray("output")).hasSize(1000);
        assertThat(data.getAsJsonArray("formatted")).hasSize(1000).allSatisfy(line -> assertThat(line.toString())
                .startsWith("[{\"color\":\"#55ff55\",\"text\":\"row "));
        assertThat(data.get("truncated").getAsBoolean()).isFalse();
    }

    @Test
    void aThousandLinesArriveCompletelyWithoutTheFormattedVersion() throws Exception {
        register("flood", sender -> {
            for (int i = 1; i <= 1000; i++) {
                sender.sendMessage(Component.text("flood " + i + " of the long list", NamedTextColor.GREEN));
            }
        });
        start();

        JsonObject data = run("flood");

        assertThat(data.getAsJsonArray("output")).hasSize(1000);
        assertThat(data.getAsJsonArray("output").get(999).getAsString()).isEqualTo("flood 1000 of the long list");
        assertThat(data.get("truncated").getAsBoolean()).isFalse();
        assertThat(data.has("formatted")).isFalse();
    }

    private void start() throws Exception {
        session.start(plugin -> when(plugin.getSensitiveCommandRegistry()).thenReturn(registry));
    }

    /** Runs a panel command and returns the {@code data} of the frame the gateway received, checked by the schema. */
    private JsonObject run(String command) throws InterruptedException {
        int earlier = session.stub().gateway().received("command.result").size();
        JsonObject payload = new JsonObject();
        payload.addProperty("command", command);
        session.send("command.execute", null, payload);
        JsonObject frame = session.reply("command.result", earlier + 1);
        ContractSchemas.assertFrameValid(frame);
        return frame.getAsJsonObject("payload").getAsJsonObject("data");
    }

    private void register(String name, Consumer<CommandSender> body) {
        server.getCommandMap().register("fixture", new Command(name) {
            @Override
            public boolean execute(CommandSender sender, String label, String[] args) {
                body.accept(sender);
                return true;
            }
        });
    }
}
