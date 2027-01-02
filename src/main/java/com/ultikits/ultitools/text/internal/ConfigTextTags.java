package com.ultikits.ultitools.text.internal;

import com.ultikits.ultitools.compat.Platform;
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
 * Each is named here, so that a tag a later Adventure version adds is plain text until it is added. A tag that is not
 * recognized, or has an argument that does not fit, is plain text as well, also inside the argument of another tag.
 */
final class ConfigTextTags implements TagResolver {
    static final TagResolver ALL = new ConfigTextTags(TagResolver.resolver(StandardTags.color(), StandardTags.decorations(),
            StandardTags.reset(), StandardTags.newline(), StandardTags.gradient(), StandardTags.rainbow(), StandardTags.transition(),
            StandardTags.pride(), StandardTags.shadowColor(), StandardTags.font(), StandardTags.insertion(), StandardTags.keybind(),
            StandardTags.translatable(), StandardTags.translatableFallback(), Platform.tag("sprite"), Platform.tag("sequentialHead"),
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
        // A custom event is taken only without data.
        if ("open_file".equals(action) || "custom".equals(action) && arguments.hasNext()) { return null; }
        if ("open_url".equals(action)) {
            // Completed as the server does it.
            URI address = URI.create(first.contains("://") ? first : "https://" + first);
            return WEB.contains(address.getScheme().toLowerCase(Locale.ROOT)) ? Tag.styling(ClickEvent.openUrl(address.toString())) : null;
        }
        // The server cannot send a page below 1. Adventure refuses it from version 5.
        if ("change_page".equals(action) && Integer.parseInt(first) < 1) { return null; }
        arguments.reset();
        return tags.resolve("click", arguments, context);
    }
}
