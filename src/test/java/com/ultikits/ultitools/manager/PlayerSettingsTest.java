package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.tree.CommandNode;
import com.ultikits.ultitools.abstracts.command.CommandMessageTestSupport;
import com.ultikits.ultitools.command.engine.RecordingCommands;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataStore;
import com.ultikits.ultitools.services.PlayerToggle;
import com.ultikits.ultitools.services.PlayerToggle.Reason;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.text.internal.Catalogue;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import com.ultikits.ultitools.text.internal.TextEngine;
import com.ultikits.ultitools.ui.CloseReason;
import com.ultikits.ultitools.ui.Form;
import com.ultikits.ultitools.ui.FormInput;
import com.ultikits.ultitools.ui.FormResponse;
import com.ultikits.ultitools.ui.Notice;
import com.ultikits.ultitools.ui.ToggleInput;
import com.ultikits.ultitools.ui.UiIntent;
import com.ultikits.ultitools.ui.UiResult;
import com.ultikits.ultitools.ui.UiService;
import com.ultikits.ultitools.ui.UiSession;
import com.ultikits.ultitools.ui.dialog.panel.FormScrollTest;
import com.ultikits.ultitools.utils.ReflectionUtil;
import com.ultikits.ultitools.utils.TestHelper;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

@Timeout(60)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
@DisplayName("Players change registered toggles on the /settings page")
class PlayerSettingsTest extends PlayerTogglesTest.Harness {
    private static final String FELL = "module:Trees/fell-tree";
    private CommandMessageTestSupport support;
    private AutoCloseable messages;
    private Running running;
    private PlayerToggleManager toggles;
    private PlayerSettingsCommand command;
    private final List<UiIntent<?>> shown = new ArrayList<>();
    private CompletableFuture<UiResult<Object>> answer;

    @Override DataStore openStore() { return new SQLiteDataStore(); }

    @BeforeEach
    void wire() {
        support = new CommandMessageTestSupport("en");
        messages = FrameworkMessages.overrideForTests(support.messages(), Locale.ENGLISH);
        running = start();
        toggles = running.toggles();
        UiService ui = mock(UiService.class);
        when(ui.show(any(), any(UiIntent.class))).thenAnswer(call -> {
            shown.add(call.getArgument(1));
            answer = new CompletableFuture<>();
            UiSession<Object> session = mock(UiSession.class);
            when(session.result()).thenReturn(answer);
            return session;
        });
        command = new PlayerSettingsCommand(toggles, new PlayerSettingsPage(toggles, () -> ui));
    }

    @AfterEach
    void restore() throws Exception {
        messages.close();
        support.close();
    }

    /** The administrator's file and what Bukkit reads from it. */
    private YamlConfiguration config(String yaml) {
        YamlConfiguration config = new YamlConfiguration();
        try {
            Files.writeString(temporary.resolve("config.yml"), yaml);
            config.loadFromString(yaml);
        } catch (InvalidConfigurationException | IOException invalid) {
            throw new IllegalArgumentException(invalid);
        }
        return config;
    }

    private void configure(String yaml) { start(config(yaml)); }

    @SuppressWarnings("unchecked")
    private void start(YamlConfiguration config) {
        command.start(mock(io.papermc.paper.plugin.lifecycle.event.LifecycleEventManager.class), config);
    }

    private PlayerToggle fell() { return toggle(running, "Trees", "fell-tree", () -> true); }

    private static CommandNode<CommandSourceStack> node(RecordingCommands commands, String label) {
        return commands.getDispatcher().getRoot().getChild(label);
    }

    private static CommandSourceStack source(CommandSender sender) {
        CommandSourceStack source = mock(CommandSourceStack.class);
        when(source.getSender()).thenReturn(sender);
        return source;
    }

    private List<String> logged(Level level) {
        synchronized (log) {
            return log.stream().filter(entry -> entry.getLevel().equals(level)).map(LogRecord::getMessage)
                    .filter(line -> line.startsWith("[UltiTools-API] ")).toList();
        }
    }

    private static String plain(Component component) { return PlainTextComponentSerializer.plainText().serialize(component); }

    private String text(Text text) { return plain(support.messages().render(text, Locale.ENGLISH)); }

    private static List<String> received(PlayerMock player) {
        List<String> lines = new ArrayList<>();
        for (Component line = player.nextComponentMessage(); line != null; line = player.nextComponentMessage()) { lines.add(plain(line)); }
        return lines;
    }

