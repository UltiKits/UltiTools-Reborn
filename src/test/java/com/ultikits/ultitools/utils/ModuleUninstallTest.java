package com.ultikits.ultitools.utils;

import static com.ultikits.ultitools.text.Arg.string;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isA;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.zip.ZipException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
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
        AtomicInteger frameworkReads = new AtomicInteger();
        UltiTools framework = frameworkWith(mock(PluginManager.class));
        ModuleFileTransactions journal = mock(ModuleFileTransactions.class);
        var reply = PluginInstallUtils.PendingResult.reply(UpmKeys.UNINSTALL_NOT_FOUND);
        when(journal.queueRemoval(eq("demo"), isNull(), isNull(), any(), eq(List.of()), eq(List.of()), isNull(), eq(false)))
                .thenReturn(reply);

        ModuleUninstall uninstall = new ModuleUninstall(mock(Logger.class), () -> {
            frameworkReads.incrementAndGet();
            return current.get();
        }, supplied -> {
            assertThat(supplied).isSameAs(framework);
            return journal;
        }, () -> "injected unavailable message");
        assertThat(uninstall.requestUninstallLocked("demo", null, module -> null).replies())
                .containsExactly(new PluginInstallUtils.PendingReply(UpmKeys.UNINSTALL_NOT_RECORDED,
                        List.of(string("module", "demo"), string("error", "injected unavailable message"))));
        assertThat(frameworkReads).hasValue(1);

        current.set(framework);
        assertThat(uninstall.requestUninstallLocked("demo", null, module -> null)).isSameAs(reply);
        assertThat(frameworkReads).as("one framework lookup per request").hasValue(2);
    }

    @Test
    void uninstallDoesNotLookUpTheJournalWhenAnotherModuleSharesTheJar() throws IOException {
        UltiToolsPlugin target = mock(UltiToolsPlugin.class);
        when(target.getPluginName()).thenReturn("demo");
        UltiToolsPlugin bystander = mock(UltiToolsPlugin.class);
        when(bystander.getPluginName()).thenReturn("bystander");
        PluginManager manager = mock(PluginManager.class);
        when(manager.getPluginList()).thenReturn(List.of(target, bystander));
        UltiTools framework = frameworkWith(manager);
        File sharedJar = new File(dataFolder, "shared.jar");
        try (JarOutputStream archive = new JarOutputStream(Files.newOutputStream(sharedJar.toPath()))) {
            archive.finish();
        }
        Function<UltiTools, ModuleFileTransactions> journals = mock();
        ModuleUninstall uninstall = new ModuleUninstall(mock(Logger.class), () -> framework, journals, () -> "unused");

        assertThatThrownBy(() -> uninstall.requestUninstallLocked("demo", null, module -> sharedJar))
                .isInstanceOf(PluginInstallUtils.UninstallRefusedException.class)
                .hasMessageContaining("is also the JAR module bystander is loaded from");
        verifyNoInteractions(journals);
    }

    @Test
    void uninstallLeavesAModuleFromThePluginsFolderAlone() throws IOException {
        UltiToolsPlugin shop = mock(UltiToolsPlugin.class);
        when(shop.getPluginName()).thenReturn("Shop");
        PluginManager manager = mock(PluginManager.class);
        when(manager.getPluginList()).thenReturn(List.of(shop));
        File installed = new File(dataFolder, "plugins/Shop.jar");
        when(manager.pluginsFolderJar(shop)).thenReturn(installed);
        // A copy that did not start: removing it would not remove the module that runs.
        File folder = ModuleFileTransactions.modulesFolder(dataFolder);
        Files.createDirectories(folder.toPath());
        ModuleUpdateFixtures.moduleJar(new File(folder, "Shop-old.jar"), "Shop", "0.9", "shop");
        UltiTools framework = frameworkWith(manager);
        Function<UltiTools, ModuleFileTransactions> journals = mock();
        ModuleUninstall uninstall = new ModuleUninstall(mock(Logger.class), () -> framework, journals, () -> "unused");

        assertThat(uninstall.requestUninstallLocked("Shop", null, module -> installed).replies())
                .containsExactly(new PluginInstallUtils.PendingReply(UpmKeys.UNINSTALL_IN_PLUGINS_FOLDER,
                        List.of(string("module", "Shop"), string("file", installed.getAbsolutePath()))));
        verifyNoInteractions(journals);
    }

    @Test
    void uninstallReportsAnUnreadableArchiveToTheInjectedLogger() throws IOException {
        File folder = ModuleFileTransactions.modulesFolder(dataFolder);
        Files.createDirectories(folder.toPath());
        File archive = new File(folder, "broken.jar");
        Files.writeString(archive.toPath(), "not a ZIP archive");
        UltiTools framework = frameworkWith(mock(PluginManager.class));
        ModuleFileTransactions journal = mock(ModuleFileTransactions.class);
        var reply = PluginInstallUtils.PendingResult.reply(UpmKeys.UNINSTALL_NOT_FOUND);
        when(journal.queueRemoval(eq("demo"), isNull(), isNull(), any(), eq(List.of()),
                eq(List.of(archive.getAbsolutePath())), isNull(), eq(false))).thenReturn(reply);
        Logger logger = mock(Logger.class);
        ModuleUninstall uninstall = new ModuleUninstall(logger, () -> framework, supplied -> journal, () -> "unused");

        assertThat(uninstall.requestUninstallLocked("demo", null, module -> null)).isSameAs(reply);
        verify(logger).log(eq(Level.FINE), eq("Could not read " + archive), isA(ZipException.class));
    }

    private UltiTools frameworkWith(PluginManager manager) {
        UltiTools framework = mock(UltiTools.class);
        when(framework.getPluginManager()).thenReturn(manager);
        when(framework.getDataFolder()).thenReturn(dataFolder);
        return framework;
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
