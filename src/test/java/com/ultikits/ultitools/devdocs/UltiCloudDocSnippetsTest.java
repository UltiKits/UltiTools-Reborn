package com.ultikits.ultitools.devdocs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.websocket.CloudPlayerLinks;
import com.ultikits.ultitools.websocket.PanelResponderRegistry;
import com.ultikits.ultitools.websocket.SensitiveCommandRegistry;

/**
 * The Java code blocks of the UltiCloud developer documentation, compiled here.
 * <p>
 * Each block a documentation page shows lives in this class between a pair of
 * {@code docs-snippet:<name>:begin} / {@code :end} marker comments. Tests run the module examples against
 * the public API; the external plugin examples are compile-checked. A page marks the block it shows
 * with the HTML comment {@code <!-- UltiCloudDocSnippetsTest: <name> -->} on the line before the fence;
 * when the system property {@value #DEVDOC_ROOT_PROPERTY} names a checkout of the documentation
 * repository, the page tests assert that the block equals the snippet text (indentation removed), so the
 * page and the compiled code cannot drift apart. The daily documentation workflow compares against
 * the documentation {@code alpha} branch. Without the property, only the page comparisons are skipped.
 * <p>
 * Run with the comparison:
 * {@code mvn -B test -Dtest=UltiCloudDocSnippetsTest -Dultitools.devdoc.root=/path/to/UltiTools-Dev-Doc}.
 */
@DisplayName("UltiCloud documentation snippets compile and match the pages")
class UltiCloudDocSnippetsTest {

    /** The system property naming the documentation checkout's root directory. */
    static final String DEVDOC_ROOT_PROPERTY = "ultitools.devdoc.root";

    private static final Path SOURCE =
            Paths.get("src/test/java/com/ultikits/ultitools/devdocs/UltiCloudDocSnippetsTest.java");

    private static final Path COMPATIBILITY = Paths.get("COMPATIBILITY.md");
    private static final Path LEDGER = Paths.get("compatibility/archive/6.x/deprecations.json");
    private static final String ULTI_CLOUD_631_FIXTURE = "/devdocs/ulticloud-6.3.1-removals.txt";

    private static final String PANEL_EN = "docs/src/guide/advanced/panel-integration.md";
    private static final String PANEL_ZH = "docs/src/zh/guide/advanced/panel-integration.md";
    private static final String SENSITIVE_EN = "docs/src/guide/advanced/panel/sensitive-commands.md";
    private static final String SENSITIVE_ZH = "docs/src/zh/guide/advanced/panel/sensitive-commands.md";
    private static final String PLAYER_LINK_EN = "docs/src/guide/advanced/player-link.md";
    private static final String PLAYER_LINK_ZH = "docs/src/zh/guide/advanced/player-link.md";

    // docs-snippet:player-link-handler:begin
    public class PanelLinkHandler implements CloudPlayerLinks.LinkEventHandler {

        private final AccountStore accounts;

        public interface AccountStore {
            CloudPlayerLinks.GameAccountResult inTransaction(
                    Function<AccountTransaction, CloudPlayerLinks.GameAccountResult> work);
        }

        public interface AccountTransaction {
            CloudPlayerLinks.GameAccountResult findResult(String completionId);

            boolean insertAccountIfAbsent(UUID playerUuid, String playerName);

            void saveResult(String completionId, CloudPlayerLinks.GameAccountResult result);
        }

        public PanelLinkHandler(AccountStore accounts) {
            this.accounts = accounts;
        }

        /** Call from registerSelf() with UltiTools.getInstance().getCloudPlayerLinks(). */
        public void install(UltiToolsPlugin module, CloudPlayerLinks links) {
            links.setHandler(module, this);
        }

        /** Call from onUnregister(); the framework also releases the handler when the module unloads. */
        public void uninstall(UltiToolsPlugin module, CloudPlayerLinks links) {
            links.removeHandler(module);
        }

