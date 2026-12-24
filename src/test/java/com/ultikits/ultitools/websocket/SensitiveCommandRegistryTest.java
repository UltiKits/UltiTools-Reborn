package com.ultikits.ultitools.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeout;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Pins the matching, normalisation and redaction rules of {@link SensitiveCommandRegistry}.
 */
@DisplayName("SensitiveCommandRegistry rules")
@Timeout(value = 30, unit = TimeUnit.SECONDS)
class SensitiveCommandRegistryTest {

    private SensitiveCommandRegistry registry;

    @BeforeEach
    void setUp() {
        registry = new SensitiveCommandRegistry();
    }

    @Nested
    @DisplayName("the framework's own registry (issue #869)")
    class FrameworkCommands {

        @Test
        @DisplayName("redacts the re-pair code of /ulticloud login <code> in a player command line")
        void redactsTheRepairCode() {
            SensitiveCommandRegistry framework = SensitiveCommandRegistry.withFrameworkCommands();
            String code = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_AbCdE";

            assertThat(framework.redactText("Steve issued server command: /ulticloud login " + code))
                    .isEqualTo("Steve issued server command: /ulticloud ***");
            assertThat(framework.redactText("Steve issued server command: /ultitools:ulticloud login " + code))
                    .doesNotContain(code);
            assertThat(framework.isSensitive("/ulticloud login " + code)).isTrue();
        }

        @Test
        @DisplayName("a registry constructed directly still starts empty")
        void constructedRegistryStartsEmpty() {
            assertThat(registry.isSensitive("/ulticloud login x")).isFalse();
        }
    }

    @Nested
    @DisplayName("normalize")
    class Normalize {

        @Test
        @DisplayName("strips one leading slash and a namespace prefix, lower-cases")
        void stripsSlashAndNamespace() {
            assertThat(SensitiveCommandRegistry.normalize("/login")).isEqualTo("login");
            assertThat(SensitiveCommandRegistry.normalize("ultilogin:login")).isEqualTo("login");
            assertThat(SensitiveCommandRegistry.normalize("/UltiLogin:LOGIN")).isEqualTo("login");
        }

        @Test
        @DisplayName("strips only one leading slash")
        void onlyOneSlash() {
            assertThat(SensitiveCommandRegistry.normalize("//login")).isEqualTo("/login");
        }

        @Test
        @DisplayName("a bare namespace, null and blank give an empty string")
        void emptyCases() {
            assertThat(SensitiveCommandRegistry.normalize("login:")).isEmpty();
            assertThat(SensitiveCommandRegistry.normalize(null)).isEmpty();
            assertThat(SensitiveCommandRegistry.normalize("   ")).isEmpty();
        }
    }

    @Nested
    @DisplayName("register and isSensitive")
    class Matching {

        @Test
        @DisplayName("matches with or without slash, any case, any namespace")
        void matchesVariants() {
            registry.register("l", "reg");
            assertThat(registry.isSensitive("/l pw")).isTrue();
            assertThat(registry.isSensitive("L pw")).isTrue();
            assertThat(registry.isSensitive("ultilogin:reg a b")).isTrue();
        }

        @Test
        @DisplayName("the four documented spellings of a registered login all match")
        void documentedSpellings() {
            registry.register("login");
            assertThat(registry.isSensitive("/login x")).isTrue();
            assertThat(registry.isSensitive("/LOGIN x")).isTrue();
            assertThat(registry.isSensitive("ultilogin:login x")).isTrue();
            assertThat(registry.isSensitive("/ultilogin:Login x")).isTrue();
        }

        @Test
        @DisplayName("a longer name, a split name and an empty line do not match")
        void nonMatches() {
            registry.register("login");
            assertThat(registry.isSensitive("/login2 x")).isFalse();
            assertThat(registry.isSensitive("/log in")).isFalse();
            assertThat(registry.isSensitive("")).isFalse();
            assertThat(registry.isSensitive(null)).isFalse();
        }