    /** Runs the command and waits for the page or a reply. */
    private void open(PlayerMock player) throws CommandSyntaxException {
        RecordingCommands commands = new RecordingCommands();
        command.onCommands(commands);
        received(player);
        shown.clear();
        commands.getDispatcher().execute("settings", source(player));
        List<String> replies = new ArrayList<>();
        awaitUntil(() -> {
            replies.addAll(received(player));
            return !shown.isEmpty() || !replies.isEmpty();
        });
        replies.forEach(player::sendMessage);
    }

    private Form form() { return (Form) shown.getFirst(); }

    private List<String> labels() { return form().inputs().stream().map(input -> text(input.label())).toList(); }

    /** Presses "Save" with these positions switched. */
    private void submit(Integer... switched) {
        Map<FormInput<?>, Object> values = new LinkedHashMap<>();
        for (FormInput<?> input : form().inputs()) {
            values.put(input, ((ToggleInput) input).initial() ^ List.of(switched).contains(values.size()));
        }
        answer.complete(new UiResult.Completed<>(FormResponse.of(form(), values)));
    }

    private List<String> awaitReplies(PlayerMock player) {
        List<String> replies = new ArrayList<>();
        awaitUntil(() -> {
            replies.addAll(received(player));
            return !replies.isEmpty();
        });
        return replies;
    }

    @Test
    void withoutAToggleThereIsNoCommandAndALaterOneNeedsARestart() {
        configure("");
        RecordingCommands commands = new RecordingCommands();
        command.onCommands(commands);
        assertThat(commands.getDispatcher().getRoot().getChildren()).isEmpty();
        assertThat(logged(Level.INFO)).isEmpty();

        fell();
        toggle(running, "Trees", "glow", () -> true);
        assertThat(logged(Level.INFO)).containsExactly("[UltiTools-API] The first toggle was registered after the server had "
                + "started, so /settings appears after the next restart.");
        clock.advanceTicks(1);
        assertThat(logged(Level.INFO)).hasSize(2).last().asString().contains(FELL + ", module:Trees/glow");
    }

    @Test
    void theIdsAreListedOnceAlsoWithoutAPageAndForTogglesThatComeLater() {
        configure("player-settings:\n  enabled: false");
        PlayerToggleManager.Owned trees = toggles.serviceFor(true, "Trees");
        trees.define("fell-tree", Text.plain("Fell"), () -> true).register();
        command.onCommands(new RecordingCommands());
        String file = new java.io.File(temporary.toFile(), "config.yml").getPath();
        assertThat(logged(Level.INFO)).containsExactly("[UltiTools-API] To set a toggle for all players who may use it, add a line with its ID and on or "
                + "off to player-settings.fixed in " + file + ", for example " + FELL + ": off. IDs: " + FELL);

        trees.withdraw();
        fell();
        command.onCommands(new RecordingCommands());
        clock.advanceTicks(1);
        assertThat(logged(Level.INFO)).hasSize(1);

        toggle(running, "Glow", "glow", () -> true);
        toggle(running, "Glow", "shine", () -> true);
        clock.advanceTicks(1);
        assertThat(logged(Level.INFO)).hasSize(2).last().asString().endsWith("IDs: module:Glow/glow, module:Glow/shine");
    }

    @Test
    void theCommandIsForPlayersWhileThereIsAToggle() {
        configure("");
        PlayerToggleManager.Owned owned = toggles.serviceFor(true, "Trees");
        owned.define("fell-tree", Text.plain("Fell"), () -> true).register();
        RecordingCommands commands = new RecordingCommands();
        command.onCommands(commands);
        var requirement = node(commands, "settings").getRequirement();
        PlayerMock alice = server.addPlayer();
        assertThat(requirement.test(source(alice))).isTrue();
        assertThat(requirement.test(source(server.getConsoleSender()))).isFalse();
        assertThat(logged(Level.INFO)).satisfiesExactly(
                line -> assertThat(line).endsWith("Players change 1 toggle(s) with /settings."),
                line -> assertThat(line).endsWith("IDs: " + FELL));

        owned.withdraw();
        assertThat(requirement.test(source(alice))).isFalse();
        // The command is only hidden, so nothing needs a restart.
        fell();
        assertThat(requirement.test(source(alice))).isTrue();
        clock.advanceTicks(1);
        assertThat(logged(Level.INFO)).hasSize(2);
    }

