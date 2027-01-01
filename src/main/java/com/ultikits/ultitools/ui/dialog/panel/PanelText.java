package com.ultikits.ultitools.ui.dialog.panel;

import java.io.*;
import java.util.*;
import java.util.function.IntUnaryOperator;
import net.kyori.adventure.text.*;
import net.kyori.adventure.text.format.*;
import org.jetbrains.annotations.ApiStatus;

@ApiStatus.Internal
record PanelText(List<Glyph> glyphs) {
    private static final byte[] TABLE = loadTable();
    private static final String CLOSING = "\uff0c\u3002\u3001\uff1b\uff1a\uff1f\uff01\uff09\u300d\u300f\u201d\u2019\u2026";

    @ApiStatus.Internal
    record Glyph(int ch, Style style, int halves) {}

    @ApiStatus.Internal
    static final class Unmeasurable extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;
        Unmeasurable() { super("unmeasurable text"); }
    }

    static IntUnaryOperator defaults() {
        return cp -> cp < TABLE.length ? Math.abs(TABLE[cp]) : 0;
    }

    // The same four signed vanilla planes used by LayoutFonts. Unihex bold adds half a pixel.
    private static byte[] loadTable() {
        try (var input = PanelText.class.getResourceAsStream("/dialog-assets/widths.bin")) {
            byte[] advances = Objects.requireNonNull(input).readNBytes(0x40000);
            advances[32] = 4;
            advances[0x3000] = -9;
            return advances;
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
        if (depth > 32)
            throw new IllegalArgumentException("dynamic or deeply nested content");
        var text = measurable(value);
        Style style = value.style().merge(parent, Style.Merge.Strategy.IF_ABSENT_ON_TARGET);
        appendText(text.content(), style, widths, out);
        for (var child : value.children()) collect(child, style, widths, out, depth+1);
    }

    private static void appendText(String content, Style style, IntUnaryOperator widths, List<Glyph> out) {
        for (int i = 0; i < content.length();) {
            int c = content.codePointAt(i);
            i += Character.charCount(c);
            if (c == 0xfe0e || c == 0xfe0f) continue; // No emoji presentation variants in the client font.
            if (out.size() >= 8192) throw new IllegalArgumentException("oversized content");
            if (c != '\n' && unsafe(c)) throw new Unmeasurable();
            int w = c == '\n' ? 0 : widths.applyAsInt(c);
            if (c != '\n' && (w <= 0 || w > 16)) {
                c = 0x25a1;
                w = widths.applyAsInt(c);
                if (w <= 0 || w > 16) throw new Unmeasurable();
            }
            int bold = c < TABLE.length && TABLE[c] < 0 ? 1 : 2;
            out.add(new Glyph(c, style, 2*w + (style.hasDecoration(TextDecoration.BOLD) ? bold : 0)));
        }
    }

    // Native decorations and events change the rendering but not the vanilla advances.
    // Keep unrecognized characters and budget a full 16px cell for unknown widths.
    static void nativeText(String content, Style style, List<Glyph> out) {
        var widths = defaults();
        for (int i = 0; i < content.length();) {
            int cp = content.codePointAt(i);
            i += Character.charCount(cp);
            if (cp == 0xfe0e || cp == 0xfe0f) continue;
            int width = style.font() == null ? widths.applyAsInt(cp) : 0;
            int advance = width <= 0 || unsafe(cp) ? 32 : 2*width;
            int bold = cp < TABLE.length && TABLE[cp] < 0 ? 1 : 2;
            out.add(new Glyph(cp,style,advance + (style.hasDecoration(TextDecoration.BOLD) ? bold : 0)));
        }
    }

    // Component pages measure their own runs. Validate the source without allocating compact
    // glyphs or imposing a single compact window's character budget on a paged message.
    static void checkComponent(Component value, int depth) {
        if (depth > 32) throw new Unmeasurable();
        var text = measurable(value);
        var style = text.style();
        if (style.hasDecoration(TextDecoration.STRIKETHROUGH) || style.hasDecoration(TextDecoration.UNDERLINED)
                || style.hasDecoration(TextDecoration.ITALIC)) throw new Unmeasurable();
        if (text.content().codePoints().anyMatch(cp -> cp!='\n' && cp!=0xfe0e && cp!=0xfe0f && unsafe(cp))) throw new Unmeasurable();
        for (var child : value.children()) checkComponent(child,depth+1);
    }

    private static TextComponent measurable(Component value) {
        var style = value.style();
        if (!(value instanceof TextComponent text) || style.font()!=null || style.hoverEvent()!=null
                || style.clickEvent()!=null || style.insertion()!=null || style.hasDecoration(TextDecoration.OBFUSCATED))
            throw new Unmeasurable();
        return text;
    }

    private static boolean unsafe(int cp) {
        if (cp == 0xa7 || Character.isISOControl(cp)) return true;
        int direction = Character.getDirectionality(cp);
        if (direction == Character.DIRECTIONALITY_RIGHT_TO_LEFT || direction == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC)
            return true;
        return switch (Character.getType(cp)) {
            case Character.PRIVATE_USE, Character.SURROGATE, Character.FORMAT, Character.LINE_SEPARATOR,
                    Character.PARAGRAPH_SEPARATOR, Character.NON_SPACING_MARK, Character.ENCLOSING_MARK,
                    Character.COMBINING_SPACING_MARK -> true;
            default -> false;
        };
    }

    int halves() { return glyphs.stream().mapToInt(Glyph::halves).sum(); }
    int width() { return (halves()+1)/2; }

    Component render() {
        var result = Component.text();
        for (int i = 0; i < glyphs.size();) {
            var events = events(glyphs.get(i).style());
            int end = i+1;
            while (end < glyphs.size() && events.equals(events(glyphs.get(end).style()))) end++;
            if (events.isEmpty()) {
                runs(i,end,result);
            } else {
                // A large hover under many colors must not be repeated for every color.
                var shared = Component.text().style(events);
                runs(i,end,shared);
                result.append(shared);
            }
            i = end;
        }
        return result.build();
    }

    private void runs(int start, int end, TextComponent.Builder out) {
        for (int i = start; i < end;) {
            var style = glyphs.get(i).style();
            var run = new StringBuilder();
            do { run.appendCodePoint(glyphs.get(i++).ch()); }
            while (i < end && style.equals(glyphs.get(i).style()));
            out.append(Component.text(run.toString(),style.hoverEvent(null).clickEvent(null).insertion(null)));
        }
    }

    private static Style events(Style style) {
        if (style.hoverEvent() == null && style.clickEvent() == null && style.insertion() == null) return Style.empty();
        return Style.empty().hoverEvent(style.hoverEvent()).clickEvent(style.clickEvent()).insertion(style.insertion());
    }

    PanelText clip(int limit, IntUnaryOperator widths) {
        if (glyphs.stream().anyMatch(g -> g.ch == '\n')) throw new IllegalArgumentException("multiline label");
        if (width() <= limit) return this;
        var dots = read(Component.text("\u2026"), widths);
        int remaining = 2*limit - dots.halves();
        if (remaining < 0) throw new IllegalArgumentException("no space");
        var result = new ArrayList<Glyph>();
        for (var glyph : glyphs) {
            if ((remaining -= glyph.halves) < 0) break;
            result.add(glyph);
        }
        result.addAll(dots.glyphs);
        return new PanelText(result);
    }

    private int breakBefore(int start, int candidate) {
        int end = candidate;
        while (end > start && CLOSING.indexOf(glyphs.get(end).ch) >= 0) end--;
        // A punctuation run longer than a line still needs a hard break.
        return end > start ? end : candidate;
    }

    List<PanelText> wrap(int limit) {
        var lines = new ArrayList<PanelText>();
        int start = 0;
        int split = 0;
        int used = 0;
        for (int i = 0; i < glyphs.size(); i++) {
            var glyph = glyphs.get(i);
            if (glyph.ch == '\n') {
                lines.add(new PanelText(glyphs.subList(start, i)));
                start = i+1;
                used = 0;
            } else if ((used += glyph.halves) > 2*limit) {
                if (i == start) throw new IllegalArgumentException("glyph exceeds line width");
                int end = breakBefore(start, split > start ? split : i);
                split = end;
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
