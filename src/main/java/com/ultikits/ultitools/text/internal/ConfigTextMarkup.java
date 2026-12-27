package com.ultikits.ultitools.text.internal;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TranslatableComponent;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.Context;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.Inserting;
import net.kyori.adventure.text.minimessage.tag.ParserDirective;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.ArgumentQueue;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.legacy.LegacyFormat;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * Renders what an operator wrote in a {@link com.ultikits.ultitools.text.ConfigText}: one pass turns it into MiniMessage,
 * which is parsed once. The rules are in the Javadoc of that class.
 * <p>
 * The formatting that {@code &} codes give inside one pair of tags is written as a single tag, {@code <?:0>}, and
 * {@code {name}} as {@code <?name>}. These names begin with a mark that the operator's text has nowhere after a {@code <}:
 * a question mark, with underscores after it if needed. {@link com.ultikits.ultitools.text.Arg} names cannot hold one.
 */
@ApiStatus.Internal
public final class ConfigTextMarkup {
    /** The most levels of tags in one text. */
    private static final int MAX_DEPTH = 200;
    private static final Pattern CODE =
            Pattern.compile("[&\u00A7](?:#([0-9a-f]{6})|x((?:[&\u00A7][0-9a-f]){6})|([0-9a-fk-or]))", Pattern.CASE_INSENSITIVE);
    private static final Pattern SECTION_CODE = Pattern.compile("\u00A7[0-9a-fk-orx]?", Pattern.CASE_INSENSITIVE);

    private final String raw;
    private final Set<String> names;
    private final int longestName;
    private final TagResolver tags;
    private final String mark;
    private final Matcher code;
    private final MiniMessage tagReader;
    private @Nullable Tag readTag;
    private final StringBuilder out = new StringBuilder();
    private final Deque<Scope> scopes = new ArrayDeque<>(List.of(new Scope("")));
    /** Tags that a reset ended before the operator did, by name. */
    private final Map<String, List<String>> endedTags = new HashMap<>();
    private final List<Style> styles = new ArrayList<>();

    /** What the codes between one tag and its end add up to; the outermost scope has no tag. */
    private static final class Scope {
        private final String tag;
        private final Map<TextDecoration, TextDecoration.State> tagFormats = new EnumMap<>(TextDecoration.class);
        private final Set<TextDecoration> formats = EnumSet.noneOf(TextDecoration.class);
        private @Nullable TextColor color;
        private boolean changed;
        private boolean written;

        private Scope(String tag) { this.tag = tag; }
    }

    private ConfigTextMarkup(String raw, Set<String> names, TagResolver tags) {
        this.raw = raw;
        this.names = names;
        this.longestName = names.stream().mapToInt(String::length).max().orElse(0);
        this.tags = tags;
        String unmarked = withoutSectionCodes(raw);
        StringBuilder unused = new StringBuilder("?");
        while (unmarked.contains("<" + unused)) { unused.append('_'); }
        this.mark = unused.toString();
        this.code = CODE.matcher(raw);
        this.tagReader = MiniMessage.builder().tags(new TagResolver() {
            @Override public boolean has(String name) { return tags.has(name); }

            @Override public @Nullable Tag resolve(String name, ArgumentQueue arguments, Context context) {
                // A tag inside an argument is resolved first, so the tag itself is what remains.
                readTag = tags.resolve(name, arguments, context);
                return readTag;
            }
        }).build();
    }

    /**
     * @param raw          the operator's text
     * @param names        the names that have a value
     * @param tags         the tags the operator can write, including {@code <name>}
     * @param placeholders resolves {@code <name>} to the value, for each of the names
     * @return the text
     * @throws IllegalArgumentException if the tags are nested too deeply
     */
    static Component render(String raw, Set<String> names, TagResolver tags, TagResolver placeholders) {
        String text = raw.endsWith("\n") ? raw.substring(0, raw.length() - 1) : raw;
        try {
            Component component = new ConfigTextMarkup(text, names, tags).render(placeholders);
            if (depth(component) <= MAX_DEPTH) { return component; }
        } catch (StackOverflowError tooDeep) {
            // Reported below: its stack trace says nothing about the text.
        }
        throw new IllegalArgumentException("The tags are nested too deeply; close each tag after the text it is for");
    }