        @Override
        public CompletableFuture<CloudPlayerLinks.GameAccountResult> onCompleted(
                CloudPlayerLinks.LinkCompletion completion) {
            if (!completion.provisionGameAccount()) {
                return CompletableFuture.completedFuture(CloudPlayerLinks.GameAccountResult.NOT_REQUESTED);
            }
            // Runs on a framework worker thread: blocking work, such as a database write, is allowed here.
            var result = accounts.inTransaction(transaction -> {
                String completionId = completion.completionId();
                var saved = transaction.findResult(completionId);
                if (saved != null) {
                    return saved;
                }
                var outcome = transaction.insertAccountIfAbsent(completion.playerUuid(), completion.playerName())
                        ? CloudPlayerLinks.GameAccountResult.CREATED
                        : CloudPlayerLinks.GameAccountResult.ACCOUNT_EXISTS;
                transaction.saveResult(completionId, outcome);
                return outcome;
            });
            return CompletableFuture.completedFuture(result);
        }

        @Override
        public void onExpired(CloudPlayerLinks.LinkExpiry expiry) {
            // Optional: tell the player, if online, that the link can no longer be used.
        }
    }
    // docs-snippet:player-link-handler:end

    // docs-snippet:player-link-create:begin
    public class PanelLinkRequest {

        /** Asks for a link for one player; send the returned text to the player on the main thread. */
        public CompletableFuture<String> request(UltiToolsPlugin module, CloudPlayerLinks links,
                                                 UUID playerUuid, String playerName, boolean loggedIn) {
            CloudPlayerLinks.GameAuth auth = CloudPlayerLinks.GameAuth.authPlugin(loggedIn, true);
            return links.create(module, playerUuid, playerName, auth,
                            EnumSet.of(CloudPlayerLinks.LinkProof.IN_GAME_SESSION,
                                    CloudPlayerLinks.LinkProof.LINKED_WEB_ACCOUNT))
                    .thenApply(creation -> {
                        if (creation.failure() == null) {
                            return "Open " + creation.url() + " within 10 minutes. The link works once.";
                        }
                        switch (creation.failure()) {
                            case NOT_CONNECTED:
                                return "This server is not connected to UltiCloud.";
                            case RATE_LIMITED:
                                return "Too many links were requested. Try again later.";
                            case LINK_NOT_PERMITTED:
                                return "UltiCloud does not allow a link for this server or player.";
                            default:
                                return "No link could be created. Try again later.";
                        }
                    });
        }
    }
    // docs-snippet:player-link-create:end

    @Test
    @DisplayName("player-link request: offers the proofs, renders a link and every failure")
    void playerLinkRequestRuns() throws Exception {
        RecordingTransport transport = new RecordingTransport();
        CloudPlayerLinks links = new CloudPlayerLinks(transport);
        UltiToolsPlugin module = mock(UltiToolsPlugin.class);
        UUID player = UUID.fromString("0f8fad5b-d9cb-469f-a165-70867728950e");
        PanelLinkRequest request = new PanelLinkRequest();

        transport.answer = CloudPlayerLinks.LinkCreation.created("01JBQ0000000000000000000L1",
                "https://panel.example.invalid/link/abc", java.time.Instant.ofEpochSecond(1_800_000_600L),
                Arrays.asList(CloudPlayerLinks.LinkProof.IN_GAME_SESSION));
        assertThat(request.request(module, links, player, "Steve", true).get(5, TimeUnit.SECONDS))
                .isEqualTo("Open https://panel.example.invalid/link/abc within 10 minutes. The link works once.");
        assertThat(transport.offered.get(0)).containsExactlyInAnyOrder(CloudPlayerLinks.LinkProof.IN_GAME_SESSION,
                CloudPlayerLinks.LinkProof.LINKED_WEB_ACCOUNT);

        for (CloudPlayerLinks.Failure failure : CloudPlayerLinks.Failure.values()) {
            transport.answer = CloudPlayerLinks.LinkCreation.failed(failure, "safe text");
            assertThat(request.request(module, links, player, "Steve", false).get(5, TimeUnit.SECONDS))
                    .as("text for %s", failure).isNotEmpty().doesNotContain("null");
        }
        assertThat(transport.events).containsOnly("create");
    }

