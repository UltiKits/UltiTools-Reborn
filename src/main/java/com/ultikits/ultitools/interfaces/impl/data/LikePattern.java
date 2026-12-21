package com.ultikits.ultitools.interfaces.impl.data;

/**
 * Whole-value LIKE matching. On a mismatch only the latest '%' needs to consume another
 * code point. Retrying its suffix can take O(value length * pattern length) in the worst case.
 */
final class LikePattern {
    private final int[] tokens;

    LikePattern(String pattern) {
        tokens = pattern.codePoints().map(LikePattern::fold).toArray();
    }

    private static int fold(int point) {
        return point >= 'A' && point <= 'Z' ? point + ('a' - 'A') : point;
    }

    boolean matches(String value) {
        int offset = 0;
        int index = 0;
        int afterPercent = -1;
        int retryOffset = 0;
        while (offset < value.length()) {
            int token = index < tokens.length ? tokens[index] : -1;
            int point = value.codePointAt(offset);
            if (token == '%') {
                index++;
                afterPercent = index;
                retryOffset = offset;
            } else if (token == '_' || token == fold(point)) {
                index++;
                offset += Character.charCount(point);
            } else if (afterPercent >= 0) {
                retryOffset += Character.charCount(value.codePointAt(retryOffset));
                offset = retryOffset;
                index = afterPercent;
            } else {
                return false;
            }
        }
        while (index < tokens.length && tokens[index] == '%') {
            index++;
        }
        return index == tokens.length;
    }
}