        @Test
        @DisplayName("null and blank names are ignored; registering twice is harmless")
        void ignoresNullAndBlank() {
            registry.register((String[]) null);
            registry.register(null, "", "  ", "login:");
            registry.register("login");
            registry.register("/LOGIN", "ultilogin:login");
            assertThat(registry.registeredNames()).containsExactly("login");
        }

        @Test
        @DisplayName("a Turkish default locale does not change matching of LOGIN")
        void localeIndependent() {
            Locale previous = Locale.getDefault();
            try {
                Locale.setDefault(new Locale("tr", "TR"));
                registry.register("LOGIN");
                assertThat(SensitiveCommandRegistry.normalize("LOGIN")).isEqualTo("login");
                assertThat(registry.registeredNames()).containsExactly("login");
                assertThat(registry.isSensitive("/LOGIN pw")).isTrue();
                assertThat(registry.redactText("x /LOGIN pw")).isEqualTo("x /LOGIN ***");
            } finally {
                Locale.setDefault(previous);
            }
        }
    }

    @Nested
    @DisplayName("redactCommandLine")
    class RedactCommandLine {

        @BeforeEach
        void register() {
            registry.register("login");
        }

        @Test
        @DisplayName("replaces the arguments of a registered command")
        void replacesArguments() {
            assertThat(registry.redactCommandLine("/login hunter2")).isEqualTo("/login ***");
        }

        @Test
        @DisplayName("leaves a registered command without arguments unchanged")
        void noArguments() {
            assertThat(registry.redactCommandLine("/login")).isEqualTo("/login");
            assertThat(registry.redactCommandLine("/login   ")).isEqualTo("/login   ");
        }

        @Test
        @DisplayName("leaves an unregistered command and null unchanged")
        void unregistered() {
            assertThat(registry.redactCommandLine("/msg Alex hi")).isEqualTo("/msg Alex hi");
            assertThat(registry.redactCommandLine(null)).isNull();
        }
    }

    @Nested
    @DisplayName("redactText")
    class RedactText {

        @BeforeEach
        void register() {
            registry.register("login", "register");
        }

        @Test
        @DisplayName("redacts the console's command-dispatch phrasing")
        void dispatchPhrasing() {
            assertThat(registry.redactText("Steve issued server command: /register a b"))
                    .isEqualTo("Steve issued server command: /register ***");
        }

        @Test
        @DisplayName("redacts each line of multi-line text independently, keeping line breaks")
        void multiLine() {
            String text = "first /login pw1\nkept line\r\nthird /register a b\rlast /home x";
            assertThat(registry.redactText(text))
                    .isEqualTo("first /login ***\nkept line\r\nthird /register ***\rlast /home x");
        }

        @Test
        @DisplayName("redacts a command that follows a quote character")
        void quotedCommand() {
            assertThat(registry.redactText("said \"/login pw\"")).isEqualTo("said \"/login ***");
            assertThat(registry.redactText("said '/login pw'")).isEqualTo("said '/login ***");
        }

        @Test
        @DisplayName("a closing quote alone is not an argument")
        void closingQuoteOnly() {
            assertThat(registry.redactText("typed \"/login\" again")).isEqualTo("typed \"/login ***");
            assertThat(registry.redactText("typed \"/login\"")).isEqualTo("typed \"/login\"");
        }

        @Test
        @DisplayName("a slash inside a word or URL is not a command start")
        void urlUnchanged() {
            assertThat(registry.redactText("see http://x/login/y")).isEqualTo("see http://x/login/y");
            assertThat(registry.redactText("path a/login b")).isEqualTo("path a/login b");
        }

        @Test
        @DisplayName("a double-slash command is a different command")
        void doubleSlash() {
            assertThat(registry.redactText("//login pw")).isEqualTo("//login pw");
        }

