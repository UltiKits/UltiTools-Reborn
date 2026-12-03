package org.example.ultitools.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.TimeZone;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.command.MessageTarget;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.exceptions.ConfigurationException;
import com.ultikits.ultitools.testkit.UltiToolsTest;

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

@ExtendWith(NoticeTest.EnglishBootZone.class)
@UltiToolsTest(DemoModule.class)
class NoticeTest {
    private static final String FRESH = """
            reminder:
              # Seconds between reminders
              seconds: 300
            notice:
              # Title shown above the notice
              title: Server notice
              # Text of the notice
              text: |-
                Be kind.

                Have fun.
            delivery:
              # How many times to send the notice (1 to 5)
              repeat: 1
            """;
    private static final String UPDATED_NOTICE = FRESH.replace("Server notice", "Today's notice")
            .replace("Be kind.", "Hello!");

    @Autowired
    private DemoModule module;

    // With the default language set to auto, the initial comments depend on the server time zone.
    // Set it before the isolated mock server boots, not after it has already written the file.
    static final class EnglishBootZone implements BeforeAllCallback, AfterAllCallback {
        private TimeZone original;

        @Override
        public void beforeAll(ExtensionContext context) {
            original = TimeZone.getDefault();
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        }

        @Override
        public void afterAll(ExtensionContext context) {
            TimeZone.setDefault(original);
        }
    }

    private Path file() {
        return Path.of(module.getResourceFolderPath(), "config", "notice.yml");
    }

    private static void drain(MessageTarget target) {
        while (target.nextComponentMessage() != null) {
            // Discard join messages or replies to earlier commands.
        }
    }

    private static void expect(MessageTarget target, String text) {
        assertThat(target.nextComponentMessage()).isNotNull().satisfies(component ->
                assertThat(PlainTextComponentSerializer.plainText().serialize(component)).isEqualTo(text));
    }

    @Test
    void generatesNoticeFromDeclaredDefaults() throws IOException {
        assertThat(DemoModule.class.getResource("/config/notice.yml")).isNull();
        assertThat(Files.readAllBytes(file())).containsExactly(FRESH.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void changingTheConfiguredLanguageTranslatesOnlyFrameworkComments(ServerMock server) throws IOException {
        var framework = server.getPluginManager().getPlugin("UltiTools");
        var config = framework.getConfig();
        Object originalLanguage = config.get("language");
        Object originalFallback = config.get("fallback-language");
        byte[] backup = Files.readAllBytes(file());
        try {
            config.set("language", "zh");
            config.set("fallback-language", "zh");
            module.reloadSelf();
            String translated = FRESH.replace("Seconds between reminders", "提醒间隔（秒）")
                    .replace("Title shown above the notice", "公告标题").replace("Text of the notice", "公告正文")
                    .replace("How many times to send the notice (1 to 5)", "公告发送次数（1 至 5）");
            assertThat(Files.readString(file())).isEqualTo(translated);
        } finally {
            config.set("language", originalLanguage);
            config.set("fallback-language", originalFallback);
            Files.write(file(), backup);
            module.reloadSelf();
        }
    }

    @Test
    void showsUsageInsteadOfTheNoticeForHelp(ServerMock server) {
        var console = server.getConsoleSender();
        drain(console);
        assertThat(server.dispatchCommand(console, "dnotice help")).isTrue();
        expect(console, "Usage: /dnotice");
        assertThat(console.nextComponentMessage()).isNull();
    }

    @Test
    void showsTheCurrentNoticeToConsoleAndPlayer(ServerMock server) throws IOException {
        var player = server.addPlayer("Avery");
        var console = server.getConsoleSender();
        drain(player);
        drain(console);
        assertThat(server.dispatchCommand(console, "dnotice")).isTrue();
        expect(console, "Server notice");
        expect(console, "Be kind.\n\nHave fun.");
        byte[] backup = Files.readAllBytes(file());
        try {
            Files.writeString(file(), UPDATED_NOTICE);
            module.reloadSelf();
            assertThat(server.dispatchCommand(player, "dnotice")).isTrue();
            expect(player, "Today's notice");
            expect(player, "Hello!\n\nHave fun.");
        } finally {
            Files.write(file(), backup);
            module.reloadSelf();
        }
    }

    @Test
    void keepsTheLastLoadedNoticeAfterInvalidYaml(ServerMock server) throws IOException {
        var console = server.getConsoleSender();
        drain(console);
        byte[] backup = Files.readAllBytes(file());
        try {
            Files.writeString(file(), UPDATED_NOTICE);
            module.reloadSelf();
            Files.writeString(file(), "notice: [");
            assertThatThrownBy(module::reloadSelf).hasMessageContaining("invalid YAML");
            assertThat(server.dispatchCommand(console, "dnotice")).isTrue();
            expect(console, "Today's notice");
            expect(console, "Hello!\n\nHave fun.");
        } finally {
            Files.write(file(), backup);
            module.reloadSelf();
        }
    }

    @Test
    void rejectsRepeatOutsideTheDeclaredRange() throws IOException {
        byte[] backup = Files.readAllBytes(file());
        try {
            Files.writeString(file(), FRESH.replace("repeat: 1", "repeat: 0"));
            assertThatThrownBy(module::reloadSelf).isInstanceOf(ConfigurationException.class)
                    .hasMessageContaining("repeat").hasMessageContaining("[1.0, 5.0]");
        } finally {
            Files.write(file(), backup);
            module.reloadSelf();
        }
    }

    @Test
    void invalidSecondsKeepTheRunningReminderInterval() throws IOException {
        byte[] backup = Files.readAllBytes(file());
        try {
            Files.writeString(file(), FRESH.replace("seconds: 300", "seconds: 0"));
            assertThat(module.reloadWithReport().getPartialReasons())
                    .anyMatch(reason -> reason.contains("reminder.seconds") && reason.contains("300s"));
        } finally {
            Files.write(file(), backup);
            module.reloadSelf();
        }
    }

    @Test
    void changingSecondsChangesTheRepeatInterval(ServerMock server) throws IOException {
        var player = server.addPlayer("Indigo");
        drain(player);
        byte[] backup = Files.readAllBytes(file());
        try {
            Files.writeString(file(), FRESH.replace("seconds: 300", "seconds: 1").replace("repeat: 1", "repeat: 2"));
            module.reloadSelf();
            server.getScheduler().performTicks(20);
            for (int i = 0; i < 2; i++) {
                expect(player, "Server notice");
                expect(player, "Be kind.\n\nHave fun.");
            }
            server.getScheduler().performTicks(19);
            assertThat(player.nextComponentMessage()).isNull();
            server.getScheduler().performTicks(1);
            expect(player, "Server notice");
        } finally {
            Files.write(file(), backup);
            module.reloadSelf();
        }
    }

    @Test
    void refusesConsoleGreeting(ServerMock server) {
        var console = server.getConsoleSender();
        drain(console);
        assertThat(server.dispatchCommand(console, "ultidemo greet Casey")).isTrue();
        expect(console, "Unknown command");
    }

    @Test
    void reportsPurchaseUnavailableWithoutAnEconomy(ServerMock server) {
        var player = server.addPlayer("Robin");
        drain(player);
        assertThat(server.dispatchCommand(player, "ultidemo buy")).isTrue();
        expect(player, "Economy unavailable.");
    }
}
