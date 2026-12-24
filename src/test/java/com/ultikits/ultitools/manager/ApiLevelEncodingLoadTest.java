package com.ultikits.ultitools.manager;

import static com.ultikits.ultitools.exceptions.DiagnosticAssertions.assertDiagnostic;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.utils.TestHelper;

/** Module loading on frameworks of given versions, read from the bundled {@code env.yml} (UltiKits/UltiTools-Reborn#1462). */
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class ApiLevelEncodingLoadTest {

    @ParameterizedTest(name = "{0} ({1}); a module declaring {2} loads: {3}")
    @CsvSource({
            "7.8.0, 780, 780, true",
            "7.8.0, 780, 71000, false",
            "7.9.9, 799, 71000, false",
            "7.10.0, 71000, 799, true",
            "7.10.0, 71000, 71000, true",
            "7.10.0, 71000, 80000, false",
            "7.10.0-SNAPSHOT, 71000, 71000, true",
            "7.99.99, 79999, 80000, false",
            "8.0.0, 80000, 71000, true",
            "8.0.0, 80000, 79999, true",
    })
    void frameworkVersionDecidesWhetherTheModuleLoads(String version, int running, int declared, boolean loads) {
        TestHelper.mockUltiToolsVersion(version, null);
        UltiToolsPlugin module = mock(UltiToolsPlugin.class);
        when(module.getPluginName()).thenReturn("Probe");
        when(module.getMinUltiToolsVersion()).thenReturn(declared);
        Logger logger = mock(Logger.class);
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getLogger).thenReturn(logger);
            assertThat(PluginManager.moduleRegistration().isUltiToolsVersionCompatible(declared, module)).isEqualTo(loads);
        }
        if (loads) {
            Mockito.verifyNoInteractions(logger);
        } else {
            ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
            Mockito.verify(logger).log(Mockito.eq(Level.WARNING), message.capture());
            assertDiagnostic(message.getValue(), ErrorCode.MODULE_API_LEVEL_TOO_HIGH,
                    "Probe", Integer.toString(declared), Integer.toString(running));
        }
    }
}