        @Test
        @DisplayName("namespaced and upper-case spellings in text are redacted")
        void namespacedInText() {
            assertThat(registry.redactText("x /UltiLogin:LOGIN pw")).isEqualTo("x /UltiLogin:LOGIN ***");
        }

        @Test
        @DisplayName("a command without arguments, unrelated text and null are unchanged")
        void unchangedCases() {
            assertThat(registry.redactText("Steve issued server command: /login"))
                    .isEqualTo("Steve issued server command: /login");
            assertThat(registry.redactText("Steve issued server command: /home set base"))
                    .isEqualTo("Steve issued server command: /home set base");
            assertThat(registry.redactText("")).isEmpty();
            assertThat(registry.redactText(null)).isNull();
        }

        @Test
        @DisplayName("an earlier unregistered command on the line is kept")
        void earlierCommandKept() {
            assertThat(registry.redactText("/home a then /login pw"))
                    .isEqualTo("/home a then /login ***");
        }

        @Test
        @DisplayName("an empty registry returns the very same text")
        void emptyRegistryIdentity() {
            String text = "Steve issued server command: /login pw";
            assertThat(new SensitiveCommandRegistry().redactText(text)).isSameAs(text);
        }

        @Test
        @DisplayName("redaction is idempotent")
        void idempotent() {
            String once = registry.redactText("said \"/login pw\" and /register a");
            assertThat(registry.redactText(once)).isEqualTo(once);
        }
    }

    @Nested
    @DisplayName("commandName")
    class CommandName {

        @Test
        @DisplayName("is the normalised first token")
        void normalisedFirstToken() {
            assertThat(SensitiveCommandRegistry.commandName("/ultilogin:Login pw")).isEqualTo("login");
            assertThat(SensitiveCommandRegistry.commandName("  /spawn")).isEqualTo("spawn");
            assertThat(SensitiveCommandRegistry.commandName("/MSG Alex hi")).isEqualTo("msg");
            assertThat(SensitiveCommandRegistry.commandName(null)).isEmpty();
            assertThat(SensitiveCommandRegistry.commandName("   ")).isEmpty();
        }
    }

    /**
     * Minecraft lets every character a player can put in the chat box through to the server except those below U+0020,
     * U+007F and the section sign, so each of these can stand between a command and its arguments.
     */
    @Nested
    @DisplayName("separators other than an ASCII space")
    class Separators {

        @BeforeEach
        void register() {
            registry.register("login", "l");
        }

        @ParameterizedTest(name = "code point {0}")
        @ValueSource(ints = {
                // whitespace, no-break and typographic spaces, line and paragraph separators
                0x20, 0x9, 0x3000, 0x2003, 0x2028, 0x2029, 0xA0, 0x2007, 0x202F,
                // control and format characters, a supplementary one included
                0x85, 0x9F, 0xAD, 0x180E, 0x200B, 0x200C, 0x200D, 0x200E, 0x202E, 0x2060, 0xFEFF, 0xE0020,
                // characters of other categories that are drawn blank or not at all
                0x34F, 0x115F, 0x1160, 0x17B4, 0x180B, 0x2800, 0x3164, 0xFE0F, 0xFFA0, 0xE0100})
        void hideNeitherTheCommandNorItsArguments(int codePoint) {
            String s = Character.toString(codePoint);
            String issued = "Steve issued server command: ";

            // after the name
            assertThat(registry.redactText(issued + "/login" + s + "pw" + s + "pw"))
                    .isEqualTo(issued + "/login ***");
            assertThat(registry.redactCommandLine("example:LOGIN" + s + "pw")).isEqualTo("example:LOGIN ***");
            assertThat(registry.isSensitive("/login" + s + "pw")).isTrue();
            assertThat(SensitiveCommandRegistry.commandName("/login" + s + "pw")).isEqualTo("login");
            // between the slash and the name
            assertThat(registry.redactText(issued + "/" + s + "login pw")).isEqualTo(issued + "/" + s + "login ***");
            assertThat(registry.redactCommandLine("/" + s + "login pw")).isEqualTo("/" + s + "login ***");
            assertThat(SensitiveCommandRegistry.commandName("/" + s + "login pw")).isEqualTo("login");
            // before the slash
            assertThat(registry.redactText("said" + s + "/login pw")).isEqualTo("said" + s + "/login ***");
            assertThat(registry.redactCommandLine(s + "/login pw")).isEqualTo(s + "/login ***");
            // alone after the name: only whitespace is certainly no argument
            boolean kept = Character.isWhitespace(codePoint);
            assertThat(registry.redactText(issued + "/login" + s)).isEqualTo(issued + "/login" + (kept ? s : " ***"));
            assertThat(registry.redactCommandLine("/login" + s)).isEqualTo("/login" + (kept ? s : " ***"));
        }

