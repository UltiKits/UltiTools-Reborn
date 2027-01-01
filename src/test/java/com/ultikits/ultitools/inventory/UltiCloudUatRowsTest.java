package com.ultikits.ultitools.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Checks the gate-3 rows of the UltiCloud protocol v2 client (plan 22-28) in {@code maintainers/uat} and their
 * feature rows in {@code maintainers/features}, so a row change that breaks the inventory's conventions fails {@code mvn verify}.
 * <p>
 * For every listed checklist ID, not a sample: the checklist row exists once with seven cells; its ID, Preconditions,
 * Steps, Expected and Layer cells are non-empty (Covers stays blank, as the file's conventions require when no
 * GUI-excluded class applies); Owned by is {@code codex} or a fully qualified {@code pkg.Class#method}; its Layer
 * is a real-server layer of the conventions list; its Preconditions begin with
 * the environment marker {@code Env: `staging`}, {@code Env: `stub`} or {@code Env: `server`}; every checklist ID its
 * Preconditions cite exists and appears earlier in the file (sweep class 8, Phase 10 D-27a). The feature row of its
 * base ID (the ID without a trailing {@code .neg-<slug>} segment) exists once with nine cells, a Kind, Target, Tier and
 * Manual from the conventions' value sets, the Permission the conventions prescribe for its Kind, and a Source whose
 * every {@code ClassName#member} names a class under {@code src/main/java} whose source mentions that member. The
 * retired rows are absent from both documents, and both documents stay LF.
 * <p>
 * The documents are plain Markdown tables; this is a reader of those tables, nothing more.
 */
class UltiCloudUatRowsTest {

    private static final Path ROOT = Paths.get(System.getProperty("basedir", "."));
    private static final Path FEATURES = ROOT.resolve("maintainers/features");
    private static final Path CHECKLIST = ROOT.resolve("maintainers/uat");
    /** A page in a directory's README, in reading order. Keep in sync with LISTED_PAGE in check-uat-checklist.py. */
    private static final Pattern LISTED_PAGE = Pattern.compile("(?m)^[0-9]+\\. \\[[^\\]]+]\\(([^)/]+\\.md)\\)");
    private static final Path MAIN_SOURCES = ROOT.resolve("src/main/java");
    // Keep in sync with OWNER in .github/scripts/check-uat-checklist.py.
    private static final Pattern AUTOMATED_OWNER = Pattern.compile(
            "(?:[A-Za-z_][A-Za-z0-9_]*\\.)+[A-Za-z_][A-Za-z0-9_$]*#[A-Za-z_][A-Za-z0-9_]*");

    /** Every checklist row this plan writes or rewrites, in no particular order. */
    static final List<String> CHECKLIST_IDS = Collections.unmodifiableList(Arrays.asList(
            "ultitools.ulticloud.login",
            "ultitools.ulticloud.login.neg-rcon",
            "ultitools.ulticloud.login.neg-denied",
            "ultitools.ulticloud.login.neg-expired",
            "ultitools.ulticloud.login.neg-already-linked",
            "ultitools.ulticloud.login.neg-rate-limited",
            "ultitools.ulticloud.status",
            "ultitools.ulticloud.status.neg-not-linked",
            "ultitools.ulticloud.logout",
            "ultitools.ulticloud.logout.neg-not-logged-in",
            "ultitools.ulticloud.logout.neg-mid-poll",
            "ultitools.ulticloud.logout.neg-offline",
            "ultitools.ulticloud.credential-revoked",
            "ultitools.ulticloud.upgrade-required",
            "ultitools.ulticloud.reconnect-backoff",
            "ultitools.ulticloud.legacy-token-cleanup",
            "ultitools.ulticloud.plan-limit",
            "ultitools.ulticloud.reconnect",
            "ultitools.ulticloud.reconnect.neg-not-linked",
            "ultitools.ulticloud.v1-silent",
            "ultitools.ulticloud.help",
            "ultitools.ulticloud.help.neg-bare",
            "ultitools.ulticloud.close-superseded",
            "ultitools.ulticloud.close-long-backoff",
            "ultitools.ulticloud.login.neg-unnamed",
            "ultitools.ulticloud.reconnect.neg-rejected",
            "ultitools.ulticloud.server-id-mismatch",
            // 6.4.0, #869: /ulticloud login <code> with the panel's re-pair code
            "ultitools.ulticloud.login-code",
            "ultitools.ulticloud.login-code.neg-used",
            "ultitools.ulticloud.login-code.neg-expired",
            "ultitools.ulticloud.login-code.neg-malformed",
            "ultitools.cloud.outbox.persist-restart",
            "ultitools.cloud.outbox.overflow",
            "ultitools.cloud.command.ack-result-output",
            "ultitools.cloud.command.dedupe-replay",
            "ultitools.cloud.command.neg-blocked",
            "ultitools.cloud.command.neg-cloud-auth",
            "ultitools.cloud.command.late-output",
            "ultitools.cloud.command.neg-unknown",
            "ultitools.cloud.command.neg-console-only",
            "ultitools.cloud.command.server-floor",
            "ultitools.cloud.responder-completion",
            "ultitools.cloud.sensitive.trace",
            "ultitools.cloud.disconnected-tps",
            "ultitools.cloud.sensitive.redaction",
            "ultitools.cloud.module.request",
            "ultitools.cloud.module.request.neg-no-responder",
            "ultitools.cloud.credential-rotate",
            "ultitools.cloud.player-link",
            "ultitools.cloud.player-link.redelivery-restart",
            "ultitools.cloud.player-link.reply-after-reconnect",
            "ultitools.cloud.player-link.neg-pre-7-module",
            "ultitools.cloud.power",
            "ultitools.cloud.power.neg-disabled",
            "ultitools.cloud.power.neg-no-restart-script",
            "ultitools.cloud.power.restart-reconnect",
            "ultitools.cloud.player-action",
            "ultitools.cloud.player-action.neg-disabled",
            "ultitools.cloud.player-action.neg-offline-player",
            "ultitools.cloud.bans",
            "ultitools.cloud.bans.expiry-and-restart",
            "ultitools.cloud.bans.made-in-game",
            "ultitools.cloud.bans.neg-disabled",
            "ultitools.cloud.bans.neg-not-saved",
            "ultitools.cloud.world-settings",
            "ultitools.cloud.world-settings.neg-refused-values",
            "ultitools.cloud.world-settings.neg-out-of-range",
            "ultitools.cloud.world-settings.neg-hardcore",
            "ultitools.cloud.world-settings.neg-managed-by-plugin",
            "ultitools.cloud.world-settings.neg-disabled",
            "ultitools.cloud.world-save",
            "ultitools.cloud.snapshot-request",
            "ultitools.cloud.config.edit",
            "ultitools.cloud.config.edit.neg-file-changed",
            "ultitools.cloud.config.edit.neg-invalid-value",
            "ultitools.cloud.files.rw",
            "ultitools.cloud.files.neg-path-not-allowed",
            "ultitools.cloud.files.write.neg-conflict",
            "ultitools.cloud.files.manage",
            "ultitools.cloud.files.manage.neg-target-exists",
            "ultitools.cloud.files.manage.neg-protected",
            "ultitools.cloud.files.manage.neg-cleaned-names",
            "ultitools.cloud.files.manage.neg-link-outside",
            "ultitools.cloud.files.manage.neg-directory",
            "ultitools.cloud.files.manage.neg-framework-config",
            "ultitools.cloud.files.manage.neg-disabled",
            "ultitools.cloud.files.manage.neg-shutdown",
            "ultitools.cloud.files.transfer",
            "ultitools.cloud.files.transfer.neg-third",
            "ultitools.cloud.files.transfer.neg-ended",
            "ultitools.cloud.files.transfer.neg-target-exists",
            "ultitools.cloud.files.transfer.neg-checksum",
            "ultitools.cloud.files.transfer.neg-protected",
            "ultitools.cloud.files.transfer.neg-link-outside",
            "ultitools.cloud.files.transfer.neg-too-large",
            "ultitools.cloud.files.transfer.neg-disabled",
            "ultitools.cloud.properties.update",
            "ultitools.cloud.properties.update.neg-refused-key",
            "ultitools.cloud.schedule",
            "ultitools.cloud.schedule.full-list",
            "ultitools.cloud.schedule.neg-changed",
            "ultitools.cloud.schedule.neg-refused-content",
            "ultitools.cloud.schedule.neg-disabled",
            "ultitools.cloud.schedule.neg-unreadable-file",
            "ultitools.cloud.schedule.run",
            "ultitools.cloud.schedule.run.neg-refused",
            "ultitools.cloud.settings-changed",
            "ultitools.cloud.capability-switch-off",
            "ultitools.upm.install.sha256",
            "ultitools.upm.install.neg-sha256-mismatch",
            "ultitools.upm.install.neg-size-mismatch",
            "ultitools.upm.install.neg-license-required",
            "ultitools.upm.install.neg-untrusted",
            "ultitools.upm.update-check.v2",
            // 6.3.0 rows rewritten for protocol v2 (the 22-28 fix round)
            "ultitools.upm.install.neg-incompatible",
            "ultitools.upm.install-version.neg-incompatible",
            "ultitools.upm.versions",
            "ultitools.upm.versions.neg-none-compatible",
            "ultitools.config.panel-roundtrip-server",
            "ultitools.config.panel-map-entry-server",
            "ultitools.language.framework-text",
            "ultitools.language.scaffold-no-legacy-files",
            "ultitools.capability.commands",
            "ultitools.capability.commands.neg-disabled",
            "ultitools.capability.file-delete",
            "ultitools.capability.file-delete.neg-disabled",
            "ultitools.capability.file-delete.neg-directory",
            "ultitools.capability.file-read",
            "ultitools.capability.file-read.neg-disabled",
            "ultitools.capability.file-write",
            "ultitools.capability.file-write.neg-disabled",
            "ultitools.capability.file-write.neg-update-config-disabled",
            "ultitools.capability.logs",
            "ultitools.capability.logs.neg-disabled",
            "ultitools.capability.monitoring",
            "ultitools.capability.monitoring.neg-disabled",
            "ultitools.capability.player-events",
            "ultitools.capability.player-events.neg-disabled",
            "ultitools.capability.server-properties",
            "ultitools.capability.server-properties.neg-disabled",
            "ultitools.remote.error-auto-report",
            "ultitools.remote.log-stream-early-boot",
            "ultitools.remote.log-stream-console-mirror",
            "ultitools.remote.enabled-plugins",
            "ultitools.remote.command-blocklist",
            "ultitools.remote.command-blocklist.neg-namespaced",
            "ultitools.remote.command-blocklist.neg-invalid-value",
            "ultitools.remote.file-delete-link",
            "ultitools.remote.file-delete-link.neg-protected-name",
            "ultitools.remote.file-editable-roots",
            "ultitools.remote.file-editable-roots.neg-outside-root",
            "ultitools.remote.file-editable-roots.neg-protected",
            "ultitools.remote.file-editable-roots.neg-link-outside-root",
            "ultitools.remote.file-editable-roots.neg-link-to-protected",
            "ultitools.remote.file-refusal-audit",
            "ultitools.remote.server-properties-safe-keys-read",
            "ultitools.remote.server-properties-safe-keys",
            "ultitools.remote.server-properties-safe-keys.neg-absent-on-server",
            "ultitools.remote.server-properties-one-line",
            "ultitools.config.protected-file-server",
            "ultitools.config.operator-bytes.anchored-file",
            // Additional stub/staging cloud and remote rows guarded by the same inventory conventions.
            "ultitools.runtime.stop-log-clean",
            "ultitools.lifecycle.reload-keeps-registrations",
            "ultitools.capability.file-write.update-config",
            "ultitools.remote.command-blocklist.empty-list",
            "ultitools.config.config-yml",
            "ultitools.remote.command-blocklist.default-nested",
            "ultitools.module.player-cache.neg-missing-saver",
            "ultitools.module.player-cache",
            "ultitools.cloud.error-report.module-command",
            "ultitools.cloud.error-report.exception-catch-bean",
            "ultitools.cloud.error-report.non-module-null",
            "ultitools.cloud.error-report.identifier-fallback",
            "ultitools.cloud.error-report.same-shape-two-modules",
            "ultitools.cloud.error-report.jar-path-with-space",
            "ultitools.cloud.error-report.truncated-message",
            "ultitools.cloud.command.blocklist-alias-registered.neg-namespaced",
            "ultitools.cloud.command.console-only-execute-run",
            "ultitools.cloud.player-action.teleport-once",
            "ultitools.cloud.hello.prerelease-module-version",
            "ultitools.cloud.capability-switch-off.neg-file-write",
            // 7.10.0, #1877: one step runs the command from the panel
            "ultitools.ul.owed-list"));

    /** Rows retired with the old cloud protocol or the legacy language declarations, in either document. */
    static final List<String> RETIRED_IDS = Collections.unmodifiableList(Arrays.asList(
            "ultitools.ulticloud.request-helper",
            "ultitools.ulticloud.request-helper.neg-not-connected",
            "ultitools.ulticloud.login.neg-already-logged-in",
            "ultitools.ulticloud.status.neg-not-connected",
            "ultitools.runtime.panel-reply",
            "ultitools.config.panel-map-entry",
            "ultitools.capability.file-delete.recursive",
            "ultitools.capability.file-delete.neg-recursive-unset",
            "ultitools.capability.server-properties.update-config",
            "ultitools.capability.server-properties.neg-update-config-disabled",
            "ultitools.remote.log-stream-pause",
            "ultitools.remote.log-stream-levels",
            "ultitools.remote.log-stream-levels-direct",
            "ultitools.remote.log-stream-batch-interval",
            "ultitools.remote.log-stream-batch-interval.neg-below-floor",
            "ultitools.remote.log-stream-start-stop",
            "ultitools.remote.log-stream-status",
            "ultitools.remote.upload-config",
            "ultitools.remote.upload-config.neg-permissions",
            "ultitools.remote.disk-usage",
            "ultitools.remote.server-properties-safe-keys.neg-unsafe-key",
            "ultitools.i18n.declared-missing.warns-once",
            "ultitools.i18n.declared-missing.alias-merged",
            "ultitools.i18n.declared-missing.disk-copy-does-not-mask",
            "ultitools.i18n.complete-declaration.silent"));

    private static final Set<String> LAYERS = new HashSet<>(Arrays.asList(
            "protocol", "java-client", "os-input", "pixel", "server"));
    private static final Set<String> KINDS = new HashSet<>(Arrays.asList(
            "command", "config", "event", "gui", "scheduled", "placeholder", "persistence", "gate"));
    private static final Set<String> TARGETS = new HashSet<>(Arrays.asList("player", "console", "both", "n/a"));
    private static final Set<String> TIERS = new HashSet<>(Arrays.asList("player", "admin", "internal"));
    private static final Set<String> MANUALS = new HashSet<>(Arrays.asList("detailed", "brief", "none"));

    private static final Pattern ENV = Pattern.compile("^Env: `(staging|stub|server)`(;|\\.|$)");
    private static final Pattern CITED_ID = Pattern.compile("ultitools(?:\\.[a-z0-9-]+)+");
    private static final Pattern SOURCE_ITEM =
            Pattern.compile("^([A-Z][A-Za-z0-9]*)#([A-Za-z_][A-Za-z0-9_]*)(\\([^)]*\\))?$");
    private static final Path ERROR_PAGES = ROOT.resolve("src/main/agent-docs/errors");
    /** A diagnostic's code, or the fix or page quoted from it; ErrorCodeDocumentationTest ties pages to the code. */
    private static final Pattern QUOTED_GUIDANCE =
            Pattern.compile("\\[(ULTI-\\d{4})\\]|How to fix: ([^`]+)`|Where to read: ([^`]+)`");
    private static final Pattern CELL_SPLIT = Pattern.compile("(?<!\\\\)\\|");

    /**
     * The UatLinkReceipts fixture's link commands and the one proof each offers, as handover item 7 describes them.
     * The gateway accepts only proofs the request offered, and delivers only completions whose proof it accepted
     * ({@code player.link.create} and {@code player.link.created} in the vendored contract's PROTOCOL.md).
     */
    static final Map<String, String> FIXTURE_LINK_COMMANDS = Map.of(
            "create", "web_registration",
            "createlinked", "linked_web_account");

    private static final Pattern ACCEPTED_PROOFS = Pattern.compile("\"acceptedProofs\":\\[([^\\]]*)\\]");
    private static final Pattern COMPLETION_PROOF = Pattern.compile("\"proof\":\"([a-z_]+)\"");
    private static final Pattern COMPLETION_FIXTURE =
            Pattern.compile("\"type\":\"player\\.link\\.completed\",\"fixture\":\"([a-z-]+)\"");
    private static final Pattern LINK_COMMAND = Pattern.compile("`uatlink ([a-z]+) <");
    private static final Pattern CREATED_SEND =
            Pattern.compile("\"type\":\"player\\.link\\.created\"(?:,\"fixture\":\"([a-z-]+)\")?");
    private static final Path CREATED_FIXTURES = ROOT.resolve(
            "src/test/resources/ulticloud-contract/v2/2.5.1/fixtures/agent/player.link.created/valid");

    @Test
    void everyListedRowHasItsChecklistAndFeatureRow() throws IOException {
        Map<String, List<Row>> checklist = rows(CHECKLIST);
        Map<String, List<Row>> features = rows(FEATURES);
        List<String> problems = new ArrayList<>();
        for (String id : CHECKLIST_IDS) {
            checkChecklistRow(id, checklist.get(id), problems);
            checkFeatureRow(id, base(id), features.get(base(id)), problems);
        }
        assertThat(problems).as("checklist and feature rows of the UltiCloud protocol v2 client").isEmpty();
    }

    /** Every row of the checklist, not only the listed ones: quoted guidance must match the code's own page. */
    @Test
    void quotedErrorGuidanceMatchesThePageOfTheErrorCode() throws IOException {
        List<String> problems = new ArrayList<>();
        int compared = 0;
        for (String line : read(CHECKLIST).split("\n")) {
            String code = null;
            Matcher quote = QUOTED_GUIDANCE.matcher(line);
            while (quote.find()) {
                if (quote.group(1) != null) {
                    code = quote.group(1);
                    continue;
                }
                compared++;
                boolean current = code != null && (quote.group(2) != null
                        ? Files.readAllLines(ERROR_PAGES.resolve(code + ".md")).contains(quote.group(2))
                        : quote.group(3).equals("META-INF/ultitools-docs/errors/" + code + ".md in the UltiTools-API JAR"));
                if (!current) {
                    problems.add(line.split("\\|")[1].trim() + " (" + code + "): " + quote.group());
                }
            }
        }
        assertThat(compared).as("quoted guidance found in the checklist").isPositive();
        assertThat(problems).as("checklist rows whose quoted guidance is not what the framework prints").isEmpty();
    }

    @Test
    void stagingNamingDistinguishesLoginFromPooledServers() throws IOException {
        String text = read(CHECKLIST);
        String staging = text.substring(text.indexOf("- `` Env: `staging`"), text.indexOf("- `` Env: `stub`"))
                .replaceAll("\\s+", " ");
        assertThat(staging).doesNotContain("every server it links");
        assertThat(staging).contains("never the maintainer's own account", "starts with `uc-uat-`")
                .containsSubsequence("`/ulticloud login`", "`uc-uat-<run id>`", "confirmation page")
                .containsSubsequence("`--cloud-creds`", "keeps its pool name", "`uc-uat-` staging test account");
    }

    @Test
    void panelAuthenticationRowSeparatesDirectFramesFromIndirectOutputAndAvoidsAVacuousLoginCheck()
            throws IOException {
        List<Row> found = rows(CHECKLIST).get("ultitools.cloud.command.neg-cloud-auth");
        assertThat(found).hasSize(1);
        List<String> cells = found.get(0).cells;
        assertThat(cells.get(1)).contains("linked", "connected");
        assertThat(cells.get(2)).contains("ultitools:ulticloud login", "execute run ulticloud logout");
        assertThat(cells.get(3)).contains("command_blocked", "normal command output",
                "linked login", "frame is the discriminating evidence");
        assertThat(cells.get(3)).doesNotContain("starts a new login");
        String feature = rows(FEATURES).get("ultitools.cloud.command").get(0).cells.get(1);
        assertThat(feature).contains("direct", "indirect", "command output");
        assertThat(feature).doesNotContain("always refused with `command_blocked`");
    }

    @Test
    void stubPlayerLinkRowsSendOnlyCompletionsWhoseProofWasOfferedAndAccepted() throws IOException {
        String text = read(CHECKLIST);
        Map<String, List<Row>> checklist = rows(CHECKLIST);
        List<String> problems = new ArrayList<>();
        checkFixtureHandover(text, problems);
        for (String id : List.of("ultitools.cloud.player-link.redelivery-restart",
                "ultitools.cloud.player-link.redelivery-after-close")) {
            checkPlayerLinkRow(id, checklist.get(id), problems);
        }
        assertThat(problems).as("player-link stub rows: request, created reply and completion proof agree")
                .isEmpty();
    }

    private static void checkFixtureHandover(String text, List<String> problems) {
        FIXTURE_LINK_COMMANDS.forEach((command, proof) -> {
            Matcher described = Pattern.compile("`uatlink " + command + " <uuid> <name>`\\s+requests a link with "
                    + "`GameAuth\\.none\\(\\)` and only `" + proof.toUpperCase(Locale.ROOT) + "` offered")
                    .matcher(text);
            if (!described.find()) {
                problems.add("handover item 7 does not say that `uatlink " + command + " <uuid> <name>` offers only "
                        + proof.toUpperCase(Locale.ROOT));
            }
        });
    }

    private static void checkPlayerLinkRow(String id, List<Row> found, List<String> problems) {
        if (found == null || found.size() != 1 || found.get(0).cells.size() < 3) {
            problems.add(id + ": expected exactly one checklist row");
            return;
        }
        String steps = found.get(0).cells.get(2);
        checkCreatedSends(id, steps, problems);
        Set<String> completionProofs = completionProofs(id, steps, problems);
        List<List<String>> acceptedLists = acceptedProofs(id, steps, problems);
        Set<String> commands = linkCommands(id, steps, problems);
        checkCompletions(id, completionProofs, acceptedLists, commands, problems);
        checkAcceptedOffers(id, acceptedLists, commands, problems);
    }

    private static void checkCreatedSends(String id, String steps, List<String> problems) {
        // Without a fixture key the stub starts from the first valid fixture by name, an error payload whose
        // `code` the row's keys do not replace, so the frame fails its schema; `url` is the success fixture.
        Matcher created = CREATED_SEND.matcher(steps);
        int createdSends = 0;
        while (created.find()) {
            createdSends++;
            String name = created.group(1);
            if (name == null) {
                problems.add(id + ": a player.link.created send names no fixture; it must name \"fixture\":\"url\"");
            } else if (!"url".equals(name)) {
                problems.add(id + ": a player.link.created send names fixture " + name + ", not url");
            } else if (!Files.isRegularFile(CREATED_FIXTURES.resolve(name + ".json"))) {
                problems.add(id + ": no vendored fixture player.link.created/valid/" + name + ".json");
            }
        }
        if (createdSends == 0) {
            problems.add(id + ": no player.link.created send in Steps");
        }
    }

    private static Set<String> completionProofs(String id, String steps, List<String> problems) {
        Set<String> completionProofs = new TreeSet<>();
        Matcher proof = COMPLETION_PROOF.matcher(steps);
        while (proof.find()) {
            completionProofs.add(proof.group(1));
        }
        Matcher fixture = COMPLETION_FIXTURE.matcher(steps);
        while (fixture.find()) {
            String fixtureProof = fixture.group(1).replace('-', '_');
            if (!completionProofs.contains(fixtureProof) || completionProofs.size() != 1) {
                problems.add(id + ": completion fixture " + fixture.group(1) + " does not match the proofs "
                        + completionProofs);
            }
        }
        if (completionProofs.isEmpty()) {
            problems.add(id + ": no completion proof in Steps");
        }
        return completionProofs;
    }

    private static List<List<String>> acceptedProofs(String id, String steps, List<String> problems) {
        List<List<String>> acceptedLists = new ArrayList<>();
        Matcher accepted = ACCEPTED_PROOFS.matcher(steps);
        while (accepted.find()) {
            List<String> list = new ArrayList<>();
            for (String item : accepted.group(1).split(",")) {
                list.add(item.trim().replace("\"", ""));
            }
            acceptedLists.add(list);
        }
        if (acceptedLists.isEmpty()) {
            problems.add(id + ": no player.link.created reply with acceptedProofs in Steps");
        }
        return acceptedLists;
    }

    private static Set<String> linkCommands(String id, String steps, List<String> problems) {
        Set<String> commands = new TreeSet<>();
        Matcher command = LINK_COMMAND.matcher(steps);
        while (command.find()) {
            commands.add(command.group(1));
        }
        if (commands.isEmpty()) {
            problems.add(id + ": no fixture link command in Steps");
        }
        return commands;
    }

    private static void checkCompletions(String id, Set<String> completionProofs, List<List<String>> acceptedLists,
                                         Set<String> commands, List<String> problems) {
        for (String completion : completionProofs) {
            for (List<String> list : acceptedLists) {
                if (!list.contains(completion)) {
                    problems.add(id + ": completion proof " + completion + " is not among the stub reply's "
                            + "acceptedProofs " + list);
                }
            }
            for (String used : commands) {
                String offered = FIXTURE_LINK_COMMANDS.get(used);
                if (!completion.equals(offered)) {
                    problems.add(id + ": completion proof " + completion + " is not offered by `uatlink " + used
                            + "`, which offers " + offered);
                }
            }
        }
    }

    private static void checkAcceptedOffers(String id, List<List<String>> acceptedLists, Set<String> commands,
                                            List<String> problems) {
        for (List<String> list : acceptedLists) {
            for (String used : commands) {
                String offered = FIXTURE_LINK_COMMANDS.get(used);
                if (!list.stream().allMatch(item -> item.equals(offered))) {
                    problems.add(id + ": acceptedProofs " + list + " name a proof `uatlink " + used
                            + "` does not offer (" + offered + ")");
                }
            }
        }
    }

    @Test
    void preconditionsCiteOnlyEarlierRows() throws IOException {
        Map<String, List<Row>> checklist = rows(CHECKLIST);
        Set<String> sections = checklist.keySet().stream().map(UltiCloudUatRowsTest::section)
                .collect(Collectors.toSet());
        List<String> problems = new ArrayList<>();
        for (String id : CHECKLIST_IDS) {
            List<Row> found = checklist.get(id);
            if (found == null || found.size() != 1 || found.get(0).cells.size() < 2) {
                continue;
            }
            Row row = found.get(0);
            Matcher cited = CITED_ID.matcher(row.cells.get(1));
            while (cited.find()) {
                String other = cited.group();
                List<Row> target = checklist.get(other);
                if (other.equals(id)) {
                    continue;
                }
                if (target == null) {
                    if (sections.contains(section(other))) {
                        problems.add(id + " (line " + row.line + ") cites " + other + ", which is no row of this file");
                    }
                    continue;
                }
                if (target.get(0).line >= row.line) {
                    problems.add(id + " (line " + row.line + ") cites " + other + ", which is on line "
                            + target.get(0).line);
                }
            }
        }
        assertThat(problems).as("Preconditions that cite a later or a missing row (sweep class 8)").isEmpty();
    }

    /**
     * @return the first two segments of a dotted name, such as {@code ultitools.cloud}; a cited name that shares
     *         them with a checklist row is a row citation, while a property name such as {@code ultitools.api.url}
     *         (no row starts {@code ultitools.api.}) is not
     */
    static String section(String dotted) {
        int first = dotted.indexOf('.');
        int second = first < 0 ? -1 : dotted.indexOf('.', first + 1);
        return second < 0 ? dotted : dotted.substring(0, second);
    }

    @Test
    void retiredRowsAreGoneFromBothDocuments() throws IOException {
        Map<String, List<Row>> checklist = rows(CHECKLIST);
        Map<String, List<Row>> features = rows(FEATURES);
        for (String id : RETIRED_IDS) {
            assertThat(checklist).as("retired checklist row " + id).doesNotContainKey(id);
            assertThat(features).as("retired feature row " + id).doesNotContainKey(id);
        }
    }

    @Test
    void bothDocumentsStayLf() throws IOException {
        assertThat(read(FEATURES)).as("feature inventory line endings").doesNotContain("\r");
        assertThat(read(CHECKLIST)).as("UAT checklist line endings").doesNotContain("\r");
    }

    private static void checkChecklistRow(String id, List<Row> found, List<String> problems) {
        if (found == null || found.size() != 1) {
            problems.add(id + ": expected exactly one checklist row, found " + (found == null ? 0 : found.size()));
            return;
        }
        List<String> cells = found.get(0).cells;
        List<String> names = List.of("ID", "Preconditions", "Steps", "Expected", "Layer", "Covers", "Owned by");
        if (cells.size() != names.size()) {
            problems.add(id + ": checklist row has " + cells.size() + " cells, not " + names.size());
            return;
        }
        int coversIndex = names.indexOf("Covers");
        for (int i = 0; i < coversIndex; i++) {
            if (cells.get(i).isEmpty()) {
                problems.add(id + ": empty " + names.get(i) + " cell");
            }
        }
        if (!LAYERS.contains(cells.get(4))) {
            problems.add(id + ": Layer '" + cells.get(4) + "' is not a real-server layer of the conventions");
        }
        if (!ENV.matcher(cells.get(1)).find()) {
            problems.add(id + ": Preconditions do not begin with Env: `staging`, `stub` or `server`");
        }
        String covers = cells.get(coversIndex);
        if (!covers.isEmpty()) {
            problems.add(id + ": Covers names '" + covers + "', but no GUI-excluded class applies");
        }
        String owner = cells.get(names.indexOf("Owned by"));
        if (!"codex".equals(owner) && !AUTOMATED_OWNER.matcher(owner).matches()) {
            problems.add(id + ": invalid 'Owned by' value '" + owner + "'");
        }
    }

    private static void checkFeatureRow(String id, String base, List<Row> found, List<String> problems) {
        if (found == null || found.size() != 1) {
            problems.add(id + ": expected exactly one feature inventory row " + base + ", found "
                    + (found == null ? 0 : found.size()));
            return;
        }
        List<String> cells = found.get(0).cells;
        if (cells.size() != 9) {
            problems.add(base + ": feature row has " + cells.size() + " cells, not 9");
            return;
        }
        for (int i = 0; i < cells.size(); i++) {
            if (cells.get(i).isEmpty()) {
                problems.add(base + ": empty feature cell " + (i + 1));
            }
        }
        String kind = cells.get(2);
        String permission = cells.get(4);
        checkValue(base, "Kind", kind, KINDS, problems);
        checkValue(base, "Target", cells.get(5), TARGETS, problems);
        checkValue(base, "Tier", cells.get(6), TIERS, problems);
        checkValue(base, "Manual", cells.get(7), MANUALS, problems);
        if ("command".equals(kind)) {
            if (!"none (requireOp=true)".equals(permission)) {
                problems.add(base + ": a framework cloud command carries 'none (requireOp=true)', not '" + permission
                        + "'");
            }
        } else if (!"n/a".equals(permission) || !"n/a".equals(cells.get(5))) {
            problems.add(base + ": a " + kind + " row carries Permission and Target n/a");
        }
        checkSource(base, cells.get(8), problems);
    }

    private static void checkValue(String base, String column, String value, Set<String> allowed,
                                   List<String> problems) {
        if (!allowed.contains(value)) {
            problems.add(base + ": " + column + " '" + value + "' is not one of " + allowed);
        }
    }

    private static void checkSource(String base, String source, List<String> problems) {
        for (String item : source.split("[,;] ")) {
            Matcher matcher = SOURCE_ITEM.matcher(item.trim());
            if (!matcher.matches()) {
                problems.add(base + ": Source item '" + item + "' is not ClassName#member");
                continue;
            }
            String text = mainSource(matcher.group(1));
            if (text == null) {
                problems.add(base + ": Source class " + matcher.group(1) + " is not under src/main/java");
            } else if (!Pattern.compile("\\b" + Pattern.quote(matcher.group(2)) + "\\b").matcher(text).find()) {
                problems.add(base + ": " + matcher.group(1) + ".java does not mention " + matcher.group(2));
            }
        }
    }

    private static String mainSource(String className) {
        String fileName = className + ".java";
        try (Stream<Path> files = Files.walk(MAIN_SOURCES)) {
            List<Path> matches = files.filter(path -> path.getFileName().toString().equals(fileName))
                    .collect(Collectors.toList());
            return matches.size() == 1 ? read(matches.get(0)) : null;
        } catch (IOException e) {
            return null;
        }
    }

    /** @return the ID without a trailing {@code .neg-<slug>} segment */
    static String base(String id) {
        int dot = id.lastIndexOf('.');
        return id.substring(dot + 1).startsWith("neg-") ? id.substring(0, dot) : id;
    }

    /** @return every {@code | ultitools...} table row of {@code document}, by its first cell, in file order */
    private static Map<String, List<Row>> rows(Path document) throws IOException {
        Map<String, List<Row>> rows = new LinkedHashMap<>();
        String[] lines = read(document).split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (!line.startsWith("| ultitools.") || !line.trim().endsWith("|")) {
                continue;
            }
            String inner = line.trim();
            inner = inner.substring(1, inner.length() - 1);
            List<String> cells = new ArrayList<>();
            for (String cell : CELL_SPLIT.split(inner, -1)) {
                cells.add(cell.trim());
            }
            rows.computeIfAbsent(cells.get(0), key -> new ArrayList<>()).add(new Row(i + 1, cells));
        }
        return rows;
    }

    /** @return the file, or a directory's README followed by its pages in listed order */
    private static String read(Path path) throws IOException {
        if (Files.isDirectory(path)) {
            StringBuilder text = new StringBuilder(read(path.resolve("README.md")));
            Matcher page = LISTED_PAGE.matcher(text.toString());
            while (page.find()) {
                text.append('\n').append(read(path.resolve(page.group(1))));
            }
            return text.toString();
        }
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }

    /** One table row: its 1-based line number and its trimmed cells. */
    private static final class Row {
        final int line;
        final List<String> cells;

        Row(int line, List<String> cells) {
            this.line = line;
            this.cells = cells;
        }
    }
}
