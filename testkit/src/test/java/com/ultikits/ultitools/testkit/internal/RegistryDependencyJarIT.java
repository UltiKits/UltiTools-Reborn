package com.ultikits.ultitools.testkit.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.JarURLConnection;
import java.nio.file.Path;

import org.bukkit.Bukkit;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

@SuppressWarnings("PMD.ClassNamingConventions") // Failsafe runs this after packaging the test kit JAR.
class RegistryDependencyJarIT {
    @Test
    void mockBukkitBootsWithRegistryMappingFromTheTestKitJar() throws Exception {
        var resource = MockBukkit.class.getResource("/" + FrameworkBoot.REGISTRY_MAPPING);
        var kit = FrameworkBoot.class.getProtectionDomain().getCodeSource().getLocation();
        FrameworkBoot.requireKitRegistryMapping(resource, Path.of(kit.toURI()));
        assertThat(resource).isNotNull();
        assertThat(resource.openConnection()).isInstanceOfSatisfying(JarURLConnection.class, connection ->
                assertThat(connection.getJarFileURL()).isEqualTo(kit));
        var server = MockBukkit.mock();
        try {
            // Server startup loads the class mapping, including the Paper keys missing upstream.
            assertThat(Bukkit.getServer()).isSameAs(server);
        } finally {
            MockBukkit.unmock();
        }
    }
}
