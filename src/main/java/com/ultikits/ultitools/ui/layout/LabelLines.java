package com.ultikits.ultitools.ui.layout;

import java.util.ArrayList;
import java.util.List;

import static com.ultikits.ultitools.ui.layout.LayoutChecks.fit;

record LabelLines(Node.Label<?> label, TextMeasure measure, String path, int limit, int height) {
    int width(String text) {
        int advance = measure.width(text, label.size(), label.bold());
        LayoutChecks.size(advance, "text width");
        return advance;
    }

    List<String> split(String text) {
        List<String> lines = new ArrayList<>();
        for (String paragraph : text.split("\\R", -1)) {
            int start = 0;
            do {
                fit(path, "height", (lines.size() + 1L) * label.size().pixels(), height);
                int end = prefix(paragraph, start, "");
                if (end == paragraph.length()) {
                    lines.add(paragraph.substring(start));
                    break;
                }
                if (label.overflow() == Node.Overflow.ELLIPSIS) {
                    String marker = "\u2026";
                    fit(path, "ellipsis width", width(marker), limit);
                    lines.add(paragraph.substring(start, prefix(paragraph, start, marker)) + marker);
                    break;
                }
                if (end == start) {
                    int next = paragraph.offsetByCodePoints(start, 1);
                    fit(path, "width", width(paragraph.substring(start, next)), limit);
                }
                int split = end;
                while (split > start && word(paragraph.codePointBefore(split)) && word(paragraph.codePointAt(split))) {
                    split = paragraph.offsetByCodePoints(split, -1);
                }
                if (split == start) { split = end; }
                lines.add(paragraph.substring(start, split).stripTrailing());
                start = split;
                while (start < paragraph.length() && Character.isWhitespace(paragraph.codePointAt(start))) {
                    start = paragraph.offsetByCodePoints(start, 1);
                }
            } while (start < paragraph.length());
        }
        return lines;
    }

    private int prefix(String text, int start, String suffix) {
        int end = start;
        while (end < text.length()) {
            int next = text.offsetByCodePoints(end, 1);
            if (width(text.substring(start, next) + suffix) > limit) { break; }
            end = next;
        }
        return end;
    }

    private static boolean word(int cp) {
        return Character.isLetterOrDigit(cp) && !Character.isIdeographic(cp);
    }
}
