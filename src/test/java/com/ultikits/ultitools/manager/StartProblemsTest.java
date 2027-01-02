package com.ultikits.ultitools.manager;

import static com.ultikits.ultitools.manager.StartProblem.Kind.ERROR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.logging.Handler;
import java.util.logging.LogRecord;

import org.bukkit.Bukkit;
import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;

import com.ultikits.testfixtures.startproblems.StartProblemModules;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.ModuleFileTransactions;
import com.ultikits.ultitools.utils.ServerRoot;
import com.ultikits.ultitools.utils.TestHelper;

/**
 * Every module that did not start is remembered with its reason. The modules folder holds real JARs that go through the
 * real discovery, ordering and registration, so the number of entries can be held against the start-up summary.
 */
@Timeout(value = 60, unit = TimeUnit.SECONDS)
@ExtendWith(FrameworkMessagesExtension.class)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class StartProblemsTest {
    private static final String FIXTURES = StartProblemModules.class.getName() + "$";

    @TempDir File folder;
    private File modules;
    private URLClassLoader loader;
    private final List<String> logs = new ArrayList<>();
    private final ModuleJarAdmission admission = new ModuleJarAdmission();
    private PluginManager manager;
    private Handler capture;

    @BeforeEach
    void setUp() {
        modules = new File(folder, "modules");
        assertThat(modules.mkdir()).isTrue();
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        TestHelper.mockUltiToolsVersion("7.13.0", framework -> {
            ModuleRegistrationFixture.framework(framework, new File(folder, "UltiTools"));
            when(framework.getConfigManager()).thenReturn(new ConfigManager());
            when(framework.getDescription()).thenReturn(new PluginDescriptionFile("UltiTools", "7.13.0", "unused.Main"));
        });
        capture = new Handler() {
            @Override public void publish(LogRecord entry) { logs.add(String.valueOf(entry.getMessage())); }
            @Override public void flush() { /* Nothing buffered. */ }
            @Override public void close() { /* Nothing held. */ }
        };
        Bukkit.getLogger().addHandler(capture);
    }

    @AfterEach
    void tearDown() throws Exception {
        Bukkit.getLogger().removeHandler(capture);
        useLoader(null);
        if (loader != null) {
            loader.close();
        }
        MockBukkitHelper.safeUnmock();
    }

    @Test
    void everyFailedModuleHasOneEntryWithItsReason() throws Exception {
        write("a-broken.jar", "not a jar");
        jar("b-no-main.jar", "name: NoMainKey\nversion: '1'\n");
        jar("c-no-level.jar", descriptor("NoLevel", "Good", null));
        jar("d-old-level.jar", descriptor("OldLevel", "Good", "630"));
        jar("e-not-a-module.jar", descriptor("NotAModule", "NoMain", "700"), StartProblemModules.NoMain.class);
        jar("f-class-missing.jar", descriptor("ClassMissing", "Absent", "700"));
        jar("g-linkage.jar", "name: Linkage\nversion: '1.0'\nmain: com.ultikits.testfixtures.loadsummary.Legacy\napi-version: 700\n",
                Map.of("com/ultikits/testfixtures/loadsummary/Legacy.class", PluginManagerLoadSummaryTest.legacyModule("Legacy")));
        File bootstrap = module("h-bootstrap.jar", StartProblemModules.ReturnsFalse.class, "");
        admission.markBootstrapFailed(bootstrap.toPath(), new IllegalStateException("token=abc123 rejected"));
        module("i-good.jar", StartProblemModules.Good.class, "");
        module("j-good-copy.jar", StartProblemModules.Good.class, "");
        jar("k-foreign.jar", descriptor("Foreign", "LoopA", "700"));
        jar("l-throws.jar", descriptor("Throws", "Throws", "700"), StartProblemModules.Throws.class, StartProblemModules.LoopA.class);
        module("m-built.jar", StartProblemModules.ThrowsWhenBuilt.class, "");
        jar("n-config.jar", descriptor("BadConfig", "BadConfig", "700"), Map.of(
                entry(StartProblemModules.BadConfig.class), bytes(StartProblemModules.BadConfig.class),
                entry(StartProblemModules.Homes.class), bytes(StartProblemModules.Homes.class),
                "config/home.yml", "maxHomes: 99\n".getBytes(StandardCharsets.UTF_8)));
        module("o-needs-config.jar", StartProblemModules.NeedsBadConfig.class, "");
        jar("p-newer.jar", descriptor("Newer", "LoopC", "99900"), StartProblemModules.LoopC.class);
        jar("q-server-plugin.jar", descriptor("NeedsVault", "AfterLoop", "700") + "depend: [Vault]\n",
                StartProblemModules.AfterLoop.class);
        module("r-missing.jar", StartProblemModules.NeedsMissing.class, "");
        module("s-needs-missing.jar", StartProblemModules.NeedsNeedsMissing.class, "");
        jar("t-bad-name.jar", "name: BadName\nversion: '1.0'\nmain: 'not a class!'\napi-version: 700\n");
        jar("u-no-name.jar", "version: '1.0'\nmain: " + FIXTURES + "Unnamed\napi-version: 700\n", StartProblemModules.Unnamed.class);

        start();

        assertThat(entries()).containsExactlyInAnyOrder(
                "a-broken.jar|null|a-broken.jar|FILE|[ULTI-6005]",
                "NoMainKey|1|b-no-main.jar|FILE|[ULTI-6006]",
                "NoLevel|1.0|c-no-level.jar|VERSION|[ULTI-6007]",
                "OldLevel|1.0|d-old-level.jar|VERSION|[ULTI-6008]",
                "NotAModule|1.0|e-not-a-module.jar|FILE|[ULTI-6009]",
                "ClassMissing|1.0|f-class-missing.jar|FILE|[ULTI-6012]",
                "Linkage|1.0|g-linkage.jar|VERSION|[ULTI-6011]",
                "ReturnsFalse|1.0|h-bootstrap.jar|ERROR|[ULTI-6013]",
                "Throws|1.0|l-throws.jar|ERROR|[ULTI-6001]",
                "ThrowsWhenBuilt|1.0|m-built.jar|ERROR|[ULTI-6001]",
                "BadConfig|1.0|n-config.jar|CONFIG|[ULTI-5004]",
                "NeedsBadConfig|1.0|o-needs-config.jar|DEPENDENCY|[ULTI-6003]",
                "Newer|1.0|p-newer.jar|VERSION|[ULTI-6020]",
                "NeedsVault|1.0|q-server-plugin.jar|DEPENDENCY|[ULTI-6003]",
                "NeedsMissing|1.0|r-missing.jar|DEPENDENCY|[ULTI-6003]",
                "NeedsNeedsMissing|1.0|s-needs-missing.jar|DEPENDENCY|[ULTI-6003]",
                "Foreign|1.0|k-foreign.jar|FILE|[ULTI-6010]",
                "BadName|1.0|t-bad-name.jar|FILE|[ULTI-6006]",
                "u-no-name.jar|1.0|u-no-name.jar|ERROR|[ULTI-6001]");
        assertCountMatchesTheSummary(1);
        assertThat(manager.getPluginList()).extracting(UltiToolsPlugin::getPluginName).containsExactly("Good");

        assertThat(reasonOf("Throws")).endsWith("World 'arena' does not exist. Create it, then restart.");
        assertThat(reasonOf("ThrowsWhenBuilt")).endsWith("cannot open jdbc:mysql://***@db.local/shop");
        assertThat(reasonOf("ReturnsFalse")).endsWith("token=*** rejected");
        assertThat(reasonOf("BadConfig")).contains("Module 'BadConfig'", "config/home.yml", "maxHomes", "99", "[1.0, 10.0]");
        assertThat(reasonOf("NeedsBadConfig")).contains("because required module 'BadConfig (");
        assertThat(reasonOf("NeedsMissing")).contains("requires dependency 'NotInstalled' which is not available")
                .doesNotContain("NeedsNeedsMissing");
        assertThat(reasonOf("NeedsNeedsMissing")).contains("because required module 'NeedsMissing (");
        // What an operator reads in the list can be searched in the log.
        for (String name : List.of("Throws", "NeedsBadConfig", "NeedsVault", "Newer", "NoLevel")) {
            String words = reasonOf(name).substring("[ULTI-6001] ".length());
            assertThat(logs).as(name).anyMatch(line -> line.contains(words));
        }
    }

    /** The reason says to move a file, so nothing may say to install the module that is already there. */
    @Test
    void aRequiredModuleInTheOtherFolderIsNotToBeInstalled() throws Exception {
        module("a-missing.jar", StartProblemModules.NeedsMissing.class, "");
        module("b-needs-missing.jar", StartProblemModules.NeedsNeedsMissing.class, "");
        String advice = "Do what the line above says, then restart the server.";

        try (var folder = mockStatic(PluginsFolderModules.class, CALLS_REAL_METHODS)) {
            folder.when(() -> PluginsFolderModules.hintForMissing("NotInstalled")).thenReturn(" Put both files in the same folder.");
            start();
        }

        String reason = "requires dependency 'NotInstalled' which is not available. Put both files in the same folder.";
        assertThat(reasonOf("NeedsMissing")).endsWith(reason);
        assertThat(manager.getStartProblems()).filteredOn(problem -> problem.getName().equals("NeedsMissing")).singleElement()
                .satisfies(problem -> assertThat(FrameworkMessages.plain(problem.getAdvice())).isEqualTo(advice));
        assertThat(manager.getStartProblems()).filteredOn(problem -> problem.getName().equals("NeedsNeedsMissing")).singleElement()
                .satisfies(problem -> assertThat(problem.getAdvice()).isNull());
        assertThat(logs).filteredOn(line -> line.contains(reason)).singleElement().asString()
                .contains("How to fix: " + advice).doesNotContain("Install and enable");
    }

    @Test
    void anUnreadableExceptionStopsNeitherTheOtherModulesNorTheLog() throws Exception {
        jar("a-registration.jar", descriptor("ThrowsUnreadable", "ThrowsUnreadable", "700"),
                StartProblemModules.ThrowsUnreadable.class, StartProblemModules.Unreadable.class);
        File bootstrap = module("b-bootstrap.jar", StartProblemModules.ReturnsFalse.class, "");
        admission.markBootstrapFailed(bootstrap.toPath(), new StartProblemModules.Unreadable());
        module("c-good.jar", StartProblemModules.Good.class, "");

        start();

        assertThat(manager.getPluginList()).extracting(UltiToolsPlugin::getPluginName).containsExactly("Good");
        assertThat(entries()).containsExactlyInAnyOrder("ThrowsUnreadable|1.0|a-registration.jar|ERROR|[ULTI-6001]",
                "ReturnsFalse|1.0|b-bootstrap.jar|ERROR|[ULTI-6013]");
        assertCountMatchesTheSummary(1);
        assertThat(logs).anyMatch(line -> line.contains("Module 'ThrowsUnreadable' failed during registration"));
    }

    @Test
    void aFailureOfTheRecordingItselfIsNotPassedOn() {
        var logged = new Diagnostic(ErrorCode.MODULE_BOOTSTRAP_FAILED, "Module 'shop.jar' failed");
        var fatal = new IllegalStateException() {
            private static final long serialVersionUID = 1L;

            @Override public String getMessage() { throw new StackOverflowError("endless message"); }
        };

        assertThat(reasonFor(logged, fatal)).isEqualTo("[ULTI-6013] Module 'shop.jar' failed");

        var problems = new StartProblems();
        problems.connectionFailed("MyMarket", "1.1", fatal);
        assertThat(problems.list()).singleElement().satisfies(problem -> {
            assertThat(problem.getName()).isEqualTo("MyMarket");
            assertThat(problem.getReason()).isEqualTo("[ULTI-6001] See the start-up log for the reason.");
        });
    }

    @Test
    void aModuleBuiltForANewerJavaIsNotCalledDamaged() throws Exception {
        byte[] newer = bytes(StartProblemModules.Good.class);
        newer[7] = 99; // the major version of the class file
        jar("newer-java.jar", descriptor("NewerJava", "Good", "700"), Map.of(entry(StartProblemModules.Good.class), newer));

        start();

        assertThat(entries()).containsExactly("NewerJava|1.0|newer-java.jar|JAVA|[ULTI-6012]");
    }

    /** A newer Java does not help, and neither does another download. */
    @ParameterizedTest
    @ValueSource(ints = {0, 1})
    void aModuleThatUsesPreviewFeaturesIsAMatterForItsAuthor(int older) throws Exception {
        byte[] preview = bytes(StartProblemModules.Good.class);
        preview[4] = preview[5] = (byte) 0xFF; // the minor version of the class file
        preview[7] = (byte) (44 + Runtime.version().feature() - older);
        jar("preview.jar", descriptor("Preview", "Good", "700"), Map.of(entry(StartProblemModules.Good.class), preview));

        start();

        assertThat(entries()).containsExactly("Preview|1.0|preview.jar|ERROR|[ULTI-6012]");
        assertThat(manager.getStartProblems().getFirst().getAdvice()).isNull();
    }

    @Test
    void aRefusedSecretShapedSettingIsListedWithARedactedValue() throws Exception {
        jar("login.jar", descriptor("BadLogin", "BadLogin", "700"), Map.of(
                entry(StartProblemModules.BadLogin.class), bytes(StartProblemModules.BadLogin.class),
                entry(StartProblemModules.Login.class), bytes(StartProblemModules.Login.class),
                "config/login.yml", "mysql:\n  password: Hunter2\n".getBytes(StandardCharsets.UTF_8)));

        start();

        assertThat(entries()).containsExactly("BadLogin|1.0|login.jar|CONFIG|[ULTI-5004]");
        assertThat(reasonOf("BadLogin")).contains("config/login.yml").contains("<redacted>").doesNotContain("Hunter2");
    }

    @Test
    void modulesOutsideALoopAreNotBlamedForIt() throws Exception {
        for (Class<?> type : List.of(StartProblemModules.LoopA.class, StartProblemModules.LoopB.class,
                StartProblemModules.LoopC.class, StartProblemModules.AfterLoop.class, StartProblemModules.NeedsLoop.class,
                StartProblemModules.NeedsMissing.class, StartProblemModules.Good.class)) {
            module(type.getSimpleName() + ".jar", type, "");
        }

        start();

        assertThat(entries()).containsExactlyInAnyOrder(
                "LoopA|1.0|LoopA.jar|CYCLE|[ULTI-6004]", "LoopB|1.0|LoopB.jar|CYCLE|[ULTI-6004]",
                "LoopC|1.0|LoopC.jar|CYCLE|[ULTI-6004]", "AfterLoop|1.0|AfterLoop.jar|AFTER_CYCLE|[ULTI-6004]",
                "NeedsLoop|1.0|NeedsLoop.jar|AFTER_CYCLE|[ULTI-6004]",
                "NeedsMissing|1.0|NeedsMissing.jar|DEPENDENCY|[ULTI-6003]");
        assertCountMatchesTheSummary(1);
        assertThat(reasonOf("AfterLoop")).contains("LoopA -> LoopB -> LoopA").contains("not part of")
                .doesNotContain("failed to load");
        assertThat(reasonOf("LoopA")).endsWith(": LoopA -> LoopB -> LoopA.");
        assertThat(reasonOf("LoopC")).as("a loop that goes through the module itself")
                .endsWith(": LoopC -> LoopB -> LoopA -> LoopC.");
    }

    @Test
    void aLaterSuccessForgetsTheFailureAndARunningCopyIsReportedAsDuplicate() throws Exception {
        jar("needs-vault.jar", descriptor("NeedsVault", "Good", "700") + "depend: [Vault]\n", StartProblemModules.Good.class);
        start();
        assertThat(entries()).containsExactly("NeedsVault|1.0|needs-vault.jar|DEPENDENCY|[ULTI-6003]");

        MockBukkit.createMockPlugin("Vault");
        var type = manager.pluginClassList.getFirst();
        assertThat(manager.register(type)).isTrue();
        assertThat(manager.getStartProblems()).isEmpty();

        assertThat(manager.register(type)).isFalse();
        assertThat(entries()).containsExactly("NeedsVault|1.0|needs-vault.jar|DUPLICATE|[ULTI-6021]");
    }

    @Test
    void aRefusalWithoutAReasonIsStillListed() {
        var problems = new StartProblems();

        assertThat(problems.register(StartProblemModules.Good.class, null, () -> false)).isFalse();

        assertThat(problems.list()).singleElement().satisfies(problem -> {
            assertThat(problem.getName()).isEqualTo("Good");
            assertThat(problem.getKind()).isEqualTo(ERROR);
            assertThat(problem.getReason()).isEqualTo("[ULTI-6001] See the start-up log for the reason.");
        });
        assertThat(problems.register(StartProblemModules.Good.class, null, () -> true)).isTrue();
        assertThat(problems.list()).isEmpty();
    }

    @Test
    void theInnermostWordsOfAnAuthorAreAddedOnceAndTheLogLineIsLeftAlone() {
        var logged = new Diagnostic(ErrorCode.PLUGIN_LOAD_FAILED, "Failed to invoke method of bean 'shop'\nmore");
        var wrapped = new IllegalStateException("wrapper", new IllegalArgumentException("world 'arena' is missing\nmore"));

        assertThat(reasonFor(logged, wrapped)).isEqualTo(
                "[ULTI-6001] Failed to invoke method of bean 'shop' Caused by: world 'arena' is missing");
        assertThat(reasonFor(logged, new IllegalStateException("bean 'shop'"))).endsWith("of bean 'shop'");
        assertThat(reasonFor(logged, new IllegalStateException())).endsWith("of bean 'shop'");
        assertThat(reasonFor(logged, new IllegalStateException(new Diagnostic(ErrorCode.PLUGIN_LOAD_FAILED, "quoted").render())))
                .endsWith("of bean 'shop'");
    }

    private static String reasonFor(Diagnostic logged, Throwable failure) {
        var problems = new StartProblems();
        problems.register(StartProblemModules.Good.class, null, () -> {
            assertThat(StartProblems.why(logged, failure)).isSameAs(logged);
            return false;
        });
        return problems.list().getFirst().getReason();
    }

    @Test
    void aNestedFailureDoesNotLendItsReasonToTheOuterOne() {
        var problems = new StartProblems();

        problems.register(StartProblemModules.Good.class, null, () -> {
            problems.register(StartProblemModules.Throws.class, null, () -> {
                StartProblems.why(new Diagnostic(ErrorCode.PLUGIN_DEPENDENCY_ERROR, "inner"));
                return false;
            });
            return false;
        });

        assertThat(problems.list()).extracting(StartProblem::getReason)
                .containsExactly("[ULTI-6003] inner", "[ULTI-6001] See the start-up log for the reason.");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
            "World 'arena' does not exist. Create it, then restart.|World 'arena' does not exist. Create it, then restart.",
            "jdbc:mysql://shop:p@ss/w@db.local:3306/shop refused|jdbc:mysql://***@db.local:3306/shop refused",
            "login failed: user=shop password=hunter2 host=db|login failed: user=shop password=*** host=db",
            "db.api-key: abc123, retry|db.api-key: *** retry",
            "{\"clientSecret\": \"a b c\"} rejected|{\"clientSecret\": *** rejected",
            "Authorization: Bearer abc.def is not valid|Authorization: *** is not valid",
            "Password : 'two words' is wrong|Password : *** is wrong",
            "java.security.InvalidKeyException: Illegal key size|java.security.InvalidKeyException: Illegal key size",
            "Failed to invoke method of bean 'authService': no world|Failed to invoke method of bean 'authService': no world",
            "field 'maxKeys' value 900 is out of range|field 'maxKeys' value 900 is out of range",
            "see https://example.com/help|see https://example.com/help",
            "db.mysql.Password: abc123|db.mysql.Password: ***",
            "settings.mysql.ApiKey=abc123|settings.mysql.ApiKey=***",
            "password\uFF1Aabc123|password\uFF1A***",
            "Invalid API key: abc123|Invalid API key: ***",
            "password='abc 123|password=***",
            "Missing key: spawn.world|Missing key: spawn.world",
            "Unknown keys: maxHomes, warps in config/home.yml|Unknown keys: maxHomes, warps in config/home.yml",
            "Cannot initialize plugin for com.example.TokenShop: no arena|Cannot initialize plugin for com.example.TokenShop: no arena",
            "InvalidKeyException: Illegal key size|InvalidKeyException: Illegal key size"})
    void recognisablePasswordsAreMaskedAndOtherTextStays(String reason, String expected) {
        assertThat(StartProblems.clean(reason)).isEqualTo(expected);
    }

    @Test
    void foldersAreShortenedAndLongReasonsAreCutAfterMasking() {
        String home = System.getProperty("user.home");
        String root = ServerRoot.workingDirectory().getAbsolutePath();

        assertThat(StartProblems.clean("cannot read " + root + File.separator + "plugins and " + home + File.separator
                + "x, not " + root + "-old")).startsWith("cannot read ." + File.separator + "plugins and ~" + File.separator + "x, not ")
                .doesNotContain("." + "-old");
        assertThat(StartProblems.clean("\nfirst\nsecond")).isEqualTo("first");
        String cut = StartProblems.clean("x".repeat(990) + " password=hunter2 " + "y".repeat(100));
        assertThat(cut).hasSize(1003).endsWith("...").doesNotContain("hun");
    }

    @ParameterizedTest
    @ValueSource(strings = {"a.", "key", "://", "x"})
    void aVeryLongMessageIsShortenedAtOnce(String part) {
        String shortened = assertTimeout(Duration.ofSeconds(5),
                () -> StartProblems.clean("[ULTI-6001] boom: password=hunter2 " + part.repeat(60_000)));

        assertThat(shortened).isEqualTo("[ULTI-6001] boom: password=***...");
    }

    // ------------------------------------------------------------------------------------------ the start

    private void start() throws Exception {
        List<URL> urls = new ArrayList<>();
        for (File jar : ModuleFileTransactions.moduleJars(modules)) {
            if (!"a-broken.jar".equals(jar.getName())) {
                admission.inspect(jar);
            }
            urls.add(jar.toURI().toURL());
        }
        loader = new FixtureLoader(urls.toArray(new URL[0]));
        useLoader(loader);
        manager = new PluginManager(admission);
        manager.classLoader = loader;
        logs.clear();
        assertThat(manager.discoverModuleClasses(modules)).isTrue();
        manager.loadDiscoveredModules();
    }

    private void assertCountMatchesTheSummary(int loaded) {
        assertThat(logs).contains("[UltiTools-API] Succeeded loaded " + loaded + ", Failed "
                + manager.getStartProblems().size() + ".");
    }

    private List<String> entries() {
        return manager.getStartProblems().stream().map(problem -> problem.getName() + "|" + problem.getVersion() + "|"
                + problem.getFile() + "|" + problem.getKind() + "|" + problem.getReason().split(" ", 2)[0]).toList();
    }

    private String reasonOf(String name) {
        return manager.getStartProblems().stream().filter(problem -> problem.getName().equals(name)).findFirst()
                .orElseThrow().getReason();
    }

    // ------------------------------------------------------------------------------------------ the JARs

    /** Takes the fixture modules from their JARs, and what they share from the test class path, as classes of its own. */
    private static final class FixtureLoader extends URLClassLoader {
        FixtureLoader(URL... jars) { super(jars, StartProblemsTest.class.getClassLoader()); }

        @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            synchronized (getClassLoadingLock(name)) {
                if (!name.startsWith(StartProblemModules.class.getName())) {
                    return super.loadClass(name, resolve);
                }
                Class<?> found = findLoadedClass(name);
                return found == null ? findClass(name) : found;
            }
        }

        @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
            try {
                return super.findClass(name);
            } catch (ClassNotFoundException absent) {
                if (!name.equals(StartProblemModules.class.getName()) && !name.endsWith("$Working")) {
                    throw absent;
                }
                try {
                    byte[] shared = bytes(name.replace('.', '/') + ".class");
                    return defineClass(name, shared, 0, shared.length);
                } catch (IOException unreadable) {
                    throw new ClassNotFoundException(name, unreadable);
                }
            }
        }
    }

    private static String descriptor(String name, String main, String level) {
        return "name: " + name + "\nversion: '1.0'\nmain: " + FIXTURES + main + "\n"
                + (level == null ? "" : "api-version: " + level + "\n");
    }

    private File module(String file, Class<?> type, String extra) throws IOException {
        return jar(file, descriptor(type.getSimpleName(), type.getSimpleName(), "700") + extra, type);
    }

    private File jar(String file, String descriptor, Class<?>... types) throws IOException {
        Map<String, byte[]> entries = new java.util.LinkedHashMap<>();
        for (Class<?> type : types) {
            entries.put(entry(type), bytes(type));
        }
        return jar(file, descriptor, entries);
    }

    private File jar(String file, String descriptor, Map<String, byte[]> entries) throws IOException {
        File jar = new File(modules, file);
        try (var out = new JarOutputStream(Files.newOutputStream(jar.toPath()))) {
            out.putNextEntry(new JarEntry("plugin.yml"));
            out.write(descriptor.getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
            for (var entry : entries.entrySet()) {
                out.putNextEntry(new JarEntry(entry.getKey()));
                out.write(entry.getValue());
                out.closeEntry();
            }
        }
        return jar;
    }

    private void write(String file, String text) throws IOException {
        Files.writeString(new File(modules, file).toPath(), text);
    }

    private static String entry(Class<?> type) {
        return type.getName().replace('.', '/') + ".class";
    }

    private static byte[] bytes(Class<?> type) throws IOException {
        return bytes(entry(type));
    }

    private static byte[] bytes(String entry) throws IOException {
        try (InputStream in = StartProblemsTest.class.getClassLoader().getResourceAsStream(entry)) {
            return in.readAllBytes();
        }
    }

    @SuppressWarnings("PMD.AvoidAccessibilityAlteration") // The module class loader is a private field of UltiTools.
    private static void useLoader(URLClassLoader moduleLoader) throws Exception {
        if (UltiTools.getInstance() != null) {
            Field field = UltiTools.class.getDeclaredField("ultiToolsClassLoader");
            field.setAccessible(true);
            field.set(UltiTools.getInstance(), moduleLoader);
        }
    }
}
