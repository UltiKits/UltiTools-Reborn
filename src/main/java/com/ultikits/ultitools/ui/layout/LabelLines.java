package com.ultikits.ultitools.ui.layout;

import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.Nullable;

import static com.ultikits.ultitools.ui.layout.LayoutChecks.fit;

record LabelLines(Node.Label<?> label, BuildScope scope, String path, int limit, int height, StyledText text) {
    record Line(List<DrawCommand.Run> runs, int width, @Nullable Component original) {}

    private List<DrawCommand.Run> runs(int start, int end, boolean ellipsis) {
        int color = label.color() == null ? scope.theme().text() : label.color();
        return text.runs(start, end, color, label.bold(), ellipsis);
    }

    private int width(List<DrawCommand.Run> runs) {
        int advance = scope.measure().width(runs, label.size());
        LayoutChecks.size(advance, "text width");
        return advance;
    }

    List<Line> split() {
        List<Line> lines = new ArrayList<>();
        var matcher = StyledText.BREAK.matcher(text.text());
        int start = 0;
        while (matcher.find()) {
            paragraph(lines, start, matcher.start());
            start = matcher.end();
        }
        paragraph(lines, start, text.text().length());
        return lines;
    }

    private void paragraph(List<Line> lines, int offset, int last) {
        String value = text.text().substring(offset, last);
        var breaks = BreakIterator.getLineInstance(scope.locale());
        var chars = BreakIterator.getCharacterInstance(scope.locale());
        breaks.setText(value);
        chars.setText(value);
        int start = 0;
        do {
            fit(path, "height", (lines.size() + 1L) * label.size().pixels(), height);
            int end = prefix(chars, offset, start, false);
            if (end == value.length()) {
                var whole = runs(offset + start, last, false);
                lines.add(new Line(whole, width(whole), null));
                return;
            }
            if (label.overflow() == Node.Overflow.ELLIPSIS) {
                int cut = prefix(chars, offset, start, true);
                var clipped = runs(offset, offset + cut, true);
                int advance = fit(path, "ellipsis width", width(clipped), limit);
                lines.add(new Line(clipped, advance, text.component(offset, last)));
                return;
            }
            if (end == start) {
                fit(path, "width", width(runs(offset + start, offset + chars.following(start), false)), limit);
            }
            int split = boundary(value, start, end, breaks, chars);
            int length = value.substring(start, split).stripTrailing().length();
            var line = runs(offset + start, offset + start + length, false);
            lines.add(new Line(line, width(line), null));
            start = split;
            while (start < value.length() && Character.isWhitespace(value.codePointAt(start))) {
                start = chars.following(start);
            }
        } while (start < value.length());
    }

    private static int boundary(String text, int start, int end, BreakIterator breaks, BreakIterator chars) {
        if (Character.isWhitespace(text.codePointAt(end)) || breaks.isBoundary(end)) { return end; }
        int split = breaks.preceding(end);
        if (split > start && chars.isBoundary(split)) { return split; }
        // An oversized segment needs a hard break. Keep a trailing comma with its letter.
        int previous = chars.preceding(end);
        int type = Character.getType(text.codePointAt(end));
        return previous > start && (type == Character.OTHER_PUNCTUATION || type == Character.END_PUNCTUATION)
                ? previous : end;
    }

    private int prefix(BreakIterator chars, int offset, int start, boolean ellipsis) {
        int end = start;
        for (int next = chars.following(start); next != BreakIterator.DONE; next = chars.next()) {
            if (width(runs(offset + start, offset + next, ellipsis)) > limit) { break; }
            end = next;
        }
        return end;
    }
}
