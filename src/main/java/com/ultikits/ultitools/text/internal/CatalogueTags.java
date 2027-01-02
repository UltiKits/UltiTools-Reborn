package com.ultikits.ultitools.text.internal;

import java.net.URI;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.event.HoverEvent.ShowItem;
import net.kyori.adventure.text.minimessage.Context;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.ArgumentQueue;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.Registry;
import org.jetbrains.annotations.Nullable;

/** Keep the standard catalogue vocabulary, including tags unavailable in configuration text. */
final class CatalogueTags implements TagResolver {
    private @Nullable RuntimeException failure;

    @Nullable RuntimeException failure() { return failure; }

    @Override public boolean has(String name) { return TagResolver.standard().has(name); }

    @Override
    @SuppressWarnings("PMD.AvoidCatchingGenericException") // MiniMessage otherwise silently treats parse failures as text.
    public @Nullable Tag resolve(String name, ArgumentQueue arguments, Context context) {
        // Closing tags are also resolved, with no arguments.
        if (!arguments.hasNext() || (!"hover".equals(name) && !"click".equals(name))) {
            return TagResolver.standard().resolve(name, arguments, context);
        }
        try {
            String action = arguments.pop().lowerValue();
            if ("click".equals(name)) {
                checkClick(action, arguments.pop().value());
            } else if (Bukkit.getServer() != null && ("show_item".equals(action) || "show_entity".equals(action))) {
                Key key = Key.key(arguments.pop().value());
                if (("show_item".equals(action) ? Registry.ITEM.get(key) : Registry.ENTITY_TYPE.get(key)) == null) {
                    throw new IllegalArgumentException("Unknown " + action + " key " + key);
                }
            }
            arguments.reset();
            Tag tag = TagResolver.standard().resolve(name, arguments, context);
            if ("show_item".equals(action) && tag instanceof net.kyori.adventure.text.minimessage.tag.Inserting inserting
                    && inserting.value().hoverEvent().value() instanceof ShowItem item) {
                checkItem(item);
            }
            return tag;
        } catch (RuntimeException invalid) {
            failure = invalid;
            return null;
        }
    }

    private static void checkItem(ShowItem item) {
        if (item.count() < 1 || item.count() > 99 || item.item().equals(Key.key("minecraft:air"))
                || (Bukkit.getServer() != null && item.dataComponents().keySet().stream()
                        .anyMatch(key -> Registry.DATA_COMPONENT_TYPE.get(key) == null))) {
            throw new IllegalArgumentException("Invalid hover item");
        }
    }

    private static void checkClick(String action, String value) {
        if ("open_url".equals(action)) {
            URI uri = URI.create(value.contains("://") ? value : "https://" + value);
            if (!"http".equalsIgnoreCase(uri.getScheme()) && !"https".equalsIgnoreCase(uri.getScheme())) {
                throw new IllegalArgumentException("Expected a web URL");
            }
        }
        // Adventure refuses these from version 5. The server cannot send them in any version.
        if ("change_page".equals(action) && Integer.parseInt(value) < 1) {
            throw new IllegalArgumentException("Pages start at 1");
        }
        if ("open_file".equals(action) || (("run_command".equals(action) || "suggest_command".equals(action))
                && value.chars().anyMatch(Character::isISOControl))) {
            throw new IllegalArgumentException("Unsupported click value");
        }
    }
}
