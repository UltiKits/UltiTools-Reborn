package com.ultikits.ultitools.command.engine;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.ultikits.ultitools.abstracts.command.CommandKeys;
import com.ultikits.ultitools.abstracts.command.parser.TypeParseException;
import com.ultikits.ultitools.abstracts.command.parser.TypeParser;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Text;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.World;

/** Reads a loaded world by its name, ignoring case, or by its key. Never registered globally. */
final class WorldNameParser implements TypeParser<World> {
    @Override public Class<World> getPrimaryType() { return World.class; }
    @Override public List<Class<?>> getSupportedTypes() { return List.of(World.class); }

    @Override public World parse(String value) throws TypeParseException {
        for (World world : Bukkit.getWorlds()) {
            if (world.getName().equalsIgnoreCase(value)) return world;
        }
        String key = value.indexOf(':') < 0 ? NamespacedKey.MINECRAFT + ':' + value : value;
        for (World world : Bukkit.getWorlds()) {
            if (world.getKey().asString().equals(key)) return world;
        }
        throw new UnknownWorld(value);
    }

    /** Raw tokens cannot contain whitespace, so such a name is not offered for them. */
    static CompletableFuture<Suggestions> suggest(SuggestionsBuilder builder, boolean raw) {
        String prefix = builder.getRemainingLowerCase();
        for (World world : Bukkit.getWorlds()) {
            String name = world.getName();
            boolean quoted = name.startsWith("\"") || name.chars().anyMatch(Character::isWhitespace);
            if (quoted && raw) continue;
            String token = quoted ? StringArgumentType.escapeIfRequired(name) : name;
            if (token.toLowerCase(Locale.ROOT).startsWith(prefix) || name.toLowerCase(Locale.ROOT).startsWith(prefix)) {
                builder.suggest(token);
            }
        }
        return builder.buildFuture();
    }

    static final class UnknownWorld extends TypeParseException {
        private static final long serialVersionUID = 1L;

        UnknownWorld(String value) { super(value, World.class, "World not found: " + value); }

        TextMessage reply() {
            return new TextMessage(Text.of(CommandKeys.WORLD_NOT_FOUND, Arg.string("name", getInputValue())), getMessage());
        }
    }
}