    @Test
    void aCommandOfSomebodyElseKeepsTheName() throws CommandSyntaxException {
        configure("");
        fell();
        RecordingCommands commands = new RecordingCommands();
        commands.getDispatcher().register(LiteralArgumentBuilder.<CommandSourceStack>literal("settings").executes(context -> 42));
        commands.getDispatcher().register(LiteralArgumentBuilder.<CommandSourceStack>literal("essentials:settings").executes(context -> 42));
        command.onCommands(commands);

        assertThat(commands.getDispatcher().execute("settings", source(server.addPlayer()))).isEqualTo(42);
        assertThat(logged(Level.WARNING)).singleElement().asString()
                .contains("/settings is already used (essentials:settings)", "player-settings.command", "config.yml");
        assertThat(logged(Level.INFO)).singleElement().asString().endsWith("IDs: " + FELL);

        // Data packs are reloaded after the other plugin gave the name up.
        RecordingCommands again = new RecordingCommands();
        command.onCommands(again);
        assertThat(node(again, "settings")).isNotNull();
    }

    @Test
    void reloadingDataPacksRegistersTheCommandAgain() {
        configure("");
        fell();
        for (int event = 0; event < 2; event++) {
            RecordingCommands commands = new RecordingCommands();
            command.onCommands(commands);
            assertThat(node(commands, "settings")).isNotNull();
        }
        assertThat(logged(Level.WARNING)).isEmpty();
        assertThat(logged(Level.INFO)).hasSize(2);
    }

    @ParameterizedTest
    @CsvSource({"/MySettings, mysettings, false", "设置, 设置, false", "my settings, settings, true", "a:b, settings, true",
        "off, settings, true", "No, settings, true", "'\"off\"', off, false", "'\"\"', settings, true", "'', settings, true"})
    void theAdministratorNamesTheCommand(String written, String registered, boolean refused) {
        configure("player-settings:\n  command: " + written);
        fell();
        RecordingCommands commands = new RecordingCommands();
        command.onCommands(commands);
        assertThat(commands.getDispatcher().getRoot().getChildren()).extracting(CommandNode::getName).containsExactly(registered);
        assertThat(logged(Level.WARNING)).hasSize(refused ? 1 : 0).allMatch(line -> line.contains("cannot be a command name")
                && line.contains("is \"" + written.replace("\"", "") + "\",") && line.contains("in quotes"));
    }

    @Test
    void theAdministratorCanTurnThePageOff() {
        configure("player-settings:\n  enabled: false\n  fixed:\n    " + FELL + ": off");
        PlayerToggle fell = fell();
        RecordingCommands commands = new RecordingCommands();
        command.onCommands(commands);
        assertThat(commands.getDispatcher().getRoot().getChildren()).isEmpty();
        PlayerMock alice = server.addPlayer();
        assertThat(fell.isOn(alice)).isFalse();
        assertThat(fell.reason(alice)).isEqualTo(Reason.FIXED);
    }

    @ParameterizedTest
    @CsvSource({"'\"false\"', false, false", "'\"OFF\"', false, false", "no, false, false", "'\"true\"', true, false",
        "nope, true, true", "'', true, true"})
    void whetherThereIsAPageCanBeWrittenInQuotesAndAnUnusableValueIsReported(String written, boolean page, boolean refused) {
        configure("player-settings:\n  enabled: " + written);
        fell();
        RecordingCommands commands = new RecordingCommands();
        command.onCommands(commands);
        assertThat(node(commands, "settings") != null).isEqualTo(page);
        assertThat(logged(Level.WARNING)).hasSize(refused ? 1 : 0).allMatch(line -> line.contains("player-settings.enabled in ")
                && line.contains("is \"" + written + "\". Write true or false"));
        assertThat(command.reload(config("player-settings:\n  enabled: " + written))).hasSize(refused ? 1 : 0);
    }

    @ParameterizedTest
    @CsvSource({"off, false", "on, true", "'\"on\"', true", "'\"OFF\"', false", "false, false", "'\"true\"', true"})
    void aFixedToggleIgnoresWhatThePlayerChose(String written, boolean on) {
        PlayerToggle fell = toggle(running, "My Trees 1.2", "fell-tree", () -> !on);
        PlayerMock alice = join(fell);
        await(fell.choose(alice.getUniqueId(), !on));
        configure("player-settings:\n  fixed:\n    module:My Trees 1.2/fell-tree: " + written);
        command.onCommands(new RecordingCommands());
        assertThat(fell.isOn(alice)).isEqualTo(on);
        assertThat(fell.reason(alice)).isEqualTo(Reason.FIXED);
        assertThat(logged(Level.WARNING)).isEmpty();

        assertThat(command.reload(config(""))).isEmpty();
        assertThat(fell.isOn(alice)).isEqualTo(!on);
        assertThat(fell.reason(alice)).isEqualTo(Reason.CHOSEN);
    }

