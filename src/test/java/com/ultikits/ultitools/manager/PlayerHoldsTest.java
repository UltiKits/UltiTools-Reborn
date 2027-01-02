package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.destroystokyo.paper.event.player.PlayerPostRespawnEvent;
import com.ultikits.testfixtures.holds.Arena;
import com.ultikits.testfixtures.holds.ArenaModule;
import com.ultikits.testfixtures.holds.ArenaPlugin;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.context.BeanRegistry;
import com.ultikits.ultitools.exceptions.Refusal;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataStore;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.item.ItemRenderer;
import com.ultikits.ultitools.scheduling.ManualScheduler;
import com.ultikits.ultitools.scheduling.internal.FrameworkScheduling;
import com.ultikits.ultitools.services.OwedItems;
import com.ultikits.ultitools.services.PlayerHolds;
import com.ultikits.ultitools.services.PlayerHolds.Part;
import com.ultikits.ultitools.services.PlayerToggles;
import com.ultikits.ultitools.text.FixedLocaleResolver;
import com.ultikits.ultitools.text.InMemoryMessages;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.BindingMode;
import com.ultikits.ultitools.ui.ContainerSpec;
import com.ultikits.ultitools.ui.Delivery;
import com.ultikits.ultitools.ui.Disposition;
import com.ultikits.ultitools.ui.Grid;
import com.ultikits.ultitools.ui.SlotContainer;
import com.ultikits.ultitools.ui.UndeliveredHandler;
import com.ultikits.ultitools.ui.dialog.DialogPresenter;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.TestHelper;
import com.ultikits.ultitools.utils.ReflectionUtil;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.IntStream;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Item;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.plugin.PluginMock;
import org.mockito.MockedStatic;

