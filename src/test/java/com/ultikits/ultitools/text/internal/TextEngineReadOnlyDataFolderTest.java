package com.ultikits.ultitools.text.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.ultikits.ultitools.text.MessageKey;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TextEngineReadOnlyDataFolderTest {
    @Test
    void keepsBundledTextsAndWarnsOnceWhenReferencesCannotBeWritten(@TempDir Path temporary) throws Exception {
        assumeTrue(temporary.getFileSystem().supportedFileAttributeViews().contains("posix"));
        Path source = Files.createDirectory(temporary.resolve("bundle"));
        Path messages = Files.createDirectory(source.resolve("messages"));
        Files.writeString(messages.resolve("en.yml"), "greeting: Hello\n");
        Path overrides = Files.createDirectories(temporary.resolve("data/messages"));
        Path reference = overrides.resolve("reference");
        var permissions = Files.getPosixFilePermissions(overrides);
        List<LogRecord> warnings = new ArrayList<>();
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override public void publish(LogRecord record) {
                if (Level.WARNING.equals(record.getLevel())) {
                    warnings.add(record);
                }
            }
            @Override public void flush() {
                // Records are captured immediately, so there is no buffer to flush.
            }
            @Override public void close() {
                // This in-memory handler owns no resources to close.
            }
        });
        var resolver = new ConfiguredLocaleResolver(() -> "en", () -> "en", logger);

        try (var engine = new TextEngine(resolver, logger)) {
            Files.setPosixFilePermissions(overrides, PosixFilePermissions.fromString("r-x------"));
            assumeFalse(Files.isWritable(overrides), "this user can write despite the read-only permissions");
            var prepared = engine.prepare("sample", "Sample", source.toUri().toURL(), overrides, Locale.ENGLISH);
            engine.publish(prepared, this);
            engine.writeModuleReferences("sample", this);

            var result = engine.messagesFor("sample").render(MessageKey.of("sample", "greeting"), Locale.ENGLISH);
            assertThat(PlainTextComponentSerializer.plainText().serialize(result)).isEqualTo("Hello");
            assertThat(reference).doesNotExist();
            assertThat(warnings).singleElement().satisfies(warning ->
                    assertThat(warning.getMessage()).startsWith(reference.toAbsolutePath() + ": "));
        } finally {
            Files.setPosixFilePermissions(overrides, permissions);
        }
    }
}