    @Test
    @DisplayName("player-link request: both pages show the compiled snippet unchanged")
    void playerLinkRequestPages() throws IOException {
        assertPageShows(PLAYER_LINK_EN, "player-link-create");
        assertPageShows(PLAYER_LINK_ZH, "player-link-create");
    }

    @Test
    @DisplayName("player-link handler: installs on the API, provisions once, answers every completion")
    void playerLinkHandlerRuns(@TempDir Path stateDirectory) throws Exception {
        RecordingTransport transport = new RecordingTransport();
        CloudPlayerLinks links = new CloudPlayerLinks(transport);
        UltiToolsPlugin module = mock(UltiToolsPlugin.class);
        FileAccountStore store = new FileAccountStore(stateDirectory.resolve("accounts.properties"));
        PanelLinkHandler handler = new PanelLinkHandler(store);

        handler.install(module, links);
        assertThat(transport.events).containsExactly("setHandler");
        assertThat(transport.handler).isSameAs(handler);
        assertThat(transport.owner).isSameAs(module);

        UUID player = UUID.fromString("0f8fad5b-d9cb-469f-a165-70867728950e");
        CloudPlayerLinks.LinkCompletion provision = new CloudPlayerLinks.LinkCompletion("01JBQ0000000000000000000A1",
                "01JBQ0000000000000000000L1", CloudPlayerLinks.LinkProof.WEB_REGISTRATION, player, "Steve", true,
                "steve-web");
        assertThat(transport.handler.onCompleted(provision).get(5, TimeUnit.SECONDS))
                .isEqualTo(CloudPlayerLinks.GameAccountResult.CREATED);
        assertThat(transport.handler.onCompleted(provision).get(5, TimeUnit.SECONDS))
                .isEqualTo(CloudPlayerLinks.GameAccountResult.CREATED);

        CloudPlayerLinks.LinkCompletion noAccount = new CloudPlayerLinks.LinkCompletion("01JBQ0000000000000000000A2",
                "01JBQ0000000000000000000L2", CloudPlayerLinks.LinkProof.IN_GAME_SESSION, player, "Steve", false, null);
        assertThat(transport.handler.onCompleted(noAccount).get(5, TimeUnit.SECONDS))
                .isEqualTo(CloudPlayerLinks.GameAccountResult.NOT_REQUESTED);
        assertThat(store.accountInsertAttempts).isEqualTo(1);

        transport.handler.onExpired(new CloudPlayerLinks.LinkExpiry("01JBQ0000000000000000000L3", player, "Steve",
                CloudPlayerLinks.ExpiryReason.EXPIRED));

        handler.uninstall(module, links);
        assertThat(transport.events).containsExactly("setHandler", "removeHandler");
    }