        @ParameterizedTest(name = "code point {0}")
        @ValueSource(ints = {0xA0, 0x85, 0xAD, 0x200B, 0x3164, 0xFEFF, 0xE0020})
        void insideTheNameDoNotHideIt(int codePoint) {
            String s = Character.toString(codePoint);

            assertThat(registry.redactText("x /lo" + s + "gin pw")).isEqualTo("x /lo" + s + "gin ***");
            assertThat(registry.redactText("x /lo" + s + "gin" + s + "pw")).isEqualTo("x /lo" + s + "gin ***");
            assertThat(registry.isSensitive("/example" + s + ":" + s + "lo" + s + "gin pw")).isTrue();
        }

        @Test
        @DisplayName("a registered name that holds such a character still matches")
        void registeredNameWithAnInvisibleCharacter() {
            registry.register("si\u200Cgn", "pass\u00A0word", "\u200B/pin\u00A0");

            assertThat(registry.redactText("x /si\u200Cgn pw")).isEqualTo("x /si\u200Cgn ***");
            assertThat(registry.redactText("x /sign\u200Bpw")).isEqualTo("x /sign ***");
            assertThat(registry.redactText("x /pass\u00A0word pw")).isEqualTo("x /pass\u00A0word ***");
            assertThat(registry.redactText("x /pin 1")).isEqualTo("x /pin ***");
            assertThat(registry.registeredNames()).containsExactly("l", "login", "password", "pin", "sign");
        }

        @Test
        @DisplayName("a quote character ends the name in a command line as it does in text")
        void quoteEndsTheName() {
            assertThat(registry.redactText("x /login\"pw\"")).isEqualTo("x /login ***");
            assertThat(registry.redactCommandLine("/login\"pw\"")).isEqualTo("/login ***");
            assertThat(SensitiveCommandRegistry.commandName("/login'pw")).isEqualTo("login");
            registry.register("l'aide");
            assertThat(registry.redactCommandLine("/l'aide pw")).startsWith("/l").doesNotContain("pw");
        }

        @ParameterizedTest
        @ValueSource(strings = {"/loginfo pw", "/login2 pw", "/login-info pw", "/login_info pw", "/login.info pw",
                "/logi pw", "/list pw", "/log in", "/login\u00E9 pw", "/login\u4E2D pw", "/login\uD83D\uDE00 pw",
                "//login pw", "/login:info pw", "/home\u00A0login pw", "/home\u200Blogin pw"})
        void anotherCommandIsNotRedacted(String command) {
            String text = "Steve issued server command: " + command;

            assertThat(registry.redactText(text)).isSameAs(text);
            assertThat(registry.redactCommandLine(command)).isSameAs(command);
            assertThat(registry.isSensitive(command)).isFalse();
        }

        @Test
        @DisplayName("a long run of such characters is scanned in one pass")
        void longRunsStayLinear() {
            String text = "/\u200Ba".repeat(200_000) + " /a\u200B".repeat(200_000) + "/\u200B".repeat(200_000)
                    + "/" + "b\u200B".repeat(400_000);

            String redacted = assertTimeout(Duration.ofSeconds(5), () -> registry.redactText(text));

            assertThat(redacted).isSameAs(text);
        }
    }

