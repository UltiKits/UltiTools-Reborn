package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.services.RecipeService;
import io.papermc.paper.event.server.ServerResourcesReloadedEvent;
import java.util.ArrayList;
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
        hosts.values().forEach(HostRecipes::onTableReplaced);
    }

    private static final class HostRecipes implements RecipeService {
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
            if (recipes.containsKey(key) || Bukkit.hasRecipe(key)) {
                throw new IllegalStateException("Cannot register recipe " + key + " of '" + owner
                        + "': the key is already in use. Unregister the earlier recipe first or choose another key.");
            }
            if (!Bukkit.addRecipe(recipe)) {
                throw new IllegalArgumentException("The server did not accept recipe " + key + " of '" + owner + "'.");
            }
            recipes.put(key, recipe);
            live.add(key);
        }

        @Override
        public boolean unregister(NamespacedKey key) {
            requireServerThread();
            if (recipes.remove(Objects.requireNonNull(key, "key")) == null) {
                return false;
            }
            if (live.remove(key)) {
                Bukkit.removeRecipe(key);
            }
            return true;
        }

        void retire() {
            retired = true;
            recipes.clear();
            removeLive();
        }

        void release() {
            released = true;
            removeLive();
        }

        void reclaim() {
            released = false;
            restore();
        }

        void onTableReplaced() {
            live.clear();
            if (!released) {
                restore();
            }
        }

        private void removeLive() {
            if (!live.isEmpty()) {
                Bukkit.removeRecipes(live);
                live.clear();
            }
        }

        private void restore() {
            List<Recipe> missing = new ArrayList<>();
            recipes.forEach((key, recipe) -> {
                if (!Bukkit.hasRecipe(key)) {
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
                Bukkit.addRecipes(missing);
                missing.forEach(recipe -> live.add(((Keyed) recipe).getKey()));
            } catch (RuntimeException batchFailure) {
                missing.forEach(this::restoreAlone);
            }
        }

        /** The failed batch may have added some of its recipes without publishing them. */
        private void restoreAlone(Recipe recipe) {
            NamespacedKey key = ((Keyed) recipe).getKey();
            try {
                Bukkit.removeRecipe(key);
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