    @Test
    @DisplayName("player-link handler: a restart does not provision a redelivered completion twice")
    void playerLinkHandlerReplaysCompletionAfterRestart(@TempDir Path stateDirectory) throws Exception {
        UUID player = UUID.fromString("0f8fad5b-d9cb-469f-a165-70867728950e");
        CloudPlayerLinks.LinkCompletion first = new CloudPlayerLinks.LinkCompletion("01JBQ0000000000000000000A1",
                "01JBQ0000000000000000000L1", CloudPlayerLinks.LinkProof.WEB_REGISTRATION, player, "Steve", true,
                "steve-web");
        CloudPlayerLinks.LinkCompletion second = new CloudPlayerLinks.LinkCompletion("01JBQ0000000000000000000A2",
                "01JBQ0000000000000000000L2", CloudPlayerLinks.LinkProof.WEB_REGISTRATION, player, "Steve", true,
                "steve-web");

        Path stateFile = stateDirectory.resolve("accounts.properties");
        FileAccountStore initialStore = new FileAccountStore(stateFile);
        PanelLinkHandler beforeRestart = new PanelLinkHandler(initialStore);
        assertThat(beforeRestart.onCompleted(first).get(5, TimeUnit.SECONDS))
                .isEqualTo(CloudPlayerLinks.GameAccountResult.CREATED);
        assertThat(beforeRestart.onCompleted(second).get(5, TimeUnit.SECONDS))
                .isEqualTo(CloudPlayerLinks.GameAccountResult.ACCOUNT_EXISTS);

        assertThat(initialStore.accountInsertAttempts).isEqualTo(2);

        FileAccountStore reopenedStore = new FileAccountStore(stateFile);
        PanelLinkHandler afterRestart = new PanelLinkHandler(reopenedStore);
        assertThat(afterRestart.onCompleted(second).get(5, TimeUnit.SECONDS))
                .isEqualTo(CloudPlayerLinks.GameAccountResult.ACCOUNT_EXISTS);
        assertThat(afterRestart.onCompleted(first).get(5, TimeUnit.SECONDS))
                .isEqualTo(CloudPlayerLinks.GameAccountResult.CREATED);
        assertThat(reopenedStore.accountInsertAttempts).isZero();
    }

    @Test
    @DisplayName("player-link handler: the English page shows the compiled snippet unchanged")
    void playerLinkHandlerEnglishPage() throws IOException {
        assertPageShows(PLAYER_LINK_EN, "player-link-handler");
    }

    @Test
    @DisplayName("player-link handler: the Chinese page shows the compiled snippet unchanged")
    void playerLinkHandlerChinesePage() throws IOException {
        assertPageShows(PLAYER_LINK_ZH, "player-link-handler");
    }

    private static void registerSensitiveCommands() {
        // docs-snippet:sensitive-commands:begin
        // In registerSelf(): names and aliases, not full command lines.
        UltiTools.getInstance().getSensitiveCommandRegistry().register("privateaction", "paction");
        // docs-snippet:sensitive-commands:end
    }

    @Test
    @DisplayName("sensitive commands: the registered names are redacted on their way to UltiCloud")
    void sensitiveCommandsRun() {
        SensitiveCommandRegistry registry = new SensitiveCommandRegistry();
        UltiTools framework = mock(UltiTools.class);
        when(framework.getSensitiveCommandRegistry()).thenReturn(registry);
        try (var singleton = mockStatic(UltiTools.class)) {
            singleton.when(UltiTools::getInstance).thenReturn(framework);
            registerSensitiveCommands();
        }

        assertThat(registry.registeredNames()).containsExactly("paction", "privateaction");
        assertThat(registry.redactCommandLine("/privateaction example-argument")).isEqualTo("/privateaction ***");
        assertThat(registry.isSensitive("/Example:PACTION example-argument")).isTrue();
        assertThat(registry.redactText("Steve issued server command: /paction first second"))
                .isEqualTo("Steve issued server command: /paction ***");
        assertThat(registry.redactCommandLine("/msg Alex hi")).isEqualTo("/msg Alex hi");
        assertThat(SensitiveCommandRegistry.commandName("/Example:SPAWN now")).isEqualTo("spawn");
    }

    @Test
    @DisplayName("sensitive commands: both sensitive-commands pages show the compiled snippet unchanged")
    void sensitiveCommandsPages() throws IOException {
        assertPageShows(SENSITIVE_EN, "sensitive-commands");
        assertPageShows(SENSITIVE_ZH, "sensitive-commands");
    }

    abstract static class ExampleModule extends UltiToolsPlugin {
        // docs-snippet:module-responders:begin
        @Override
        public boolean registerSelf() {
            UltiTools.getInstance().getPanelResponderRegistry().registerResponder(
                    "example.status", data -> CompletableFuture.completedFuture(new JsonPrimitive("ready")),
                    getPluginName(), this);
            return true;
        }
        // docs-snippet:module-responders:end
    }

