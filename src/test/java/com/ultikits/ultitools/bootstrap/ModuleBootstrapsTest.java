package com.ultikits.ultitools.bootstrap;

import static com.ultikits.ultitools.bootstrap.BootstrapFixtures.descriptor;
import static com.ultikits.ultitools.bootstrap.BootstrapFixtures.hook;
import static com.ultikits.ultitools.bootstrap.BootstrapFixtures.jar;
import static com.ultikits.ultitools.exceptions.DiagnosticAssertions.assertDiagnostic;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;

import java.net.URL;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import com.ultikits.ultitools.ModuleClassLoader;
import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.exceptions.PluginModuleException;
import com.ultikits.ultitools.manager.FrameworkMessagesExtension;
import com.ultikits.ultitools.manager.ModuleJarAdmission;

class ModuleBootstrapsTest {
    @TempDir Path temporary;
    @RegisterExtension final FrameworkMessagesExtension frameworkMessages = new FrameworkMessagesExtension();
    private final List<LogRecord> logs = new ArrayList<>();
    private final Logger logger = capturingLogger(logs);

    private static Logger capturingLogger(List<LogRecord> records) {
        Logger capture = Logger.getAnonymousLogger();
        capture.setUseParentHandlers(false);
        capture.addHandler(new Handler() {
            @Override public void publish(LogRecord record) { records.add(record); }
            @Override public void flush() { /* No buffer. */ }
            @Override public void close() { /* No owned resource. */ }
        });
        return capture;
    }

    private void assertBootstrapLog(Throwable cause, ErrorCode code, String jar, String bootstrapper) {
        assertThat(logs).filteredOn(record -> Diagnostic.originalFailure(record.getThrown()) == cause)
                .singleElement().satisfies(record -> {
                    assertThat(record.getLevel()).isEqualTo(Level.SEVERE);
                    assertThat(record.getMessage().lines().findFirst().orElseThrow())
                            .startsWith("[" + code.getFormattedCode() + "]").contains(jar, bootstrapper);
                    assertThat(new SimpleFormatter().format(record)).containsOnlyOnce("How to fix:")
                            .containsOnlyOnce("Where to read:")
                            .contains("How to fix: " + code.getFixText(), "errors/" + code.getFormattedCode() + ".md");
                });
    }

    @Test
    void successfulBootstrapper_receivesItsIdentityAndModuleContextLoader() throws Exception {
        Path module = jar(temporary.resolve("space + 模块/early.jar"), descriptor("Early", "fixture.Early"),
                Collections.singletonMap("fixture.Early", hook("fixture.Early", null)));
        ModuleJarAdmission admission = admission(module);
        ClassLoader previous = Thread.currentThread().getContextClassLoader();
        try (ModuleClassLoader loader = loader(module)) {
            ModuleBootstraps.Run run = runAll(admission, loader, logger);
            assertThat(run.attempted).isEqualTo(1);
            assertThat(run.failures).isEmpty();
            Class<?> early = loader.loadClass("fixture.Early");
            ModuleBootstrapContext context = (ModuleBootstrapContext) early.getField("context").get(null);
            assertThat(context.moduleName()).isEqualTo("Early");
            assertThat(context.moduleJar()).isEqualTo(module);
            assertThat(context.logger().getName()).isEqualTo("UltiTools/Early");
            assertThat(early.getField("threadLoader").get(null)).isSameAs(loader);
            assertThat(Thread.currentThread().getContextClassLoader()).isSameAs(previous);
        }
    }

    @Test
    void throwingBootstrapper_excludesOnlyThatModule() throws Exception {
        Path bad = jar(temporary.resolve("a-bad.jar"), descriptor("Bad", "fixture.Bad"),
                Collections.singletonMap("fixture.Bad", hook("fixture.Bad", "java/lang/NoClassDefFoundError")));
        Path good = jar(temporary.resolve("z-good.jar"), descriptor("Good", "fixture.Good"),
                Collections.singletonMap("fixture.Good", hook("fixture.Good", null)));
        ModuleJarAdmission admission = admission(good, bad);
        ClassLoader previous = Thread.currentThread().getContextClassLoader();
        try (ModuleClassLoader loader = loader(bad, good)) {
            ModuleBootstraps.Run run = runAll(admission, loader, logger);
            assertThat(run.attempted).isEqualTo(2);
            assertThat(run.failures).containsOnlyKeys(bad);
            Throwable cause = run.failures.get(bad);
            assertThat(cause).isExactlyInstanceOf(NoClassDefFoundError.class).hasMessage("fixture failure");
            assertThat(admission.inspect(bad.toFile()).getBootstrapFailure()).isSameAs(cause);
            assertThat(admission.inspect(good.toFile()).getBootstrapFailure()).isNull();
            assertThat(loader.loadClass("fixture.Good").getField("context").get(null)).isNotNull();
            assertThat(Thread.currentThread().getContextClassLoader()).isSameAs(previous);
            assertBootstrapLog(cause, ErrorCode.MODULE_BOOTSTRAP_FAILED, "a-bad.jar", "fixture.Bad");
        }
    }

