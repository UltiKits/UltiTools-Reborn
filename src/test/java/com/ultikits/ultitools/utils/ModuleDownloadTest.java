package com.ultikits.ultitools.utils;

import static com.ultikits.ultitools.text.Arg.string;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;

import java.io.File;
import java.io.IOException;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.ultikits.ultitools.stub.StubCatalogue;
import com.ultikits.ultitools.text.internal.FrameworkMessages;

/**
 * A staged update becomes the module that loads at the next start, so its download is verified
 * exactly like an install (plan 22-18, D-28).
 */
@DisplayName("the staged update download is verified like an install")
class ModuleDownloadTest {

    @TempDir
    File tempDir;

    @AfterEach
    void tearDown() {
        PluginInstallUtils.resetBaseUrl();
    }

    @Test
    @DisplayName("a matching JAR is written under its final name and no .part survives")
    void matchingJar_isWritten() throws IOException {
        try (StubCatalogue catalogue = StubCatalogue.start()) {
            PluginInstallUtils.setBaseUrlForTesting(catalogue.baseUrl());
            CatalogueClient.Version version = CatalogueClient.version("demo", StubCatalogue.VERSION);

            PluginInstallUtils.moduleDownload().downloadVerified(CatalogueClient.absoluteDownloadUrl(version.downloadUrl()),
                    version, "demo-1.1.jar", tempDir);

            assertThat(new File(tempDir, "demo-1.1.jar")).exists();
            assertThat(new File(tempDir, "demo-1.1.jar.part")).doesNotExist();
        }
    }

    @Test
    @DisplayName("a tampered JAR throws and leaves nothing behind")
    void tamperedJar_isRefused() throws IOException {
        Logger logger = mock(Logger.class);
        ModuleDownload download = new ModuleDownload(logger, (key, args) -> {
            assertThat(key).isEqualTo(UtilsKeys.INSTALL_REASON_INTEGRITY_FAILED);
            assertThat(args).containsExactly(string("module", "demo-1.1.jar"), string("version", StubCatalogue.VERSION));
            return "injected integrity failure";
        });
        try (StubCatalogue catalogue = StubCatalogue.start()) {
            catalogue.mode(StubCatalogue.Mode.TAMPER_HASH);
            PluginInstallUtils.setBaseUrlForTesting(catalogue.baseUrl());
            CatalogueClient.Version version = CatalogueClient.version("demo", StubCatalogue.VERSION);
            String url = CatalogueClient.absoluteDownloadUrl(version.downloadUrl());

            assertThatThrownBy(() -> download.downloadVerified(url, version, "demo-1.1.jar", tempDir))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("hash mismatch");

            assertThat(new File(tempDir, "demo-1.1.jar")).doesNotExist();
            assertThat(new File(tempDir, "demo-1.1.jar.part")).doesNotExist();
            verify(logger).log(Level.SEVERE, "injected integrity failure");
        }
    }

    @Test
    void facadeFactoryRendersOnlyWhenTheFailureLineIsRequested() {
        try (var messages = mockStatic(FrameworkMessages.class)) {
            ModuleDownload download = PluginInstallUtils.moduleDownload();
            messages.verifyNoInteractions();

            messages.when(() -> FrameworkMessages.plain(UtilsKeys.INSTALL_REASON_INTEGRITY_FAILED,
                    string("module", "demo"), string("version", "1.1"))).thenReturn("current catalogue text");
            assertThat(download.failureLine("demo", "1.1", VerifiedDownload.Kind.HASH_MISMATCH))
                    .isEqualTo("current catalogue text");
        }
    }
}
