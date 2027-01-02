package com.ultikits.ultitools.buildtools;

import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.assertj.core.api.Assertions.assertThat;

import com.ultikits.ultitools.stub.OlderMockBukkit;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import io.papermc.paper.registry.RegistryKey;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.jar.JarFile;
import org.bukkit.Bukkit;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.registry.RegistryAccessMock;

/**
 * Covers MockBukkit 4.123.0's missing WorldClock/Timeline class mappings on Paper 26.3.
 * The test-only resource retains its other mappings; remove it when upstream ships both entries.
 */
class MockBukkitRegistryCompatibilityTest {
    private static final String RESOURCE = "registries/registry_key_class_relation.json";

    @Test
    void registryClassMappingCoversEveryPaperKey() throws Exception {
        try (InputStream input = RegistryAccessMock.class.getResourceAsStream("/" + RESOURCE)) {
            assertThat(input).isNotNull();
            JsonObject mapping = JsonParser.parseReader(
                    new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonObject();
            for (Field field : RegistryKey.class.getFields()) {
                if (field.getType() != RegistryKey.class) {
                    continue;
                }
                RegistryKey<?> key = (RegistryKey<?>) field.get(null);
                Type valueType = ((ParameterizedType) field.getGenericType()).getActualTypeArguments()[0];
                if (valueType instanceof ParameterizedType) {
                    valueType = ((ParameterizedType) valueType).getRawType();
                }
                String name = key.key().asString();
                assertThat(mapping.has(name)).as("mapping for Paper registry %s", name).isTrue();
                assertThat(mapping.get(name).getAsString()).isEqualTo(((Class<?>) valueType).getName());
            }
        }
    }

    @Test
    void shadowMappingAddsOnlyMappingsNotYetProvidedByMockBukkit() throws Exception {
        assumeFalse(OlderMockBukkit.inUse(), "The shadow belongs to the newest MockBukkit");
        Path upstreamJar = Path.of(RegistryAccessMock.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        try (JarFile jar = new JarFile(upstreamJar.toFile());
             InputStream upstream = jar.getInputStream(jar.getJarEntry(RESOURCE));
             InputStream shadow = getClass().getResourceAsStream("/" + RESOURCE)) {
            JsonObject upstreamMapping = JsonParser.parseString(new String(upstream.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
            JsonObject shadowMapping = JsonParser.parseString(new String(shadow.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
            assertThat(upstreamMapping.has("minecraft:world_clock") && upstreamMapping.has("minecraft:timeline"))
                    .as("MockBukkit now supplies both mappings; remove the test-only shadow %s", RESOURCE)
                    .isFalse();
            JsonObject unchanged = shadowMapping.deepCopy();
            for (String key : new String[]{"minecraft:world_clock", "minecraft:timeline"}) {
                if (!upstreamMapping.has(key)) {
                    unchanged.remove(key);
                }
            }
            assertThat(unchanged).as("unrelated registry mappings must come from the pinned MockBukkit JAR").isEqualTo(upstreamMapping);
        }
    }

    @Test
    void mockBukkitStartsWithThePinnedPaperRegistrySet() {
        MockBukkitHelper.ensureCleanState();
        ServerMock server = MockBukkit.mock();
        try {
            assertThat(Bukkit.getServer()).isSameAs(server);
            assertThat(server.getRegistry(org.bukkit.Fluid.class)).isNotNull();
        } finally {
            MockBukkit.unmock();
        }
    }
}