/** Real hosts, screens and Bukkit events around fixtures that use only the public API. */
@Timeout(60)
@DisplayName("What was taken from a player comes back exactly once")
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class PlayerHoldsTest {
    private static final NamespacedKey HOLD = new NamespacedKey("ultitools", "player_hold");

    @TempDir Path folder;
    private ServerMock server;
    private ManualScheduler.Engine clock;
    private UiManager ui;
    private PluginManager plugins;
    private DataStore store;
    private PluginMock framework;
    private TestPlayer alice;
    private MockedStatic<UltiTools> singleton;
    private final List<LogRecord> log = new ArrayList<>();
    private final Handler capture = new Handler() {
        @Override public void publish(LogRecord entry) { synchronized (log) { log.add(entry); } }
        @Override public void flush() { /* Records are stored directly. */ }
        @Override public void close() { /* Nothing to release. */ }
    };

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock();
        framework = MockBukkit.createMockPlugin("UltiTools");
        clock = new ManualScheduler.Engine();
        FrameworkScheduling.install(clock.scheduler("UltiTools"));
        store = new SQLiteDataStore();
        var messages = new InMemoryMessages("test", new FixedLocaleResolver(Locale.ENGLISH, Optional.empty()));
        ui = UiManager.create(clock.scheduler("FrameworkUi"), messages, mock(ItemRenderer.class),
                Logger.getAnonymousLogger(), Thread.currentThread(), mock(DialogPresenter.class));
        ui.registerListeners(framework);
        var dependencies = mock(DependenceManagers.class);
        when(dependencies.getContext()).thenReturn(new SimpleContainer());
        when(dependencies.getUiManager()).thenReturn(ui);
        var ultiTools = mock(UltiTools.class);
        when(ultiTools.isEnabled()).thenReturn(true);
        when(ultiTools.getName()).thenReturn("UltiTools");
        when(ultiTools.getDependenceManagers()).thenReturn(dependencies);
        when(ultiTools.getDataFolder()).thenReturn(folder.toFile());
        when(ultiTools.getLogger()).thenReturn(Logger.getAnonymousLogger());
        when(ultiTools.getDataStore()).thenReturn(store);
        when(ultiTools.getConfigManager()).thenReturn(mock(ConfigManager.class));
        when(ultiTools.getCommandManager()).thenReturn(mock(CommandManager.class));
        when(ultiTools.getListenerManager()).thenReturn(mock(ListenerManager.class));
        when(ultiTools.getConfig()).thenReturn(new YamlConfiguration());
        when(ultiTools.getServer()).thenReturn(server);
        var loader = framework.getPluginLoader();
        when(ultiTools.getPluginLoader()).thenReturn(loader);
        singleton = mockStatic(UltiTools.class, CALLS_REAL_METHODS);
        setInstance(ultiTools); // The storage thread does not see the static mock.
        singleton.when(UltiTools::getPluginVersion).thenReturn(Integer.MAX_VALUE);
        plugins = new PluginManager();
        when(ultiTools.getPluginManager()).thenReturn(plugins);
        ReflectionUtil.setFieldValue(plugins, "taskManager", new TaskManager(framework));
        ReflectionUtil.setFieldValue(plugins, "uiManager", ui);
        plugins.playerHolds.spigotFile = folder.resolve("spigot.yml").toFile();
        plugins.moduleLifecycle().registerPlayerQuitListener(plugins);
        plugins.moduleLifecycle().registerPluginDisableListener();
        Bukkit.getLogger().addHandler(capture);
        alice = join("Alice");
        fill(alice);
    }

    @AfterEach
    void tearDown() {
        try {
            plugins.close();
            plugins.finishOwedItems();
            ui.close();
            store.destroyAllOperators();
            FrameworkScheduling.uninstall(clock.scheduler("UltiTools"));
            clock.close();
        } finally {
            HandlerList.unregisterAll();
            Bukkit.getLogger().removeHandler(capture);
            singleton.close();
            setInstance(null);
            MockBukkitHelper.safeUnmock();
        }
    }

    private static void setInstance(UltiTools instance) {
        try {
            var field = UltiTools.class.getDeclaredField("ultiTools");
            field.setAccessible(true); // NOPMD - the framework has no public way to replace its instance
            field.set(null, instance);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException(failure);
        }
    }

    // ---- hosts and players ----

    private Arena attach(boolean module) { return module ? attachModule("1.0.0").arena() : attachPlugin().arena; }

    private ArenaModule attachModule(String version) {
        var module = new ArenaModule(folder, version);
        assertThat(plugins.register(module)).isTrue();
        return module;
    }

    private static ArenaPlugin attachPlugin() { return MockBukkit.loadSimple(ArenaPlugin.class); }

    /** A different item in every slot, armour, offhand and the rest included. */
    private static ItemStack original(int slot) { return new ItemStack(Material.PAPER, slot + 1); }

    private static void fill(PlayerMock player) {
        for (int slot = 0; slot < player.getInventory().getContents().length; slot++) {
            player.getInventory().setItem(slot, original(slot));
        }
        experience(player);
    }

    private static void experience(PlayerMock player) { setExperience(player, 7, 0.5f, 100); }

    private static void setExperience(PlayerMock player, int level, float progress, int total) {
        player.setLevel(level);
        player.setExp(progress);
        player.setTotalExperience(total);
    }

    private static void equip(PlayerMock player) {
        player.getInventory().addItem(new ItemStack(Material.WOODEN_SWORD));
        player.setLevel(1);
    }

    private static void assertOriginals(PlayerMock player) {
        assertItems(player);
        assertThat(player.getLevel()).isEqualTo(7);
        assertThat(player.getExp()).isEqualTo(0.5f);
        assertThat(player.getTotalExperience()).isEqualTo(100);
        assertThat(player.getPersistentDataContainer().has(HOLD)).as("record").isFalse();
    }

    private static void assertItems(PlayerMock player) {
        ItemStack[] contents = player.getInventory().getContents();
        assertThat(contents).hasSizeGreaterThanOrEqualTo(41);
        assertThat(contents).containsExactly(IntStream.range(0, contents.length).mapToObj(PlayerHoldsTest::original).toArray(ItemStack[]::new));
    }

    private static int count(PlayerMock player, Material type) {
        return Arrays.stream(player.getInventory().getContents()).filter(item -> item != null && item.getType() == type)
                .mapToInt(ItemStack::getAmount).sum();
    }

    private static boolean isEmpty(PlayerMock player) {
        return Arrays.stream(player.getInventory().getContents()).allMatch(item -> item == null || item.isEmpty());
    }

    private static String refusal(PlayerHolds holds, PlayerMock player, Part... parts) {
        Refusal refusal = catchThrowableOfType(Refusal.class, () -> holds.take(player, parts));
        assertThat(refusal).as("refusal").isNotNull();
        return refusal.getMessage();
    }

    private TestPlayer join(String name) {
        TestPlayer player = new TestPlayer(server, name, UUID.randomUUID());
        server.addPlayer(player);
        return player;
    }

    /** A new object with what the server saved of the old one. */
    private TestPlayer rejoin(TestPlayer old) throws IOException {
        TestPlayer player = new TestPlayer(server, old.getName(), old.getUniqueId());
        player.getInventory().setContents(old.getInventory().getContents());
        old.getPersistentDataContainer().copyTo(player.getPersistentDataContainer(), true);
        setExperience(player, old.getLevel(), old.getExp(), old.getTotalExperience());
        player.dead = old.dead;
        server.addPlayer(player);
        return player;
    }

    private static void die(TestPlayer player) {
        player.getInventory().clear();
        player.dead = true;
    }

    private void respawn(TestPlayer player) {
        player.dead = false;
        var event = mock(PlayerPostRespawnEvent.class);
        when(event.getPlayer()).thenReturn(player);
        plugins.playerHolds.onRespawn(event);
    }

    private <T> T await(CompletableFuture<T> stage) throws InterruptedException {
        for (int tick = 0; tick < 2000 && !stage.isDone(); tick++) {
            clock.advanceTicks(1);
            Thread.sleep(2);
        }
        return stage.getNow(null);
    }

    private List<String> logged(Level level) {
        synchronized (log) {
            return log.stream().filter(entry -> entry.getLevel().equals(level)).map(LogRecord::getMessage)
                    .filter(message -> message.contains("Alice") || message.contains("take")).toList();
        }
    }

    // ---- taking and giving back ----

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void everySlotAndTheExperienceComeBackAndWhatWasGainedIsGone(boolean module) {
        PlayerHolds holds = attach(module).holds;
        holds.take(alice, Part.INVENTORY, Part.EXPERIENCE);
        assertThat(isEmpty(alice)).isTrue();
        assertThat(alice.getLevel() + alice.getExp() + alice.getTotalExperience()).isZero();
        assertThat(holds.isHeld(alice)).isTrue();
        equip(alice);

        assertThat(holds.giveBack(alice)).isTrue();
        assertOriginals(alice);
        assertThat(holds.isHeld(alice)).isFalse();
        alice.getInventory().setItem(3, null);
        assertThat(holds.giveBack(alice)).as("nothing held").isTrue();
        assertThat(alice.getInventory().getItem(3)).isNull();
        assertThat(logged(Level.INFO)).as("an ordinary game logs nothing").isEmpty();
    }

    @Test
    void onlyTheRequestedPartIsTaken() {
        PlayerHolds holds = attach(true).holds;
        holds.take(alice, Part.EXPERIENCE);
        assertItems(alice);
        assertThat(alice.getLevel()).isZero();
        alice.getInventory().setItem(0, null);
        assertThat(holds.giveBack(alice)).isTrue();
        assertThat(alice.getInventory().getItem(0)).as("the inventory was never replaced").isNull();
        assertThat(alice.getLevel()).isEqualTo(7);
    }

    @Test
    void takingAgainKeepsTheOriginalsAndNeverAddsAPart() {
        PlayerHolds holds = attach(true).holds;
        holds.take(alice, Part.INVENTORY);
        equip(alice);
        holds.take(alice, Part.INVENTORY);
        assertThat(count(alice, Material.WOODEN_SWORD)).isEqualTo(1);
        assertThatThrownBy(() -> holds.take(alice, Part.INVENTORY, Part.EXPERIENCE)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("INVENTORY").hasMessageContaining("Alice");
        assertThat(alice.getLevel()).as("not cleared").isEqualTo(1);
        experience(alice);
        assertThat(holds.giveBack(alice)).isTrue();
        assertOriginals(alice);
    }

    @Test
    void wrongCallsAreProgrammingErrorsAndChangeNothing() throws Exception {
        PlayerHolds holds = attach(true).holds;
        assertThatThrownBy(() -> holds.take(alice)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> holds.take(null, Part.INVENTORY)).isInstanceOf(NullPointerException.class);
        List<Runnable> calls = List.of(() -> holds.take(alice, Part.INVENTORY), () -> holds.giveBack(alice), () -> holds.isHeld(alice));
        for (Runnable call : calls) {
            assertThatThrownBy(() -> CompletableFuture.runAsync(call).join()).isInstanceOf(CompletionException.class)
                    .hasCauseInstanceOf(IllegalStateException.class);
        }
        assertOriginals(alice);
    }

    @Test
    void anotherOwnerIsRefusedAndCannotGiveBack() {
        PlayerHolds module = attach(true).holds;
        PlayerHolds plugin = attach(false).holds;
        module.take(alice, Part.INVENTORY, Part.EXPERIENCE);
        equip(alice);
        assertThat(refusal(plugin, alice, Part.INVENTORY)).isEqualTo("ultitools:hold.refused.busy");
        assertThat(plugin.isHeld(alice)).isFalse();
        assertThat(plugin.giveBack(alice)).isTrue();
        assertThat(count(alice, Material.WOODEN_SWORD)).isEqualTo(1);
        assertThat(module.giveBack(alice)).isTrue();
        assertOriginals(alice);
        plugin.take(alice, Part.INVENTORY);
        assertThat(plugin.giveBack(alice)).isTrue();
        assertOriginals(alice);
    }

    @Test
    void whatCannotBeSavedIsRefused() throws Exception {
        PlayerHolds holds = attach(true).holds;
        alice.dead = true;
        assertThat(refusal(holds, alice, Part.INVENTORY)).isEqualTo("ultitools:hold.refused.dead");
        alice.dead = false;
        alice.setPersistent(false);
        assertThat(refusal(holds, alice, Part.INVENTORY)).isEqualTo("ultitools:hold.refused.not_saved");
        alice.setPersistent(true);
        assertThat(refusal(holds, new PlayerMock(server, "Alice", alice.getUniqueId()), Part.EXPERIENCE))
                .as("an object from before a rejoin").isEqualTo("ultitools:hold.refused.not_saved");
        alice.getInventory().setItem(4, new ItemStack(Material.PAPER, 100)); // The server cannot write more than 99.
        try (var serializer = mockStatic(ItemStack.class, CALLS_REAL_METHODS)) {
            serializer.when(() -> ItemStack.serializeItemsAsBytes(any(ItemStack[].class))).thenAnswer(call -> {
                for (ItemStack item : call.<ItemStack[]>getArgument(0)) {
                    if (item != null && item.getAmount() > 99) { throw new IllegalArgumentException("Value must be within range [1;99]"); }
                }
                return call.callRealMethod();
            });
            Refusal refusal = catchThrowableOfType(Refusal.class, () -> holds.take(alice, Part.INVENTORY));
            assertThat(refusal.getText().toString()).contains("hold.refused.item", "slot", "5");
        }
        assertThat(count(alice, Material.PAPER)).isEqualTo(IntStream.rangeClosed(1, alice.getInventory().getSize()).sum() - 5 + 100);
        alice.getInventory().setItem(4, original(4));
        assertOriginals(alice);
    }

    @Test
    void aServerThatSavesNoPlayersIsRefusedAndWarnedAboutOnce() throws Exception {
        Files.writeString(folder.resolve("spigot.yml"), "players:\n  disable-saving: true\n");
        PlayerHolds holds = attach(true).holds;
        assertThat(refusal(holds, alice, Part.EXPERIENCE)).isEqualTo("ultitools:hold.refused.not_saved");
        assertThat(refusal(holds, alice, Part.INVENTORY)).isEqualTo("ultitools:hold.refused.not_saved");
        assertOriginals(alice);
        assertThat(logged(Level.WARNING)).singleElement().asString()
                .contains("module:Arena", "players.disable-saving is true in spigot.yml", "Set it to false and restart.");
    }

    @Test
    void itemsOfAnOpenScreenMustFit() {
        PlayerHolds holds = attach(true).holds;
        Inventory workbench = server.createInventory(null, InventoryType.WORKBENCH);
        alice.openInventory(workbench);
        for (int slot = 1; slot < 10; slot++) { workbench.setItem(slot, new ItemStack(Material.values()[slot + 20])); }
        alice.getInventory().setItem(9, null); // One free slot for nine kinds of items.
        assertThat(refusal(holds, alice, Part.INVENTORY)).isEqualTo("ultitools:hold.refused.full");
        assertThat(alice.getOpenInventory().getTopInventory()).as("still open").isSameAs(workbench);
        assertThat(alice.getPersistentDataContainer().has(HOLD)).isFalse();
        alice.closeInventory();
        alice.getInventory().setItem(9, original(9));
        alice.setItemOnCursor(new ItemStack(Material.DIAMOND));
        assertThat(refusal(holds, alice, Part.INVENTORY)).isEqualTo("ultitools:hold.refused.full");
        assertThat(alice.getItemOnCursor().getType()).isEqualTo(Material.DIAMOND);
        assertOriginals(alice);
    }

    /** What closing the screen calls sees either the player's own things or the finished state, never half of it. */
    @Test
    void aListenerDuringTheTakingSeesNothingTakenYet() {
        PlayerHolds holds = attach(true).holds;
        List<Boolean> seen = new ArrayList<>();
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler public void onClose(InventoryCloseEvent event) {
                assertItems(alice);
                seen.add(holds.isHeld(alice));
            }
        }, framework);
        alice.openInventory(server.createInventory(null, 9));
        holds.take(alice, Part.INVENTORY);
        assertThat(seen).containsOnly(false).isNotEmpty();
        assertThat(isEmpty(alice)).isTrue();
    }

    @Test
    void aFailureWhileClearingPutsEverythingBack() {
        TestPlayer broken = join("Bob");
        broken.getInventory().clear();
        experience(broken);
        ItemStack sword = new ItemStack(Material.IRON_SWORD);
        broken.getInventory().setItem(40, sword);
        broken.broken = true;
        PlayerHolds holds = attach(true).holds;
        assertThatThrownBy(() -> holds.take(broken, Part.values())).hasMessage("another plugin");
        assertThat(broken.getInventory().getItem(40)).isEqualTo(sword);
        assertThat(broken.getLevel()).isEqualTo(7);
    }

    // ---- the end of a game that nobody ended ----

    /** Red if the framework gives back before an author's ordinary quit listener. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void anAuthorsQuitListenerMayClearTheInventory(boolean module) {
        Arena arena = attach(module);
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler public void onQuit(PlayerQuitEvent event) {
                assertThat(arena.holds.isHeld(event.getPlayer())).isTrue();
                event.getPlayer().getInventory().clear();
            }
        }, framework);
        arena.holds.take(alice, Part.values());
        equip(alice);
        alice.setItemOnCursor(new ItemStack(Material.GOLD_INGOT));
        alice.disconnect();
        assertOriginals(alice);
        assertThat(alice.getItemOnCursor().isEmpty()).as("the cursor would drop after the event").isTrue();
        assertThat(alice.getWorld().getEntitiesByClass(Item.class)).isEmpty();
    }

    /** The server drops the crafting grid of a screen that is closed now, after it has let go of the player. */
    @Test
    void aQuitClosesNoScreen() {
        PlayerHolds holds = attach(true).holds;
        holds.take(alice, Part.INVENTORY);
        Inventory workbench = server.createInventory(null, InventoryType.WORKBENCH);
        alice.openInventory(workbench);
        server.getPluginManager().callEvent(new PlayerQuitEvent(alice, Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED));
        assertOriginals(alice);
        assertThat(alice.getOpenInventory().getTopInventory()).isSameAs(workbench);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void unloadingOneOwnerEndsOnlyItsGames(boolean unloadModule) {
        ArenaModule module = attachModule("1.0.0");
        ArenaPlugin plugin = attachPlugin();
        TestPlayer bob = join("Bob");
        fill(bob);
        module.arena().holds.take(unloadModule ? alice : bob, Part.values());
        plugin.arena.holds.take(unloadModule ? bob : alice, Part.values());
        if (unloadModule) { plugins.unregister(module); } else { disable(plugin); }
        clock.advanceTicks(1);
        assertOriginals(alice);
        assertThat((unloadModule ? plugin.arena : module.arena()).holds.isHeld(bob)).isTrue();
        assertThat(isEmpty(bob)).isTrue();
    }

    /** Red if the framework gives back with the host's services, before the module's own hook. */
    @ParameterizedTest
    @CsvSource({"true,true", "true,false", "false,true", "false,false"})
    void aModulesTeardownMayClearTheInventory(boolean preDestroy, boolean stop) {
        ArenaModule module = attachModule("1.0.0");
        Arena arena = module.arena();
        List<Boolean> cleared = new ArrayList<>();
        Runnable cleanup = () -> {
            cleared.add(arena.holds.isHeld(alice));
            arena.clearEverybody();
        };
        if (preDestroy) { arena.onDestroy = cleanup; } else { module.onUnregister = cleanup; }
        arena.holds.take(alice, Part.values());
        equip(alice);
        end(() -> plugins.unregister(module), stop);
        assertThat(cleared).containsExactly(true);
        assertOriginals(alice);
    }

    /** Red if the framework gives back when it disconnects the plugin, which is before its onDisable. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aPluginsOnDisableMayClearTheInventory(boolean stop) {
        ArenaPlugin plugin = attachPlugin();
        List<Boolean> cleared = new ArrayList<>();
        plugin.onDisable = () -> {
            cleared.add(plugin.arena.holds.isHeld(alice));
            plugin.arena.clearEverybody();
        };
        plugin.arena.holds.take(alice, Part.values());
        equip(alice);
        end(() -> disable(plugin), stop);
        assertThat(cleared).containsExactly(true);
        assertOriginals(alice);
    }

    /** Paper calls the event, on which the framework disconnects the plugin, before onDisable. MockBukkit does not. */
    private void disable(ArenaPlugin plugin) {
        server.getPluginManager().callEvent(new PluginDisableEvent(plugin));
        server.getPluginManager().disablePlugin(plugin);
    }

    /** On a stop there is no next tick. */
    private void end(Runnable unload, boolean stop) {
        if (stop) {
            FrameworkScheduling.uninstall(clock.scheduler("UltiTools"));
            unload.run();
            plugins.close();
            plugins.giveBackHolds();
        } else {
            unload.run();
            clock.advanceTicks(1);
        }
    }

    @ParameterizedTest
    @CsvSource({"true, false", "true, true", "false, false", "false, true"})
    void aFailureWhileWithdrawingTogglesKeepsNothingBack(boolean module, boolean stop) {
        PlayerHolds holds;
        BeanRegistry beans;
        Runnable unload;
        if (module) {
            ArenaModule host = attachModule("1.0.0");
            holds = host.arena().holds;
            beans = host.getContext();
            unload = () -> plugins.unregister(host);
        } else {
            ArenaPlugin host = attachPlugin();
            holds = host.arena.holds;
            beans = UltiToolsAPI.getBeanRegistry(host);
            unload = () -> disable(host);
        }
        beans.getBean(PlayerToggles.class).define("sound", Text.of(ManagerKeys.SETTINGS_TITLE), () -> true).register();
        AtomicInteger failures = new AtomicInteger();
        plugins.playerToggles.onRegistration(() -> {
            failures.incrementAndGet();
            throw new IllegalStateException("broken page");
        });
        holds.take(alice, Part.values());
        equip(alice);

        end(unload, stop);
        assertThat(failures).as("toggles withdrawn").hasValue(1);
        assertThat(plugins.playerToggles.registered()).isEmpty();
        assertOriginals(alice);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void theServiceStillGivesBackInTheTeardownButTakesNothingMore(boolean module) {
        List<Throwable> refused = new ArrayList<>();
        Consumer<Arena> cleanup = arena -> {
            assertThat(arena.holds.isHeld(alice)).isTrue();
            assertThat(arena.holds.giveBack(alice)).isTrue();
            refused.add(catchThrowableOfType(IllegalStateException.class, () -> arena.holds.take(alice, Part.INVENTORY)));
        };
        Arena arena;
        Runnable unload;
        if (module) {
            ArenaModule host = attachModule("1.0.0");
            arena = host.arena();
            host.onUnregister = () -> cleanup.accept(arena);
            unload = () -> plugins.unregister(host);
        } else {
            ArenaPlugin host = attachPlugin();
            arena = host.arena;
            host.onDisable = () -> cleanup.accept(arena);
            unload = () -> disable(host);
        }
        arena.holds.take(alice, Part.values());
        unload.run();
        assertThat(refused).singleElement().isInstanceOf(IllegalStateException.class);
        assertOriginals(alice);
        assertThat(arena.holds.giveBack(alice)).isTrue();
        assertThat(arena.holds.isHeld(alice)).isFalse();
    }

    @Test
    void aRefusedNewVersionLeavesTheGameOfTheOldOneAlone() {
        ArenaModule old = attachModule("1.0.0");
        old.arena().holds.take(alice, Part.values());
        equip(alice);
        var broken = new ArenaModule(folder, "2.0.0");
        broken.starts = false;
        assertThat(plugins.register(broken)).isFalse();
        clock.advanceTicks(2);
        assertThat(old.arena().holds.isHeld(alice)).isTrue();
        assertThat(count(alice, Material.WOODEN_SWORD)).isEqualTo(1);

        ArenaModule replacement = attachModule("2.0.0");
        clock.advanceTicks(2);
        assertThat(plugins.getPluginList()).containsExactly(replacement);
        assertThat(count(alice, Material.WOODEN_SWORD)).as("the game goes on").isEqualTo(1);
        assertThat(replacement.arena().holds.giveBack(alice)).isTrue();
        assertOriginals(alice);
    }

    @Test
    void aModuleThatTakesAndThenFailsToStartHoldsNothing() {
        var broken = new ArenaModule(folder, "1.0.0");
        broken.starts = false;
        broken.onStart = () -> broken.arena().holds.take(alice, Part.values());
        assertThat(plugins.register(broken)).isFalse();
        assertThat(isEmpty(alice)).isTrue();
        clock.advanceTicks(1);
        assertOriginals(alice);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void oneFailureKeepsNobodyElseWaiting(boolean stop) {
        TestPlayer bob = join("Bob");
        TestPlayer carol = join("Carol");
        fill(carol);
        ArenaModule module = attachModule("1.0.0");
        for (TestPlayer player : List.of(alice, bob, carol)) { module.arena().holds.take(player, Part.values()); }
        bob.broken = true;
        end(() -> plugins.unregister(module), stop);
        assertOriginals(alice);
        assertOriginals(carol);
        assertThat(bob.getPersistentDataContainer().has(HOLD)).as("kept for the next join").isTrue();
    }

    // ---- death ----

    @Test
    void aDeathEndsNothingUnlessTheAuthorSaysSo() {
        PlayerHolds holds = attach(true).holds;
        holds.take(alice, Part.values());
        die(alice);
        respawn(alice);
        assertThat(holds.isHeld(alice)).isTrue();

        equip(alice);
        die(alice);
        assertThat(holds.giveBack(alice)).isFalse();
        assertThat(refusal(holds, alice, Part.INVENTORY)).as("it is over").isEqualTo("ultitools:hold.refused.dead");
        clock.advanceTicks(2);
        assertThat(holds.isHeld(alice)).isTrue();
        respawn(alice);
        assertOriginals(alice);
    }

    /** Many games cancel the death event, and then no respawn follows. */
    @Test
    void aCancelledDeathGivesBackOnTheNextTick() {
        PlayerHolds holds = attach(true).holds;
        holds.take(alice, Part.values());
        die(alice);
        assertThat(holds.giveBack(alice)).isFalse();
        alice.dead = false;
        clock.advanceTicks(1);
        assertOriginals(alice);
    }

    @Test
    void takingAgainAfterARequestedHandBackStartsANewGameWithTheOriginals() {
        PlayerHolds holds = attach(true).holds;
        holds.take(alice, Part.values());
        equip(alice);
        die(alice);
        assertThat(holds.giveBack(alice)).isFalse();
        alice.dead = false;
        holds.take(alice, Part.values());
        clock.advanceTicks(2);
        respawn(alice);
        assertThat(holds.isHeld(alice)).as("the new game is not due").isTrue();
        assertThat(holds.giveBack(alice)).isTrue();
        assertOriginals(alice);
    }

    @Test
    void whoQuitsDeadGetsEverythingAfterTheRespawn() throws IOException {
        PlayerHolds holds = attach(true).holds;
        holds.take(alice, Part.values());
        equip(alice);
        die(alice);
        alice.disconnect();
        assertThat(alice.getPersistentDataContainer().has(HOLD)).isTrue();
        alice = rejoin(alice);
        clock.advanceTicks(2);
        assertThat(alice.getPersistentDataContainer().has(HOLD)).as("still dead").isTrue();
        respawn(alice);
        assertOriginals(alice);
    }

    // ---- items on their way from screens and from the framework ----

    /** MockBukkit adds to a restored inventory only where a similar item already is. */
    private static void leaveOneDiamond(PlayerMock player) {
        player.getInventory().clear();
        player.getInventory().addItem(new ItemStack(Material.DIAMOND));
    }

    private static ContainerSpec box(PlayerMock contributor, Material type, int amount, UndeliveredHandler handler) {
        return ContainerSpec.storage(1).disposition(Disposition.RETURN_TO_CONTRIBUTORS).undelivered(handler)
                .initial(contributor.getUniqueId(), List.of(new ItemStack(type, amount))).build();
    }

    private void show(Arena arena, PlayerMock viewer, SlotContainer box) {
        arena.ui.show(viewer, Grid.builder(Text.plain("Box"), 1).bindRange(0, 0, 1, box, 0, BindingMode.EDITABLE).build());
        clock.advanceTicks(1);
        assertThat(box.isViewed()).isTrue();
    }

    @Test
    void whatTheGamesOwnScreenHoldsNeverReachesTheRealInventory() throws IOException {
        ArenaModule module = attachModule("1.0.0");
        Arena arena = module.arena();
        OwedItems owed = module.getContext().getBean(OwedItems.class);
        leaveOneDiamond(alice);
        arena.holds.take(alice, Part.INVENTORY);
        show(arena, alice, arena.ui.container(box(alice, Material.DIAMOND, 5, owed.handler("team chest"))));
        arena.holds.giveBack(alice);
        clock.advanceTicks(3);
        assertThat(count(alice, Material.DIAMOND)).as("after giving back").isEqualTo(1);

        arena.holds.take(alice, Part.INVENTORY);
        show(arena, alice, arena.ui.container(box(alice, Material.DIAMOND, 5, owed.handler("team chest"))));
        alice.closeInventory();
        clock.advanceTicks(2);
        assertThat(count(alice, Material.DIAMOND)).as("back into the game").isEqualTo(5);
        show(arena, alice, arena.ui.container(box(alice, Material.DIAMOND, 5, owed.handler("team chest"))));
        // Red if a full inventory of the game sends them to the undelivered handler, which owes them for later.
        IntStream.range(0, 36).forEach(slot -> alice.getInventory().setItem(slot, new ItemStack(Material.STONE, 64)));
        alice.closeInventory(InventoryCloseEvent.Reason.DISCONNECT);
        alice.disconnect();
        clock.advanceTicks(3);
        assertThat(count(alice, Material.DIAMOND)).as("after the quit").isEqualTo(1);
        assertThat(plugins.owedItems.unfinished().toCompletableFuture().join()).isEmpty();
        alice = rejoin(alice);
        assertThat(settled(owed, alice)).isEqualTo(OwedItems.Outcome.DELIVERED);
        assertThat(count(alice, Material.DIAMOND)).as("not owed either").isEqualTo(1);
    }

    private OwedItems.Outcome settled(OwedItems owed, PlayerMock player) {
        try {
            return await(owed.deliver(player).toCompletableFuture());
        } catch (InterruptedException interrupted) {
            throw new IllegalStateException(interrupted);
        }
    }

    @Test
    void whatAnotherModulesScreenReturnsMeanwhileGoesToItsHandler() throws Exception {
        Arena shop = attach(false);
        Arena arena = attach(true);
        alice.getInventory().clear();
        List<ItemStack> undelivered = new ArrayList<>();
        SlotContainer trade = shop.ui.container(box(alice, Material.EMERALD, 3, (player, items) -> undelivered.addAll(items)));
        arena.holds.take(alice, Part.INVENTORY);
        trade.end();
        clock.advanceTicks(1);
        assertThat(undelivered).containsExactly(new ItemStack(Material.EMERALD, 3));
        List<ItemStack> stone = List.of(new ItemStack(Material.STONE));
        assertThat(shop.ui.canDeliver(alice, stone)).isFalse();
        assertThat(arena.ui.canDeliver(alice, stone)).isTrue();
        Delivery delivery = await(shop.ui.deliver(alice, stone).toCompletableFuture());
        assertThat(delivery.undelivered()).isEqualTo(stone);
        assertThat(isEmpty(alice)).isTrue();
        assertThat(arena.holds.giveBack(alice)).isTrue();
        assertThat(shop.ui.canDeliver(alice, stone)).isTrue();
    }

    /** Red if a queued return waits for its tick: it would land in the inventory that is void in the end. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void returnsQueuedBeforeTheTakingAreTakenAsWell(boolean open) {
        Arena arena = attach(true);
        alice.getInventory().clear();
        SlotContainer box = arena.ui.container(box(alice, Material.EMERALD, 3, (player, items) -> { throw new AssertionError(); }));
        if (open) { show(arena, alice, box); } else { box.end(); }
        arena.holds.take(alice, Part.INVENTORY);
        assertThat(isEmpty(alice)).isTrue();
        clock.advanceTicks(2);
        assertThat(isEmpty(alice)).isTrue();
        assertThat(arena.holds.giveBack(alice)).isTrue();
        assertThat(count(alice, Material.EMERALD)).isEqualTo(3);
    }

    @Test
    void returnsThatDoNotFitRefuseTheTaking() {
        Arena arena = attach(true);
        arena.ui.container(box(alice, Material.EMERALD, 3, (player, items) -> { throw new AssertionError(); })).end();
        assertThat(refusal(arena.holds, alice, Part.INVENTORY)).isEqualTo("ultitools:hold.refused.full");
        assertOriginals(alice);
        clock.advanceTicks(1);
        assertThat(alice.getWorld().getEntitiesByClass(Item.class)).as("dropped at their feet as without a hold").hasSize(1);
    }

    /** A chest that several players share and that outlasts the game of one of them. */
    private static SlotContainer teamChest(Arena arena, PlayerMock contributor, Map<UUID, List<ItemStack>> undelivered) {
        return arena.ui.container(ContainerSpec.storage(1).disposition(Disposition.RETURN_TO_CONTRIBUTORS).endWhenUnviewed(false)
                .undelivered(undelivered::put)
                .initial(contributor.getUniqueId(), List.of(new ItemStack(Material.DIAMOND, 5))).build());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void whatAPlayerPutIntoATeamChestBelongsToNobodyAfterTheirGame(boolean quit) throws IOException {
        Arena arena = attach(true);
        leaveOneDiamond(alice);
        arena.holds.take(alice, Part.INVENTORY);
        Map<UUID, List<ItemStack>> undelivered = new HashMap<>();
        SlotContainer chest = teamChest(arena, alice, undelivered);
        assertThat(chest.changes().putInBy()).as("during the game").containsOnlyKeys(alice.getUniqueId());
        if (quit) {
            alice.disconnect();
            clock.advanceTicks(2);
            alice = rejoin(alice);
        } else {
            assertThat(arena.holds.giveBack(alice)).isTrue();
        }
        chest.end();
        clock.advanceTicks(2);
        assertThat(count(alice, Material.DIAMOND)).isEqualTo(1);
        assertThat(undelivered).isEqualTo(Map.of(new UUID(0, 0), List.of(new ItemStack(Material.DIAMOND, 5))));
    }

    @Test
    void aTeamChestStillReturnsWhatWasPutInDuringTheGameToThoseWhoPlayOnAndWhatWasOwnedBefore() {
        Arena arena = attach(true);
        TestPlayer bob = join("Bob");
        leaveOneDiamond(alice);
        Map<UUID, List<ItemStack>> undelivered = new HashMap<>();
        SlotContainer before = teamChest(arena, alice, undelivered); // Put in before the game: hers.
        arena.holds.take(alice, Part.INVENTORY);
        arena.holds.take(bob, Part.INVENTORY);
        SlotContainer bobs = teamChest(arena, bob, undelivered);
        assertThat(arena.holds.giveBack(alice)).isTrue();
        before.end();
        bobs.end();
        clock.advanceTicks(2);
        assertThat(undelivered).isEmpty();
        assertThat(count(alice, Material.DIAMOND)).isEqualTo(6);
        assertThat(count(bob, Material.DIAMOND)).isEqualTo(5);
    }

    /** An unreadable record leaves the inventory as it is, so nothing in it is void. */
    @Test
    void anUnreadableRecordVoidsNothingOnAQuit() throws IOException {
        Arena arena = attach(true);
        PersistentDataContainer data = stored(alice, "INVENTORY");
        data.set(key("format"), PersistentDataType.INTEGER, 2);
        leaveOneDiamond(alice);
        alice.getPersistentDataContainer().set(HOLD, PersistentDataType.TAG_CONTAINER, data);
        Map<UUID, List<ItemStack>> undelivered = new HashMap<>();
        show(arena, alice, arena.ui.container(box(alice, Material.EMERALD, 5, undelivered::put)));
        alice.closeInventory(InventoryCloseEvent.Reason.DISCONNECT);
        alice.disconnect();
        clock.advanceTicks(3);
        assertThat(count(alice, Material.DIAMOND)).isEqualTo(1);
        assertThat(undelivered).isEqualTo(Map.of(alice.getUniqueId(), List.of(new ItemStack(Material.EMERALD, 5))));
    }

    /** Closing the screen calls the event again before anything has been stored. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void callsFromACloseListenerDoNotRepeatThemselves(boolean take) {
        PlayerHolds holds = attach(false).holds;
        if (!take) { holds.take(alice, Part.INVENTORY); }
        List<Object> nested = new ArrayList<>();
        boolean[] first = {true};
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler public void onClose(InventoryCloseEvent event) {
                if (nested.size() > 20) { return; }
                boolean outer = first[0];
                first[0] = false;
                try {
                    if (take) { holds.take(alice, Part.INVENTORY); }
                    Object result = take || holds.giveBack(alice);
                    if (!outer) { nested.add(result); }
                } catch (IllegalStateException refused) {
                    nested.add(refused.getMessage());
                }
            }
        }, framework);
        alice.openInventory(server.createInventory(null, 9));
        first[0] = true;
        nested.clear();
        alice.closeInventory();
        assertThat(nested).isNotEmpty().allSatisfy(result -> {
            if (take) { assertThat(result).asString().contains("Alice", "next tick"); } else { assertThat(result).isEqualTo(false); }
        });
        assertThat(nested).hasSizeLessThan(5);
        assertThat(holds.isHeld(alice)).isEqualTo(take);
        if (take) { assertThat(holds.giveBack(alice)).isTrue(); }
        assertOriginals(alice);
    }

    /** Red if the bytes are only written and not read back. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void anItemThatDoesNotComeBackFromItsBytesIsRefused(boolean fails) {
        PlayerHolds holds = attach(true).holds;
        try (var serializer = mockStatic(ItemStack.class, CALLS_REAL_METHODS)) {
            serializer.when(() -> ItemStack.deserializeItemsFromBytes(any())).thenAnswer(call -> {
                if (fails) { throw new IllegalArgumentException("unreadable"); }
                ItemStack[] read = (ItemStack[]) call.callRealMethod();
                for (int slot = 0; slot < read.length; slot++) {
                    if (read[slot].getAmount() == 5) { read[slot] = new ItemStack(Material.STONE, 5); }
                }
                return read;
            });
            assertThat(refusal(holds, alice, Part.values())).isEqualTo("ultitools:hold.refused.item");
        }
        assertOriginals(alice);
    }

    @Test
    void owedItemsWaitUntilThePlayerHasTheirOwnInventory() throws Exception {
        ArenaModule module = attachModule("1.0.0");
        OwedItems owed = module.getContext().getBean(OwedItems.class);
        leaveOneDiamond(alice);
        module.arena().holds.take(alice, Part.INVENTORY);
        var prize = List.of(new ItemStack(Material.DIAMOND, 5));
        assertThat(await(owed.give(alice.getUniqueId(), prize, "prize").toCompletableFuture())).isEqualTo(OwedItems.Outcome.WAITING);
        assertThat(isEmpty(alice)).isTrue();
        assertThat(module.arena().holds.giveBack(alice)).isTrue();
        for (int tick = 0; tick < 2000 && count(alice, Material.DIAMOND) == 1; tick++) {
            clock.advanceTicks(1);
            Thread.sleep(2);
        }
        assertThat(count(alice, Material.DIAMOND)).isEqualTo(6);
    }

    @Test
    void experienceAloneKeepsNoItemsWaiting() throws Exception {
        ArenaModule module = attachModule("1.0.0");
        alice.getInventory().clear();
        module.arena().holds.take(alice, Part.EXPERIENCE);
        OwedItems owed = module.getContext().getBean(OwedItems.class);
        assertThat(await(owed.give(alice.getUniqueId(), List.of(new ItemStack(Material.DIAMOND)), "prize").toCompletableFuture()))
                .isEqualTo(OwedItems.Outcome.DELIVERED);
    }

    @Test
    void aServerThatOwesNothingGetsNoTable() throws Exception {
        PlayerHolds holds = attach(true).holds;
        holds.take(alice, Part.INVENTORY);
        assertThat(holds.giveBack(alice)).isTrue();
        clock.advanceTicks(2);
        plugins.finishOwedItems();
        try (var files = Files.walk(folder)) {
            assertThat(files.filter(Files::isRegularFile).map(file -> file.getFileName().toString()))
                    .noneMatch(name -> name.startsWith("UltiTools"));
        }
    }

    // ---- the stored form, which cannot change any more ----

    private static NamespacedKey key(String name) { return new NamespacedKey("ultitools", name); }

    /** A record of format 1 written key by key, as an earlier release left it. */
    private static PersistentDataContainer stored(PlayerMock player, String parts) {
        var data = player.getPersistentDataContainer().getAdapterContext().newPersistentDataContainer();
        data.set(key("format"), PersistentDataType.INTEGER, 1);
        data.set(key("owner"), PersistentDataType.STRING, "module:Arena");
        data.set(key("taken"), PersistentDataType.LONG, 1000L);
        data.set(key("parts"), PersistentDataType.STRING, parts);
        data.set(key("items"), PersistentDataType.BYTE_ARRAY, ItemStack.serializeItemsAsBytes(player.getInventory().getContents()));
        data.set(key("level"), PersistentDataType.INTEGER, 7);
        data.set(key("exp"), PersistentDataType.FLOAT, 0.5f);
        data.set(key("total"), PersistentDataType.INTEGER, 100);
        return data;
    }

    private static void put(PlayerMock player, PersistentDataContainer data) {
        player.getPersistentDataContainer().set(HOLD, PersistentDataType.TAG_CONTAINER, data);
        player.getInventory().clear();
        equip(player);
    }

    /** Also what happens after a crash, and that nothing needs the module that took the things. */
    @ParameterizedTest
    @ValueSource(strings = {"INVENTORY,EXPERIENCE", "EXPERIENCE,INVENTORY"})
    void aStoredRecordIsGivenBackOnTheJoin(String parts) throws IOException {
        put(alice, stored(alice, parts));
        alice.disconnect();
        put(alice, storedOriginals(parts));
        alice = rejoin(alice);
        assertOriginals(alice);
        assertThat(logged(Level.INFO)).last().asString().startsWith("[UltiTools-API] Gave Alice back what module:Arena had taken on 1970-01-0")
                .endsWith(": " + IntStream.rangeClosed(1, alice.getInventory().getSize()).sum()
                        + " items, experience. This replaced the 1 items the player had.");
    }

    private PersistentDataContainer storedOriginals(String parts) {
        fill(alice);
        return stored(alice, parts);
    }

    @Test
    void aWrittenRecordHasExactlyTheseKeysAndTypes() {
        byte[] items = ItemStack.serializeItemsAsBytes(alice.getInventory().getContents());
        long before = System.currentTimeMillis();
        PlayerHolds holds = attach(true).holds;
        holds.take(alice, Part.EXPERIENCE, Part.INVENTORY);
        PersistentDataContainer data = alice.getPersistentDataContainer().get(HOLD, PersistentDataType.TAG_CONTAINER);
        assertThat(data.getKeys()).extracting(NamespacedKey::toString).containsExactlyInAnyOrder("ultitools:format",
                "ultitools:owner", "ultitools:taken", "ultitools:parts", "ultitools:items", "ultitools:level", "ultitools:exp", "ultitools:total");
        assertThat(data.get(key("format"), PersistentDataType.INTEGER)).isEqualTo(1);
        assertThat(data.get(key("owner"), PersistentDataType.STRING)).isEqualTo("module:Arena");
        assertThat(data.get(key("taken"), PersistentDataType.LONG)).isBetween(before, System.currentTimeMillis());
        assertThat(data.get(key("parts"), PersistentDataType.STRING)).isEqualTo("INVENTORY,EXPERIENCE");
        assertThat(data.get(key("items"), PersistentDataType.BYTE_ARRAY)).isEqualTo(items);
        assertThat(data.get(key("level"), PersistentDataType.INTEGER)).isEqualTo(7);
        assertThat(data.get(key("exp"), PersistentDataType.FLOAT)).isEqualTo(0.5f);
        assertThat(data.get(key("total"), PersistentDataType.INTEGER)).isEqualTo(100);

        alice.dead = true;
        holds.giveBack(alice);
        data = alice.getPersistentDataContainer().get(HOLD, PersistentDataType.TAG_CONTAINER);
        assertThat(data.get(key("due"), PersistentDataType.BYTE)).isEqualTo((byte) 1);
        assertThat(data.getKeys()).hasSize(9);
        assertThat(data.get(key("items"), PersistentDataType.BYTE_ARRAY)).isEqualTo(items);
        alice.dead = false;
        assertThat(holds.giveBack(alice)).isTrue();

        attach(false).holds.take(alice, Part.EXPERIENCE);
        data = alice.getPersistentDataContainer().get(HOLD, PersistentDataType.TAG_CONTAINER);
        assertThat(data.get(key("owner"), PersistentDataType.STRING)).isEqualTo("plugin:ArenaPlugin");
        assertThat(data.get(key("parts"), PersistentDataType.STRING)).isEqualTo("EXPERIENCE");
        assertThat(data.has(key("items"))).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"format,newer version: its format is 2", "part,newer version: it contains the unknown part 'VITALS'",
            "slots,newer version: it has 100 slots", "bytes,is damaged: its items cannot be read",
            "missing,is damaged: 'level' is missing", "type,is damaged", "outer,is damaged"})
    void anUnreadableRecordChangesNothing(String damage, String reason) throws IOException {
        PersistentDataContainer data = stored(alice, damage.equals("part") ? "INVENTORY,EXPERIENCE,VITALS" : "INVENTORY,EXPERIENCE");
        switch (damage) {
            case "format" -> data.set(key("format"), PersistentDataType.INTEGER, 2);
            case "slots" -> data.set(key("items"), PersistentDataType.BYTE_ARRAY, ItemStack.serializeItemsAsBytes(new ItemStack[100]));
            case "bytes" -> data.set(key("items"), PersistentDataType.BYTE_ARRAY, new byte[] {9, 9, 9});
            case "missing" -> data.remove(key("level"));
            case "type" -> data.set(key("taken"), PersistentDataType.STRING, "yesterday");
            default -> { /* Nothing inside is wrong. */ }
        }
        alice.disconnect();
        put(alice, data);
        if (damage.equals("outer")) { alice.getPersistentDataContainer().set(HOLD, PersistentDataType.STRING, "?"); }
        alice = rejoin(alice);

        assertThat(count(alice, Material.WOODEN_SWORD)).isEqualTo(1);
        assertThat(count(alice, Material.PAPER)).isZero();
        assertThat(alice.getPersistentDataContainer().has(HOLD)).isTrue();
        assertThat(logged(Level.SEVERE)).singleElement().asString().contains(reason, "Nothing was changed",
                "players/data/" + alice.getUniqueId() + ".dat", "before Minecraft 26.1: playerdata/" + alice.getUniqueId() + ".dat");
        ArenaModule module = attachModule("1.0.0");
        assertThat(refusal(module.arena().holds, alice, Part.INVENTORY)).isEqualTo("ultitools:hold.unreadable");
        assertThat(module.arena().ui.canDeliver(alice, List.of(new ItemStack(Material.STONE))))
                .as("nobody gives into an inventory that may be replaced").isFalse();
        assertThat(count(alice, Material.WOODEN_SWORD)).isEqualTo(1);
    }

    @Test
    void aRecordLargerThanAStringOfTheServerStaysWhole() {
        alice.getInventory().clear();
        ItemStack[] books = new ItemStack[36];
        for (int slot = 0; slot < books.length; slot++) {
            ItemStack book = new ItemStack(Material.WRITTEN_BOOK);
            var random = new java.util.Random(slot);
            book.editMeta(org.bukkit.inventory.meta.BookMeta.class, meta -> {
                meta.setTitle("Book");
                meta.setAuthor("Alice");
                for (int page = 0; page < 20; page++) {
                    meta.addPage(random.ints(250, 33, 126).collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString());
                }
            });
            books[slot] = book;
        }
        alice.getInventory().setStorageContents(books);
        PlayerHolds holds = attach(true).holds;
        holds.take(alice, Part.INVENTORY);
        var data = alice.getPersistentDataContainer().get(HOLD, PersistentDataType.TAG_CONTAINER);
        assertThat(data.get(key("items"), PersistentDataType.BYTE_ARRAY)).hasSizeGreaterThan(65_535);
        assertThat(holds.giveBack(alice)).isTrue();
        assertThat(alice.getInventory().getStorageContents()).containsExactly(books);
    }

    /** MockBukkit neither saves players nor lets a death be cancelled. */
    private static final class TestPlayer extends PlayerMock {
        private boolean dead;
        private boolean broken;

        TestPlayer(ServerMock server, String name, UUID id) { super(server, name, id); }
        @Override public boolean isDead() { return dead; }
        @Override public void saveData() { /* Nothing reads it. */ }
        @Override public void setLevel(int level) {
            if (broken) { throw new IllegalStateException("another plugin"); }
            super.setLevel(level);
        }
    }
}
