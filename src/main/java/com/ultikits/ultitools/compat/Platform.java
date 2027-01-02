package com.ultikits.ultitools.compat;

import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.Collection;
import java.util.function.Predicate;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.minimessage.tag.standard.StandardTags;
import org.bukkit.Bukkit;
import org.bukkit.GameRule;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.event.command.UnknownCommandEvent;
import org.bukkit.inventory.Recipe;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** Paper API that a supported server may not have, each with what older servers offer instead. */
@ApiStatus.Internal
public final class Platform {

    private static final MethodHandle LEVEL_DIRECTORY = find(Server.class, "getLevelDirectory");
    private static final MethodHandle HAS_RECIPE = find(Server.class, "hasRecipe", NamespacedKey.class);
    private static final MethodHandle ADD_RECIPES = find(Server.class, "addRecipes", Iterable.class);
    private static final MethodHandle REMOVE_RECIPES = find(Server.class, "removeRecipes", Iterable.class);
    private static final MethodHandle UNRESTRICTED = find(Commands.class, "unrestricted", Predicate.class);
    private static final MethodHandle COMMAND_SOURCE = find(UnknownCommandEvent.class, "getCommandSource");
    private static final MethodHandle RULE_KEY = find(GameRule.class, "getKey");
    private static final MethodHandle WORLD_CLOCK = find(World.class, "getDefaultClock");

    private Platform() { }

    static @Nullable MethodHandle find(Class<?> owner, String name, Class<?>... types) {
        try {
            return MethodHandles.publicLookup().unreflect(owner.getMethod(name, types));
        } catch (ReflectiveOperationException absent) {
            return null;
        }
    }

    /** Calls a method of the server; what it throws unchecked reaches the caller as it is. */
    static Object call(MethodHandle method, Object... arguments) {
        try {
            return method.invokeWithArguments(arguments);
        } catch (RuntimeException | Error failure) {
            throw failure;
        } catch (Throwable failure) {
            throw new IllegalStateException(failure);
        }
    }

    /** The folder with {@code level.dat}. Before 26.1 that is the folder of the main world. */
    public static Path levelDirectory() {
        return LEVEL_DIRECTORY == null ? Bukkit.getWorlds().getFirst().getWorldFolder().toPath()
                : (Path) call(LEVEL_DIRECTORY, Bukkit.getServer());
    }

    public static boolean hasRecipe(NamespacedKey key) {
        return HAS_RECIPE == null ? Bukkit.getRecipe(key) != null : (boolean) call(HAS_RECIPE, Bukkit.getServer(), key);
    }

    /** Adds all with one update of the players. */
    public static void addRecipes(Collection<Recipe> recipes) {
        if (ADD_RECIPES == null) {
            recipes.forEach(recipe -> Bukkit.addRecipe(recipe, false));
            Bukkit.updateRecipes();
        } else {
            call(ADD_RECIPES, Bukkit.getServer(), recipes);
        }
    }

    /** Removes all with one update of the players. */
    public static void removeRecipes(Collection<NamespacedKey> keys) {
        if (REMOVE_RECIPES == null) {
            keys.forEach(key -> Bukkit.removeRecipe(key, false));
            Bukkit.updateRecipes();
        } else {
            call(REMOVE_RECIPES, Bukkit.getServer(), keys);
        }
    }

    /** Marks a command the client runs without asking the player. Clients that never ask need no mark. */
    @SuppressWarnings("unchecked")
    public static Predicate<CommandSourceStack> unrestricted(Predicate<CommandSourceStack> requirement) {
        return UNRESTRICTED == null ? requirement
                : (Predicate<CommandSourceStack>) call(UNRESTRICTED, requirement);
    }

    /** Who typed the unknown command, and where. Older servers tell only who. */
    public static CommandSourceStack source(UnknownCommandEvent event) {
        return COMMAND_SOURCE == null ? source(event.getSender()) : (CommandSourceStack) call(COMMAND_SOURCE, event);
    }

    static CommandSourceStack source(CommandSender sender) {
        Entity executor = sender instanceof Entity entity ? entity : null;
        Class<?> type = CommandSourceStack.class;
        return (CommandSourceStack) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
                (proxy, method, arguments) -> switch (method.getName()) {
                    case "getSender" -> sender;
                    case "getExecutor" -> executor;
                    case "getLocation" -> executor == null ? Bukkit.getWorlds().getFirst().getSpawnLocation()
                            : executor.getLocation();
                    case "equals" -> proxy == arguments[0]; // NOPMD - each one is its own
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "toString" -> "source of " + sender.getName();
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    /** The id {@code /gamerule} takes: {@code minecraft:keep_inventory}, or {@code keepInventory} before 1.21.11. */
    @SuppressWarnings("removal") // The name is the id where a rule has no key.
    public static String ruleId(GameRule<?> rule) {
        return RULE_KEY == null ? rule.getName() : call(RULE_KEY, rule).toString();
    }

    /** Whether the time of this world can be set. */
    public static boolean hasTimeOfDay(World world) {
        return WORLD_CLOCK == null ? !world.isFixedTime() : call(WORLD_CLOCK, world) != null;
    }

    /** A MiniMessage tag by the name of its method in {@link StandardTags}; no tag where Adventure lacks it. */
    public static TagResolver tag(String name) {
        MethodHandle tag = find(StandardTags.class, name);
        return tag == null ? TagResolver.empty() : (TagResolver) call(tag);
    }
}
