package com.ultikits.ultitools.ui.layout;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.flattener.ComponentFlattener;
import net.kyori.adventure.text.flattener.FlattenerListener;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextDecoration;

import static net.kyori.adventure.text.format.TextDecoration.BOLD;

/** Offsets refer to the combined string, so changing color never introduces a word boundary. */
record StyledText(String text, List<Span> spans) {
    static final Pattern BREAK = Pattern.compile("\\R");
    record Span(int start, int end, Style style) {
        boolean bold(boolean fallback) {
            return style.decoration(BOLD) == TextDecoration.State.NOT_SET ? fallback : style.hasDecoration(BOLD);
        }
    }

    static StyledText read(Component component) {
        return read(component, false);
    }

    static StyledText read(Component component, boolean keepDecorations) {
        var text = new StringBuilder();
        var spans = new ArrayList<Span>();
        var parents = new ArrayDeque<Style>();
        parents.push(Style.empty());
        ComponentFlattener.basic().flatten(component, new FlattenerListener() {
            @Override public void pushStyle(Style style) {
                var merged = style.merge(parents.element(), Style.Merge.Strategy.IF_ABSENT_ON_TARGET);
                var ink = Style.style().color(merged.color()).decoration(BOLD, merged.decoration(BOLD));
                if (keepDecorations) {
                    for (var decoration : List.of(TextDecoration.ITALIC, TextDecoration.UNDERLINED, TextDecoration.STRIKETHROUGH)) {
                        ink.decoration(decoration, merged.decoration(decoration));
                    }
                }
                parents.push(ink.build());
            }

            @Override public void component(String value) {
                if (value.isEmpty()) { return; }
                int start = text.length();
                text.append(value);
                spans.add(new Span(start, text.length(), parents.element()));
            }

            @Override public void popStyle(Style style) { parents.pop(); }
        });
        return new StyledText(text.toString(), spans);
    }

    Component component(int start, int end) {
        var result = Component.text();
        for (var span : spans) {
            if (span.start >= end) { break; }
            if (span.end > start) {
                result.append(Component.text(text.substring(Math.max(start, span.start), Math.min(end, span.end)), span.style));
            }
        }
        return result.build().compact();
    }

    Component singleLine() {
        var builder = Component.text();
        for (var span : spans) {
            int start = span.start;
            // A CRLF can straddle two color runs. The CR already supplied its space.
            if (start > 0 && text.charAt(start - 1) == '\r' && text.charAt(start) == '\n') { start++; }
            String value = BREAK.matcher(text.substring(start, span.end)).replaceAll(" ");
            if (!value.isEmpty()) { builder.append(Component.text(value, span.style)); }
        }
        return builder.build().compact();
    }

    List<DrawCommand.Run> runs(int start, int end, int color, boolean bold, boolean ellipsis) {
        var result = new ArrayList<DrawCommand.Run>();
        for (var span : spans) {
            if (span.start >= end) { break; }
            if (span.end <= start) { continue; }
            int to = Math.min(end, span.end);
            String value = text.substring(Math.max(start, span.start), to);
            var ink = span.style.color();
            boolean weight = span.bold(bold);
            result.add(new DrawCommand.Run(ellipsis && to == end ? value + "\u2026" : value,
                    ink == null ? color : ink.value(), weight));
        }
        if (result.isEmpty() && ellipsis) { result.add(new DrawCommand.Run("\u2026", color, bold)); }
        return result;
    }
}
