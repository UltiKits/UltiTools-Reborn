package com.ultikits.ultitools.command.engine;

import java.util.List;
import com.ultikits.ultitools.abstracts.command.CommandKeys;
import com.ultikits.ultitools.abstracts.command.parser.TypeParseException;
import com.ultikits.ultitools.abstracts.command.parser.TypeParser;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Text;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.CommandSender;

/** Reads a loaded world by its name, ignoring case, or by its key. Never registered globally. */
final class WorldNameParser implements TypeParser<World> {
    private final boolean raw;

    WorldNameParser(boolean raw) { this.raw = raw; }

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
    @Override public List<String> suggestions(CommandSender sender) {
        return Bukkit.getWorlds().stream().map(World::getName)
                .filter(name -> !raw || name.chars().noneMatch(Character::isWhitespace)).toList();
    }

    static final class UnknownWorld extends TypeParseException {
        private static final long serialVersionUID = 1L;

        UnknownWorld(String value) { super(value, World.class, "World not found: " + value); }

        TextMessage reply() {
            return new TextMessage(Text.of(CommandKeys.WORLD_NOT_FOUND, Arg.string("name", getInputValue())), getMessage());
        }
    }
}
