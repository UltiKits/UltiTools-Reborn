package com.ultikits.ultitools.commands;

import static com.ultikits.ultitools.commands.CoreCommandMessageTestSupport.assertColour;
import static com.ultikits.ultitools.commands.CoreCommandMessageTestSupport.assertLines;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import com.ultikits.ultitools.utils.CloudAuthManager;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.logging.Level;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.RemoteConsoleCommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Every login callback uses real catalogues; no secret or argument is parsed as markup. */
@Timeout(30)
class CloudLoginCommandTest {
    private static final String REPAIR_CODE = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_AbCdE";
    private static String[] codeBlock(String language, String uri, String code, String link, String minutes) {
        boolean zh = "zh".equals(language);
        return new String[]{
                "========================================",
                zh ? " 要将此服务器绑定到 UltiCloud，请打开：" : " To link this server to UltiCloud, open:",
                " " + uri,
                zh ? " 然后输入以下设备码：" : " and enter the code:",
                " " + code,
                (zh ? " 或直接打开此链接：" : " Or open this link directly: ") + link,
                "========================================",
                zh ? "设备码将在 " + minutes + " 分钟后过期。正在等待确认……"
                        : "The code expires in " + minutes + " minutes. Waiting for confirmation..."
        };
    }

    private static final NamedTextColor[] CODE_COLOURS = {
        NamedTextColor.GREEN, NamedTextColor.GREEN, NamedTextColor.AQUA, NamedTextColor.GREEN,
        NamedTextColor.AQUA, NamedTextColor.GRAY, NamedTextColor.GREEN, NamedTextColor.GRAY
    };

    private static List<CommandSender> senders(String language) {
        Player player = mock(Player.class);
        when(player.locale()).thenReturn(Locale.forLanguageTag(language));
        return List.of(mock(ConsoleCommandSender.class), mock(RemoteConsoleCommandSender.class),
                mock(CommandSender.class), player);
    }

    private static boolean remote(CommandSender sender) {
        return !(sender instanceof ConsoleCommandSender) && !(sender instanceof Player);
    }

    private static void login(CommandSender sender, boolean withCode,
            Consumer<CloudAuthManager.DeviceLoginListener> outcome) {
        try (var auth = mockStatic(CloudAuthManager.class)) {
            if (withCode) {
                auth.when(() -> CloudAuthManager.isWellFormedRepairCode(REPAIR_CODE)).thenCallRealMethod();
                auth.when(() -> CloudAuthManager.loginWithCode(anyString(), any())).thenAnswer(call -> {
                    outcome.accept(call.getArgument(1));
                    return null;
                });
                new CloudLoginCommand().login(sender, REPAIR_CODE);
                auth.verify(() -> CloudAuthManager.loginWithCode(eq(REPAIR_CODE), any()));
                auth.verify(() -> CloudAuthManager.login(any()), never());
            } else {
                auth.when(() -> CloudAuthManager.login(any())).thenAnswer(call -> {
                    outcome.accept(call.getArgument(0));
                    return null;
                });
                new CloudLoginCommand().login(sender);
                auth.verify(() -> CloudAuthManager.login(any()));
            }
        }
    }

