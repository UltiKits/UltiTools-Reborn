package com.ultikits.ultitools.config.convert;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.common.reflect.TypeToken;
import java.lang.reflect.Type;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Enum names in any case and with surrounding spaces (#1858). */
class EnumNameConversionTest {
    private static final ConverterRegistry REGISTRY = ConverterRegistry.framework();

    @ParameterizedTest
    @ValueSource(strings = {"BOTH", "both", "Both", " both ", "BOTH\t"})
    void aNameMatchesIgnoringCaseAndSurroundingSpaces(String text) throws Exception {
        assertThat(this.<Object>read(text, Mode.class)).isEqualTo(Mode.BOTH);
    }

    @Test
    void theDefaultLocaleDoesNotAffectMatching() throws Exception {
        Locale previous = Locale.getDefault();
        Locale.setDefault(Locale.forLanguageTag("tr"));
        try {
            assertThat(this.<Object>read("title", Mode.class)).isEqualTo(Mode.TITLE);
        } finally {
            Locale.setDefault(previous);
        }
    }

    @Test
    void anExactNameWinsAndANameThatFitsSeveralConstantsIsRefused() throws Exception {
        assertThat(this.<Object>read("on", Twins.class)).isEqualTo(Twins.on);
        assertThat(this.<Object>read("ON", Twins.class)).isEqualTo(Twins.ON);
        assertThatThrownBy(() -> read("On", Twins.class)).isInstanceOf(ConversionException.class)
                .hasMessageContaining("accepted values: ON, on");
    }

    @Test
    void aRefusalListsTheAcceptedValuesUpToALimit() {
        assertThatThrownBy(() -> read("boht", Mode.class)).isInstanceOf(ConversionException.class)
                .hasMessageContaining("Unknown enum name boht; accepted values: CHAT, TITLE, BOTH")
                .hasMessageNotContaining("more");
        assertThatThrownBy(() -> read("not a material", Material.class)).isInstanceOf(ConversionException.class)
                .hasMessageContaining(" and " + (Material.values().length - 20) + " more");
        assertThatThrownBy(() -> read(1, Mode.class)).isInstanceOf(ConversionException.class)
                .hasMessageContaining("Expected a named concrete enum");
    }

    @Test
    void enumMapKeysKeepTheSpellingTheFileUses() throws Exception {
        Type type = new TypeToken<Map<Mode, Integer>>() { }.getType();
        Map<String, Object> plain = new LinkedHashMap<>(Map.of("both", 1));
        Map<Mode, Integer> read = read(plain, type);
        assertThat(read).containsExactly(Map.entry(Mode.BOTH, 1));
        assertThat(REGISTRY.toPlainResult(read, type, "f.yml", List.of("k"), null, plain).value()).isEqualTo(plain);
    }

    private <T> T read(Object plain, Type type) throws ConversionException {
        ConversionResult<T> result = REGISTRY.fromPlainResult(plain, type, "f.yml", List.of("k"));
        assertThat(result.failures()).isEmpty();
        return result.value();
    }

    enum Mode { CHAT, TITLE, BOTH }

    enum Twins { ON, on }
}
