package com.ultikits.ultitools.interfaces.impl.data;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A whole-value LIKE pattern. Match the two anchored ends first. Between percent signs the
 * earliest occurrence of each part leaves the most room for all remaining parts, so the input
 * cursor never has to go back. Offsets are UTF-16 indices, steps are Unicode code points.
 */
final class LikePattern {
    private final int[] prefix;
    private final int[] suffix;
    private final List<Part> parts = new ArrayList<>();

    LikePattern(String pattern) {
        int first = pattern.indexOf('%');
        if (first < 0) {
            prefix = compile(pattern);
            suffix = null;
            return;
        }
        prefix = compile(pattern.substring(0, first));
        int start = first + 1;
        for (int end = pattern.indexOf('%', start); end >= 0; end = pattern.indexOf('%', start)) {
            addPart(pattern, start, end);
            start = end + 1;
        }
        suffix = compile(pattern.substring(start));
    }

    // Adjacent to a percent sign, underscores just increase the minimum gap. Keep them
    // out of the search masks, especially for long runs such as %_______%.
    private void addPart(String pattern, int start, int end) {
        int left = start;
        int right = end;
        while (left < right && pattern.charAt(left) == '_') {
            left++;
        }
        while (left < right && pattern.charAt(right - 1) == '_') {
            right--;
        }
        if (left > start) {
            parts.add(new Gap(left - start));
        }
        if (left < right) {
            String part = pattern.substring(left, right);
            int[] tokens = compile(part);
            parts.add(part.indexOf('_') < 0 ? new Literal(tokens) : new Wildcard(tokens));
        }
        if (right < end) {
            parts.add(new Gap(end - right));
        }
    }

    private static int[] compile(String text) {
        return text.codePoints().map(LikePattern::fold).toArray();
    }

    private static int fold(int point) {
        return point >= 'A' && point <= 'Z' ? point + ('a' - 'A') : point;
    }

    boolean matches(String value) {
        int start = 0;
        int end = value.length();
        for (int token : prefix) {
            if (start == end) {
                return false;
            }
            int point = value.codePointAt(start);
            if (token != '_' && token != fold(point)) {
                return false;
            }
            start += Character.charCount(point);
        }
        if (suffix == null) {
            return start == end;
        }
        for (int i = suffix.length - 1; i >= 0; i--) {
            if (start == end) {
                return false;
            }
            int point = value.codePointBefore(end);
            if (suffix[i] != '_' && suffix[i] != fold(point)) {
                return false;
            }
            end -= Character.charCount(point);
        }
        for (Part part : parts) {
            start = part.findEnd(value, start, end);
            if (start < 0) {
                return false;
            }
        }
        return true;
    }

    private interface Part {
        int findEnd(String value, int start, int end);
    }

    private record Gap(int length) implements Part {
        @Override
        public int findEnd(String value, int start, int end) {
            int i = start;
            for (int n = 0; n < length; n++) {
                if (i == end) {
                    return -1;
                }
                i += Character.charCount(value.codePointAt(i));
            }
            return i;
        }
    }

    // Knuth-Morris-Pratt avoids rescanning long, overlapping literal prefixes.
    private static final class Literal implements Part {
        private final int[] text;
        private final int[] fallback;

        Literal(int[] text) {
            this.text = text;
            fallback = new int[text.length];
            for (int i = 1; i < text.length; i++) {
                fallback[i] = advance(fallback[i - 1], text[i]);
            }
        }

        private int advance(int matched, int point) {
            while (matched > 0 && text[matched] != point) {
                matched = fallback[matched - 1];
            }
            return text[matched] == point ? matched + 1 : matched;
        }

        @Override
        public int findEnd(String value, int start, int end) {
            int matched = 0;
            for (int i = start; i < end;) {
                int point = value.codePointAt(i);
                i += Character.charCount(point);
                matched = advance(matched, fold(point));
                if (matched == text.length) {
                    return i;
                }
            }
            return -1;
        }
    }

    // With '_' several overlapping prefixes can match at once. Shift-And tracks them all
    // in one forward pass, one word per 64 tokens of this part, independent of other parts.
    private static final class Wildcard implements Part {
        private final List<Map<Integer, Long>> literals = new ArrayList<>();
        private final long[] any;
        private final int length;
        private final long lastBit;

        Wildcard(int[] text) {
            length = text.length;
            any = new long[(text.length - 1) / Long.SIZE + 1];
            lastBit = 1L << ((text.length - 1) % Long.SIZE);
            for (int i = 0; i < text.length; i++) {
                int word = i / Long.SIZE;
                if (i % Long.SIZE == 0) {
                    literals.add(new HashMap<>());
                }
                long bit = 1L << (i % Long.SIZE);
                if (text[i] == '_') {
                    any[word] |= bit;
                } else {
                    literals.get(word).merge(text[i], bit, (a, b) -> a | b);
                }
            }
        }

        @Override
        public int findEnd(String value, int start, int end) {
            if (end - start < length) {
                return -1;
            }
            long[] matched = new long[any.length];
            for (int i = start; i < end;) {
                int point = value.codePointAt(i);
                i += Character.charCount(point);
                Integer key = fold(point);
                long carry = 1L; // A new match can start at this code point.
                for (int word = 0; word < matched.length; word++) {
                    long previous = matched[word];
                    long mask = any[word] | literals.get(word).getOrDefault(key, 0L);
                    matched[word] = ((previous << 1) | carry) & mask;
                    carry = previous >>> (Long.SIZE - 1);
                }
                if ((matched[matched.length - 1] & lastBit) != 0) {
                    return i;
                }
            }
            return -1;
        }
    }
}
