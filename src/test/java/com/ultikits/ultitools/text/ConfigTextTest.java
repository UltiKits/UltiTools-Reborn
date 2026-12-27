package com.ultikits.ultitools.text;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ConfigTextTest {
    private static final MessageKey JOIN = MessageKey.of("home", "join");

    @Test void keepsWhatTheOperatorWroteAndCollectsTheValues() {
        ConfigText text = ConfigText.of("&aHi {player} {days}");
        Text filled = text.with(Arg.string("player", "Alex"));
        Text twice = ((ConfigText) filled).with(Arg.number("days", 3));

        assertThat(text.args()).isEmpty();
        assertThat(twice).isEqualTo(text.with(Arg.string("player", "Alex"), Arg.number("days", 3)))
                .hasToString("&aHi {player} {days}")
                .isInstanceOfSatisfying(ConfigText.class, config -> assertThat(config.raw()).isEqualTo(text.raw()));
    }

    @Test void isEqualByTheTextAndTheValues() {
        assertThat(ConfigText.of("a")).isEqualTo(ConfigText.of("a")).hasSameHashCodeAs(ConfigText.of("a"))
                .isNotEqualTo(ConfigText.of("b")).isNotEqualTo(ConfigText.of("a").with(Arg.number("n", 1)))
                .isNotEqualTo(Text.plain("a"));
        assertThat(ConfigText.of("a").with(Arg.number("n", 1))).isEqualTo(ConfigText.of("a").with(Arg.number("n", 1)))
                .hasSameHashCodeAs(ConfigText.of("a").with(Arg.number("n", 1)))
                .isNotEqualTo(ConfigText.of("a").with(Arg.number("n", 2)));
    }

    @Test void refusesTwoValuesOfOneNameAndNulls() {
        ConfigText text = ConfigText.of("a");
        ConfigText filled = (ConfigText) text.with(Arg.number("n", 1));
        assertThatIllegalArgumentException().isThrownBy(() -> text.with(Arg.number("n", 1), Arg.number("n", 2)));
        assertThatIllegalArgumentException().isThrownBy(() -> filled.with(Arg.number("n", 2)));
        assertThatIllegalArgumentException().isThrownBy(() -> filled.orMessage(JOIN, Arg.number("n", 2)));
        assertThatNullPointerException().isThrownBy(() -> ConfigText.of(null));
        assertThatNullPointerException().as("also when the text is not blank").isThrownBy(() -> text.orMessage(null));
        assertThatNullPointerException().isThrownBy(() -> text.with((Arg) null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "\n"})
    void aBlankTextGivesTheMessageWithTheSameValues(String blank) {
        ConfigText text = (ConfigText) ConfigText.of(blank).with(Arg.number("n", 1));
        assertThat(text.orMessage(JOIN, Arg.string("player", "Alex")))
                .isEqualTo(Text.of(JOIN, Arg.number("n", 1), Arg.string("player", "Alex")));
        assertThat(ConfigText.of("x").orMessage(JOIN, Arg.number("n", 1))).isEqualTo(ConfigText.of("x").with(Arg.number("n", 1)));
    }
}
