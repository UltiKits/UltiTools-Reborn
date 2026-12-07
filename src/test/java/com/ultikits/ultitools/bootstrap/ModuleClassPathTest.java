package com.ultikits.ultitools.bootstrap;

import com.ultikits.ultitools.exceptions.ErrorCode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.io.File;
import java.io.FileFilter;
import java.net.MalformedURLException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static com.ultikits.ultitools.exceptions.DiagnosticAssertions.assertDiagnostic;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ModuleClassPathTest {
    @TempDir Path temporary;

    @Test
    void invalidModuleJar_warnsAndLeavesOtherJarOnClassPath() throws Exception {
        Path invalid = Files.writeString(temporary.resolve("invalid.jar"), "not a JAR");
        Path good = jar("survivor.jar", "Survivor");
        Logger logger = Logger.getLogger("UltiTools");
        Handler handler = mock(Handler.class);
        logger.addHandler(handler);
        try {
            assertThat(ModuleClassPath.collectModuleJarUrls(temporary.toFile())).containsExactly(good.toUri().toURL());
            LogRecord warning = onlyWarning(handler);
            assertThat(warning.getThrown()).isNull();
            assertDiagnostic(warning.getMessage(), ErrorCode.MODULE_JAR_INVALID, invalid.getFileName().toString());
        } finally {
            logger.removeHandler(handler);
        }
    }

    @Test
    void malformedModuleUrl_warnsWithOriginalExceptionAndLeavesOtherJarOnClassPath() throws Exception {
        Path bad = jar("bad-url.jar", "BadUrl");
        Path good = jar("survivor.jar", "Survivor");
        File malformed = new File(bad.toString()) {
            @Override
            public URI toURI() {
                // A valid URI with an unsupported scheme makes toURL() throw, with no network access.
                return URI.create("fixture-unknown:/bad-url.jar");
            }
        };
        File directory = mock(File.class);
        when(directory.exists()).thenReturn(true);
        when(directory.listFiles(any(FileFilter.class))).thenReturn(new File[] {malformed, good.toFile()});
        Logger logger = Logger.getLogger("UltiTools");
        Handler handler = mock(Handler.class);
        logger.addHandler(handler);
        try {
            assertThat(ModuleClassPath.collectModuleJarUrls(directory)).containsExactly(good.toUri().toURL());
            LogRecord warning = onlyWarning(handler);
            assertThat(warning.getThrown()).isExactlyInstanceOf(MalformedURLException.class)
                    .hasMessageContaining("fixture-unknown");
            assertDiagnostic(warning.getMessage(), ErrorCode.MODULE_JAR_CLASSPATH_FAILED, bad.getFileName().toString());
        } finally {
            logger.removeHandler(handler);
        }
    }

    @Test
    void malformedModuleUrlWithoutMessageNamesTheException() throws Exception {
        Path bad = jar("no-url-message.jar", "NoUrlMessage");
        URI uri = mock(URI.class);
        when(uri.toURL()).thenThrow(new MalformedURLException());
        File malformed = new File(bad.toString()) {
            @Override public URI toURI() { return uri; }
        };
        File directory = mock(File.class);
        when(directory.exists()).thenReturn(true);
        when(directory.listFiles(any(FileFilter.class))).thenReturn(new File[] {malformed});
        Logger logger = Logger.getLogger("UltiTools");
        Handler handler = mock(Handler.class);
        logger.addHandler(handler);
        try {
            assertThat(ModuleClassPath.collectModuleJarUrls(directory)).isEmpty();
            assertDiagnostic(onlyWarning(handler).getMessage(), ErrorCode.MODULE_JAR_CLASSPATH_FAILED,
                    bad.getFileName().toString(), MalformedURLException.class.getName());
        } finally {
            logger.removeHandler(handler);
        }
    }

    private Path jar(String fileName, String module) throws Exception {
        return BootstrapFixtures.jar(temporary.resolve(fileName), BootstrapFixtures.descriptor(module, null), Map.of());
    }

    private static LogRecord onlyWarning(Handler handler) {
        ArgumentCaptor<LogRecord> record = ArgumentCaptor.forClass(LogRecord.class);
        verify(handler).publish(record.capture());
        assertThat(record.getValue().getLevel()).isEqualTo(Level.WARNING);
        return record.getValue();
    }
}
