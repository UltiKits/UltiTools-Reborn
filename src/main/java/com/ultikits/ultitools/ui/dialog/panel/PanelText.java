package com.ultikits.ultitools.ui.dialog.panel;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.IntUnaryOperator;
import net.kyori.adventure.text.*;
import net.kyori.adventure.text.format.*;
import org.jetbrains.annotations.ApiStatus;

@ApiStatus.Internal
record PanelText(List<Glyph> glyphs) {
    @ApiStatus.Internal
    record Glyph(char ch, Style style, int width) {}

    static IntUnaryOperator defaults() {
        try (var input = PanelText.class.getResourceAsStream("/panel-widths.txt")) {
            String widths = new String(Objects.requireNonNull(input).readAllBytes(), StandardCharsets.US_ASCII);
            return cp -> widths.charAt(cp) - '0';
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static PanelText read(Component value, IntUnaryOperator widths) {
        var glyphs = new ArrayList<Glyph>();
        collect(value, Style.empty(), widths, glyphs, 0);
        return new PanelText(glyphs);
    }

    private static void collect(Component value, Style parent, IntUnaryOperator widths, List<Glyph> out, int depth) {
        if (depth > 32 || !(value instanceof TextComponent text))
            throw new IllegalArgumentException("dynamic or deeply nested content");
        Style style = value.style().merge(parent, Style.Merge.Strategy.IF_ABSENT_ON_TARGET);
        if (style.font() != null || style.hasDecoration(TextDecoration.OBFUSCATED)
                || style.hoverEvent() != null || style.clickEvent() != null || style.insertion() != null)
            throw new IllegalArgumentException("custom font or interactive text");
        for (int i = 0; i < text.content().length(); i++) {
            char c = text.content().charAt(i);
            int w = c == '\n' ? 0 : widths.applyAsInt(c);
            if (out.size() >= 8192 || c != '\n' && (w <= 0 || w > 16 || Character.getType(c) == Character.PRIVATE_USE))
                throw new IllegalArgumentException("unknown width or oversized content");
            out.add(new Glyph(c, style, w + (style.hasDecoration(TextDecoration.BOLD) ? 1 : 0)));
        }
        for (var child : value.children()) collect(child, style, widths, out, depth+1);
    }

    int width() { return glyphs.stream().mapToInt(Glyph::width).sum(); }

    Component render() {
        var result = Component.text();
        for (int i = 0; i < glyphs.size();) {
            var style = glyphs.get(i).style();
            var run = new StringBuilder();
            do { run.append(glyphs.get(i++).ch()); }
            while (i < glyphs.size() && style.equals(glyphs.get(i).style()));
            result.append(Component.text(run.toString(), style));
        }
        return result.build();
    }

    PanelText clip(int limit, IntUnaryOperator widths) {
        if (glyphs.stream().anyMatch(g -> g.ch == '\n')) throw new IllegalArgumentException("multiline label");
        if (width() <= limit) return this;
        var dots = read(Component.text("\u2026"), widths);
        int remaining = limit - dots.width();
        if (remaining < 0) throw new IllegalArgumentException("no space");
        var result = new ArrayList<Glyph>();
        for (var glyph : glyphs) {
            if ((remaining -= glyph.width) < 0) break;
            result.add(glyph);
        }
        result.addAll(dots.glyphs);
        return new PanelText(result);
    }

    List<PanelText> wrap(int limit) {
        var lines = new ArrayList<PanelText>();
        int start = 0, split = 0, used = 0;
        for (int i = 0; i < glyphs.size(); i++) {
            var glyph = glyphs.get(i);
            if (glyph.ch == '\n') {
                lines.add(new PanelText(glyphs.subList(start, i)));
                start = i+1;
                used = 0;
            } else if ((used += glyph.width) > limit) {
                int end = split > start ? split : i;
                lines.add(new PanelText(glyphs.subList(start, end)));
                start = end;
                i = end-1;
                used = 0;
            } else if (glyph.ch == ' ' || glyph.ch >= 0x3000) {
                split = i+1;
            }
        }
        lines.add(new PanelText(glyphs.subList(start, glyphs.size())));
        return lines;
    }
}
