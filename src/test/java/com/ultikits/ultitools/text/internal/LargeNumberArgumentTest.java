package com.ultikits.ultitools.text.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.FixedLocaleResolver;
import com.ultikits.ultitools.text.Messages;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.logging.Logger;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class LargeNumberArgumentTest {
    private static final List<Locale> VIEWERS = List.of(Locale.US, Locale.CHINA);
    private final List<String> warnings = new ArrayList<>();
    private TextEngine engine;
    private Messages messages;

    @BeforeEach void setUp() {
        Logger logger = Logger.getAnonymousLogger();
        logger.setFilter(record -> {
            warnings.add(record.getMessage());
            return false;
        });
        engine = new TextEngine(new FixedLocaleResolver(Locale.ENGLISH, Optional.empty()), logger);
        engine.publish(new Catalogue.Builder("shop", Locale.ENGLISH)
                .put(Locale.ENGLISH, "plain", "<n>").put(Locale.CHINESE, "plain", "<n>")
                .put(Locale.ENGLISH, "pattern", "<n:'#,##0.00'>").put(Locale.CHINESE, "pattern", "<n:'#,##0.00'>")
                .put(Locale.ENGLISH, "named", "<n:'en-US':'#,##0.00'>").put(Locale.CHINESE, "named", "<n:'en-US':'#,##0.00'>")
                .put(Locale.ENGLISH, "choice", "<n:choice:'0#none|1<<n> coins'>")
                .put(Locale.CHINESE, "choice", "<n:choice:'0#无|1<<n> 枚'>").build(), this);
        messages = engine.messagesFor("shop");
    }

    @AfterEach void tearDown() { engine.close(); }

    @ParameterizedTest
    @CsvSource({"1e400, 1E+400", "-1e400, -1E+400", "12.5e400, 1.25E+401", "1e309, 1E+309",
        "1e999999999, 1E+999999999", "-1e999999999, -1E+999999999"})
    @Timeout(value = 10, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void moreThan309DigitsUseScientificNotation(BigDecimal value, String expected) {
        assertScientific(value, expected);
    }

    @Test void moreThan309WrittenDigitsUseScientificNotation() {
        assertScientific(new BigDecimal("1" + "0".repeat(399)), "1." + "0".repeat(308) + "E+399");
        assertScientific(new BigDecimal("9".repeat(310) + ".5"), "1." + "0".repeat(308) + "E+310");
    }

    @ParameterizedTest
    @CsvSource({"1e400, 1E+400", "1e999999999, 1E+999999999"})
    @Timeout(value = 10, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void choiceShowsTheSameNumberInsideTheSelectedText(BigDecimal value, String expected) {
        assertThat(render("choice", Locale.US, value)).isEqualTo(expected + " coins");
        assertThat(render("choice", Locale.CHINA, value)).isEqualTo(expected + " 枚");
        assertThat(warnings).isEmpty();
    }

    @Test void upTo309DigitsKeepEveryDigit() {
        String grouped = "999" + ",999".repeat(102);
        BigDecimal largest = new BigDecimal("9".repeat(309));
        for (Locale viewer : VIEWERS) {
            assertThat(render("plain", viewer, largest)).isEqualTo(grouped);
            assertThat(render("plain", viewer, largest.negate())).isEqualTo("-" + grouped);
            assertThat(render("pattern", viewer, largest.add(new BigDecimal("0.25")))).isEqualTo(grouped + ".25");
            assertThat(render("plain", viewer, new BigDecimal("1e308"))).isEqualTo("100" + ",000".repeat(102));
        }
        assertThat(warnings).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0e400", "1e-400", "0e999999999", "1e-999999999"})
    @Timeout(value = 10, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void zeroAndSmallNumbersStayZero(BigDecimal value) {
        for (Locale viewer : VIEWERS) {
            assertThat(render("plain", viewer, value)).isEqualTo("0");
            assertThat(render("pattern", viewer, value)).isEqualTo("0.00");
        }
    }

    @Test void otherNumberTypesAreUnchanged() {
        for (Number value : List.of(BigInteger.TEN.pow(400), Double.MAX_VALUE, Double.POSITIVE_INFINITY, Long.MAX_VALUE)) {
            for (Locale viewer : VIEWERS) {
                assertThat(render("plain", viewer, value))
                        .isEqualTo(NumberFormat.getNumberInstance(viewer).format(value));
            }
        }
    }

    private void assertScientific(BigDecimal value, String expected) {
        for (Locale viewer : VIEWERS) {
            for (String key : List.of("plain", "pattern", "named")) {
                assertThat(render(key, viewer, value)).as("%s %s", key, viewer).isEqualTo(expected);
            }
        }
        assertThat(warnings).isEmpty();
    }

    private String render(String key, Locale viewer, Number value) {
        return PlainTextComponentSerializer.plainText()
                .serialize(messages.render(messages.key(key), viewer, Arg.number("n", value)));
    }
}
