package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.compat.Platform;
import com.ultikits.ultitools.services.RecipeService;
import io.papermc.paper.event.server.ServerResourcesReloadedEvent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.Keyed;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Crafter;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.inventory.Recipe;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** Owns the recipes of every host. All methods must be called on the server thread. */
@ApiStatus.Internal
final class RecipeManager implements Listener {
    private final Map<Object, HostRecipes> hosts = new IdentityHashMap<>();

    // A crafter can reuse a cached match even after the server forgets the recipe.
    private final Set<NamespacedKey> removed = new HashSet<>();

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCrafterCraft(CrafterCraftEvent event) {
        if (!removed.contains(event.getRecipe().getKey())) {
            return;
        }
        var block = event.getBlock();
        if (!(block.getState() instanceof Crafter crafter)) {
            event.setCancelled(true);
            return;
        }
        var contents = crafter.getInventory().getContents();
        Recipe current = Bukkit.getCraftingRecipe(contents, block.getWorld());
        // Paper still returns leftovers from the cached recipe. Special recipes such as book
        // copying can require different leftovers, so wait for the cache to refresh.
        if (current == null || current.getResult().isEmpty()) {
            event.setCancelled(true);
            return;
        }
        // The recipe template lacks components inherited from ingredients, such as box contents.
        var assembled = Bukkit.craftItemResult(contents, block.getWorld()).getResult();
        if (assembled.isEmpty()) {
            event.setCancelled(true);
        } else if (!assembled.equals(event.getResult())) {
            event.setResult(assembled);
        }
    }

    /** Issues one service per host instance; names do not identify a module copy. */
    RecipeService serviceFor(Object ownerToken, String name) {
        return hosts.computeIfAbsent(ownerToken, owner -> new HostRecipes(name));
    }

    void unload(Object ownerToken) {
        HostRecipes host = hosts.remove(ownerToken);
        if (host != null) {
            host.retire();
        }
    }

    /** Frees the keys of a copy that is being replaced and returns the action that takes them back. */
    Runnable releaseForSupersede(Object ownerToken) {
        HostRecipes host = hosts.get(ownerToken);
        if (host == null) {
            return () -> { /* The copy never received the service. */ };
        }
        host.release();
        return host::reclaim;
    }

    /** The reload replaced the server's recipe table. Runs first so that other listeners see the recipes. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onResourcesReloaded(ServerResourcesReloadedEvent event) {
        // No storePlayers() here: the server stored the advancements itself just before it replaced the table.
        removed.clear();
        hosts.values().forEach(HostRecipes::onTableReplaced);
    }

    /**
     * Must precede every recipe change. Paper 26.3 rereads the advancements of all online players from disk after
     * each change without storing them first, which discards recent progress (PaperMC/Paper#13688, fixed in 26.4).
     */
    private static void storePlayers() {
        if (playersCanLoseProgress()) {
            Bukkit.savePlayers();
        }
    }

    /** Storing the players can fail, so update the bookkeeping only after this returns. */
    private void removeFromServer(Collection<NamespacedKey> keys) {
        // Recipes end with the process. During a stop the server stores the players only after disabling the plugins.
        if (keys.isEmpty() || playersCanLoseProgress() && Bukkit.isStopping()) {
            return;
        }
        storePlayers();
        Platform.removeRecipes(keys);
        removed.addAll(keys);
    }

    /** In-process tests keep no player files, and MockBukkit implements neither savePlayers nor isStopping. */
    private static boolean playersCanLoseProgress() {
        return !Bukkit.getOnlinePlayers().isEmpty() && !UltiTools.getInstance().isTestBoot();
    }

    private final class HostRecipes implements RecipeService {
        private final String owner;
        private final Map<NamespacedKey, Recipe> recipes = new LinkedHashMap<>();
        /** The keys that currently hold this host's recipe; the others belong to somebody else. */
        private final Set<NamespacedKey> live = new HashSet<>();
        private boolean released;
        private boolean retired;

        HostRecipes(String owner) {
            this.owner = owner;
        }

        @Override
        public void register(Recipe recipe) {
            requireServerThread();
            if (retired) {
                throw new IllegalStateException("Cannot register a recipe: '" + owner + "' was unloaded.");
            }
            if (!(recipe instanceof Keyed keyed)) {
                throw new IllegalArgumentException("Cannot register a recipe without a key: " + recipe);
            }
            NamespacedKey key = keyed.getKey();
            if (recipes.containsKey(key) || Platform.hasRecipe(key)) {
                throw new IllegalStateException("Cannot register recipe " + key + " of '" + owner
                        + "': the key is already in use. Unregister the earlier recipe first or choose another key.");
            }
            storePlayers();
            if (!Bukkit.addRecipe(recipe)) {
                throw new IllegalArgumentException("The server did not accept recipe " + key + " of '" + owner + "'.");
            }
            recipes.put(key, recipe);
            live.add(key);
        }

        @Override
        public boolean unregister(NamespacedKey key) {
            requireServerThread();
            if (!recipes.containsKey(Objects.requireNonNull(key, "key"))) {
                return false;
            }
            if (live.contains(key)) {
                removeFromServer(List.of(key));
                live.remove(key);
            }
            recipes.remove(key);
            return true;
        }

        void retire() {
            retired = true;
            removeLive();
            recipes.clear();
        }

        void release() {
            removeLive();
            released = true;
        }

        void reclaim() {
            released = false;
            if (!recipes.isEmpty()) {
                storePlayers();
            }
            restore();
        }

        void onTableReplaced() {
            live.clear();
            if (!released) {
                restore();
            }
        }

        private void removeLive() {
            removeFromServer(live);
            live.clear();
        }

        private void restore() {
            List<Recipe> missing = new ArrayList<>();
            recipes.forEach((key, recipe) -> {
                if (!Platform.hasRecipe(key)) {
                    missing.add(recipe);
                } else if (!live.contains(key)) {
                    warnNotRestored(key, "another recipe now uses this key", null);
                }
            });
            if (missing.isEmpty()) {
                return;
            }
            try {
                // One batch: the server resends its data to every player after each separate addition.
                Platform.addRecipes(missing);
                missing.forEach(recipe -> live.add(((Keyed) recipe).getKey()));
            } catch (RuntimeException batchFailure) {
                missing.forEach(this::restoreAlone);
            }
        }

        /** The failed batch may have added some of its recipes without publishing them. */
        private void restoreAlone(Recipe recipe) {
            NamespacedKey key = ((Keyed) recipe).getKey();
            try {
                if (Bukkit.removeRecipe(key)) {
                    removed.add(key);
                }
                Bukkit.addRecipe(recipe);
                live.add(key);
            } catch (RuntimeException failure) {
                warnNotRestored(key, "the server refused it", failure);
            }
        }

        private void warnNotRestored(NamespacedKey key, String reason, @Nullable RuntimeException failure) {
            Bukkit.getLogger().log(Level.WARNING, "[UltiTools-API] Recipe " + key + " of '" + owner
                    + "' was not restored: " + reason + ".", failure);
        }

        private void requireServerThread() {
            if (!Bukkit.isPrimaryThread()) {
                throw new IllegalStateException("Recipes of '" + owner + "' can only be changed on the server thread.");
            }
        }
    }
}
