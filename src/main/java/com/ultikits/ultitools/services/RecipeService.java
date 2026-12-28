package com.ultikits.ultitools.services;

import org.bukkit.NamespacedKey;
import org.bukkit.inventory.Recipe;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;

/**
 * Registers server recipes that belong to one module or one external plugin connection.
 *
 * <p>Inject this service instead of calling {@code Bukkit.addRecipe}. UltiTools removes the owner's
 * recipes when the module is unloaded or replaced, or when the external plugin disconnects or is
 * disabled. It also puts them back after the server reloads its data, for example with
 * {@code /minecraft:reload}, which drops every recipe that was added at runtime.
 *
 * <p>As of 7.15.0, crafters recheck removed recipes against the current grid. If a crafter already
 * tried an input before its recipe was added, run {@code /minecraft:reload} to clear the cached miss.
 * If a cached match now maps to a special recipe without a fixed output, such as book copying,
 * crafting stops to protect the original items. Use the same reload command to refresh the cache.
 * Players with a crafting table open must rearrange the ingredients to refresh the result.
 *
 * <pre>{@code
 * @Service
 * public class Recipes {
 *     public Recipes(RecipeService recipes) {
 *         var key = new NamespacedKey("example", "cheap_compass");
 *         recipes.register(new ShapelessRecipe(key, ItemStack.of(Material.COMPASS))
 *                 .addIngredient(Material.IRON_INGOT)
 *                 .addIngredient(Material.REDSTONE));
 *     }
 * }
 * }</pre>
 *
 * <p>Each change makes the server resend its data to all online players. While players are online, UltiTools
 * also stores them before each change, because Paper 26.3 would otherwise discard advancements that were not
 * stored yet. Register recipes while the owner loads where possible. When the server stops with players
 * online, the recipes are not removed; they end with the process.
 *
 * <p>Every method must be called on the server thread. Recipes registered directly with Bukkit are
 * not tracked. A set of recipes that never changes can also ship as a data pack.
 *
 * @since 7.10.0
 */
@ApiStatus.NonExtendable
public interface RecipeService {
    /**
     * Adds a recipe to the server until it is unregistered or its owner is unloaded.
     *
     * <p>A recipe key can be used only once. To replace a recipe, {@linkplain #unregister unregister}
     * its key first. The recipe object is kept and used again after a data reload, so do not change
     * it after registering it.
     *
     * <p>If a data pack brings a recipe with the same key during a reload, the data pack's recipe
     * stays and a warning is logged. The registered recipe returns with the first reload that finds
     * its key free. During a server start the data pack comes first: this method then throws because
     * the key is in use, and an uncaught exception fails the module's loading or the external plugin's
     * connection. The same happens when a newer copy of the module loads. Catch the exception if the
     * owner can work without the recipe.
     *
     * @param recipe the recipe to add
     * @throws IllegalArgumentException if the recipe has no key or the server does not accept it
     * @throws IllegalStateException    if the key is already in use, the owner was unloaded, or the
     *                                  caller is not on the server thread
     */
    void register(@NotNull Recipe recipe);

    /**
     * Removes a recipe that this owner registered. Recipes of the server, of data packs and of other
     * owners are not removed, with one exception: if other code has removed this owner's recipe and
     * added its own under the same key, that recipe is removed here and when the owner is unloaded.
     *
     * @param key the key of the recipe
     * @return whether this owner had registered a recipe with that key
     * @throws IllegalStateException if the caller is not on the server thread
     */
    boolean unregister(@NotNull NamespacedKey key);
}
