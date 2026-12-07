package com.ultikits.ultitools.config.convert;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mockStatic;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;

import java.util.Set;

public final class ConverterDiscoveryStubs {
    private ConverterDiscoveryStubs() {
        throw new AssertionError("Test fixture utility class");
    }

    public static void prepareConverters(UltiToolsPlugin module, String scanPackage, Class<?>... types) {
        try (var scanner = mockStatic(ConfigSourceScan.class)) {
            scanner.when(() -> ConfigSourceScan.scanAnnotatedClasses(eq(ConfigConverterFor.class), eq(scanPackage),
                    any(), any(), anyString())).thenReturn(Set.of(types));
            ConverterRegistry.prepareModule(module, new String[]{scanPackage}, module.getClass().getClassLoader());
        }
    }
}
