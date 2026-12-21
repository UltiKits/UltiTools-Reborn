package com.ultikits.ultitools.command.engine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.bukkit.Material;
import net.kyori.adventure.key.Key;
import com.mojang.brigadier.LiteralMessage;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import io.papermc.paper.command.brigadier.argument.ArgumentTypes;
import io.papermc.paper.command.brigadier.argument.CustomArgumentType;

/** Material keys use Paper's resource-key syntax rather than enum spelling. */
final class MaterialArgumentType implements CustomArgumentType<Material, Key> {
    @Override public Material parse(StringReader reader) throws CommandSyntaxException {
        Key key = getNativeType().parse(reader);
        Material material = Material.matchMaterial(key.asString());
        if (material == null) throw new SimpleCommandExceptionType(new LiteralMessage("Unknown material: " + key.asString())).createWithContext(reader);
        return material;
    }
    @Override public ArgumentType<Key> getNativeType() { return ArgumentTypes.key(); }
    @Override public <S> CompletableFuture<Suggestions> listSuggestions(CommandContext<S> context, SuggestionsBuilder builder) {
        String prefix = builder.getRemainingLowerCase();
        suggest(Keys.FULL, prefix, builder);
        if (!prefix.isEmpty()) suggest(Keys.SHORT, prefix, builder);
        return builder.buildFuture();
    }

    private record KeyName(String search, String full) {}

    // Only server enum strings are retained. Neither index references a module or sender.
    private static final class Keys {
        static final Comparator<KeyName> ORDER = Comparator.comparing(KeyName::search);
        static final List<KeyName> FULL;
        static final List<KeyName> SHORT;
        static {
            List<KeyName> full = new ArrayList<>();
            List<KeyName> paths = new ArrayList<>();
            for (Material material : Material.values()) {
                if (material.isLegacy()) continue;
                var key = material.getKey();
                full.add(new KeyName(key.asString(), key.asString()));
                paths.add(new KeyName(key.getKey(), key.asString()));
            }
            full.sort(ORDER);
            paths.sort(ORDER);
            FULL = List.copyOf(full);
            SHORT = List.copyOf(paths);
        }

        private Keys() { /* Lazy initialization on first completion. */ }
    }

    private static void suggest(List<KeyName> keys, String prefix, SuggestionsBuilder builder) {
        int start = Collections.binarySearch(keys, new KeyName(prefix, ""), Keys.ORDER);
        if (start < 0) start = -start - 1;
        for (int i = start; i < keys.size(); i++) {
            KeyName key = keys.get(i);
            if (!key.search().startsWith(prefix)) break;
            if (key.search().equals(key.full()) || !key.full().startsWith(prefix)) builder.suggest(key.full());
        }
    }
}
