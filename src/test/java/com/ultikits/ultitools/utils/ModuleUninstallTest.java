package com.ultikits.ultitools.utils;

import static com.ultikits.ultitools.text.Arg.string;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.logging.Logger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.manager.PluginManager;
import com.ultikits.ultitools.text.internal.FrameworkMessages;

class ModuleUninstallTest {
    /** The class this test writes into a fixture JAR: its own, which is a real class file. */
    private static final String FIXTURE_CLASS =
            ModuleUninstallTest.class.getName().replace('.', '/');

    @TempDir
    File dataFolder;

    @Test
    @DisplayName("the code source of a class loaded from a JAR is that JAR, and of one loaded from a directory is nothing")
    void codeSourceOf_readsWhatTheClassWasLoadedFrom() throws Exception {
        ModuleUninstall uninstall = PluginInstallUtils.moduleUninstall();
        // Hermetic: a class written into a JAR here and loaded through a throwaway loader, rather
        // than a library that happens to ship as one on this classpath.
        File jar = new File(dataFolder, "code-source-fixture.jar");
        // The path comes from this class's own getResource, not from input.
        // nosemgrep
        byte[] classFile = Files.readAllBytes(Paths.get(compiledFixture())); // nosemgrep
        try (JarOutputStream out = new JarOutputStream(new FileOutputStream(jar))) {
            out.putNextEntry(new JarEntry(FIXTURE_CLASS + ".class"));
            out.write(classFile);
            out.closeEntry();
        }
        try (java.net.URLClassLoader loader =
                     new java.net.URLClassLoader(new java.net.URL[]{jar.toURI().toURL()}, null)) {
            Class<?> fromJar = loader.loadClass(FIXTURE_CLASS.replace('/', '.'));

            assertThat(uninstall.codeSourceJarOf(fromJar))
                    .as("a class loaded from a JAR names that JAR")
                    .isEqualTo(jar);
        }
        assertThat(uninstall.codeSourceJarOf(ModuleUninstallTest.class))
                .as("an exploded class directory names no JAR, and must not be mistaken for one")
                .isNull();
    }

    @Test
    void uninstallObtainsTheSuppliedFrameworkAndJournalAtUseTime() {
        AtomicReference<UltiTools> current = new AtomicReference<>();
        UltiTools framework = mock(UltiTools.class);
        PluginManager manager = mock(PluginManager.class);
        ModuleFileTransactions journal = mock(ModuleFileTransactions.class);
        when(framework.getPluginManager()).thenReturn(manager);
        when(framework.getDataFolder()).thenReturn(dataFolder);
        var reply = PluginInstallUtils.PendingResult.reply(UpmKeys.UNINSTALL_NOT_FOUND);
        when(journal.queueRemoval(eq("demo"), isNull(), isNull(), any(), eq(List.of()), eq(List.of()), isNull(), eq(false)))
                .thenReturn(reply);

        ModuleUninstall uninstall = new ModuleUninstall(mock(Logger.class), current::get, supplied -> {
            assertThat(supplied).isSameAs(framework);
            return journal;
        }, () -> "injected unavailable message");
        assertThat(uninstall.requestUninstallLocked("demo", null, module -> null).replies())
                .containsExactly(new PluginInstallUtils.PendingReply(UpmKeys.UNINSTALL_NOT_RECORDED,
                        List.of(string("module", "demo"), string("error", "injected unavailable message"))));

        current.set(framework);
        assertThat(uninstall.requestUninstallLocked("demo", null, module -> null)).isSameAs(reply);
    }

    @Test
    void facadeFactoryDoesNotResolveTheFrameworkOrRenderUntilUninstall() {
        try (var singleton = mockStatic(UltiTools.class); var messages = mockStatic(FrameworkMessages.class)) {
            ModuleUninstall uninstall = PluginInstallUtils.moduleUninstall();
            singleton.verifyNoInteractions();
            messages.verifyNoInteractions();

            messages.when(() -> FrameworkMessages.plain(UpmKeys.FRAMEWORK_NOT_RUNNING)).thenReturn("current unavailable message");
            assertThat(uninstall.requestUninstallLocked("demo", null, module -> null).replies())
                    .containsExactly(new PluginInstallUtils.PendingReply(UpmKeys.UNINSTALL_NOT_RECORDED,
                            List.of(string("module", "demo"), string("error", "current unavailable message"))));
            singleton.verify(UltiTools::getInstance);
        }
    }

    /** This test class's own compiled form, which is a real class file to put in a fixture JAR. */
    private static String compiledFixture() throws Exception {
        java.net.URL resource = ModuleUninstallTest.class.getResource(
                "/" + ModuleUninstallTest.class.getName().replace('.', '/') + ".class");
        assertThat(resource).as("the test's own class file must be readable from the class path").isNotNull();
        return Paths.get(resource.toURI()).toString();
    }
}
