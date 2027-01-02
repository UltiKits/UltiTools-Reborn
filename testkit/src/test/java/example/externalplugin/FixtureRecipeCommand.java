package example.externalplugin;

import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdSender;
import com.ultikits.ultitools.services.RecipeService;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.CommandSender;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ShapelessRecipe;

/** Registers one recipe with the framework and one directly with Bukkit, and reports which ones the server has. */
@CmdExecutor(alias = "testkitexternalrecipes")
public class FixtureRecipeCommand extends BaseCommandExecutor {
    private static final NamespacedKey OWNED = new NamespacedKey("testkitexternalfixture", "owned");
    private static final NamespacedKey DIRECT = new NamespacedKey("testkitexternalfixture", "direct");
    private final RecipeService recipes;

    public FixtureRecipeCommand(RecipeService recipes) {
        this.recipes = recipes;
    }

    @CmdMapping(format = "register")
    public void register(@CmdSender CommandSender sender) {
        recipes.register(recipe(OWNED));
        Bukkit.addRecipe(recipe(DIRECT));
        list(sender);
    }

    @CmdMapping(format = "register-owned")
    public void registerOwned(@CmdSender CommandSender sender) {
        recipes.register(recipe(OWNED));
        list(sender);
    }

    @CmdMapping(format = "unregister")
    public void unregister(@CmdSender CommandSender sender) {
        recipes.unregister(OWNED);
        list(sender);
    }

    @CmdMapping(format = "list")
    public void list(@CmdSender CommandSender sender) {
        sender.sendMessage("owned=" + present(OWNED) + " direct=" + present(DIRECT));
    }

    /** Paper 1.21.8 has no {@code Bukkit.hasRecipe}. */
    private static boolean present(NamespacedKey key) {
        return Bukkit.getRecipe(key) != null;
    }

    @Override
    protected void handleHelp(CommandSender sender) {
        sender.sendMessage("Usage: /testkitexternalrecipes register|register-owned|unregister|list");
    }

    private static ShapelessRecipe recipe(NamespacedKey key) {
        return new ShapelessRecipe(key, ItemStack.of(Material.COMPASS)).addIngredient(Material.DIRT);
    }
}
