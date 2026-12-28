package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.ultikits.ultitools.annotations.Placeholder;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PlaceholderMethodTest {
    private static final String TEXT = "(.+?)";
    private static final String NUMBER = "(-?[0-9]+?)";

    static class Names {
        @Placeholder("four_{a}_{b}_{c}_{d}_end") String four(String a, String b, String c, String d) { return a + b + c + d; }
        @Placeholder("{a}1{b}1{c}1{d}2") String numbers(long a, long b, long c, int d) { return "" + a + b + c + d; }
        @Placeholder("K_a") String fixed() { return ""; }
        @Placeholder("{a}") String text(String a) { return a; }
        @Placeholder("{a}") String number(int a) { return "" + a; }
        @Placeholder("K_{a}") String after(String a) { return a; }
        @Placeholder("{a}_K") String before(String a) { return a; }
        @Placeholder("{a}_{b}") String textNumber(String a, int b) { return a + b; }
        @Placeholder("{a}_{b}") String numberText(long a, String b) { return a + b; }
        @Placeholder("{a}_{b}_{c}") String mixed(String a, int b, String c) { return a + b + c; }
        @Placeholder("{a}-{b}1{c}") String close(int a, long b, String c) { return a + b + c; }
        @Placeholder("{a}__{b}_{c}") String doubled(String a, String b, String c) { return a + b + c; }
    }

    private static PlaceholderMethod method(String name) {
        return Arrays.stream(Names.class.getDeclaredMethods()).filter(method -> method.getName().equals(name))
                .map(method -> new PlaceholderMethod(new Names(), method)).findFirst().orElseThrow();
    }

    /** A chat plugin may resolve what a player typed, on the server thread. */
    @ParameterizedTest
    @ValueSource(strings = {"_", "1", "-", "1_", "-1"})
    void aLongTextIsMatchedQuickly(String repeated) {
        PlaceholderMethod four = method("four");
        PlaceholderMethod numbers = method("numbers");
        String text = repeated.repeat(2_000);
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            assertThat(four.match("four_" + text)).isNull();
            assertThat(numbers.match(text)).isNull();
        });
    }

    /** The reference is the pattern that defines the names: the earlier value takes the shortest text that fits. */
    @Test
    void matchesWhatThePatternDescribes() {
        List<String> names = List.of("fixed", "text", "number", "after", "before", "textNumber", "numberText", "mixed",
                "close", "doubled");
        List<Pattern> patterns = List.of(pattern("K_a"), pattern(TEXT), pattern(NUMBER), pattern("K_" + TEXT),
                pattern(TEXT + "_K"), pattern(TEXT + "_" + NUMBER), pattern(NUMBER + "_" + TEXT),
                pattern(TEXT + "_" + NUMBER + "_" + TEXT), pattern(NUMBER + "-" + NUMBER + "1" + TEXT),
                pattern(TEXT + "__" + TEXT + "_" + TEXT));
        Random random = new Random(2188);
        for (int index = 0; index < names.size(); index++) {
            PlaceholderMethod method = method(names.get(index));
            int matched = 0;
            for (int count = 0; count < 30_000; count++) {
                String requested = randomText(random);
                Matcher expected = patterns.get(index).matcher(requested);
                Object[] actual = method.match(requested);
                if (expected.matches()) {
                    matched++;
                    assertThat(actual).as("%s in '%s'", names.get(index), requested).isNotNull();
                    for (int value = 0; value < actual.length; value++) {
                        String text = expected.group(value + 1);
                        Object number = actual[value] instanceof Integer ? (Object) Integer.valueOf(text)
                                : actual[value] instanceof Long ? (Object) Long.valueOf(text) : text;
                        assertThat(actual[value]).as("%s in '%s'", names.get(index), requested).isEqualTo(number);
                    }
                } else {
                    assertThat(actual).as("%s in '%s'", names.get(index), requested).isNull();
                }
            }
            assertThat(matched).as(names.get(index)).isPositive();
        }
    }

    private static Pattern pattern(String regex) {
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    }

    /** Includes a line break, an Arabic digit, and the Kelvin sign, which is a k in other letter cases than ASCII. */
    private static String randomText(Random random) {
        String alphabet = random.nextBoolean() ? "k1-_a" : "aAbkK_--123+\n\u0663\u212A";
        return random.ints(random.nextInt(9), 0, alphabet.length())
                .collect(StringBuilder::new, (text, at) -> text.append(alphabet.charAt(at)), StringBuilder::append)
                .toString();
    }
}
