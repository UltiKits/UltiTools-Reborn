package com.ultikits.ultitools.testkit.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.JarURLConnection;

import org.bukkit.Bukkit;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

class RegistryDependencyJarIT {
    @Test
    void mockBukkitBootsWithRegistryMappingFromTheTestKitJar() throws Exception {
        var resource = MockBukkit.class.getResource("/registries/registry_key_class_relation.json");
        assertThat(resource).isNotNull();
        assertThat(resource.openConnection()).isInstanceOfSatisfying(JarURLConnection.class, connection ->
                assertThat(connection.getJarFileURL()).isEqualTo(FrameworkBoot.class.getProtectionDomain().getCodeSource().getLocation()));
        var server = MockBukkit.mock();
        try {
            // Server startup loads the class mapping, including the Paper keys missing upstream.
            assertThat(Bukkit.getServer()).isSameAs(server);
        } finally {
            MockBukkit.unmock();
        }
    }
}
