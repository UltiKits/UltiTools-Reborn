package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockbukkit.mockbukkit.MockBukkit;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.manager.ModuleJarIndex;
import com.ultikits.ultitools.manager.PluginManager;
import com.ultikits.ultitools.text.Arg;

/** Which module {@code /upm uninstall} acts on when a name fits more than one, and that it never guesses. */
@DisplayName("/upm uninstall with a name that fits several modules")
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class ModuleNameAmbiguityTest {
    private static final String COMMAND = "/upm uninstall ";

    @TempDir
    File serverRoot;

    private File modules;
    private ModuleFileTransactions transactions;
    private final Map<UltiToolsPlugin, File> loaded = new java.util.LinkedHashMap<>();
    private final Map<UltiToolsPlugin, String> mainClasses = new HashMap<>();

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        File data = ModuleUpdateFixtures.dataFolderIn(serverRoot);
        modules = ModuleFileTransactions.modulesFolder(data);
        modules.mkdirs();
        transactions = new ModuleFileTransactions(data);
        ModuleJarIndex index = mock(ModuleJarIndex.class);
        when(index.mainClassOf(any())).thenAnswer(call -> mainClasses.get(call.<UltiToolsPlugin>getArgument(0)));
        when(index.jarsDeclaring(any())).thenReturn(List.of());
        PluginManager manager = mock(PluginManager.class);
        when(manager.getPluginList()).thenAnswer(call -> List.copyOf(loaded.keySet()));
        when(manager.getModuleJarIndex()).thenReturn(index);
        TestHelper.mockUltiToolsInstance(framework -> {
            when(framework.getDataFolder()).thenReturn(data);
            when(framework.getPluginManager()).thenReturn(manager);
        });
    }

    @AfterEach
    void tearDown() {
        MockBukkitHelper.safeUnmock();
    }

    @Test
    @DisplayName("#1958: the identifier of a loaded module that is the name of another module's JAR selects neither")
    void identifierOfOneIsTheNameOfAnother() throws IOException {
        File amber = load("Amber", "twin", jar("amber-1.0.jar", "Amber", "twin"));
        File blue = jar("blue-1.0.jar", "Twin", "blue");

        assertRefused("Twin", Map.of("Amber", amber, "blue", blue), "Amber / twin (amber-1.0.jar)", "Twin / blue (blue-1.0.jar)");
    }

    @Test
    @DisplayName("#1958: two JARs that are not loaded and share only their name are not one module")
    void twoUnloadedModulesShareAName() throws IOException {
        File amber = jar("amber-1.0.jar", "Twin", "amber");
        File blue = jar("blue-1.0.jar", "Twin", "blue");

        assertRefused("Twin", Map.of("amber", amber, "blue", blue), "Twin / amber (amber-1.0.jar)", "Twin / blue (blue-1.0.jar)");
    }

    @Test
    void twoLoadedModulesShareARuntimeName() throws IOException {
        File amber = load("Twin", "amber", jar("amber-1.0.jar", "Twin", "amber"));
        File blue = load("Twin", "blue", jar("blue-1.0.jar", "Twin", "blue"));

        assertRefused("Twin", Map.of("amber", amber, "blue", blue), "Twin / amber (amber-1.0.jar)", "Twin / blue (blue-1.0.jar)");
    }

    @Test
    void aLoadedModuleSharesItsNameWithAnUnloadedOne() throws IOException {
        File amber = load("Twin", "amber", jar("amber-1.0.jar", "Twin", "amber"));
        File blue = jar("blue-1.0.jar", "Twin", "blue");

        assertRefused("Twin", Map.of("amber", amber, "blue", blue), "Twin / amber (amber-1.0.jar)", "Twin / blue (blue-1.0.jar)");
    }

    @Test
    @DisplayName("a JAR without an identifier whose name is only another module's identifier is a different module")
    void nameWithoutAnIdentifierIsNotTheOtherModulesCopy() throws IOException {
        File plain = jar("aa-plain.jar", "blue", null);
        File blue = jar("blue-1.0.jar", "Twin", "blue");

        assertRefused("blue", Map.of("Twin", blue), "blue (aa-plain.jar)", "Twin / blue (blue-1.0.jar)");
        assertThat(plain).exists();
    }

    @Test
    void noNameOfItsOwnIsSaidInsteadOfOfferingACommandThatRefusesAgain() throws IOException {
        File first = jar("first.jar", "beta", "alpha");
        File second = jar("second.jar", "alpha", "beta");

        var reply = PluginInstallUtils.requestUninstall("alpha", null, loaded::get);

        assertThat(PendingTestValues.keys(reply)).containsExactly(UpmKeys.UNINSTALL_REFUSED_SEVERAL_NO_COMMAND);
        assertNothingChanged(first, second);
    }

    @Test
    void anUnambiguousNameLeavesTheOtherModulesJarAlone() throws IOException {
        File amber = load("Amber", "amber", jar("amber-1.0.jar", "Twin", "amber"));
        jar("blue-1.0.jar", "Twin", "blue");

        assertQueues("Amber", amber);
    }

    @Test
    @DisplayName("#516: a copy that declares the loaded module's main class is removed with it, whatever its identifier")
    void theMainClassStillIdentifiesACopy() throws IOException {
        File amber = load("Amber", "amber", jar("amber-1.0.jar", "Amber", "amber", "fixture.Amber"));
        File renamed = jar("renamed.jar", "Amber", "old-amber", "fixture.Amber");

        assertQueues("Amber", amber, renamed);
    }

    @Test
    void aCopyWithoutAnIdentifierIsStillRemovedByName() throws IOException {
        File old = jar("amber-0.9.jar", "Amber", null);
        File amber = jar("amber-1.0.jar", "Amber", "amber");

        var reply = assertQueues("Amber", old, amber);

        assertThat(argument(reply, "revoke_target")).isEqualTo("amber");
    }

    @Test
    void aCopyThatCouldBelongToEitherModuleIsReportedAndKept() throws IOException {
        File amber = load("Twin", "amber", jar("amber-1.0.jar", "Twin", "amber"));
        jar("blue-1.0.jar", "Twin", "blue");
        File unclear = jar("unclear.jar", "Twin", null);

        var reply = assertQueues("amber", amber);

        assertThat(PendingTestValues.keys(reply)).contains(UpmKeys.UNINSTALL_UNDETERMINED);
        assertThat(argument(reply, "files", UpmKeys.UNINSTALL_UNDETERMINED)).isEqualTo(unclear.getAbsolutePath());
    }

    @ParameterizedTest
    @CsvSource({"amber,true", "AMBER,true", "ulti-amber,true", "blue-ID,false", "blue,false"})
    void anotherCaseOrTheIdentifierFindsTheModule(String argument, boolean selectsLoaded) throws IOException {
        File amber = load("Amber", "Ulti-Amber", jar("amber-1.0.jar", "Amber", "Ulti-Amber"));
        File blue = jar("blue-1.0.jar", "Blue", "Blue-Id");

        assertQueues(argument, selectsLoaded ? amber : blue);
    }

    @Test
    void anExactNameWinsOverOneThatDiffersInCase() throws IOException {
        load("Amber", "a", jar("a.jar", "Amber", "a"));
        File lower = jar("b.jar", "amber", "b");

        assertQueues("amber", lower);
    }

    @Test
    void severalSpellingsAreListedWithACommandEach() throws IOException {
        File upper = load("Amber", "a", jar("a.jar", "Amber", "a"));
        File lower = jar("b.jar", "amber", "b");

        assertRefused("AMBER", Map.of("Amber", upper, "amber", lower), "Amber", "amber");
    }

    @Test
    @DisplayName("#1988: removing a module that is not loaded says so, and its version comes from its JAR")
    void aModuleThatIsNotLoadedIsNotSaidToBeRunning() throws IOException {
        jar("blue-1.0.jar", "Blue", "blue");

        var reply = PluginInstallUtils.requestUninstall("blue", null, loaded::get);

        assertThat(PendingTestValues.keys(reply)).containsExactly(UpmKeys.UNINSTALL_QUEUED_NOT_LOADED);
        assertThat(argument(reply, "revoke_target")).isEqualTo("blue");
        assertThat(new PendingChanges(transactions).list()).singleElement()
                .extracting(PendingChanges.PendingChange::fromVersion).isEqualTo("1.0");
        transactions.applyBeforeLoad();
        assertThat(transactions.startOutcomes()).singleElement()
                .extracting(ModuleFileTransactions.StartOutcome::fromVersion).isEqualTo("1.0");
    }

    @Test
    void aLoadedModuleIsStillSaidToKeepRunning() throws IOException {
        load("Amber", "amber", jar("amber-1.0.jar", "Amber", "amber"));

        assertThat(PendingTestValues.keys(PluginInstallUtils.requestUninstall("amber", null, loaded::get)))
                .containsExactly(UpmKeys.UNINSTALL_QUEUED);
    }

    /** Refused without a change, and every offered command then queues exactly the JAR of the module it is for. */
    private void assertRefused(String argument, Map<String, File> commands, String... modulesListed) {
        File[] jars = modules.listFiles();
        var reply = PluginInstallUtils.requestUninstall(argument, null, loaded::get);

        assertThat(PendingTestValues.keys(reply)).containsExactly(UpmKeys.UNINSTALL_REFUSED_SEVERAL);
        assertNothingChanged(jars);
        assertThat(argument(reply, "modules").split(", (?![^(]*\\))")).containsExactlyInAnyOrder(modulesListed);
        assertThat(argument(reply, "uninstall_commands").split(", "))
                .containsExactlyInAnyOrderElementsOf(commands.keySet().stream().map(COMMAND::concat).toList());
        commands.forEach(this::assertQueues);
    }

    private PluginInstallUtils.PendingResult assertQueues(String argument, File... files) {
        var reply = PluginInstallUtils.requestUninstall(argument, null, loaded::get);
        var pending = new PendingChanges(transactions);
        assertThat(reply.queued()).as("%s -> %s", argument, PendingTestValues.keys(reply)).isTrue();
        assertThat(pending.list()).singleElement().satisfies(change -> {
            assertThat(change.files()).containsExactly(java.util.Arrays.stream(files).map(File::getName).toArray(String[]::new));
            pending.revoke(change.id(), null, false);
        });
        assertThat(pending.list()).isEmpty();
        return reply;
    }

    private void assertNothingChanged(File... jars) {
        assertThat(jars).isNotEmpty().allSatisfy(jar -> assertThat(jar).exists());
        assertThat(new PendingChanges(transactions).list()).isEmpty();
        transactions.applyBeforeLoad();
        assertThat(jars).allSatisfy(jar -> assertThat(jar).exists());
    }

    private static String argument(PluginInstallUtils.PendingResult reply, String name) {
        return argument(reply, name, reply.replies().getFirst().key());
    }

    private static String argument(PluginInstallUtils.PendingResult reply, String name,
                                   com.ultikits.ultitools.text.MessageKey key) {
        return reply.replies().stream().filter(line -> line.key().equals(key)).flatMap(line -> line.args().stream())
                .filter(Arg.Unparsed.class::isInstance).map(Arg.Unparsed.class::cast)
                .filter(arg -> arg.name().equals(name)).map(Arg.Unparsed::value).findFirst().orElseThrow();
    }

    private File load(String runtimeName, String identifier, File jar) {
        UltiToolsPlugin plugin = mock(UltiToolsPlugin.class);
        when(plugin.getPluginName()).thenReturn(runtimeName);
        when(plugin.getIdentifyString()).thenReturn(identifier);
        when(plugin.getVersion()).thenReturn("1.0");
        loaded.put(plugin, jar);
        mainClasses.put(plugin, "fixture." + runtimeName);
        return jar;
    }

    private File jar(String file, String name, String identifier) throws IOException {
        return jar(file, name, identifier, "fixture.of." + file.replaceAll("\\W", "_"));
    }

    private File jar(String fileName, String name, String identifier, String main) throws IOException {
        File jar = new File(modules, fileName);
        try (var file = new FileOutputStream(jar); var out = new JarOutputStream(file)) {
            out.putNextEntry(new JarEntry("plugin.yml"));
            out.write(("name: " + name + "\nversion: 1.0\nmain: " + main + "\n"
                    + (identifier == null ? "" : "identify-string: " + identifier + "\n")).getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
        return jar;
    }
}
