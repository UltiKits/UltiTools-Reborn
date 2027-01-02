package com.ultikits.ultitools.compat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.text.ChoiceFormat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.condition.EnabledForJreRange;
import org.junit.jupiter.api.condition.JRE;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("a choice pattern means on every Java version what it means on Java 25")
class ChoicePatternTest {

    @ParameterizedTest
    @CsvSource(quoteCharacter = '"', value = {
            "0, 0#<n> items|1#<n> item|1<<n> items, <n> items",
            "1, 0#<n> items|1#<n> item|1<<n> items, <n> item",
            "1.5, 0#<n> items|1#<n> item|1<<n> items, <n> items",
            "2, 0#none|2\u2264a #1 \u2264 <b>two</b>, a #1 \u2264 <b>two</b>",
            "-7, -\u221E<less|0#more, less",
            "3, 0#it''s '|' here|5#five, it's | here"})
    void chooses(double number, String pattern, String text) {
        assertThat(ChoicePattern.parse(pattern).format(number)).isEqualTo(text);
    }

    @ParameterizedTest
    @ValueSource(strings = {"#no number", "one#x", "1#a|1#b", "2#a|1#b"})
    void refuses(String pattern) {
        assertThatThrownBy(() -> ChoicePattern.parse(pattern)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @EnabledForJreRange(min = JRE.JAVA_25)
    @ValueSource(strings = {"", "a", "0#", "0#a|", "0#a||1#b", "0#<a>|1<<b>|2\u2264<c>", "'0'#a|1#'|'''|3#''", "0#a|1", "-\u221E#a|\u221E#b"})
    void sameAsJava(String pattern) {
        assertThat(ChoicePattern.parse(pattern)).isEqualTo(new ChoiceFormat(pattern));
    }
}
