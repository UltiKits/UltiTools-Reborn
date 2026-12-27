package com.ultikits.ultitools.text.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.KeybindComponent;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.TranslatableComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextDecoration;

/** Writes what a viewer sees as runs of equal style: {@code [text|color,formats,events]}, and {@code -} for no style. */
public final class ComponentRuns {
    private ComponentRuns() { }

    private static final class Run {
        private String text;
        private final String style;

        private Run(String text, String style) {
            this.text = text;
            this.style = style;
        }
    }

    public static String of(Component component) {
        List<String[]> runs = new ArrayList<>();
        collect(component, Style.empty(), runs);
        return join(runs);
    }

    /** Joins {text, style} pairs, merging neighbours of one style. */
    static String join(List<String[]> pairs) {
        List<Run> runs = new ArrayList<>();
        for (String[] pair : pairs) {
            if (pair[0].isEmpty()) { continue; }
            if (!runs.isEmpty() && runs.getLast().style.equals(pair[1])) {
                runs.getLast().text += pair[0];
            } else {
                runs.add(new Run(pair[0], pair[1]));
            }
        }
        StringBuilder out = new StringBuilder();
        runs.forEach(run -> out.append('[').append(run.text.replace("\n", "⏎")).append('|').append(run.style).append(']'));
        return out.toString();
    }

    private static void collect(Component component, Style inherited, List<String[]> runs) {
        Style style = inherited.merge(component.style(), Style.Merge.Strategy.ALWAYS);
        String text = switch (component) {
            case TextComponent plain -> plain.content();
            case KeybindComponent key -> "{key:" + key.keybind() + "}";
            case TranslatableComponent translatable -> "{lang:" + translatable.key() + "}";
            default -> "{" + component.getClass().getSimpleName() + "}";
        };
        runs.add(new String[] {text, describe(style)});
        component.children().forEach(child -> collect(child, style, runs));
    }

    private static String describe(Style style) {
        List<String> parts = new ArrayList<>();
        if (style.color() != null) {
            parts.add(style.color() instanceof NamedTextColor named ? named.toString()
                    : style.color().asHexString().toLowerCase(Locale.ROOT));
        }
        for (TextDecoration decoration : List.of(TextDecoration.BOLD, TextDecoration.ITALIC, TextDecoration.UNDERLINED,
                TextDecoration.STRIKETHROUGH, TextDecoration.OBFUSCATED)) {
            if (style.decoration(decoration) == TextDecoration.State.TRUE) {
                parts.add(decoration.toString());
            }
        }
        if (style.clickEvent() != null) {
            parts.add("click=" + ClickEvent.Action.NAMES.key(style.clickEvent().action()) + ":"
                    + (style.clickEvent().payload() instanceof ClickEvent.Payload.Text text ? text.value() : style.clickEvent().payload()));
        }
        if (style.hoverEvent() != null) {
            parts.add("hover=" + (style.hoverEvent().value() instanceof Component hover ? of(hover) : style.hoverEvent().value()));
        }
        if (style.insertion() != null) { parts.add("insertion=" + style.insertion()); }
        if (style.font() != null) { parts.add("font=" + style.font().asString()); }
        return parts.isEmpty() ? "-" : String.join(",", parts);
    }

    /** Visits the component and everything it holds: children, hover texts and the arguments of translations. */
    public static void visit(Component component, Consumer<Component> visitor) {
        visitor.accept(component);
        component.children().forEach(child -> visit(child, visitor));
        if (component.hoverEvent() != null && component.hoverEvent().value() instanceof Component hover) {
            visit(hover, visitor);
        }
        if (component instanceof TranslatableComponent translatable) {
            translatable.arguments().forEach(argument -> visit(argument.asComponent(), visitor));
        }
    }
}
