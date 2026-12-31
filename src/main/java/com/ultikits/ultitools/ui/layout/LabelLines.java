package com.ultikits.ultitools.ui.layout;

import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.Nullable;

import static com.ultikits.ultitools.ui.layout.LayoutChecks.fit;

record LabelLines(Node.Label<?> label, BuildScope scope, String path, int limit, int height, StyledText text, @Nullable Integer maxLines) {
    // Pixel limits alone never stop a string of zero-width characters.
    private static final int MAX_CLUSTERS = 1024;

    record Line(List<DrawCommand.Run> runs, int width, @Nullable Component original, int start, int end) {}

    private List<DrawCommand.Run> runs(int start, int end, boolean ellipsis) {
        int color = label.color() == null ? scope.theme().text() : label.color();
        return text.runs(start, end, color, label.bold(), ellipsis);
    }

    private int width(List<DrawCommand.Run> runs) {
        int advance = scope.measure().wrappedWidth(runs, label.size(), limit);
        LayoutChecks.size(advance, "text width");
        return advance;
    }

    List<Line> split() {
        List<Line> lines = new ArrayList<>();
        split(lines, 0, Integer.MAX_VALUE);
        return lines;
    }

    /** Stop before measuring the next page. A final line break leaves a real empty paragraph. */
    int split(List<Line> lines, int initial, int rows) {
        var matcher = StyledText.BREAK.matcher(text.text()).region(initial, text.text().length());
        int start = initial;
        while (matcher.find()) {
            int next = paragraph(lines, start, matcher.start(), rows);
            if (next >= 0) return next;
            if (maxLines != null && lines.size() >= maxLines) return -1;
            start = matcher.end();
            if (lines.size() == rows) return start;
        }
        return paragraph(lines, start, text.text().length(), rows);
    }

    private int paragraph(List<Line> lines, int offset, int last, int rows) {
        String value = text.text().substring(offset, last);
        var breaks = BreakIterator.getLineInstance(scope.locale());
        var chars = BreakIterator.getCharacterInstance(scope.locale());
        breaks.setText(value);
        chars.setText(value);
        int start = 0;
        do {
            fit(path, "height", (lines.size() + 1L) * label.size().pixels(), height);
            int end = prefix(chars, offset, start, false);
            boolean lastLine = maxLines != null && lines.size() == maxLines - 1;
            if (lastLine && (end < value.length() || last < text.text().length())) {
                lines.add(truncated(chars, offset, start, text.text().length()));
                return -1;
            }
            if (end == value.length()) {
                var whole = runs(offset + start, last, false);
                lines.add(new Line(whole, width(whole), null, offset + start, last));
                return -1;
            }
            if (label.overflow() == Node.Overflow.ELLIPSIS) {
                lines.add(truncated(chars, offset, start, last));
                return -1;
            }
            if (end == start) {
                fit(path, "width", width(runs(offset + start, offset + chars.following(start), false)), limit);
            }
            int split = boundary(value, start, end, breaks, chars);
            int length = value.substring(start, split).stripTrailing().length();
            var line = runs(offset + start, offset + start + length, false);
            lines.add(new Line(line, width(line), null, offset + start, offset + start + length));
            start = skipSpaces(value, split, chars);
            if (lines.size() == rows && start < value.length()) return offset + start;
        } while (start < value.length());
        return -1;
    }

    private static int skipSpaces(String value, int split, BreakIterator chars) {
        int start = split;
        while (start < value.length() && Character.isWhitespace(value.codePointAt(start))) {
            int next = chars.following(start);
            if (!value.substring(start, next).isBlank()) break;
            start = next;
        }
        return start;
    }

    private Line truncated(BreakIterator chars, int offset, int start, int hintEnd) {
        int cut = prefix(chars, offset, start, true);
        var clipped = runs(offset + start, offset + cut, true);
        int advance = fit(path, "ellipsis width", width(clipped), limit);
        return new Line(clipped, advance, text.component(offset + start, hintEnd), offset + start, offset + cut);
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
        var cursor = scope.measure().cursor(label.size());
        if (cursor == null) {
            return search(chars, start, end -> width(runs(offset + start, offset + end, ellipsis)) <= limit);
        }
        int end = start;
        int spanIndex = 0;
        int count = 0;
        boolean bold = label.bold();
        for (int next = chars.following(start); next != BreakIterator.DONE && count < MAX_CLUSTERS; next = chars.next()) {
            for (int i = offset + end; i < offset + next;) {
                while (text.spans().get(spanIndex).end() <= i) spanIndex++;
                var span = text.spans().get(spanIndex);
                bold = span.bold(label.bold());
                int cp = i + 1 < span.end() ? text.text().codePointAt(i) : text.text().charAt(i);
                cursor.add(cp, bold);
                i += Character.charCount(cp);
            }
            if (cursor.width(ellipsis, bold) > limit) break;
            end = next;
            count++;
        }
        return end;
    }

    /** Whole-line measures round only once. Probe at most eleven bounded prefixes. */
    private static int search(BreakIterator chars, int start, java.util.function.IntPredicate fits) {
        int[] ends = new int[MAX_CLUSTERS + 1];
        ends[0] = start;
        int high = 0;
        for (int next = chars.following(start); next != BreakIterator.DONE && high < MAX_CLUSTERS; next = chars.next()) {
            ends[++high] = next;
        }
        int low = 0;
        while (low < high) {
            int mid = (low + high + 1) / 2;
            if (fits.test(ends[mid])) low = mid;
            else high = mid - 1;
        }
        return ends[low];
    }
}
