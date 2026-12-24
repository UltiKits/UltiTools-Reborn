package org.example.ultitools.demo;

import org.junit.jupiter.api.Test;

import com.ultikits.ultitools.testkit.text.CatalogueAssertions;

class MessageFilesTest {
    @Test
    void messageFilesAgree() {
        CatalogueAssertions.of(DemoModule.class).requireLocales("en", "zh")
                .sameKeysInEveryLocale().sameArgumentsInEveryLocale().everyValueParses();
    }
}
