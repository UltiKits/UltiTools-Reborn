package com.ultikits.ultitools.text.internal;

import com.ultikits.ultitools.ui.dialog.layout.LayoutFonts;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

/** Publishes names from operator files, without any network source. */
public final class VanillaNamesFixture {
    private VanillaNamesFixture() {}

    public static AutoCloseable publish(Path root, Map<Locale, String> files) throws Exception {
        Files.createDirectories(root.resolve("custom"));
        for (var file : files.entrySet()) {
            Files.writeString(root.resolve("custom").resolve(VanillaNames.code(file.getKey()) + ".json"), file.getValue());
        }
        var nowhere = new LanguageFiles.Source(URI.create("http://127.0.0.1:1/"), "", address -> false, Duration.ofSeconds(1));
        var names = new VanillaNames(root, "26.3", nowhere, () -> true, LayoutFonts::drawable, System::nanoTime,
                Logger.getAnonymousLogger());
        for (Locale locale : files.keySet()) {
            names.lookup(locale);
        }
        names.awaitIdle();
        VanillaNames.activate(names);
        return names;
    }
}
