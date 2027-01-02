package com.ultikits.ultitools.manager;

import static com.ultikits.testfixtures.recipes.RecipeRegistrar.COMPASS;
import static com.ultikits.testfixtures.recipes.RecipeRegistrar.recipe;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.ultikits.testfixtures.recipes.RecipeModule;
import com.ultikits.testfixtures.recipes.RecipePlugin;
import com.ultikits.testfixtures.recipes.RecipeRegistrar;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.compat.Platform;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.services.RecipeService;
import com.ultikits.ultitools.utils.PluginYmlReader;
import io.papermc.paper.event.server.ServerResourcesReloadedEvent;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import com.ultikits.ultitools.services.GameMailService;
import com.ultikits.ultitools.services.MailResult;
import java.util.UUID;
import org.bukkit.block.Block;
import org.bukkit.block.Crafter;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemCraftResult;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.TransmuteRecipe;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MerchantRecipe;
import org.bukkit.inventory.Recipe;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockito.MockedStatic;

@DisplayName("A host's recipes leave with it and return after a data reload (#1894)")
@Timeout(value = 30, unit = TimeUnit.SECONDS)
class RecipeLifecycleTest {
    private static final NamespacedKey CLOCK = new NamespacedKey("recipefixture", "clock");
    private static final NamespacedKey SPYGLASS = new NamespacedKey("recipefixture", "spyglass");

