package com.ultikits.ultitools.text.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.FixedLocaleResolver;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.Text;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.logging.Logger;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class DurationMessageArgumentTest {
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
        engine.publish(new CatalogueLoader().load(MessageKey.FRAMEWORK_NAMESPACE, Locale.ENGLISH,
                FrameworkKeys.class.getProtectionDomain().getCodeSource().getLocation()).catalogue(), this);
        engine.publish(new Catalogue.Builder("bans", Locale.ENGLISH)
                .put(Locale.ENGLISH, "left", "Banned for <left>.").put(Locale.CHINESE, "left", "封禁 <left>。")
                .put(Locale.GERMAN, "left", "Noch <left>.")
                .put(Locale.ENGLISH, "formatted", "Banned for <left:'d'>.").build(), this);
        messages = engine.messagesFor("bans");
    }

    @AfterEach void tearDown() { engine.close(); }

    @ParameterizedTest
    @CsvSource({
        "PT36H30M, 1 day 12 hours 30 minutes, 1 天 12 小时 30 分钟",
        "PT25H1M1S, 1 day 1 hour 1 minute 1 second, 1 天 1 小时 1 分钟 1 秒",
        "P14D, 14 days, 14 天",
        "PT24H5S, 1 day 5 seconds, 1 天 5 秒",
        "P1234D, '1,234 days', '1,234 天'",
        "PT0S, 0 seconds, 0 秒",
        "PT0.9S, 0 seconds, 0 秒",
        "PT1.9S, 1 second, 1 秒",
        "PT-0.5S, 0 seconds, 0 秒",
        "PT-1M-5.5S, -1 minute 5 seconds, -1 分钟 5 秒",
    })
    void unitsFollowTheViewersLanguage(Duration value, String english, String chinese) {
        assertThat(render("left", Locale.US, value)).isEqualTo("Banned for " + english + ".");
        assertThat(render("left", Locale.CHINA, value)).isEqualTo("封禁 " + chinese + "。");
        assertThat(warnings).isEmpty();
    }

    @Test void theExtremesRenderWithoutOverflow() {
        assertThat(render("left", Locale.US, Duration.ofSeconds(Long.MAX_VALUE, 999_999_999)))
                .isEqualTo("Banned for 106,751,991,167,300 days 15 hours 30 minutes 7 seconds.");
        assertThat(render("left", Locale.US, Duration.ofSeconds(Long.MIN_VALUE)))
                .isEqualTo("Banned for -106,751,991,167,300 days 15 hours 30 minutes 8 seconds.");
    }

    @Test void aLanguageTheFrameworkLacksUsesTheFallbackUnitNames() {
        assertThat(render("left", Locale.GERMANY, Duration.ofHours(2))).isEqualTo("Noch 2 hours.");
    }

    @Test void aFormatArgumentIsReportedAndTheDefaultIsShown() {
        assertThat(render("formatted", Locale.US, Duration.ofMinutes(1))).isEqualTo("Banned for 1 minute.");
        assertThat(warnings).singleElement().asString().startsWith("Invalid format");
    }

    private String render(String path, Locale locale, Duration value) {
        return PlainTextComponentSerializer.plainText().serialize(
                messages.render(Text.of(messages.key(path), Arg.duration("left", value)), locale));
    }
}
