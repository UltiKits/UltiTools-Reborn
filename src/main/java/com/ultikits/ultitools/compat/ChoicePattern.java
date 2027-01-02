package com.ultikits.ultitools.compat;

import java.text.ChoiceFormat;
import java.util.ArrayList;
import java.util.List;
import org.jetbrains.annotations.ApiStatus;

/**
 * Reads the pattern of a {@link ChoiceFormat} as Java 25 does. Java 21 takes a {@code <} in the text of a choice for
 * the end of a number, so it refuses every text with a MiniMessage tag.
 */
@ApiStatus.Internal
public final class ChoicePattern {

    private ChoicePattern() { }

    /** @throws IllegalArgumentException as {@link ChoiceFormat#applyPattern(String)} */
    public static ChoiceFormat parse(String pattern) {
        List<Double> limits = new ArrayList<>();
        List<String> texts = new ArrayList<>();
        var part = new StringBuilder();
        boolean text = false;
        boolean quoted = false;
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c == '\'' && pattern.startsWith("''", i)) {
                part.append(c);
                i++;
            } else if (c == '\'') {
                quoted = !quoted;
            } else if (!quoted && !text && (c == '<' || c == '#' || c == '\u2264')) {
                limits.add(limit(part.toString(), c == '<', limits));
                part.setLength(0);
                text = true;
            } else if (!quoted && c == '|') {
                if (text) {
                    texts.add(part.toString());
                    part.setLength(0);
                    text = false;
                }
            } else {
                part.append(c);
            }
        }
        if (text) {
            texts.add(part.toString());
        }
        return new ChoiceFormat(limits.stream().mapToDouble(limit -> limit).toArray(), texts.toArray(String[]::new));
    }

    private static double limit(String number, boolean above, List<Double> before) {
        if (number.isEmpty()) {
            throw new IllegalArgumentException("Each interval must contain a number before a format");
        }
        double limit = switch (number) {
            case "\u221E" -> Double.POSITIVE_INFINITY;
            case "-\u221E" -> Double.NEGATIVE_INFINITY;
            default -> Double.parseDouble(number);
        };
        if (above && Double.isFinite(limit)) {
            limit = ChoiceFormat.nextDouble(limit);
        }
        if (!before.isEmpty() && limit <= before.getLast()) {
            throw new IllegalArgumentException("Incorrect order of intervals, must be in ascending order");
        }
        return limit;
    }
}