    @Test
    void bootstrapperFromAnotherJar_isRejected() throws Exception {
        Path owner = jar(temporary.resolve("a-owner.jar"), descriptor("Owner", "fixture.Shared"),
                Collections.singletonMap("fixture.Shared", hook("fixture.Shared", null)));
        Path borrower = jar(temporary.resolve("b-borrower.jar"), descriptor("Borrower", "fixture.Shared"), Collections.emptyMap());
        ModuleJarAdmission admission = admission(owner, borrower);
        try (ModuleClassLoader loader = loader(owner, borrower)) {
            ModuleBootstraps.Run run = runAll(admission, loader, logger);
            assertThat(run.failures).containsOnlyKeys(borrower);
            Throwable cause = run.failures.get(borrower);
            assertThat(cause).isExactlyInstanceOf(IllegalStateException.class);
            assertThat(Diagnostic.readRendered(cause.getMessage()).whatHappened()).isEqualTo(
                    "JAR 'b-borrower.jar' declares bootstrapper: 'fixture.Shared', but the class is not in this module's JAR.");
            assertThat(admission.inspect(borrower.toFile()).getBootstrapFailure()).isSameAs(cause);
            assertAll(
                    () -> assertDiagnostic(cause.getMessage(), ErrorCode.MODULE_BOOTSTRAPPER_CLASS_FOREIGN,
                            "b-borrower.jar", "fixture.Shared"),
                    () -> assertBootstrapLog(cause, ErrorCode.MODULE_BOOTSTRAPPER_CLASS_FOREIGN,
                            "b-borrower.jar", "fixture.Shared"));
            ModuleBootstrapContext context = (ModuleBootstrapContext) loader.loadClass("fixture.Shared").getField("context").get(null);
            assertThat(context.moduleName()).isEqualTo("Owner");
        }
    }

    @Test
    void invalidHooks_failIndividuallyAndKeepFilenameOrderedOutcomes() throws Exception {
        Path missing = jar(temporary.resolve("z-missing.jar"), descriptor("Missing", "fixture.Missing"), Collections.emptyMap());
        Path wrong = jar(temporary.resolve("a-wrong.jar"), descriptor("Wrong", "fixture.Wrong"),
                Collections.singletonMap("fixture.Wrong", BootstrapFixtures.plainClass("fixture.Wrong")));
        ModuleJarAdmission admission = admission(missing, wrong);
        try (ModuleClassLoader loader = loader(missing, wrong)) {
            ModuleBootstraps.Run run = runAll(admission, loader, logger);
            assertThat(run.attempted).isEqualTo(2);
            assertThat(run.failures.keySet()).containsExactly(wrong, missing);
            Throwable missingFailure = run.failures.get(missing);
            assertThat(missingFailure).isExactlyInstanceOf(ClassNotFoundException.class);
            assertThat(admission.inspect(missing.toFile()).getBootstrapFailure()).isSameAs(missingFailure);
            assertBootstrapLog(missingFailure, ErrorCode.MODULE_BOOTSTRAP_FAILED, "z-missing.jar", "fixture.Missing");
            Throwable cause = run.failures.get(wrong);
            assertThat(cause).isExactlyInstanceOf(IllegalStateException.class);
            assertThat(admission.inspect(wrong.toFile()).getBootstrapFailure()).isSameAs(cause);
            assertAll(
                    () -> assertDiagnostic(cause.getMessage(), ErrorCode.MODULE_BOOTSTRAPPER_TYPE_INVALID,
                            "a-wrong.jar", "fixture.Wrong"),
                    () -> assertBootstrapLog(cause, ErrorCode.MODULE_BOOTSTRAPPER_TYPE_INVALID,
                            "a-wrong.jar", "fixture.Wrong"));
        }
    }

    @Test
    void duplicateMainWithBootstrapper_leavesDuplicateDiagnosticsToDiscovery() throws Exception {
        Path first = jar(temporary.resolve("a-first.jar"), descriptor("Same", "fixture.Early"),
                Collections.singletonMap("fixture.Early", hook("fixture.Early", null)));
        Path duplicate = jar(temporary.resolve("z-duplicate.jar"), descriptor("Same", "fixture.Early"),
                Collections.singletonMap("fixture.Early", hook("fixture.Early", null)));
        ModuleJarAdmission admission = admission(first, duplicate);
        try (ModuleClassLoader loader = loader(first, duplicate)) {
            ModuleBootstraps.Run run = runAll(admission, loader, logger);
            assertThat(run.attempted).isEqualTo(1);
            assertThat(run.failures).isEmpty();
            assertThat(admission.inspect(duplicate.toFile()).getBootstrapFailure()).isNull();
        }
    }