    /** @return the value without section signs and the codes they begin */
    public static String withoutSectionCodes(String value) { return SECTION_CODE.matcher(value).replaceAll(""); }

    private Component render(TagResolver placeholders) {
        translate();
        TagResolver codes = TagResolver.resolver(mark, (arguments, context) -> {
            Style codeStyle = styles.get(arguments.pop().asInt().orElseThrow());
            return Tag.styling(style -> style.merge(codeStyle));
        });
        TagResolver marked = new TagResolver() {
            @Override public boolean has(String name) { return name.startsWith(mark) && placeholders.has(name.substring(mark.length())); }

            @Override public @Nullable Tag resolve(String name, ArgumentQueue arguments, Context context) {
                return has(name) ? placeholders.resolve(name.substring(mark.length()), arguments, context) : null;
            }
        };
        return MiniMessage.builder().tags(TagResolver.resolver(tags, marked, codes)).build().deserialize(out.toString());
    }

    private void translate() {
        int next;
        for (int at = 0; at < raw.length(); at = next) {
            next = at + 1;
            char c = raw.charAt(at);
            switch (c) {
                case '&', '\u00A7' -> {
                    if (code.region(at, raw.length()).lookingAt()) {
                        applyCode();
                        next = code.end();
                    } else if (c == '&') {
                        text("&");
                    }
                }
                case '<' -> {
                    int end = tagEnd(at);
                    if (end > 0 && tag(withoutSectionCodes(raw.substring(at, end)))) { next = end; }
                    else { text("\\<"); }
                }
                case '{' -> {
                    int end = raw.indexOf('}', next, Math.min(next + longestName + 1, raw.length()));
                    String name = end < 0 ? "" : raw.substring(next, end).toLowerCase(Locale.ROOT);
                    boolean given = names.contains(name);
                    text(given ? "<" + mark + name + ">" : "{");
                    if (given) { next = end + 1; }
                }
                case '\\' -> {
                    // Any other backslash is doubled, or it would escape the tag written for what follows it.
                    boolean escape = raw.startsWith("<", next) || raw.startsWith("\\", next);
                    if (escape) { next++; }
                    text(escape ? raw.substring(at, next) : "\\\\");
                }
                default -> text(String.valueOf(c));
            }
        }
    }

    private void applyCode() {
        LegacyFormat legacy = code.group(3) == null ? null
                : LegacyComponentSerializer.parseChar(Character.toLowerCase(code.group(3).charAt(0)));
        String hex = code.group(1) != null ? code.group(1) : String.valueOf(code.group(2)).replaceAll("[&\u00A7]", "");
        TextColor color = legacy == null ? TextColor.fromHexString("#" + hex) : legacy.color();
        Scope scope = scopes.element();
        if (color != null) {
            scope.color = color;
            scope.formats.clear();
        } else if (legacy != null && legacy.decoration() != null) {
            scope.formats.add(legacy.decoration());
        } else {
            reset();
            return;
        }
        scope.changed = true;
    }

    private void reset() {
        out.append("<reset>");
        scopes.push(new Scope("reset"));
        scopes.forEach(scope -> endedTags.computeIfAbsent(name(scope.tag), name -> new ArrayList<>()).add(scope.tag));
        scopes.clear();
        scopes.push(new Scope(""));
    }

