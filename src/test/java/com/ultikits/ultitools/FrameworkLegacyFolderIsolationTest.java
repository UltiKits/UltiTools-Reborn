package com.ultikits.ultitools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import com.ultikits.ultitools.bootstrap.UltiToolsBootstrap;
import com.ultikits.ultitools.text.LocaleResolver;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.ModuleContentLedgers;
import com.ultikits.ultitools.utils.PanelReceiverStateExtension;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;
import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.function.ThrowingSupplier;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.plugin.PluginManagerMock;

@ExtendWith({MockBukkitHelper.ServerStateExtension.class, PanelReceiverStateExtension.class})
class FrameworkLegacyFolderIsolationTest {
    @TempDir Path temporary;

    @Test
    void startupDoesNotCreateALegacyFolder() throws Exception {
        PluginDescriptionFile description = description();
        Path data = createDataFolder(description);
        boolean absent = observeStartup(data, description, () -> Files.notExists(data.resolve("lang")));
        assertThat(absent).isTrue();
    }

    @Test
    void startupLeavesAnExistingLegacyFileUntouched() throws Exception {
        PluginDescriptionFile description = description();
        Path data = createDataFolder(description);
        Path legacy = Files.createDirectories(data.resolve("lang")).resolve("zh.json");
        byte[] edited = "{\"Module '%s' reloaded.\":\"operator edit\"}\n".getBytes(StandardCharsets.UTF_8);
        Files.write(legacy, edited);
        Files.setLastModifiedTime(legacy, FileTime.from(Instant.parse("2020-01-01T00:00:00Z")));
        FileTime originalTime = Files.getLastModifiedTime(legacy);

        LegacyFile observed = observeStartup(data, description,
                () -> new LegacyFile(Files.readAllBytes(legacy), Files.getLastModifiedTime(legacy)));
        assertThat(observed.bytes()).isEqualTo(edited);
        assertThat(observed.modified()).isEqualTo(originalTime);
    }

    private record LegacyFile(byte[] bytes, FileTime modified) {}

    private Path createDataFolder(PluginDescriptionFile description) throws Exception {
        Path data = Files.createDirectories(temporary.resolve("plugins")
                .resolve(description.getName() + "-" + description.getVersion()));
        Files.writeString(data.resolve("config.yml"), "language: auto\nfallback-language: zh\n");
        return data;
    }

    private static PluginDescriptionFile description() throws Exception {
        try (var input = Objects.requireNonNull(UltiTools.class.getResourceAsStream("/paper-plugin.yml"))) {
            return new PluginDescriptionFile(input);
        }
    }

    @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
    private static <T> T observeStartup(Path data, PluginDescriptionFile description, ThrowingSupplier<T> observe)
            throws Exception {
        MockBukkitHelper.ensureCleanState();
        var server = MockBukkit.mock();
        var previousLedger = ModuleContentLedgers.current();
        try {
            var directory = PluginManagerMock.class.getDeclaredField("parentTemporaryDirectory");
            directory.setAccessible(true);
            @SuppressWarnings("unchecked")
            var parent = (AtomicReference<File>) directory.get(server.getPluginManager());
            parent.set(data.getParent().toFile());
            var prepared = UltiToolsBootstrap.prepareWithoutPaperContext(data.toFile(), Logger.getAnonymousLogger());
            try (var ignored = prepared.classLoader()) {
                try {
                    var core = assertDoesNotThrow(() -> MockBukkit.loadWith(UltiTools.class, description, prepared));
                    assertThat(core.isEnabled()).isTrue();
                    assertThat(core.getDataFolder()).isEqualTo(data.toFile());
                    assertThat(core.getDependenceManagers().getContext().getBean(LocaleResolver.class).fallback())
                            .isEqualTo(Locale.CHINESE);
                    return assertDoesNotThrow(observe);
                } finally {
                    assertDoesNotThrow(MockBukkit::unmock);
                }
            }
        } finally {
            MockBukkitHelper.safeUnmock();
            ModuleContentLedgers.install(previousLedger);
        }
    }
}
