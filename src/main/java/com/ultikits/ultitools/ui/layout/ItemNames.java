package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.text.internal.ModuleMessages;
import com.ultikits.ultitools.text.internal.VanillaNames;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * Item names in the viewer's language, as fixed text that a component page can measure. Modules and plugins
 * connected with {@code UltiToolsAPI.connect(this)} use it the same way. {@code Action} is the page's action type:
 * <pre>{@code
 * Node.<Action>text(ItemNames.of(item, scope)).overflow(Node.Overflow.ELLIPSIS)
 * }</pre>
 * An item without a name of its own gets Minecraft's name in the page's language, without a rarity color. A name given
 * by a player or a plugin keeps its text, colors and bold. Its italics, other decorations, font and events
 * are dropped, because a component page cannot draw them. Its text is never replaced: a given name with characters the page
 * fonts cannot draw, such as Arabic or a joined emoji, still turns the whole page into a plain dialog: the player sees
 * Minecraft's own dialog and buttons, and only the title keeps its decoration.
 * <p>
 * The names are Minecraft's: every enchanted book is "Enchanted Book", and music discs, goat horns, banner patterns
 * and smithing templates do not say which one they are either. A client resource pack that renames items has no effect.
 * <p>
 * The server downloads a language from Mojang the first time it is needed. Neither method waits for it or throws when it
 * fails: the name is English until the language is loaded, when {@code item-names.enabled} is off in UltiTools'
 * {@code config.yml}, and for one of Minecraft's names or a language that the page fonts cannot draw, such as Arabic or Thai. A page that is
 * already open keeps the names it was built with. Both methods can be called on any thread that may read the item.
 *
 * @since 7.17.0
 */
@ApiStatus.Experimental
public final class ItemNames {
    private static final int MAX_DEPTH = 32;

    private ItemNames() {}

    /** Names an item in the language of the page being built.
     * @since 7.17.0 */
    @ApiStatus.Experimental
    public static Text of(ItemStack item, BuildScope scope) {
        return Text.literal(name(item, scope.locale()));
    }

    /** Names an item for a player: in the server's language if the operator fixed one, otherwise in the client's.
     * @since 7.17.0 */
    @ApiStatus.Experimental
    public static Component of(ItemStack item, Player viewer) {
        return name(item, locale(viewer));
    }

    private static Locale locale(Player viewer) {
        try {
            if (CommandRuntime.messages() instanceof ModuleMessages messages) {
                return messages.resolvedLocale(viewer);
            }
        } catch (IllegalStateException unavailable) {
            // Before start-up finishes there is no configured language.
        }
        return viewer.locale();
    }

    private static Component name(ItemStack item, Locale locale) {
        var names = VanillaNames.in(locale);
        Component given = given(item);
        return given == null ? Component.text(plain(item.effectiveName(), names)) : clean(given, names, 0);
    }

    private static @Nullable Component given(ItemStack item) {
        if (!item.hasItemMeta()) {
            return null;
        }
        var meta = item.getItemMeta();
        if (meta.hasCustomName()) {
            return meta.customName();
        }
        return meta.hasItemName() ? meta.itemName() : null;
    }

    private static String plain(Component component, Map<String, String> names) {
        String translated = VanillaNames.translate(component, names);
        // Paper's serializer writes English for a translatable part.
        return translated == null ? PlainTextComponentSerializer.plainText().serialize(component) : translated;
    }

    private static Component clean(Component component, Map<String, String> names, int depth) {
        if (depth > MAX_DEPTH) {
            return Component.empty();
        }
        String own = component instanceof TextComponent text ? text.content()
                : plain(component.children(List.of()), names);
        var style = Style.style().color(component.color())
                .decoration(TextDecoration.BOLD, component.decoration(TextDecoration.BOLD)).build();
        var result = Component.text().content(own).style(style);
        for (var child : component.children()) {
            result.append(clean(child, names, depth + 1));
        }
        return result.build();
    }
}
