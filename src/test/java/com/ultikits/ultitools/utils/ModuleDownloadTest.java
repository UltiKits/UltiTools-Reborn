package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.File;
import java.io.IOException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.ultikits.ultitools.stub.StubCatalogue;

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

            ModuleDownload.downloadVerified(CatalogueClient.absoluteDownloadUrl(version.downloadUrl()),
                    version, "demo-1.1.jar", tempDir);

            assertThat(new File(tempDir, "demo-1.1.jar")).exists();
            assertThat(new File(tempDir, "demo-1.1.jar.part")).doesNotExist();
        }
    }

    @Test
    @DisplayName("a tampered JAR throws and leaves nothing behind")
    void tamperedJar_isRefused() throws IOException {
        try (StubCatalogue catalogue = StubCatalogue.start()) {
            catalogue.mode(StubCatalogue.Mode.TAMPER_HASH);
            PluginInstallUtils.setBaseUrlForTesting(catalogue.baseUrl());
            CatalogueClient.Version version = CatalogueClient.version("demo", StubCatalogue.VERSION);
            String url = CatalogueClient.absoluteDownloadUrl(version.downloadUrl());

            assertThatThrownBy(() -> ModuleDownload.downloadVerified(url, version, "demo-1.1.jar", tempDir))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("hash mismatch");

            assertThat(new File(tempDir, "demo-1.1.jar")).doesNotExist();
            assertThat(new File(tempDir, "demo-1.1.jar.part")).doesNotExist();
        }
    }
}