    @Test
    void duplicateWithHook_doesNotRunWhenTheFirstCopyHasNoHook() throws Exception {
        Path first = jar(temporary.resolve("a-first.jar"), descriptor("Same", null), Collections.emptyMap());
        Path duplicate = jar(temporary.resolve("z-duplicate.jar"), descriptor("Same", "fixture.Early"),
                Collections.singletonMap("fixture.Early", hook("fixture.Early", null)));
        try (ModuleClassLoader loader = loader(first, duplicate)) {
            ModuleBootstraps.Run run = runAll(admission(first, duplicate), loader, logger);
            assertThat(run.attempted).isZero();
            assertThat(run.failures).isEmpty();
        }
    }

    @Test
    void noHookOrRefusedApi_isNotAttempted() throws Exception {
        Path ordinary = jar(temporary.resolve("ordinary.jar"), descriptor("Ordinary", null), Collections.emptyMap());
        Path refused = jar(temporary.resolve("refused.jar"), descriptor("Refused", "fixture.Refused").replace("700", "630"),
                Collections.singletonMap("fixture.Refused", hook("fixture.Refused", "java/lang/AssertionError")));
        try (ModuleClassLoader loader = loader(ordinary, refused)) {
            ModuleBootstraps.Run run = runAll(admission(refused, ordinary), loader, logger);
            assertThat(run.attempted).isZero();
            assertThat(run.failures).isEmpty();
        }
    }

    @Test
    void discoveryWarnsAboutEarlyHooksOnlyIfTheyWereActuallyInvoked() throws Exception {
        Path ran = jar(temporary.resolve("ran.jar"), descriptor("Ran", "fixture.RanHook")
                .replace("main: fixture.RanMain\n", ""), Collections.singletonMap("fixture.RanHook", hook("fixture.RanHook", null)));
        Path neverRan = jar(temporary.resolve("never-ran.jar"), descriptor("NeverRan", "fixture.MissingHook")
                .replace("main: fixture.NeverRanMain\n", ""), Collections.emptyMap());
        ModuleJarAdmission admission = admission(ran, neverRan);
        try (ModuleClassLoader loader = loader(ran, neverRan)) {
            assertThat(runAll(admission, loader, logger).failures).containsOnlyKeys(neverRan);
        }

        com.ultikits.ultitools.utils.MockBukkitHelper.ensureCleanState();
        org.mockbukkit.mockbukkit.MockBukkit.mock();
        Logger server = org.bukkit.Bukkit.getLogger();
        Handler capture = new Handler() {
            @Override public void publish(LogRecord record) { logs.add(record); }
            @Override public void flush() { }
            @Override public void close() { }
        };
        server.addHandler(capture);
        logs.clear();
        try {
            var manager = new com.ultikits.ultitools.manager.PluginManager(admission);
            var discovery = manager.getClass().getDeclaredMethod("discoverModuleClasses", java.io.File.class);
            discovery.setAccessible(true);
            assertThat(discovery.invoke(manager, temporary.toFile())).isEqualTo(true);
        } finally {
            server.removeHandler(capture);
            com.ultikits.ultitools.utils.MockBukkitHelper.safeUnmock();
        }
        assertThat(logs).filteredOn(record -> record.getLevel() == Level.SEVERE)
                .filteredOn(record -> record.getMessage().contains("'ran.jar'"))
                .singleElement().satisfies(record -> assertThat(record.getMessage())
                        .contains("early hook already ran", "until the next restart"));
        assertThat(logs).filteredOn(record -> record.getLevel() == Level.SEVERE)
                .filteredOn(record -> record.getMessage().contains("'never-ran.jar'"))
                .singleElement().satisfies(record -> assertThat(record.getMessage()).doesNotContain("early hook already ran"));
    }

    @Test
    void parentClasspathBootstrapper_cannotMasqueradeAsTheModulesOwnHook() throws Exception {
        Path module = jar(temporary.resolve("parent.jar"), descriptor("Parent", "java.lang.String"), Collections.emptyMap());
        try (ModuleClassLoader loader = loader(module)) {
            ModuleBootstraps.Run run = runAll(admission(module), loader, logger);
            assertThat(run.failures.get(module)).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("java.lang.String");
        }
    }

    @Test
    void exceptionWithBrokenMessage_doesNotAbortTheRemainingHooks() throws Exception {
        String exception = BrokenMessageException.class.getName().replace('.', '/');
        Path bad = jar(temporary.resolve("a-bad.jar"), descriptor("Bad", "fixture.Bad"),
                Collections.singletonMap("fixture.Bad", hook("fixture.Bad", exception)));
        Path good = jar(temporary.resolve("z-good.jar"), descriptor("Good", "fixture.Good"),
                Collections.singletonMap("fixture.Good", hook("fixture.Good", null)));
        try (ModuleClassLoader loader = loader(bad, good)) {
            ModuleBootstraps.Run run = runAll(admission(bad, good), loader, logger);
            assertThat(run.failures).containsOnlyKeys(bad);
            assertThat(run.attempted).isEqualTo(2);
            assertThat(loader.loadClass("fixture.Good").getField("context").get(null)).isNotNull();
        }
    }

