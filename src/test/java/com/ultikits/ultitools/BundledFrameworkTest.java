package com.ultikits.ultitools;

import com.ultikits.ultitools.api.UltiToolsAPI;
import static org.assertj.core.api.Assertions.assertThat;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class BundledFrameworkTest {
    abstract static class Host extends UltiTools {
        Host() { super(null); }
        @Override public abstract File getFile();
    }

    @Test
    void identifiesPluginInOwnJar(@TempDir Path dir) throws IOException {
        Path jar = dir.resolve("example.jar");
        try (var out = new JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new JarEntry("plugin.yml"));
            out.write("name: ExamplePlugin\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        Host host = mock(Host.class);
        Logger logger = mock(Logger.class);
        when(host.getFile()).thenReturn(jar.toFile());
        when(host.getLogger()).thenReturn(logger);
        doThrow(IllegalStateException.class).when(host).saveDefaultConfig();
        doCallRealMethod().when(host).onLoad();
        assertThrows(IllegalStateException.class, host::onLoad);
        verify(logger).severe(argThat((String text) -> text.contains("ExamplePlugin") && text.contains("provided")));
    }

    @Test
    void connectDiagnosesSameCodeSource() {
        var plugin = mock(UltiTools.class);
        var failure = assertThrows(IllegalStateException.class,
                () -> UltiToolsAPI.connect(plugin));
        assertThat(failure).hasMessageContainingAll("provided", "compileOnly");
    }
}
