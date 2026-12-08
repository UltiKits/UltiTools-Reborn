package com.ultikits.ultitools.text.internal;

import com.ultikits.ultitools.text.LocaleResolver;
import java.util.logging.Logger;

public final class TextEngineFixture {
    private TextEngineFixture() { }

    public static TextEngine withLoader(LocaleResolver resolver, Logger logger, CatalogueLoader loader) {
        return new TextEngine(resolver, logger, loader);
    }
}
