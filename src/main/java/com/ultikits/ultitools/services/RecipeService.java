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
     * its key free.
     *
     * @param recipe the recipe to add
     * @throws IllegalArgumentException if the recipe has no key or the server does not accept it
     * @throws IllegalStateException    if the key is already in use, the owner was unloaded, or the
     *                                  caller is not on the server thread
     */
    void register(@NotNull Recipe recipe);

    /**
     * Removes a recipe that this owner registered. Recipes of the server, of data packs and of other
     * owners are never removed.
     *
     * @param key the key of the recipe
     * @return whether this owner had registered a recipe with that key
     * @throws IllegalStateException if the caller is not on the server thread
     */
    boolean unregister(@NotNull NamespacedKey key);
}