    @Test
    @DisplayName("module responders: reached by identifier and action")
    void moduleRespondersRun() throws Exception {
        PanelResponderRegistry registry = new PanelResponderRegistry();
        try (var singleton = mockStatic(UltiTools.class)) {
            UltiTools framework = mock(UltiTools.class);
            when(framework.getPanelResponderRegistry()).thenReturn(registry);
            singleton.when(UltiTools::getInstance).thenReturn(framework);
            ExampleModule module = mock(ExampleModule.class, CALLS_REAL_METHODS);
            doReturn("Example").when(module).getPluginName();
            doReturn("example").when(module).getIdentifyString();
            assertThat(module.registerSelf()).isTrue();

            assertThat(registry.moduleRequestType("example", "status")).isEqualTo("example.status");
            assertThat(registry.moduleRequestType("another", "status")).isNull();
            JsonElement response = registry.dispatch("example.status", new JsonObject(), "01JBQ0000000000000000000R1")
                    .get(5, TimeUnit.SECONDS);
            assertThat(response).isEqualTo(new JsonPrimitive("ready"));
        } finally {
            registry.shutdown();
        }
    }

    @Test
    @DisplayName("module responders: both panel-integration pages show the compiled snippet unchanged")
    void moduleRespondersPages() throws IOException {
        assertPageShows(PANEL_EN, "module-responders");
        assertPageShows(PANEL_ZH, "module-responders");
    }

    // These examples compile but are not invoked; keep the private visibility shown in the docs.
    @SuppressWarnings("PMD.UnusedPrivateMethod")
    abstract static class ExternalPlugin extends JavaPlugin {
        // docs-snippet:external-plugin-responders:begin
        private void registerPanelResponders() {
            UltiTools.getInstance().getPanelResponderRegistry().registerResponder(
                    "example-plugin.status", data -> CompletableFuture.completedFuture(new JsonPrimitive("ready")),
                    getName());
        }
        // docs-snippet:external-plugin-responders:end

        // docs-snippet:external-plugin-player-links:begin
        private CompletableFuture<CloudPlayerLinks.LinkCreation> requestPlayerLink(
                UUID playerUuid, String playerName, CloudPlayerLinks.GameAuth gameAuth,
                Set<CloudPlayerLinks.LinkProof> offeredProofs) {
            CloudPlayerLinks links = UltiTools.getInstance().getCloudPlayerLinks();
            return links.create(this, playerUuid, playerName, gameAuth, offeredProofs);
        }

        private void registerPlayerLinkHandler(CloudPlayerLinks.LinkEventHandler handler) {
            CloudPlayerLinks links = UltiTools.getInstance().getCloudPlayerLinks();
            links.setHandler(this, handler);
        }
        // docs-snippet:external-plugin-player-links:end
    }

    @Test
    void externalPluginRespondersPages() throws IOException {
        assertPageShows(PANEL_EN, "external-plugin-responders");
        assertPageShows(PANEL_ZH, "external-plugin-responders");
    }

    @Test
    void externalPluginPlayerLinksPages() throws IOException {
        assertPageShows(PLAYER_LINK_EN, "external-plugin-player-links");
        assertPageShows(PLAYER_LINK_ZH, "external-plugin-player-links");
    }

    // ---------------------------------------------------------------------------------------------
    // Historical 6.3.1 removals
    // ---------------------------------------------------------------------------------------------