    @TempDir Path temporary;
    private final List<LogRecord> warnings = new ArrayList<>();
    private final Handler capture = new Handler() {
        @Override public void publish(LogRecord entry) {
            if (entry.getLevel().intValue() >= Level.WARNING.intValue()) { warnings.add(entry); }
        }
        @Override public void flush() { /* Records are stored directly. */ }
        @Override public void close() { /* Nothing to release. */ }
    };
    private RecordingServer server;
    private PluginManager plugins;
    private MockedStatic<UltiTools> singleton;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock(new RecordingServer());
        UltiTools framework = mock(UltiTools.class);
        DependenceManagers dependencies = mock(DependenceManagers.class);
        when(dependencies.getContext()).thenReturn(new SimpleContainer());
        when(framework.getDependenceManagers()).thenReturn(dependencies);
        when(framework.getDataFolder()).thenReturn(temporary.toFile());
        when(framework.getLogger()).thenReturn(Logger.getAnonymousLogger());
        when(framework.getDataStore()).thenReturn(mock(DataStore.class, CALLS_REAL_METHODS));
        when(framework.getConfigManager()).thenReturn(mock(ConfigManager.class));
        when(framework.getCommandManager()).thenReturn(mock(CommandManager.class));
        when(framework.getListenerManager()).thenReturn(mock(ListenerManager.class));
        when(framework.getConfig()).thenReturn(new YamlConfiguration());
        singleton = mockStatic(UltiTools.class, CALLS_REAL_METHODS);
        singleton.when(UltiTools::getInstance).thenReturn(framework);
        singleton.when(UltiTools::getPluginVersion).thenReturn(71000);
        plugins = new PluginManager();
        when(framework.getPluginManager()).thenReturn(plugins);
        plugins.recipeManager = new RecipeManager();
        server.getPluginManager().registerEvents(plugins.recipeManager, MockBukkit.createMockPlugin());
        RecipeRegistrar.presentAtDestroy = true;
        RecipeRegistrar.failAfterRegistering = false;
        Bukkit.getLogger().addHandler(capture);
    }

    @AfterEach
    void tearDown() {
        Bukkit.getLogger().removeHandler(capture);
        RecipeRegistrar.service = null;
        RecipeRegistrar.mail = null;
        RecipeRegistrar.failAfterRegistering = false;
        singleton.close();
        MockBukkit.unmock();
    }

    /** Records the order of player saves and recipe changes. MockBukkit implements neither of the first two methods. */
    private static final class RecordingServer extends ServerMock {
        private final List<String> calls = new ArrayList<>();
        private Recipe match;
        private ItemStack assembled;
        private ItemStack[] lastGrid;
        private boolean stopping;
        private boolean savingFails;
        private boolean refusesBatches;
        private Recipe refused;
        private String batch;

        @Override public ItemCraftResult craftItemResult(ItemStack[] matrix, org.bukkit.World world) {
            assertThat(matrix).containsExactly(lastGrid);
            ItemCraftResult result = mock(ItemCraftResult.class);
            when(result.getResult()).thenReturn(assembled);
            return result;
        }

        @Override public Recipe getCraftingRecipe(ItemStack[] matrix, org.bukkit.World world) {
            lastGrid = matrix;
            return match;
        }

        @Override public boolean isStopping() { return stopping; }
        @Override public void savePlayers() {
            if (savingFails) { throw new IllegalStateException("save failed"); }
            calls.add("save");
        }
        @Override public boolean addRecipe(Recipe recipe) {
            if (recipe.equals(refused)) { throw new IllegalStateException("recipe refused"); }
            calls.add("add");
            boolean refusing = refusesBatches;
            refusesBatches = false; // An older MockBukkit adds a single recipe with the method for batches.
            try {
                return inherited("addRecipe", Recipe.class, recipe);
            } finally {
                refusesBatches = refusing;
            }
        }

        // The batches of newer servers, which an older MockBukkit does not declare.
        public boolean addRecipes(Iterable<Recipe> recipes) {
            if (refusesBatches) { throw new IllegalStateException("batch refused"); }
            calls.add("add");
            return inherited("addRecipes", Iterable.class, recipes);
        }
        /** Also receives every removeRecipe call. */
        public boolean removeRecipes(Iterable<NamespacedKey> keys) {
            calls.add("remove");
            return inherited("removeRecipes", Iterable.class, keys);
        }

        // The batches before that: changes without an update, then one update.
        @Override public boolean addRecipe(Recipe recipe, boolean update) {
            if (!update && refusesBatches) { throw new IllegalStateException("batch refused"); }
            if (!update) { batch = "add"; }
            return super.addRecipe(recipe, update);
        }
        @Override public boolean removeRecipe(NamespacedKey key, boolean update) {
            if (!update) { batch = "remove"; }
            return super.removeRecipe(key, update);
        }
        @Override public void updateRecipes() {
            calls.add(batch);
        }

        private boolean inherited(String name, Class<?> type, Object argument) {
            try {
                return (boolean) MethodHandles.lookup().findSpecial(ServerMock.class, name,
                        MethodType.methodType(boolean.class, type), RecordingServer.class)
                        .invokeWithArguments(this, argument);
            } catch (RuntimeException failure) {
                throw failure;
            } catch (Throwable failure) {
                throw new AssertionError(failure);
            }
        }

        /** The calls that the action caused. */
        private List<String> during(Runnable action) {
            calls.clear();
            action.run();
            return List.copyOf(calls);
        }
    }

    /** What a data reload leaves behind: a new table without the recipes added at runtime. */
    private void reloadData(Runnable dataPackRecipes) {
        server.resetRecipes();
        dataPackRecipes.run();
        server.getPluginManager().callEvent(
                new ServerResourcesReloadedEvent(ServerResourcesReloadedEvent.Cause.COMMAND));
    }

    private void reloadData() {
        reloadData(() -> { /* No data pack recipe uses the keys under test. */ });
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void crafterRechecksOnlyRemovedKeys(boolean moduleHost) {
        Runnable detach = attach(moduleHost);
        var cached = recipe(COMPASS, Material.COMPASS);
        Block block = mock(Block.class);
        Crafter crafter = mock(Crafter.class);
        Inventory inventory = mock(Inventory.class);
        ItemStack[] grid = new ItemStack[9];
        grid[5] = ItemStack.of(Material.DIRT);
        when(block.getState()).thenReturn(crafter);
        when(block.getWorld()).thenReturn(server.addSimpleWorld("craft"));
        when(crafter.getInventory()).thenReturn(inventory);
        when(inventory.getContents()).thenReturn(grid);
        if (moduleHost) {
            detach.run();
        } else {
            assertThat(RecipeRegistrar.service.unregister(COMPASS)).isTrue();
        }
        var unrelated = new CrafterCraftEvent(block, recipe(CLOCK, Material.CLOCK), ItemStack.of(Material.CLOCK));
        server.getPluginManager().callEvent(unrelated);
        assertThat(unrelated.isCancelled()).isFalse();
        assertThat(server.lastGrid).isNull();
        var removed = new CrafterCraftEvent(block, cached, cached.getResult());
        server.getPluginManager().callEvent(removed);
        assertThat(removed.isCancelled()).isTrue();
        var replacement = recipe(COMPASS, Material.SPYGLASS);
        assertThat(server.lastGrid).containsExactly(grid);
        server.match = replacement;
        server.assembled = replacement.getResult();
        var changed = new CrafterCraftEvent(block, cached, cached.getResult());
        server.getPluginManager().callEvent(changed);
        assertThat(changed.isCancelled()).isFalse();
        assertThat(changed.getResult().getType()).isEqualTo(Material.SPYGLASS);
        reloadData();
        var fresh = new CrafterCraftEvent(block, cached, cached.getResult());
        server.getPluginManager().callEvent(fresh);
        assertThat(fresh.getResult().getType()).isEqualTo(Material.COMPASS);
        assertThat(fresh.isCancelled()).isFalse();
    }

    @Test
    void crafterKeepsComponentsWhenTransmutationIsRegisteredAgain() {
        var recipes = service(this, "boxes");
        var transmute = new TransmuteRecipe(COMPASS, Material.BLUE_SHULKER_BOX,
                new RecipeChoice.MaterialChoice(Material.SHULKER_BOX),
                new RecipeChoice.MaterialChoice(Material.DIAMOND));
        recipes.register(transmute);
        assertThat(recipes.unregister(COMPASS)).isTrue();
        recipes.register(transmute);
        ItemStack[] grid = new ItemStack[9];
        grid[0] = ItemStack.of(Material.SHULKER_BOX);
        var label = net.kyori.adventure.text.Component.text("kept data");
        grid[0].editMeta(meta -> meta.displayName(label));
        grid[1] = ItemStack.of(Material.DIAMOND);
        Block block = mock(Block.class);
        Crafter crafter = mock(Crafter.class);
        Inventory inventory = mock(Inventory.class);
        when(block.getState()).thenReturn(crafter);
        when(block.getWorld()).thenReturn(server.addSimpleWorld("boxes"));
        when(crafter.getInventory()).thenReturn(inventory);
        when(inventory.getContents()).thenReturn(grid);
        server.match = transmute;
        server.assembled = ItemStack.of(Material.BLUE_SHULKER_BOX);
        server.assembled.editMeta(meta -> meta.displayName(label));
        var event = new CrafterCraftEvent(block, transmute, server.assembled.clone());
        server.getPluginManager().callEvent(event);
        assertThat(event.isCancelled()).isFalse();
        assertThat(event.getResult()).isEqualTo(server.assembled);

        server.match = mock(Recipe.class);
        when(server.match.getResult()).thenReturn(ItemStack.empty());
        var special = new CrafterCraftEvent(block, transmute, server.assembled.clone());
        server.getPluginManager().callEvent(special);
        assertThat(special.isCancelled()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void mailFollowsProviderRegistration(boolean moduleHost) {
        UltiTools framework = UltiTools.getInstance();
        var registered = MockBukkit.createMockPlugin("MailHost");
        when(framework.getPluginLoader()).thenReturn(registered.getPluginLoader());
        when(framework.getServer()).thenReturn(server);
        when(framework.getName()).thenReturn("UltiTools");
        when(framework.getDescription()).thenReturn(registered.getDescription());
        when(framework.isEnabled()).thenReturn(true);
        var dependencies = new DependenceManagers(framework, getClass().getClassLoader());
        when(framework.getDependenceManagers()).thenReturn(dependencies);
        try {
            Runnable detach = attach(moduleHost);
            try {
                GameMailService mail = RecipeRegistrar.mail;
                assertThat(mail.isAvailable()).isFalse();
                checkMail(registered, mail);
            } finally {
                detach.run();
            }
        } finally {
            dependencies.closeContext();
        }
    }

    private void checkMail(org.bukkit.plugin.Plugin registered, GameMailService mail) {
        var registry = server.getServicesManager();
        UUID receiver = UUID.randomUUID();
        var provider = mock(GameMailService.class);
        when(provider.isAvailable()).thenReturn(true);
        when(provider.sendMailTo(null, "admin", receiver, "gift", "body")).thenReturn(MailResult.SENT);
        when(provider.sendSystemMailTo(receiver, "gift", "body")).thenReturn(MailResult.REFUSED);
        registry.register(GameMailService.class, provider, registered, ServicePriority.Normal);
        assertThat(mail.isAvailable()).isTrue();
        assertThat(mail.sendMailTo(null, "admin", receiver, "gift", "body")).isEqualTo(MailResult.SENT);
        assertThat(mail.sendSystemMailTo(receiver, "gift", "body")).isEqualTo(MailResult.REFUSED);
        registry.unregister(GameMailService.class, provider);
        assertThat(mail.sendSystemMailTo(receiver, "gift", "body")).isEqualTo(MailResult.UNAVAILABLE);
        registry.register(GameMailService.class, mail, registered, ServicePriority.Normal);
        assertThat(mail.isAvailable()).isFalse();
    }

    private Runnable attach(boolean moduleHost) {
        if (moduleHost) {
            RecipeModule module = mock(RecipeModule.class, CALLS_REAL_METHODS);
            when(module.getPluginName()).thenReturn("RecipeFixture");
            when(module.getVersion()).thenReturn("1.0.0");
            when(module.getMinUltiToolsVersion()).thenReturn(700);
            assertThat(plugins.registerModule(module, RecipeModule.class, getClass().getClassLoader(), false,
                    PluginYmlReader.PluginYmlInfo.EMPTY))
                    .as("%s", warnings.stream().map(LogRecord::getMessage).toList()).isTrue();
            return () -> plugins.unregister(module);
        }
        var plugin = MockBukkit.loadSimple(RecipePlugin.class);
        UltiToolsAPI.connect(plugin);
        return () -> UltiToolsAPI.disconnect(plugin);
    }

    private RecipeService service(Object owner, String name) {
        return plugins.recipeManager.serviceFor(owner, name);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("registered during assembly, restored after a reload, gone before @PreDestroy")
    void recipeFollowsItsHost(boolean moduleHost) {
        Runnable detach = attach(moduleHost);
        assertThat(Platform.hasRecipe(COMPASS)).isTrue();

        reloadData();
        assertThat(Platform.hasRecipe(COMPASS)).isTrue();
        assertThat(server.getRecipe(COMPASS).getResult().getType()).isEqualTo(Material.COMPASS);

        detach.run();
        assertThat(Platform.hasRecipe(COMPASS)).isFalse();
        assertThat(RecipeRegistrar.presentAtDestroy).isFalse();

        reloadData();
        assertThat(Platform.hasRecipe(COMPASS)).isFalse();
        var retired = RecipeRegistrar.service;
        assertThatThrownBy(() -> retired.register(recipe(CLOCK, Material.CLOCK)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("was unloaded");
        assertThat(retired.unregister(COMPASS)).isFalse();
    }

    @Test
    @DisplayName("a host that fails to load leaves no recipe behind")
    void failedLoadRemovesTheRecipe() {
        RecipeRegistrar.failAfterRegistering = true;
        assertThatThrownBy(() -> attach(false)).hasStackTraceContaining("recipe fixture failure");
        assertThat(Platform.hasRecipe(COMPASS)).isFalse();
    }

    @Test
    void unregisterRemovesOnlyTheOwnersRecipeForGood() {
        var alpha = service(new Object(), "Alpha");
        var beta = service(new Object(), "Beta");
        alpha.register(recipe(CLOCK, Material.CLOCK));

        assertThat(beta.unregister(CLOCK)).isFalse();
        assertThat(Platform.hasRecipe(CLOCK)).isTrue();
        assertThat(alpha.unregister(CLOCK)).isTrue();
        assertThat(Platform.hasRecipe(CLOCK)).isFalse();
        reloadData();
        assertThat(Platform.hasRecipe(CLOCK)).isFalse();

        beta.register(recipe(CLOCK, Material.SPYGLASS));
        assertThat(server.getRecipe(CLOCK).getResult().getType()).isEqualTo(Material.SPYGLASS);
    }

    @Test
    void unloadingOneOwnerKeepsTheOthersAndDirectRecipes() {
        var alphaOwner = new Object();
        service(alphaOwner, "Same").register(recipe(CLOCK, Material.CLOCK));
        service(new Object(), "Same").register(recipe(SPYGLASS, Material.SPYGLASS));
        server.addRecipe(recipe(COMPASS, Material.COMPASS));

        plugins.recipeManager.unload(alphaOwner);

        assertThat(Platform.hasRecipe(CLOCK)).isFalse();
        assertThat(Platform.hasRecipe(SPYGLASS)).isTrue();
        assertThat(Platform.hasRecipe(COMPASS)).isTrue();
    }

    @Test
    void aKeyInUseIsRefusedAndKeepsItsFirstRecipe() {
        var recipes = service(new Object(), "Alpha");
        recipes.register(recipe(CLOCK, Material.CLOCK));
        server.addRecipe(recipe(COMPASS, Material.COMPASS));

        for (NamespacedKey key : List.of(CLOCK, COMPASS)) {
            var kept = server.getRecipe(key).getResult().getType();
            assertThatThrownBy(() -> recipes.register(recipe(key, Material.DIRT)))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining(key.toString()).hasMessageContaining("'Alpha'").hasMessageContaining("already in use");
            assertThat(server.getRecipe(key).getResult().getType()).isEqualTo(kept);
        }
        assertThat(recipes.unregister(COMPASS)).isFalse();
        assertThat(Platform.hasRecipe(COMPASS)).isTrue();
    }

    @Test
    void aRecipeWithoutAKeyIsRefused() {
        var recipes = service(new Object(), "Alpha");
        assertThatThrownBy(() -> recipes.register(new MerchantRecipe(ItemStack.of(Material.DIRT), 1)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("without a key");
    }

    @Test
    void otherThreadsAreRefused() {
        var recipes = service(new Object(), "Alpha");
        for (Runnable call : List.<Runnable>of(() -> recipes.register(recipe(CLOCK, Material.CLOCK)),
                () -> recipes.unregister(CLOCK))) {
            assertThatThrownBy(() -> CompletableFuture.runAsync(call).join())
                    .isInstanceOf(CompletionException.class).hasCauseInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("server thread");
        }
        assertThat(Platform.hasRecipe(CLOCK)).isFalse();
    }

    @Test
    @DisplayName("a data pack that takes a key keeps it until a reload finds the key free")
    void dataPackRecipeWinsAndSurvivesTheOwnersUnload() {
        var owner = new Object();
        var recipes = service(owner, "Alpha");
        recipes.register(recipe(CLOCK, Material.CLOCK));
        recipes.register(recipe(SPYGLASS, Material.SPYGLASS));

        reloadData(() -> server.addRecipe(recipe(CLOCK, Material.STICK)));
        assertThat(server.getRecipe(CLOCK).getResult().getType()).isEqualTo(Material.STICK);
        assertThat(Platform.hasRecipe(SPYGLASS)).isTrue();
        assertThat(warnings).singleElement().extracting(LogRecord::getMessage).asString()
                .contains(CLOCK.toString(), "'Alpha'", "another recipe now uses this key");

        reloadData();
        assertThat(server.getRecipe(CLOCK).getResult().getType()).isEqualTo(Material.CLOCK);

        reloadData(() -> server.addRecipe(recipe(CLOCK, Material.STICK)));
        plugins.recipeManager.unload(owner);
        assertThat(server.getRecipe(CLOCK).getResult().getType()).isEqualTo(Material.STICK);
        assertThat(Platform.hasRecipe(SPYGLASS)).isFalse();
    }

    @Test
    @DisplayName("one refused recipe does not keep the owner's other recipes from returning")
    void oneRefusedRecipeDoesNotBlockTheRest() {
        var refused = recipe(CLOCK, Material.CLOCK);
        var recipes = service(new Object(), "Alpha");
        recipes.register(refused);
        recipes.register(recipe(SPYGLASS, Material.SPYGLASS));

        server.refusesBatches = true;
        server.refused = refused;
        server.resetRecipes();
        plugins.recipeManager.onResourcesReloaded(
                new ServerResourcesReloadedEvent(ServerResourcesReloadedEvent.Cause.PLUGIN));

        assertThat(Platform.hasRecipe(CLOCK)).isFalse();
        assertThat(Platform.hasRecipe(SPYGLASS)).isTrue();
        assertThat(warnings).singleElement().satisfies(entry -> {
            assertThat(entry.getMessage()).contains(CLOCK.toString(), "'Alpha'", "the server refused it");
            assertThat(entry.getThrown()).hasMessage("recipe refused");
        });
    }

    @Test
    @DisplayName("restoring uses one batch, because every separate addition resends the server's data to all players")
    void restoringUsesOneBatch() {
        var recipes = service(new Object(), "Alpha");
        recipes.register(recipe(CLOCK, Material.CLOCK));
        recipes.register(recipe(SPYGLASS, Material.SPYGLASS));
        server.resetRecipes();
        assertThat(server.during(() -> plugins.recipeManager.onResourcesReloaded(
                new ServerResourcesReloadedEvent(ServerResourcesReloadedEvent.Cause.COMMAND)))).containsExactly("add");
        assertThat(Platform.hasRecipe(CLOCK)).isTrue();
        assertThat(Platform.hasRecipe(SPYGLASS)).isTrue();
    }

    private static UltiToolsPlugin copy(String version) {
        UltiToolsPlugin plugin = mock(UltiToolsPlugin.class);
        when(plugin.getPluginName()).thenReturn("M");
        when(plugin.getMainClass()).thenReturn("com.example.M");
        when(plugin.getVersion()).thenReturn(version);
        when(plugin.getMinUltiToolsVersion()).thenReturn(700);
        return plugin;
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("a newer copy can use its older copy's keys; a refused one gives them back")
    void replacementHandsTheKeysOver(boolean newerLoads) throws Exception {
        UltiToolsPlugin older = copy("1.0.0");
        when(older.registerSelf()).thenAnswer(call -> {
            service(older, "M").register(recipe(CLOCK, Material.CLOCK));
            return true;
        });
        assertThat(plugins.register(older)).isTrue();
        UltiToolsPlugin newer = copy("2.0.0");
        when(newer.isNewerVersionThan(older)).thenReturn(true);
        when(newer.registerSelf()).thenAnswer(call -> {
            // A reload in the middle of the handover must not bring the older copy's recipe back.
            reloadData();
            service(newer, "M").register(recipe(CLOCK, Material.SPYGLASS));
            return newerLoads;
        });

        assertThat(plugins.register(newer)).isEqualTo(newerLoads);

        Material expected = newerLoads ? Material.SPYGLASS : Material.CLOCK;
        assertThat(server.getRecipe(CLOCK).getResult().getType()).isEqualTo(expected);
        reloadData();
        assertThat(server.getRecipe(CLOCK).getResult().getType()).isEqualTo(expected);
        plugins.unregister(newerLoads ? newer : older);
        assertThat(Platform.hasRecipe(CLOCK)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("a stop with players online leaves the recipes, because removing them discards unsaved advancements (#2127)")
    void aStopWithPlayersOnlineLeavesTheRecipes(boolean moduleHost) {
        Runnable detach = attach(moduleHost);
        server.addPlayer();
        server.stopping = true;

        assertThat(server.during(detach)).isEmpty();

        assertThat(Platform.hasRecipe(COMPASS)).isTrue();
        assertThat(RecipeRegistrar.presentAtDestroy).isTrue();
        var retired = RecipeRegistrar.service;
        assertThatThrownBy(() -> retired.register(recipe(CLOCK, Material.CLOCK)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("was unloaded");
    }

    @Test
    void aStopWithoutPlayersRemovesTheRecipes() {
        Runnable detach = attach(true);
        server.stopping = true;
        assertThat(server.during(detach)).containsExactly("remove");
        assertThat(Platform.hasRecipe(COMPASS)).isFalse();
    }

    @Test
    @DisplayName("every change with players online stores the players first (#2127)")
    void everyChangeStoresThePlayersFirst() {
        var manager = plugins.recipeManager;
        var owner = new Object();
        var recipes = service(owner, "Alpha");
        server.addPlayer();

        assertThat(server.during(() -> recipes.register(recipe(CLOCK, Material.CLOCK)))).containsExactly("save", "add");
        assertThat(server.during(() -> recipes.unregister(CLOCK))).containsExactly("save", "remove");
        recipes.register(recipe(CLOCK, Material.CLOCK));
        recipes.register(recipe(SPYGLASS, Material.SPYGLASS));
        var takeBack = new Runnable[1];
        assertThat(server.during(() -> takeBack[0] = manager.releaseForSupersede(owner))).containsExactly("save", "remove");
        assertThat(server.during(takeBack[0])).containsExactly("save", "add");
        assertThat(server.during(() -> manager.unload(owner))).containsExactly("save", "remove");
        assertThat(Platform.hasRecipe(CLOCK)).isFalse();
    }

    @Test
    @DisplayName("a failed player save changes neither the server's recipes nor their registration")
    void aFailedSaveLeavesTheRecipesRegistered() {
        var manager = plugins.recipeManager;
        var owner = new Object();
        var recipes = service(owner, "Alpha");
        recipes.register(recipe(CLOCK, Material.CLOCK));
        recipes.register(recipe(SPYGLASS, Material.SPYGLASS));
        server.addPlayer();

        for (Runnable change : List.<Runnable>of(() -> recipes.register(recipe(COMPASS, Material.COMPASS)),
                () -> recipes.unregister(CLOCK), () -> manager.releaseForSupersede(owner), () -> manager.unload(owner))) {
            server.savingFails = true;
            assertThatThrownBy(change::run).hasMessage("save failed");
            assertThat(Platform.hasRecipe(CLOCK)).isTrue();
            assertThat(Platform.hasRecipe(COMPASS)).isFalse();
            server.savingFails = false;
        }

        // The owner can still remove what is left on the server.
        assertThat(recipes.unregister(CLOCK)).isTrue();
        assertThat(recipes.unregister(SPYGLASS)).isTrue();
        assertThat(Platform.hasRecipe(CLOCK)).isFalse();
        assertThat(Platform.hasRecipe(SPYGLASS)).isFalse();
    }

    @Test
    @DisplayName("an owner whose recipes could not be handed over gets them back after a data reload")
    void aFailedHandoverKeepsTheOwnersClaim() {
        var owner = new Object();
        service(owner, "Alpha").register(recipe(CLOCK, Material.CLOCK));
        server.addPlayer();
        server.savingFails = true;
        assertThatThrownBy(() -> plugins.recipeManager.releaseForSupersede(owner)).hasMessage("save failed");

        reloadData();
        assertThat(Platform.hasRecipe(CLOCK)).isTrue();
    }

    @Test
    void aRegistrationDuringAStopStoresThePlayersFirst() {
        var recipes = service(new Object(), "Alpha");
        server.addPlayer();
        server.stopping = true;
        assertThat(server.during(() -> recipes.register(recipe(CLOCK, Material.CLOCK)))).containsExactly("save", "add");
    }

    @Test
    @DisplayName("nothing is stored when no recipe changes, nobody is online, or the server has just stored the players")
    void nothingIsStoredWithoutNeed() {
        var manager = plugins.recipeManager;
        var owner = new Object();
        var recipes = service(owner, "Alpha");
        assertThat(server.during(() -> recipes.register(recipe(CLOCK, Material.CLOCK)))).containsExactly("add");
        assertThat(server.during(() -> recipes.unregister(CLOCK))).containsExactly("remove");

        server.addPlayer();
        assertThat(server.during(() -> {
            recipes.unregister(CLOCK);
            manager.releaseForSupersede(owner).run();
            manager.unload(owner);
        })).isEmpty();

        service(owner, "Alpha").register(recipe(CLOCK, Material.CLOCK));
        assertThat(server.during(this::reloadData)).doesNotContain("save").contains("add");
        assertThat(Platform.hasRecipe(CLOCK)).isTrue();
    }
}