    @Test
    void initializerError_reportsItsClassAndCauseWithoutNullOrRemovalAdvice() throws Exception {
        Path module = jar(temporary.resolve("initializer.jar"), descriptor("Initializer", "fixture.InitializerFailure"),
                Collections.singletonMap("fixture.InitializerFailure", BootstrapFixtures.initializerFailureHook("fixture.InitializerFailure")));
        try (ModuleClassLoader loader = loader(module)) {
            ModuleBootstraps.Run run = runAll(admission(module), loader, logger);
            assertThat(run.failures.get(module)).isInstanceOf(ExceptionInInitializerError.class);
            assertThat(logs).singleElement().satisfies(record -> assertThat(record.getMessage())
                    .contains("java.lang.ExceptionInInitializerError", "java.lang.IllegalStateException", "initialization cause",
                            "Update rollback is checked during enable.")
                    .doesNotContain(": null", "Fix or remove"));
        }
    }

    @Test
    void virtualMachineErrorsPropagateButRestoreTheThreadContextLoader() throws Exception {
        Path module = jar(temporary.resolve("fatal.jar"), descriptor("Fatal", "fixture.Fatal"),
                Collections.singletonMap("fixture.Fatal", hook("fixture.Fatal", "java/lang/InternalError")));
        ClassLoader previous = Thread.currentThread().getContextClassLoader();
        try (ModuleClassLoader loader = loader(module)) {
            org.assertj.core.api.Assertions.assertThatThrownBy(
                    () -> runAll(admission(module), loader, logger))
                    .isInstanceOf(InternalError.class).hasMessage("fixture failure");
            assertThat(Thread.currentThread().getContextClassLoader()).isSameAs(previous);
        }
    }

    @Test
    void nestedTypedBootstrapFailure_keepsItsSpecificCodeAndOriginalThrowable() throws Exception {
        String hookClass = "fixture.NestedFailure";
        Path module = jar(temporary.resolve("nested-failure.jar"), descriptor("Nested", hookClass),
                Collections.singletonMap(hookClass, hook(hookClass,
                        NestedBootstrapFailure.class.getName().replace('.', '/'))));
        ModuleJarAdmission admission = admission(module);
        try (ModuleClassLoader loader = loader(module)) {
            ModuleBootstraps.Run run = runAll(admission, loader, logger);
            assertThat(run.failures).containsOnlyKeys(module);
            Throwable original = run.failures.get(module);
            assertThat(original).isExactlyInstanceOf(NestedBootstrapFailure.class).hasMessage("fixture failure");
            assertThat(original.getCause()).isExactlyInstanceOf(PluginModuleException.class)
                    .hasMessage("nested descriptor failure");
            assertThat(((PluginModuleException) original.getCause()).getErrorCode())
                    .isEqualTo(ErrorCode.MODULE_DESCRIPTOR_MAIN_MISSING);
            assertThat(admission.inspect(module.toFile()).getBootstrapFailure()).isSameAs(original);
            assertBootstrapLog(original, ErrorCode.MODULE_DESCRIPTOR_MAIN_MISSING, "nested-failure.jar", hookClass);
        }
    }

    public static final class NestedBootstrapFailure extends IllegalStateException {
        public NestedBootstrapFailure(String message) {
            super(message, new PluginModuleException(ErrorCode.MODULE_DESCRIPTOR_MAIN_MISSING,
                    "nested descriptor failure"));
        }
    }

    public static final class BrokenMessageException extends RuntimeException {
        public BrokenMessageException(String message) { super(message); }
        @Override public String getMessage() { throw new IllegalStateException("broken message"); }
    }

    private static ModuleJarAdmission admission(Path... jars) {
        ModuleJarAdmission admission = new ModuleJarAdmission();
        for (Path path : jars) { admission.inspect(path.toFile()); }
        return admission;
    }

    private ModuleClassLoader loader(Path... jars) throws Exception {
        URL[] urls = new URL[jars.length];
        for (int i = 0; i < jars.length; i++) { urls[i] = jars[i].toUri().toURL(); }
        return ModuleClassLoader.create(urls, getClass().getClassLoader());
    }
    private static ModuleBootstraps.Run runAll(ModuleJarAdmission admission, ClassLoader loader, Logger logger) {
        return ModuleBootstraps.runAll(admission, loader, logger, new ContributionRegistry(admission, logger));
    }
}