    private static void assertLogged(CoreCommandMessageTestSupport fixture, CommandSender sender, String... lines) {
        if (remote(sender)) {
            var logged = inOrder(fixture.logger);
            for (String line : lines) {
                logged.verify(fixture.logger).log(Level.INFO, line);
                assertThat(line).doesNotContain("§", REPAIR_CODE);
            }
            logged.verifyNoMoreInteractions();
        } else {
            verifyNoInteractions(fixture.logger);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void alreadyLinkedIsOneYellowLineForBothLoginForms(String language) {
        try (var fixture = new CoreCommandMessageTestSupport(language)) {
            for (CommandSender sender : senders(language)) {
                for (boolean withCode : new boolean[]{false, true}) {
                    clearInvocations(sender, fixture.logger);
                    login(sender, withCode, listener -> listener.onAlreadyLinked("<red>Survival"));
                    String expected = "zh".equals(language)
                            ? "此服务器已绑定 UltiCloud，名称为 <red>Survival。如需重新绑定，请先执行 /ulticloud logout。"
                            : "This server is already linked to UltiCloud as <red>Survival. Use /ulticloud logout first to link it again.";
                    assertColour(assertLines(sender, expected).getFirst(), NamedTextColor.YELLOW);
                    assertLogged(fixture, sender, expected);
                }
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void alreadyLinkedWithoutANameUsesStatusFallback(String language) {
        try (var fixture = new CoreCommandMessageTestSupport(language)) {
            for (boolean withCode : new boolean[]{false, true}) {
                CommandSender sender = mock(ConsoleCommandSender.class);
                login(sender, withCode, listener -> listener.onAlreadyLinked(null));
                assertLines(sender, "zh".equals(language)
                        ? "此服务器已绑定 UltiCloud，名称为 未命名服务器。如需重新绑定，请先执行 /ulticloud logout。"
                        : "This server is already linked to UltiCloud as an unnamed server. Use /ulticloud logout first to link it again.");
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void rateLimitedUsesTheExistingTranslatedSentence(String language) {
        try (var fixture = new CoreCommandMessageTestSupport(language)) {
            for (CommandSender sender : senders(language)) {
                for (boolean withCode : new boolean[]{false, true}) {
                    clearInvocations(sender, fixture.logger);
                    login(sender, withCode, listener -> listener.onRateLimited(42L));
                    String expected = "zh".equals(language) ? "请等待 42 秒后再试。" : "Please wait 42 seconds before trying again.";
                    assertColour(assertLines(sender, expected).getFirst(), NamedTextColor.RED);
                    assertLogged(fixture, sender, expected);
                }
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void requestingSendsRemoteNoticeButLogsTheLocalSentence(String language) {
        try (var fixture = new CoreCommandMessageTestSupport(language)) {
            for (CommandSender sender : senders(language)) {
                for (boolean withCode : new boolean[]{false, true}) {
                    clearInvocations(sender, fixture.logger);
                    login(sender, withCode, CloudAuthManager.DeviceLoginListener::onRequesting);
                    String local;
                    String notice;
                    if ("zh".equals(language)) {
                        local = withCode ? "正在向 UltiCloud 兑换重新配对代码……" : "正在向 UltiCloud 请求设备码……";
                        notice = withCode ? "正在向 UltiCloud 兑换重新配对代码。结果将显示在服务器控制台。"
                                : "正在向 UltiCloud 请求设备码。设备码和链接将显示在服务器控制台。";
                    } else {
                        local = withCode ? "Redeeming the re-pair code with UltiCloud..."
                                : "Requesting a device code from UltiCloud...";
                        notice = withCode
                                ? "Redeeming the re-pair code with UltiCloud. The result will be printed in the server console."
                                : "Requesting a device code from UltiCloud. The code and the link will be printed in the server console.";
                    }
                    assertColour(assertLines(sender, remote(sender) ? notice : local).getFirst(), NamedTextColor.AQUA);
                    assertLogged(fixture, sender, local);
                }
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void codeBlockHasExactlyEightLinesWithColoursAndPlainRemoteLog(String language) {
        try (var fixture = new CoreCommandMessageTestSupport(language)) {
            for (CommandSender sender : senders(language)) {
                clearInvocations(fixture.logger);
                login(sender, false, listener -> listener.onCode("https://panel.ultikits.com/device", "BCDF-GHJK",
                        "https://panel.ultikits.com/device?code=BCDF-GHJK", 600));
                var expected = codeBlock(language, "https://panel.ultikits.com/device", "BCDF-GHJK",
                        "https://panel.ultikits.com/device?code=BCDF-GHJK", "10");
                var lines = assertLines(sender, expected);
                for (int i = 0; i < lines.size(); i++) {
                    assertColour(lines.get(i), CODE_COLOURS[i]);
                }
                assertLogged(fixture, sender, expected);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void codeArgumentsAreLiteralAndExpirationRoundsUpToAtLeastOneMinute(String language) {
        try (var fixture = new CoreCommandMessageTestSupport(language)) {
            CommandSender sender = mock(ConsoleCommandSender.class);
            long[] seconds = {0, 1, 61};
            String[] minutes = {"1", "1", "2"};
            for (int i = 0; i < seconds.length; i++) {
                clearInvocations(sender);
                long expires = seconds[i];
                login(sender, false, listener -> listener.onCode("https://example.invalid/<red>", "<red>CODE",
                        "https://example.invalid/?code=<red>", expires));
                assertLines(sender, codeBlock(language, "https://example.invalid/<red>", "<red>CODE",
                        "https://example.invalid/?code=<red>", minutes[i]));
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void requestFailureKeepsTheReasonLiteralForBothLoginForms(String language) {
        try (var fixture = new CoreCommandMessageTestSupport(language)) {
            for (CommandSender sender : senders(language)) {
                for (boolean withCode : new boolean[]{false, true}) {
                    clearInvocations(sender, fixture.logger);
                    login(sender, withCode, listener -> listener.onRequestFailed("<red>UltiCloud could not be reached"));
                    String prefix = "zh".equals(language)
                            ? (withCode ? "无法兑换重新配对代码：" : "无法获取设备码：")
                            : (withCode ? "Could not use the re-pair code: " : "Failed to get a device code: ");
                    String expected = prefix + "<red>UltiCloud could not be reached";
                    assertColour(assertLines(sender, expected).getFirst(), NamedTextColor.RED);
                    assertLogged(fixture, sender, expected);
                }
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void malformedRepairCodeNeverLeavesTheServerOrAppearsInTheReply(String language) {
        try (var fixture = new CoreCommandMessageTestSupport(language); var auth = mockStatic(CloudAuthManager.class)) {
            auth.when(() -> CloudAuthManager.isWellFormedRepairCode(anyString())).thenCallRealMethod();
            for (String invalid : new String[]{"short", "has space in it and is long enough to pass the length check ok",
                    "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_AbCd", "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_AbC+E"}) {
                CommandSender sender = mock(ConsoleCommandSender.class);
                new CloudLoginCommand().login(sender, invalid);
                assertLines(sender, "zh".equals(language)
                        ? "这不是有效的 UltiCloud 重新配对代码。请从面板复制完整的代码后重试。"
                        : "That is not a valid UltiCloud re-pair code. Copy the whole code from the panel and try again.");
            }
            auth.verify(() -> CloudAuthManager.loginWithCode(anyString(), any()), never());
        }
    }
}
