package com.ultikits.ultitools.text;

import com.ultikits.ultitools.text.internal.ConfigTextMarkup;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;

/**
 * A text that the operator writes in a configuration file, with colors and with placeholders such as {@code {player}}.
 * Declare a {@code @ConfigEntry} setting, a list element, a map value or a record component as {@code ConfigText}; the file
 * holds ordinary text, so a {@code String} setting can become one without a change to existing files.
 * <pre>{@code
 * @ConfigEntry(path = "join-message", comment = "You can use {player} and {days}")
 * private ConfigText joinMessage = ConfigText.of("&aWelcome {player}!");
 *
 * messages.send(player, config.getJoinMessage().with(Arg.string("player", player.getName()), Arg.number("days", days)));
 * }</pre>
 * It is a {@link Text}, so everything that takes a {@code Text} takes it, and numbers, dates and lengths of time in it follow
 * the viewer's language. The text itself is the same for everyone.
 *
 * <h2>What the operator can write</h2>
 * <ol>
 *   <li>Tags in angle brackets, as in MiniMessage. Inside a tag, {@code &} and {@code {name}} are plain characters: use tags
 *       and {@code <name>} in the text of a hover event. A section sign in a tag is dropped with the color letter after it.</li>
 *   <li>A {@code <} that does not begin a known tag is a plain character, as in {@code <{player}> {text}}.</li>
 *   <li>Outside tags, {@code &} or a section sign with {@code 0-9}, {@code a-f}, {@code k-o} or {@code r}, in either case,
 *       and {@code &#rrggbb} and {@code &x&r&r&g&g&b&b}. Any other {@code &} is a plain character, any other section sign is
 *       dropped.</li>
 *   <li>A color code ends the formats that codes before it began, but not those that tags began. Of the tags for one format,
 *       such as {@code <b>} and {@code <!b>}, the nearest one counts.</li>
 *   <li>A code inside a pair of tags ends with that pair. {@code &r} is the same as {@code <reset>}: it ends every open tag,
 *       and an end tag written later for one of them is not shown. An end tag for a tag that was never begun is shown as
 *       written.</li>
 *   <li>{@code {name}}, in any case, is replaced by the value the author gave for that name, and shown as written when there
 *       is none. {@code <name>} works too, also with a number format as in {@code <price:'#,##0'>}, unless a built-in tag has
 *       that name.</li>
 *   <li>{@code \<} is a plain {@code <} and {@code \\} is a backslash; any other backslash is a plain character. There is no
 *       escape for {@code &}: write {@code R&<i></i>D} for {@code R&D}.</li>
 *   <li>Only tags that can always be sent to a player are known. {@code <selector>}, {@code <nbt>} and {@code <score>} are
 *       not; a hover event can only show text; a click event cannot open a file, and an address must be {@code http} or
 *       {@code https}, which is added when it is missing. Anything else is shown as written.</li>
 *   <li>One line break at the very end is dropped, because a YAML block ({@code |}) always adds one.</li>
 * </ol>
 * A text that cannot be shown this way is shown as written, with one warning in the server log.
 *
 * <h2>Text from players</h2>
 * Pass everything that a player can control through {@link Arg#string(String, String)}: it is shown exactly as it is, without
 * colors, tags or placeholders, and without section signs and the color letters after them. Line breaks stay.
 * {@link Arg#component(String, net.kyori.adventure.text.ComponentLike) Arg.component} and {@link Arg#text(String, Text)
 * Arg.text} keep the colors and the events of what you pass. Never put such text into the template:
 * <pre>{@code
 * ConfigText.of(config.getChat().raw().replace("{text}", typed)); // WRONG: what the player typed becomes formatting
 * config.getChat().with(Arg.string("text", typed));               // right
 * }</pre>
 * The same holds for the result of {@link PlaceholderApiText}, which can contain a player's own text. Placeholders of
 * PlaceholderAPI in the file, such as {@code %player_name%}, are not replaced.
 *
 * <h2>A text left empty</h2>
 * A key without a value ({@code join-message:}) is an empty text, never {@code null}. It is sent as an empty message; to send
 * nothing, check {@code raw().isBlank()} first, or give another text with {@link #orMessage(MessageKey, Arg...)}.
 * <p>
 * {@code @Size}, {@code @Pattern} and {@code @NotEmpty} cannot be declared on a single {@code ConfigText}. On a list of them,
 * {@code @Size} and {@code @NotEmpty} count the items.
 *
 * @since 7.13.0
 */
public final class ConfigText implements Text {
    private final String raw;
    private final List<Arg> args;

    private ConfigText(String raw, List<Arg> args) {
        this.raw = Objects.requireNonNull(raw, "raw");
        this.args = Text.Translated.uniquelyNamed(args);
    }

    /**
     * Returns a text written by the rules above, for the declared default of a setting.
     * @param raw the text; never one that contains a player's own text
     * @return the text, without values for its placeholders
     */
    public static ConfigText of(String raw) { return new ConfigText(raw, List.of()); }

    /** Returns the text as the operator wrote it, also after {@link #with(Arg...)}. */
    public String raw() { return raw; }

    /** Returns the values given so far, for the renderer. */
    @ApiStatus.Internal
    public List<Arg> args() { return args; }

    /**
     * Gives values for the placeholders. Values given before are kept; a value whose name the text does not use is ignored.
     * @param values the values, named as in {@code {name}}
     * @return this text with the values
     * @throws IllegalArgumentException if two values have the same name
     */
    public Text with(Arg... values) { return filled(values); }

    /**
     * Gives values for the placeholders, or uses a message of the language files when the operator left the text blank. The
     * message follows the viewer's language and gets the same values, which look the same in it.
     * <p>
     * An external plugin without a {@code messages/<locale>.yml} of its own has no such message: {@code messages.key("join")}
     * then names a message of the framework, and the viewer reads the key, {@code ultitools:join}. Such a plugin writes the
     * real text as the declared default and uses {@link #with(Arg...)} only.
     * @param whenBlank the message for a blank text
     * @param values    the values, named as in {@code {name}}
     * @return this text with the values, or the message
     * @throws IllegalArgumentException if two values have the same name
     */
    public Text orMessage(MessageKey whenBlank, Arg... values) {
        Objects.requireNonNull(whenBlank, "whenBlank");
        ConfigText filled = filled(values);
        return raw.isBlank() ? Text.of(whenBlank, filled.args) : filled;
    }

    private ConfigText filled(Arg... values) {
        List<Arg> all = new ArrayList<>(args);
        for (Arg value : values) {
            all.add(value instanceof Arg.Unparsed plain
                    ? Arg.string(plain.name(), ConfigTextMarkup.withoutSectionCodes(plain.value())) : value);
        }
        return new ConfigText(raw, all);
    }

    /** Whether the other object is the same text with the same values. */
    @Override
    public boolean equals(Object other) {
        return other instanceof ConfigText that && raw.equals(that.raw) && args.equals(that.args);
    }

    @Override
    public int hashCode() { return Objects.hash(raw, args); }

    /** Returns the text as the operator wrote it, without the values. */
    @Override
    public String toString() { return raw; }
}
