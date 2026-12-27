package com.ultikits.ultitools.text.internal;

import java.net.URI;
import java.util.Locale;
import java.util.Set;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.minimessage.Context;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.ArgumentQueue;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.minimessage.tag.standard.StandardTags;
import org.jetbrains.annotations.Nullable;

/**
 * The tags an operator can write in a {@link com.ultikits.ultitools.text.ConfigText}: those the server can always send.
 * Each is named here, so that a tag a later Adventure version adds is plain text until it is checked. A tag that is not
 * recognized, or has an argument that does not fit, is plain text as well, also inside the argument of another tag.
 */
final class ConfigTextTags implements TagResolver {
    static final TagResolver ALL = new ConfigTextTags(TagResolver.resolver(StandardTags.color(), StandardTags.decorations(),
            StandardTags.reset(), StandardTags.newline(), StandardTags.gradient(), StandardTags.rainbow(), StandardTags.transition(),
            StandardTags.pride(), StandardTags.shadowColor(), StandardTags.font(), StandardTags.insertion(), StandardTags.keybind(),
            StandardTags.translatable(), StandardTags.translatableFallback(), StandardTags.sprite(), StandardTags.sequentialHead(),
            StandardTags.hoverEvent(), StandardTags.clickEvent()));
    private static final Set<String> WEB = Set.of("http", "https");

    private final TagResolver tags;

    private ConfigTextTags(TagResolver tags) { this.tags = tags; }

    @Override public boolean has(String name) { return tags.has(name); }

    @Override
    @SuppressWarnings("PMD.AvoidCatchingGenericException") // Some tags refuse an argument with exceptions of their own.
    public @Nullable Tag resolve(String name, ArgumentQueue arguments, Context context) {
        try {
            if ("click".equals(name)) { return click(arguments, context); }
            if ("hover".equals(name) && HoverEvent.Action.NAMES.value(arguments.pop().value()) != HoverEvent.Action.SHOW_TEXT) { return null; }
            arguments.reset();
            return tags.resolve(name, arguments, context);
        } catch (RuntimeException unusable) {
            return null;
        }
    }

    private @Nullable Tag click(ArgumentQueue arguments, Context context) {
        while (arguments.hasNext()) {
            if (arguments.pop().value().chars().anyMatch(Character::isISOControl)) { return null; }
        }
        arguments.reset();
        String action = arguments.pop().lowerValue();
        String first = arguments.pop().value();
        // Data for a plugin is not checked before the server sends it, so only a custom event without data is taken.
        if ("open_file".equals(action) || "custom".equals(action) && arguments.hasNext()) { return null; }
        if ("open_url".equals(action)) {
            // The server completes and checks the address in the same way when it sends the text.
            URI address = URI.create(first.contains("://") ? first : "https://" + first);
            return WEB.contains(address.getScheme().toLowerCase(Locale.ROOT)) ? Tag.styling(ClickEvent.openUrl(address.toString())) : null;
        }
        arguments.reset();
        return tags.resolve("click", arguments, context);
    }
}