    /** The server's own commands that run the rest of their line as another command. */
    @Nested
    @DisplayName("a command run by another command")
    class IndirectDispatch {

        @BeforeEach
        void register() {
            registry.register("login", "l");
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "execute as @s run login pw",
                "execute run example:LOGIN pw",
                "minecraft:EXECUTE as @a at @s run login pw",
                "execute as run run login pw",
                "return run login pw",
                "minecraft:return run l pw",
                "execute as @s run return run login pw",
                "execute as @s run execute at @s run login pw",
                "execute as @s run\u2007login\u200Bpw",
                "execute as @s run /login pw"})
        void losesItsArguments(String line) {
            String expected = line.replaceFirst("(?i)(login|run l)\\Wpw$", "$1 ***");

            assertThat(expected).endsWith(" ***").doesNotContain("pw");
            assertThat(registry.redactCommandLine("/" + line)).isEqualTo("/" + expected);
            assertThat(registry.redactCommandLine(line)).isEqualTo(expected);
            assertThat(registry.redactText("Steve issued server command: /" + line))
                    .isEqualTo("Steve issued server command: /" + expected);
            assertThat(registry.redactText("Command exception: /" + line + "\nkept"))
                    .isEqualTo("Command exception: /" + expected + "\nkept");
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "execute as @s run say hello",
                "execute as @s run loginfo pw",
                "execute as @s run login",
                "execute as login run say hello",
                "execute as @s login pw",
                "return 1",
                "return fail",
                "executes as @s run login pw",
                "say run login pw",
                "help execute",
                "home run login pw",
                "execute as @s rerun login pw"})
        void unrelatedLinesAreKept(String line) {
            String text = "Steve issued server command: /" + line;

            assertThat(registry.redactCommandLine("/" + line)).isEqualTo("/" + line);
            assertThat(registry.redactText(text)).isSameAs(text);
        }

        @Test
        void theFirstRegisteredCommandOnTheLineIsCut() {
            assertThat(registry.redactText("said /login a then /execute run login b")).isEqualTo("said /login ***");
            assertThat(registry.redactText("said /execute run say \"/login a\" run login b"))
                    .isEqualTo("said /execute run say \"/login ***");
        }

        @Test
        void aLongLineIsScannedInOnePass() {
            String text = "/execute run ".repeat(200_000);

            String redacted = assertTimeout(Duration.ofSeconds(5), () -> registry.redactText(text));

            assertThat(redacted).isSameAs(text);
        }
    }

    @Nested
    @DisplayName("registeredNames")
    class RegisteredNames {

        @Test
        @DisplayName("is an unmodifiable snapshot")
        void unmodifiableSnapshot() {
            registry.register("login");
            Set<String> snapshot = registry.registeredNames();
            registry.register("register");

            assertThat(snapshot).containsExactly("login");
            assertThatThrownBy(() -> snapshot.add("x")).isInstanceOf(UnsupportedOperationException.class);
            assertThat(registry.registeredNames()).containsExactlyInAnyOrder("login", "register");
        }

        @Test
        @DisplayName("concurrent registration from 8 threads loses nothing")
        void concurrentRegistration() throws Exception {
            int threads = 8;
            int perThread = 500;
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            CountDownLatch start = new CountDownLatch(1);
            try {
                List<Future<?>> futures = new ArrayList<>();
                for (int t = 0; t < threads; t++) {
                    final int id = t;
                    futures.add(pool.submit(() -> {
                        start.await();
                        for (int i = 0; i < perThread; i++) {
                            registry.register("cmd" + id + "x" + i);
                        }
                        return null;
                    }));
                }
                start.countDown();
                for (Future<?> future : futures) {
                    future.get(20, TimeUnit.SECONDS);
                }
            } finally {
                pool.shutdownNow();
            }
            assertThat(registry.registeredNames()).hasSize(threads * perThread);
        }
    }
}
