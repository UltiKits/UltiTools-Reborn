package com.ultikits.testfixtures.recipes;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.services.GameMailService;
import com.ultikits.ultitools.annotations.PostConstruct;
import com.ultikits.ultitools.annotations.PreDestroy;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.services.RecipeService;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ShapelessRecipe;

/** Registers a recipe the way a module or external plugin author does, using only the public API. */
@Service
public class RecipeRegistrar {
    public static final NamespacedKey COMPASS = new NamespacedKey("recipefixture", "compass");
    public static RecipeService service;
    public static GameMailService mail;

    @Autowired(required = false)
    private GameMailService injectedMail;
    public static boolean presentAtDestroy;
    public static boolean failAfterRegistering;

    private final RecipeService recipes;

    public RecipeRegistrar(RecipeService recipes) {
        this.recipes = recipes;
    }

    private static void remember(RecipeService injected, GameMailService injectedMail) {
        service = injected;
        mail = injectedMail;
    }

    @PostConstruct
    public void register() {
        remember(recipes, injectedMail);
        recipes.register(recipe(COMPASS, Material.COMPASS));
        if (failAfterRegistering) {
            throw new IllegalStateException("recipe fixture failure");
        }
    }

    @PreDestroy
    public void destroy() {
        observe(Bukkit.getRecipe(COMPASS) != null);
    }

    private static void observe(boolean present) {
        presentAtDestroy = present;
    }

    public static ShapelessRecipe recipe(NamespacedKey key, Material result) {
        return new ShapelessRecipe(key, ItemStack.of(result)).addIngredient(Material.DIRT);
    }
}