    @Test
    void historicalRemovalsAgreeWithLedger() throws IOException {
        JsonArray ledger = JsonParser.parseString(read(LEDGER)).getAsJsonArray();
        List<String> removals = new ArrayList<>();
        for (JsonElement element : ledger) {
            JsonObject entry = element.getAsJsonObject();
            if (entry.has("since") && entry.get("since").getAsString().startsWith("6.3.1")) {
                removals.add(entry.get("key").getAsString() + " " + entry.get("removedIn").getAsString());
            }
        }
        try (var fixture = getClass().getResourceAsStream(ULTI_CLOUD_631_FIXTURE)) {
            assertThat(fixture).as(ULTI_CLOUD_631_FIXTURE).isNotNull();
            List<String> rows = new String(fixture.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
            assertThat(removals).as("6.3.1 keys and removal versions in %s", LEDGER)
                    .isNotEmpty().containsExactlyInAnyOrderElementsOf(rows);
        }
    }

    @Test
    @DisplayName("COMPATIBILITY.md and its pages keep LF line endings")
    void compatibilityKeepsLf() throws IOException {
        assertThat(read(COMPATIBILITY)).as("COMPATIBILITY.md holds a carriage return").doesNotContain("\r");
        int pages = 0;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(Paths.get("compatibility"), "*.md")) {
            for (Path page : files) {
                assertThat(read(page)).as("%s holds a carriage return", page).doesNotContain("\r");
                pages++;
            }
        }
        assertThat(pages).as("compatibility pages").isPositive();
    }

    // ---------------------------------------------------------------------------------------------
    // Page comparison
    // ---------------------------------------------------------------------------------------------

    /**
     * Asserts that the page under the documentation root shows, in the fenced block after its
     * {@code UltiCloudDocSnippetsTest: <name>} marker, exactly the snippet {@code name} of this source file.
     */
    static void assertPageShows(String page, String name) throws IOException {
        String root = System.getProperty(DEVDOC_ROOT_PROPERTY);
        assumeTrue(root != null && !root.trim().isEmpty(),
                "no documentation checkout given (-D" + DEVDOC_ROOT_PROPERTY + "); page comparison skipped");
        Path file = Paths.get(root, page);
        assertThat(file).as("documentation page %s", page).isRegularFile();
        assertThat(pageBlock(read(file), name)).as("the %s block of %s", name, page).isEqualTo(snippet(name));
    }

    /** The snippet {@code name} of this source file, its common indentation removed. */
    static String snippet(String name) throws IOException {
        List<String> lines = lines(read(SOURCE));
        int begin = indexOf(lines, "// docs-snippet:" + name + ":begin", 0);
        int end = indexOf(lines, "// docs-snippet:" + name + ":end", begin + 1);
        assertThat(begin).as("begin marker of snippet %s", name).isGreaterThanOrEqualTo(0);
        assertThat(end).as("end marker of snippet %s", name).isGreaterThan(begin);
        return dedent(lines.subList(begin + 1, end));
    }

    /** The fenced block that follows the page's marker for {@code name}. */
    static String pageBlock(String page, String name) {
        List<String> lines = lines(page);
        int marker = indexOf(lines, "<!-- UltiCloudDocSnippetsTest: " + name + " -->", 0);
        assertThat(marker).as("page marker for snippet %s", name).isGreaterThanOrEqualTo(0);
        assertThat(marker + 1).as("a fence after the marker of %s", name).isLessThan(lines.size());
        assertThat(lines.get(marker + 1).trim()).as("fence after the marker of %s", name).isEqualTo("```java");
        int close = indexOf(lines, "```", marker + 2);
        assertThat(close).as("closing fence of %s", name).isGreaterThan(marker + 1);
        return dedent(lines.subList(marker + 2, close));
    }

    private static int indexOf(List<String> lines, String trimmed, int from) {
        for (int i = from; i < lines.size(); i++) {
            if (lines.get(i).trim().equals(trimmed)) {
                return i;
            }
        }
        return -1;
    }