    @Test
    void aFixedToggleDoesNotGiveAwayWhatNeedsAPermission() {
        configure("player-settings:\n  fixed:\n    " + FELL + ": on");
        PlayerToggle fell = toggles.serviceFor(true, "Trees").define("fell-tree", Text.plain("Fell"), () -> true)
                .permission("trees.fell").register();
        PlayerMock alice = server.addPlayer();
        assertThat(fell.isOn(alice)).isFalse();
        assertThat(fell.reason(alice)).isEqualTo(Reason.NO_PERMISSION);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"of|of||true|its default value", "of|of|false|false|off", "of|of|true|true|on",
        "''|''|false|false|off", "~|~||true|its default value", "null|null|false|false|off"}, nullValues = "")
    void aFixedValueThatIsNeitherOnNorOffIsReportedAndCountsAsUnknown(String written, String reported, Boolean whenUnavailable,
            boolean on, String answer) {
        var definition = toggles.serviceFor(true, "Trees").define("fell-tree", Text.plain("Fell"), () -> true);
        if (whenUnavailable != null) { definition.whenUnavailable(whenUnavailable); }
        PlayerToggle fell = definition.register();
        PlayerMock alice = join(fell);
        await(fell.choose(alice.getUniqueId(), !on));
        configure("player-settings:\n  fixed:\n    " + FELL + ": " + written + "\n    module:Tree/fell-tree: off");
        command.onCommands(new RecordingCommands());
        command.onCommands(new RecordingCommands());

        assertThat(fell.reason(alice)).isEqualTo(Reason.UNAVAILABLE);
        assertThat(fell.isOn(alice)).isEqualTo(on);
        String file = new java.io.File(temporary.toFile(), "config.yml").getPath();
        assertThat(logged(Level.WARNING)).containsExactlyInAnyOrder(
                "[UltiTools-API] In player-settings.fixed of " + file + ", " + FELL + " is \"" + reported + "\". Write on or off. Until that is "
                        + "corrected and /ul reload was run, this toggle uses " + answer + " for all players who may use it.",
                "[UltiTools-API] In player-settings.fixed of " + file + ", module:Tree/fell-tree does not match any registered toggle, "
                        + "so it has no effect.");
    }

    @Test
    void aReloadReportsWhatIsWrongAndWhatNeedsARestart() {
        configure("");
        fell();
        assertThat(command.reload(config("player-settings:\n  command: options\n  fixed: off"))).satisfiesExactly(
                line -> assertThat(line).contains("must list toggles"),
                line -> assertThat(line).contains("takes effect after a restart"));
        assertThat(logged(Level.WARNING)).hasSize(2);
        assertThat(command.reload(config("player-settings:\n  enabled: true\n  command: settings\n  fixed: {}"))).isEmpty();
    }

    @Test
    void readingTheSettingsAddsNothingToTheAdministratorsFile() {
        YamlConfiguration written = config("language: en\n");
        written.setDefaults(config("player-settings:\n  enabled: true\n  command: settings\n  fixed: {}"));
        command.reload(written);
        assertThat(written.saveToString()).isEqualTo("language: en\n");
    }

    private static String shippedFile() throws IOException {
        try (var file = PlayerSettingsCommand.class.getResourceAsStream("/config.yml")) {
            return new String(file.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"#", "# "})
    void theExampleInTheShippedFileWorksAsSoonAsItIsNoComment(String removed) throws IOException {
        PlayerToggle fell = toggle(running, "MyTree", "fell-tree", () -> true);
        PlayerToggle other = toggle(running, "MyTree", "glow", () -> true);
        PlayerMock alice = join(fell);
        String shipped = shippedFile();
        String edited = shipped.replaceFirst(removed + "( *module:MyTree/fell-tree: off)", "$1");
        assertThat(edited).isNotEqualTo(shipped);
        configure(edited);
        command.onCommands(new RecordingCommands());
        assertThat(fell.reason(alice)).isEqualTo(Reason.FIXED);
        assertThat(fell.isOn(alice)).isFalse();
        assertThat(other.reason(alice)).isEqualTo(Reason.DEFAULT);
        assertThat(command.reload(config(edited))).isEmpty();
        assertThat(logged(Level.WARNING)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"fixed:", "fixed: {}"})
    void theShippedFileSetsNoToggle(String written) throws IOException {
        PlayerToggle fell = fell();
        PlayerMock alice = join(fell);
        String shipped = shippedFile();
        assertThat(shipped).contains("\n  fixed:\n");
        YamlConfiguration defaults = config(shipped);
        YamlConfiguration file = config(shipped.replace("\n  fixed:\n", "\n  " + written + "\n"));
        file.setDefaults(defaults);
        start(file);
        command.onCommands(new RecordingCommands());
        assertThat(fell.reason(alice)).isEqualTo(Reason.DEFAULT);
        assertThat(command.reload(file)).isEmpty();
        assertThat(logged(Level.WARNING)).isEmpty();
    }

    @Test
    void thePageStoresOnlyWhatThePlayerSwitched() throws Exception {
        configure("player-settings:\n  fixed:\n    module:Trees/replant: off");
        PlayerToggle fell = fell();
        toggle(running, "Trees", "replant", () -> true);
        PlayerToggle glow = toggle(running, "Glow", "glow", () -> false);
        toggles.serviceFor(true, "Fly").define("fly", Text.plain("Fly"), () -> true).permission("fly").register();
        PlayerMock alice = join(fell);
        open(alice);

        assertThat(text(form().title())).isEqualTo("Personal settings");
        assertThat(form().body()).extracting(this::text).containsExactly("[Trees] replant: off (set by the server)");
        assertThat(labels()).containsExactly("[Trees] fell-tree", "[Glow] glow");
        submit(1);
        assertThat(awaitReplies(alice)).containsExactly("glow: on");
        assertThat(glow.isOn(alice)).isTrue();
        assertThat(stored(running)).isEqualTo("{\"module:Glow/glow\":\"on\"}");

        open(alice);
        submit();
        assertThat(awaitReplies(alice)).containsExactly("Nothing was changed.");
        assertThat(stored(running)).isEqualTo("{\"module:Glow/glow\":\"on\"}");
    }

    @Test
    void thePageShowsWhatWasChosenOnAnotherServerSinceThePlayerJoined() throws Exception {
        configure("");
        PlayerToggle fell = fell();
        PlayerMock alice = join(fell);
        assertThat(fell.isOn(alice)).isTrue();
        write(running, 1, "{\"" + FELL + "\":\"off\"}");
        open(alice);
        assertThat(((ToggleInput) form().inputs().getFirst()).initial()).isFalse();
    }

    /** A Java 26.4 client cannot draw a form completely that scrolls past its header. */
    @ParameterizedTest
    @CsvSource({"4, true", "5, false"})
    void aPageThatScrollsUsesTheControlsOfTheGameOnJava264(int count, boolean drawn) throws Exception {
        configure("");
        PlayerToggle fell = fell();
        for (int i = 1; i < count; i++) { toggle(running, "Trees", "more-" + i, () -> true); }
        open(join(fell));
        assertThat(form().inputs()).hasSize(count);
        assertThat(FormScrollTest.drawn(form(), 777, temporary)).isTrue();
        assertThat(FormScrollTest.drawn(form(), 779, temporary)).isEqualTo(drawn);
    }

    @Test
    void closingThePageStoresNothing() throws Exception {
        configure("");
        PlayerToggle fell = fell();
        PlayerMock alice = join(fell);
        open(alice);
        answer.complete(new UiResult.Closed<>(CloseReason.PLAYER));
        clock.advanceTicks(20);
        assertThat(fell.reason(alice)).isEqualTo(Reason.DEFAULT);
        assertThat(received(alice)).isEmpty();
    }

    @Test
    void whatChangedWhileThePageWasOpenIsRefusedAndTheRestIsStored() throws Exception {
        configure("");
        PlayerToggle fell = fell();
        toggle(running, "Trees", "replant", () -> true);
        PlayerToggleManager.Owned glow = toggles.serviceFor(true, "Glow");
        glow.define("glow", Text.plain("glow"), () -> false).register();
        toggles.serviceFor(true, "Fly").define("fly", Text.plain("fly"), () -> true).permission("fly").register();
        PlayerMock alice = join(fell);
        var permission = alice.addAttachment(MockBukkit.createMockPlugin("Permissions"), "fly", true);
        open(alice);
        assertThat(labels()).containsExactly("[Trees] fell-tree", "[Trees] replant", "[Glow] glow", "[Fly] fly");

        glow.withdraw();
        permission.remove();
        command.reload(config("player-settings:\n  fixed:\n    module:Trees/replant: on"));
        submit(0, 1, 2, 3);

        assertThat(awaitReplies(alice)).containsExactly("fell-tree: off",
                "replant: not changed, because the server has set it.",
                "glow: not changed, because this setting is no longer available.",
                "fly: not changed, because you do not have permission for it any more.");
        assertThat(stored(running)).isEqualTo("{\"" + FELL + "\":\"off\"}");
    }

    @Test
    void aModuleThatWasUnloadedMeanwhileIsStillCalledByItsName() throws Exception {
        configure("");
        TextEngine texts = (TextEngine) ReflectionUtil.getFieldValue(support, "engine");
        texts.publish(new Catalogue.Builder("trees", Locale.ENGLISH).put(Locale.ENGLISH, "toggle.fell", "Fell whole trees").build(), this);
        PlayerToggleManager.Owned trees = toggles.serviceFor(true, "Trees");
        PlayerToggle fell = trees.define("fell-tree", Text.of(MessageKey.of("trees", "toggle.fell")), () -> true).register();
        PlayerMock alice = join(fell);
        open(alice);
        assertThat(labels()).containsExactly("[Trees] Fell whole trees");

        trees.withdraw();
        texts.withdraw("trees", this);
        submit(0);
        assertThat(awaitReplies(alice))
                .containsExactly("Fell whole trees: not changed, because this setting is no longer available.");
    }

    @Test
    void ofTwoCopiesOfAModuleThePageShowsTheNewOne() throws Exception {
        configure("");
        PlayerToggle old = fell();
        PlayerToggleManager.Owned replacement = toggles.serviceFor(true, "Trees");
        replacement.define("fell-tree", Text.plain("New name"), () -> true).register();
        PlayerMock alice = join(old);
        open(alice);
        assertThat(labels()).containsExactly("[Trees] New name");
        replacement.withdraw();
        open(alice);
        assertThat(labels()).containsExactly("[Trees] fell-tree");
    }

    @Test
    void aPlayerWhoCanChangeNothingGetsANoticeOrAnAnswer() throws Exception {
        configure("player-settings:\n  fixed:\n    " + FELL + ": on");
        PlayerToggleManager.Owned trees = toggles.serviceFor(true, "Trees");
        PlayerToggle fell = trees.define("fell-tree", Text.plain("fell-tree"), () -> true).register();
        toggles.serviceFor(true, "Fly").define("fly", Text.plain("Fly"), () -> true).permission("fly").register();
        PlayerMock alice = new PlayerMock(server, "Alice");
        server.addPlayer(alice);
        assertThat(fell.isOn(alice)).isTrue();
        open(alice);
        assertThat(((Notice) shown.getFirst()).body()).extracting(this::text).containsExactly("[Trees] fell-tree: on (set by the server)");

        trees.withdraw();
        open(alice);
        assertThat(shown).isEmpty();
        assertThat(received(alice)).containsExactly("There is no setting that you can change right now.");
    }

    @Test
    void aDefaultThatThrowsTakesOnlyItsOwnToggleFromThePage() throws Exception {
        configure("");
        toggle(running, "Broken", "broken", () -> { throw new IllegalStateException("not configured"); });
        PlayerToggle fell = fell();
        PlayerMock alice = join(fell);
        open(alice);
        open(alice);
        assertThat(labels()).containsExactly("[Trees] fell-tree");
        assertThat(logged(Level.WARNING)).singleElement().asString().contains("leaves out module:Broken/broken");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aRowThatCannotBeUsedOpensNoPageAndAFailedWriteIsReported(boolean beforeOpening) throws Exception {
        configure("");
        PlayerToggle fell = fell();
        PlayerMock alice = join(fell);
        if (beforeOpening) {
            write(running, 2, "{}");
            for (int attempt = 0; attempt < 3; attempt++) {
                open(alice);
                assertThat(shown).isEmpty();
                assertThat(received(alice)).containsExactly("Your settings cannot be read right now. Please try again later.");
            }
            assertThat(logged(Level.WARNING)).filteredOn(line -> line.contains("Could not open the settings")).hasSize(1);
        } else {
            open(alice);
            write(running, 2, "{}");
            submit(0);
            assertThat(awaitReplies(alice))
                    .containsExactly("Your settings could not be saved. Open the settings again later to see what is stored.");
        }
        assertThat(stored(running)).isEqualTo("{}");
    }
}
