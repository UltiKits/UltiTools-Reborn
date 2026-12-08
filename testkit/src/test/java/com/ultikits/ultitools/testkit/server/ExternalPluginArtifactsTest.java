package com.ultikits.ultitools.testkit.server;

import com.ultikits.ultitools.testkit.server.UltiToolsServerTest.ProjectKind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExternalPluginArtifactsTest {
    @TempDir
    Path project;

    @Test
    void stagesLegacyExternalPluginInPaperDirectory() throws Exception {
        Path plugin = jar("target/custom filename.jar", Map.of("plugin.yml", """
                name: 'LegacyFixture'
                depend:
                  - OtherPlugin
                  - UltiTools # Required at runtime
                """));
        var artifacts = resolve(plugin, null, ProjectKind.EXTERNAL_PLUGIN);
        Path plugins = Files.createDirectory(project.resolve("plugins"));

        artifacts.stageProject(plugins);

        assertThat(artifacts.externalPluginName()).isEqualTo("LegacyFixture");
        assertThat(plugins.resolve("custom filename.jar")).hasSameBinaryContentAs(plugin);
        assertThat(plugins.resolve("UltiTools/plugins/custom filename.jar")).doesNotExist();
    }

    @Test
    void findsPaperDescriptorOnTheClasspathAndViaTheExistingOverride() throws Exception {
        Path plugin = jar("target/packaged.jar", Map.of("paper-plugin.yml", """
                name: PaperFixture
                dependencies:
                  server:
                    UltiTools:
                      load: BEFORE
                """));

        assertThat(resolve(plugin, null, ProjectKind.EXTERNAL_PLUGIN).externalPluginName()).isEqualTo("PaperFixture");
        assertThat(resolve(null, "target/packaged.jar", ProjectKind.EXTERNAL_PLUGIN).project()).isEqualTo(plugin);
        assertThatThrownBy(() -> resolve(plugin, null, ProjectKind.MODULE)).hasMessageContaining("ULTI-TEST-SERVER-003");
    }

    @Test
    void acceptsLegacyPaperDependencyWithExplicitServerLoadAfter() throws Exception {
        Path plugin = jar("target/legacy-paper.jar", Map.of("paper-plugin.yml", """
                name: LegacyPaper
                dependencies: [{name: UltiTools, required: true}]
                load-after: [{name: UltiTools}]
                """));

        assertThat(resolve(plugin, null, ProjectKind.EXTERNAL_PLUGIN).externalPluginName()).isEqualTo("LegacyPaper");
    }

    @Test
    void rejectsLegacyPaperDependenciesWithoutTheRequiredRuntimeOrder() throws IOException {
        String required = "dependencies: [{name: UltiTools, required: true}]";
        String loadAfter = "\nload-after: [{name: UltiTools}]";
        for (String dependencies : List.of(required,
                "dependencies: [{name: UltiTools}]" + loadAfter,
                required + loadAfter + "\nload-before: [{name: UltiTools}]",
                "dependencies: [{name: UltiTools, required: true, bootstrap: true}]" + loadAfter,
                required + "\nload-after: [{name: UltiTools, bootstrap: true}]")) {
            Path plugin = jar("target/rejected-legacy.jar", Map.of("paper-plugin.yml", "name: LegacyPaper\n" + dependencies));
            assertThatThrownBy(() -> resolve(plugin, null, ProjectKind.EXTERNAL_PLUGIN)).as(dependencies)
                    .hasMessageContainingAll("ULTI-TEST-SERVER-018",
                            "dependencies: {server: {UltiTools: {load: BEFORE, required: true, join-classpath: true}}}",
                            required + loadAfter);
        }
    }

    @Test
    void rejectsReservedExternalJarNamesDuringResolution() throws IOException {
        for (String filename : List.of("UltiTools-API.jar", "UltiTools-TestProbe.jar")) {
            Path plugin = jar("target/" + filename, Map.of("plugin.yml", "name: External\ndepend: [UltiTools]"));
            assertThatThrownBy(() -> resolve(plugin, null, ProjectKind.EXTERNAL_PLUGIN))
                    .hasMessageContainingAll("ULTI-TEST-SERVER-003", "reserved", filename);
        }
    }

    @Test
    void moduleOverrideRequiresRootPluginDescriptor() throws IOException {
        Path plugin = jar("target/no-descriptor.jar", Map.of("nested/plugin.yml", "name: ModuleFixture"));

        assertThatThrownBy(() -> resolve(null, plugin.toString(), ProjectKind.MODULE))
                .hasMessageContainingAll("ULTI-TEST-SERVER-003", "root plugin.yml");
    }

    @Test
    void usesTheSameDescriptorAsPaperWhenBothArePackaged() throws Exception {
        Path plugin = jar("target/both.jar", Map.of(
                "plugin.yml", "name: Decoy\ndepend: [UltiTools]", "paper-plugin.yml", "name: Effective"));

        assertThatThrownBy(() -> resolve(plugin, null, ProjectKind.EXTERNAL_PLUGIN))
                .hasMessageContainingAll("ULTI-TEST-SERVER-018", "Effective", "paper-plugin.yml");
    }

    @Test
    void refusesSoftOrUnrelatedBukkitDependency() throws IOException {
        Path plugin = jar("target/invalid.jar", Map.of("plugin.yml", """
                name: MissingDependency
                softdepend: [UltiTools]
                depend: [NotUltiTools]
                """));

        assertThatThrownBy(() -> resolve(plugin, null, ProjectKind.EXTERNAL_PLUGIN))
                .hasMessageContainingAll("ULTI-TEST-SERVER-018", "MissingDependency", "plugin.yml");
    }

    @Test
    void refusesBootstrapOnlyOrOptionalPaperDependency() throws IOException {
        Path bootstrapOnly = jar("target/bootstrap.jar", Map.of("paper-plugin.yml", """
                name: BootstrapOnly
                dependencies: {bootstrap: {UltiTools: {load: BEFORE}}}
                """));
        Path optional = jar("target/optional.jar", Map.of("paper-plugin.yml", """
                name: Optional
                dependencies: {server: {UltiTools: {load: BEFORE, required: false, join-classpath: true}}}
                """));

        assertThatThrownBy(() -> resolve(bootstrapOnly, null, ProjectKind.EXTERNAL_PLUGIN))
                .hasMessageContainingAll("ULTI-TEST-SERVER-018", "BootstrapOnly", "paper-plugin.yml");
        assertThatThrownBy(() -> resolve(optional, null, ProjectKind.EXTERNAL_PLUGIN))
                .hasMessageContainingAll("ULTI-TEST-SERVER-018", "Optional", "paper-plugin.yml", "required: true");
    }

    @Test
    void reportsMissingPaperLoadOrder() throws IOException {
        Path plugin = jar("target/missing-load.jar", Map.of("paper-plugin.yml", """
                name: MissingLoadOrder
                dependencies: {server: {UltiTools: {required: true, join-classpath: true}}}
                """));

        assertThatThrownBy(() -> resolve(plugin, null, ProjectKind.EXTERNAL_PLUGIN))
                .hasMessageContainingAll("ULTI-TEST-SERVER-018", "load: BEFORE");
    }

    @Test
    void reportsWrongPaperLoadOrder() throws IOException {
        Path plugin = jar("target/wrong-load.jar", Map.of("paper-plugin.yml", """
                name: WrongLoadOrder
                dependencies: {server: {UltiTools: {load: AFTER, required: true, join-classpath: true}}}
                """));

        assertThatThrownBy(() -> resolve(plugin, null, ProjectKind.EXTERNAL_PLUGIN))
                .hasMessageContainingAll("ULTI-TEST-SERVER-018", "load: BEFORE");
    }

    @Test
    void reportsDisabledPaperClasspathJoining() throws IOException {
        Path plugin = jar("target/no-classpath.jar", Map.of("paper-plugin.yml", """
                name: NoClasspathJoining
                dependencies: {server: {UltiTools: {load: BEFORE, required: true, join-classpath: false}}}
                """));

        assertThatThrownBy(() -> resolve(plugin, null, ProjectKind.EXTERNAL_PLUGIN))
                .hasMessageContainingAll("ULTI-TEST-SERVER-018", "join-classpath: true");
    }

    @Test
    void refusesPackagedFixtureWithoutUltiToolsBeforeStartup() {
        Path plugin = Path.of(System.getProperty("externalPluginFixtures"), "missing-dependency.jar");

        assertThatThrownBy(() -> resolve(null, plugin.toString(), ProjectKind.EXTERNAL_PLUGIN))
                .hasMessageContainingAll("ULTI-TEST-SERVER-018", "TestKitExternalFixture", "needs depend: [UltiTools]");
    }

    @Test
    void refusesInvalidDescriptorName() throws IOException {
        Path plugin = jar("target/invalid.jar", Map.of("plugin.yml", "depend: [UltiTools]"));

        assertThatThrownBy(() -> resolve(plugin, null, ProjectKind.EXTERNAL_PLUGIN))
                .hasMessageContaining("ULTI-TEST-SERVER-003", "plugin.yml", "name");
    }

    @Test
    void moduleDefaultDoesNotImposeExternalDependencyAndKeepsModuleDirectory() throws Exception {
        var annotation = DefaultModule.class.getAnnotation(UltiToolsServerTest.class);
        Path plugin = jar("target/module.jar", Map.of("plugin.yml", "name: TestModule\napi-version: 700"));
        var artifacts = resolve(plugin, null, annotation.projectKind());
        Path plugins = Files.createDirectory(project.resolve("plugins"));

        artifacts.stageProject(plugins);

        assertThat(annotation.projectKind()).isEqualTo(ProjectKind.MODULE);
        assertThat(plugins.resolve("UltiTools/plugins/module.jar")).hasSameBinaryContentAs(plugin);
        assertThat(plugins.resolve("module.jar")).doesNotExist();
    }

    private ServerArtifacts resolve(Path plugin, String override, ProjectKind kind) throws IOException {
        Path framework = project.resolve("repo/UltiTools.jar");
        if (!Files.exists(framework)) {
            jar("repo/UltiTools.jar", Map.of("paper-plugin.yml", "name: UltiTools",
                    "com/ultikits/ultitools/UltiTools.class", "fixture"));
        }
        URL[] entries = plugin == null ? new URL[]{framework.toUri().toURL()}
                : new URL[]{framework.toUri().toURL(), plugin.toUri().toURL()};
        try (var classpath = new URLClassLoader(entries, null)) {
            return ServerArtifacts.resolve(classpath, project, override, kind);
        }
    }

    private Path jar(String relativePath, Map<String, String> entries) throws IOException {
        return ServerFixtures.jar(project.resolve(relativePath), entries);
    }

    @UltiToolsServerTest
    private static class DefaultModule { }
}