    private static String dedent(List<String> block) {
        int indent = Integer.MAX_VALUE;
        for (String line : block) {
            if (!line.trim().isEmpty()) {
                int spaces = 0;
                while (spaces < line.length() && line.charAt(spaces) == ' ') {
                    spaces++;
                }
                indent = Math.min(indent, spaces);
            }
        }
        List<String> out = new ArrayList<>(block.size());
        for (String line : block) {
            String stripped = line.trim().isEmpty() ? "" : line.substring(indent);
            out.add(stripTrailing(stripped));
        }
        while (!out.isEmpty() && out.get(out.size() - 1).isEmpty()) {
            out.remove(out.size() - 1);
        }
        return String.join("\n", out);
    }

    private static String stripTrailing(String line) {
        int end = line.length();
        while (end > 0 && Character.isWhitespace(line.charAt(end - 1))) {
            end--;
        }
        return line.substring(0, end);
    }

    private static List<String> lines(String text) {
        return Arrays.asList(text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1));
    }

    private static String read(Path file) throws IOException {
        return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
    }

    // ---------------------------------------------------------------------------------------------
    // Test doubles
    // ---------------------------------------------------------------------------------------------

    private static final class FileAccountStore implements PanelLinkHandler.AccountStore {
        private final Path stateFile;
        private int accountInsertAttempts;

        private FileAccountStore(Path stateFile) {
            this.stateFile = stateFile;
        }

        @Override
        public CloudPlayerLinks.GameAccountResult inTransaction(
                Function<PanelLinkHandler.AccountTransaction, CloudPlayerLinks.GameAccountResult> work) {
            Properties state = new Properties();
            try {
                if (Files.exists(stateFile)) {
                    try (var input = Files.newInputStream(stateFile)) {
                        state.load(input);
                    }
                }
                var result = work.apply(new PanelLinkHandler.AccountTransaction() {
                    @Override
                    public CloudPlayerLinks.GameAccountResult findResult(String completionId) {
                        String saved = state.getProperty("completion." + completionId);
                        return saved == null ? null : CloudPlayerLinks.GameAccountResult.valueOf(saved);
                    }

                    @Override
                    public boolean insertAccountIfAbsent(UUID playerUuid, String playerName) {
                        accountInsertAttempts++;
                        return state.putIfAbsent("account." + playerUuid, playerName) == null;
                    }

                    @Override
                    public void saveResult(String completionId, CloudPlayerLinks.GameAccountResult outcome) {
                        state.setProperty("completion." + completionId, outcome.name());
                    }
                });
                Path temporary = Files.createTempFile(stateFile.getParent(), "accounts-", ".tmp");
                try (var output = Files.newOutputStream(temporary)) {
                    state.store(output, null);
                }
                Files.move(temporary, stateFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                return result;
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }
    }

    /** A player-link transport that records what the public API forwards to it. */
    static final class RecordingTransport implements CloudPlayerLinks.Transport {
        final List<String> events = new ArrayList<>();
        UltiToolsPlugin owner;
        CloudPlayerLinks.LinkEventHandler handler;
        final List<Set<CloudPlayerLinks.LinkProof>> offered = new ArrayList<>();
        CloudPlayerLinks.LinkCreation answer = CloudPlayerLinks.LinkCreation.failed(
                CloudPlayerLinks.Failure.NOT_CONNECTED, "not connected");

        @Override
        public CompletableFuture<CloudPlayerLinks.LinkCreation> create(UltiToolsPlugin requester, UUID playerUuid,
                String playerName, CloudPlayerLinks.GameAuth gameAuth, Set<CloudPlayerLinks.LinkProof> offeredProofs) {
            events.add("create");
            offered.add(offeredProofs);
            return CompletableFuture.completedFuture(answer);
        }

        @Override
        public void setHandler(UltiToolsPlugin owner, CloudPlayerLinks.LinkEventHandler handler) {
            events.add("setHandler");
            this.owner = owner;
            this.handler = handler;
        }

        @Override
        public void removeHandler(UltiToolsPlugin owner) {
            events.add("removeHandler");
            if (this.owner == owner) {
                this.handler = null;
                this.owner = null;
            }
        }
    }
}