    /** Index after the {@code >} that ends a tag beginning here, found as MiniMessage finds it, or -1. */
    private int tagEnd(int at) {
        String quote = "";
        for (int i = at + 1; i < raw.length(); i++) {
            String c = raw.substring(i, i + 1);
            if (!quote.isEmpty()) {
                if ("\\".equals(c) && (raw.startsWith(quote, i + 1) || raw.startsWith("\\", i + 1))) { i++; }
                else if (c.equals(quote)) { quote = ""; }
            } else if (">".equals(c)) {
                return i + 1;
            } else if ("<".equals(c)) {
                return -1;
            } else if (("'".equals(c) || "\"".equals(c)) && raw.indexOf(c, i + 1) > 0) {
                quote = c;
            }
        }
        return -1;
    }

    /** Writes a tag, or returns false for what is no tag. */
    private boolean tag(String tag) {
        if (tag.startsWith("</")) { return endTag(normalized(tag.substring(2, tag.length() - 1))); }
        readTag = null;
        tagReader.deserialize(tag);
        if (readTag == null) { return false; }
        if (readTag == ParserDirective.RESET) {
            reset();
            return true;
        }
        text(tag);
        Inserting inserting = readTag instanceof Inserting content ? content : null;
        if (!tag.endsWith("/>") && (inserting == null || inserting.allowsChildren())) {
            Scope scope = new Scope(normalized(tag.substring(1, tag.length() - 1)));
            if (inserting != null) {
                inserting.value().decorations().forEach((format, state) -> {
                    if (state != TextDecoration.State.NOT_SET) { scope.tagFormats.put(format, state); }
                });
            }
            scopes.push(scope);
        }
        return true;
    }

    private boolean endTag(String end) {
        if (scopes.stream().noneMatch(scope -> ends(end, scope.tag))) {
            List<String> early = endedTags.getOrDefault(name(end), List.of());
            return early.stream().filter(tag -> ends(end, tag)).findFirst().map(early::remove).orElse(false);
        }
        String tag;
        do {
            tag = scopes.pop().tag;
            out.append("</").append(name(tag)).append('>');
        } while (!ends(end, tag));
        return true;
    }

    /** Whether {@code </end>} ends {@code <tag>}: it can leave out arguments from the last. */
    private static boolean ends(String end, String tag) { return !end.isEmpty() && (tag + ":").startsWith(end + ":"); }

    private static String name(String tag) { return tag.split(":", 2)[0]; }

    private static String normalized(String tag) {
        String name = name(tag);
        return name.toLowerCase(Locale.ROOT) + tag.substring(name.length());
    }

    /** Writes MiniMessage for something visible, or a tag, under the formatting that the codes before it gave. */
    private void text(String miniMessage) {
        Scope scope = scopes.element();
        if (scope.changed) {
            out.append(scope.written ? "</" + mark + ">" : "").append('<').append(mark).append(':').append(styles.size()).append('>');
            styles.add(style(scope));
            scope.changed = false;
            scope.written = true;
        }
        out.append(miniMessage);
    }

    private Style style(Scope scope) {
        Style.Builder style = Style.style().color(scope.color);
        for (TextDecoration format : TextDecoration.values()) {
            if (scope.formats.contains(format)) {
                style.decoration(format, true);
            } else if (scope.color != null && scopes.stream().anyMatch(outer -> outer.formats.contains(format))
                    && scopes.stream().map(any -> any.tagFormats.get(format)).filter(Objects::nonNull).findFirst()
                            .orElse(TextDecoration.State.FALSE) == TextDecoration.State.FALSE) {
                // A color ends what a code outside this tag opened; what the nearest tag for this format says remains.
                style.decoration(format, false);
            }
        }
        return style.build();
    }

    private static int depth(Component component) {
        int deepest = depth(component.children());
        if (component.hoverEvent() != null && component.hoverEvent().value() instanceof Component hover) {
            deepest = Math.max(deepest, depth(hover));
        }
        if (component instanceof TranslatableComponent translatable) {
            deepest = Math.max(deepest, depth(translatable.arguments().stream().map(argument -> argument.asComponent()).toList()));
        }
        return deepest + 1;
    }

    private static int depth(Collection<Component> components) {
        return components.stream().mapToInt(ConfigTextMarkup::depth).max().orElse(0);
    }
}
