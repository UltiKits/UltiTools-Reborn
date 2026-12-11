package com.ultikits.ultitools.abstracts;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ConfigEntitySettingsTest {
    @Test
    void orderedSnapshotComparisonDetectsReorderedNestedMap() {
        Map<String, String> original = new LinkedHashMap<>();
        original.put("first", "one");
        original.put("second", "two");
        Map<String, String> reordered = new LinkedHashMap<>();
        reordered.put("second", "two");
        reordered.put("first", "one");

        assertThat(ConfigEntitySettings.orderedEquals(List.of(original), List.of(new LinkedHashMap<>(original)))).isTrue();
        assertThat(ConfigEntitySettings.orderedEquals(List.of(original), List.of(reordered))).isFalse();
    }
}
