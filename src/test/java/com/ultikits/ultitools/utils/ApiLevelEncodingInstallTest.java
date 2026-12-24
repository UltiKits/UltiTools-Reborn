package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.ultikits.ultitools.stub.StubCatalogue;

/**
 * {@code /upm install} on frameworks of given versions, from the bundled {@code env.yml} to the
 * catalogue request and the check of the downloaded JAR (UltiKits/UltiTools-Reborn#1462).
 */
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class ApiLevelEncodingInstallTest {

    @TempDir
    Path serverRoot;

    private File modules;
    private StubCatalogue catalogue;

    @BeforeEach
    void setUp() throws IOException {
        modules = ModuleFileTransactions.modulesFolder(dataFolder());
        Files.createDirectories(modules.toPath());
        catalogue = StubCatalogue.start();
        PluginInstallUtils.setBaseUrlForTesting(catalogue.baseUrl());
    }

    @AfterEach
    void tearDown() {
        PluginInstallUtils.resetBaseUrl();
        catalogue.close();
    }

    private File dataFolder() {
        return serverRoot.resolve("plugins").resolve("UltiTools").toFile();
    }

    // 7.7.10 has no level, so /upm uses the floor there: it refuses more, never less.
    @ParameterizedTest(name = "{0} sends {1}; a module declaring {2} installs: {3}")
    @CsvSource({
            "7.7.10, 700, 780, false",
            "7.7.10, 700, 80000, false",
            "7.8.0, 780, 71000, false",
            "7.9.9, 799, 799, true",
            "7.9.9, 799, 71000, false",
            "7.10.0, 71000, 700, true",
            "7.10.0, 71000, 799, true",
            "7.10.0, 71000, 71000, true",
            "7.10.0, 71000, 71001, false",
            "7.10.0, 71000, 80000, false",
            "7.10.0-SNAPSHOT, 71000, 71000, true",
            "7.99.99, 79999, 80000, false",
            "8.0.0, 80000, 71000, true",
            "8.0.0, 80000, 79999, true",
            "8.0.0, 80000, 80000, true",
    })
    void frameworkVersionDecidesTheRequestAndTheInstall(String version, String sent, String declared, boolean installs)
            throws IOException {
        TestHelper.mockUltiToolsVersion(version, mock -> when(mock.getDataFolder()).thenReturn(dataFolder()));
        catalogue.jar(StubCatalogue.moduleJar("Demo", StubCatalogue.VERSION, "demo", declared));

        PluginInstallUtils.PendingResult result = PluginInstallUtils.installReporting("demo", null);

        assertThat(catalogue.requests()).filteredOn(request -> request.path().endsWith("/versions"))
                .isNotEmpty()
                .allSatisfy(request -> assertThat(request.query().split("&"))
                        .contains("apiLevel=" + sent, "minApiLevel=700"));
        assertThat(result.queued()).isEqualTo(installs);
        if (installs) {
            assertThat(PendingTestValues.stagedJar(modules, "demo-1.1.0.jar")).exists();
        } else {
            assertThat(result.replies().getLast().key()).isEqualTo(UpmKeys.INSTALL_REFUSED_JAR_LEVEL_REFUSED);
            assertThat(modules).isEmptyDirectory();
        }
    }
}
