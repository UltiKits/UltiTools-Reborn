package com.ultikits.ultitools.testkit.server;

import com.ultikits.ultitools.testkit.UltiToolsTest;
import com.ultikits.ultitools.testkit.beans.ConfigureTestBeans;
import org.junit.platform.commons.support.HierarchyTraversalMode;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.DynamicTestInvocationContext;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.InvocationInterceptor;
import org.junit.jupiter.api.extension.ParameterContext;
import org.junit.jupiter.api.extension.ParameterResolver;
import org.junit.jupiter.api.extension.TestWatcher;
import org.junit.platform.commons.support.AnnotationSupport;
import org.opentest4j.TestAbortedException;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

final class UltiToolsServerExtension implements BeforeAllCallback, AfterAllCallback, ParameterResolver, TestWatcher,
        InvocationInterceptor {
    static final String EULA_PROPERTY = "ultitools.test.acceptMojangEula";
    static final String EULA_ENVIRONMENT = "ULTITOOLS_ACCEPT_MOJANG_EULA";
    static final String SKIP_PROPERTY = "ultitools.test.skipServerTests";

    private final Supplier<Path> projectDirectory;
    private final Supplier<String> skipReason;
    private final Starter starter;

    UltiToolsServerExtension() {
        this(() -> Path.of(System.getProperty("basedir", System.getProperty("user.dir"))),
                () -> skipReason(System.getProperty(SKIP_PROPERTY), System.getProperty(EULA_PROPERTY), System.getenv(EULA_ENVIRONMENT)),
                UltiToolsServerExtension::startServer);
    }

    UltiToolsServerExtension(Supplier<Path> projectDirectory, Supplier<String> skipReason, Starter starter) {
        this.projectDirectory = projectDirectory;
        this.skipReason = skipReason;
        this.starter = starter;
    }

    static String skipReason(String skip, String eulaProperty, String eulaEnvironment) {
        if (Boolean.parseBoolean(skip)) {
            return "Real Paper tests disabled by " + SKIP_PROPERTY + "=true.";
        }
        if (Boolean.parseBoolean(eulaProperty) || Boolean.parseBoolean(eulaEnvironment)) {
            return null;
        }
        if (Boolean.getBoolean(ServerProperties.REQUIRE_SERVER_TESTS)) {
            throw ServerDiagnostic.EULA.failure("Mojang EULA has not been explicitly accepted; "
                    + ServerProperties.REQUIRE_SERVER_TESTS + "=true requires this class to run.");
        }
        return ServerDiagnostic.EULA.message("Mojang EULA has not been explicitly accepted; skipping this class.");
    }

    @Override
    public void beforeAll(ExtensionContext context) {
        Class<?> testClass = context.getRequiredTestClass();
        if (!AnnotationSupport.findAnnotatedMethods(testClass, ConfigureTestBeans.class, HierarchyTraversalMode.TOP_DOWN).isEmpty()) {
            throw ServerDiagnostic.CONFIGURATION.failure("@ConfigureTestBeans is only supported by in-process tests, not real Paper.");
        }
        if (AnnotationSupport.findAnnotation(testClass, UltiToolsTest.class).filter(test -> test.config().length > 0).isPresent()) {
            throw ServerDiagnostic.CONFIGURATION.failure("@UltiToolsTest(config = ...) is only supported by in-process tests, not real Paper.");
        }
        var options = AnnotationSupport.findAnnotation(testClass, UltiToolsServerTest.class);
        // An unannotated @Nested class shares the enclosing class's server and report.
        if (options.isEmpty() && context.getParent().flatMap(ExtensionContext::getTestClass).isPresent()) {
            return;
        }
        String skipped = skipReason.get();
        if (skipped != null) {
            throw new TestAbortedException(skipped);
        }
        int probeTimeoutSeconds = ServerProperties.probeTimeoutSeconds();
        Path paperCacheDirectory = ServerProperties.paperCacheDirectory();
        Path project = projectDirectory.get().toAbsolutePath().normalize();
        // Report an unusable server or Java before creating a run directory.
        ServerChoice.fromProperty(project);
        ServerProperties.javaExecutable();
        var run = ServerRun.create(project, testClass);
        context.getStore(namespace(context)).put(ServerRun.class, run);
        try {
            int startup = options.map(UltiToolsServerTest::startupTimeoutSeconds).orElse(180);
            int shutdown = options.map(UltiToolsServerTest::shutdownTimeoutSeconds).orElse(30);
            if (startup <= 0 || shutdown <= 0) {
                throw ServerDiagnostic.CONFIGURATION.failure("Paper startup and shutdown timeouts must be positive.");
            }
            run.start(project, testClass, starter, Duration.ofSeconds(startup), Duration.ofSeconds(shutdown),
                    probeTimeoutSeconds, paperCacheDirectory);
            context.publishReportEntry("Paper startup", run.startupMillis() + " ms; " + run.directory());
        } catch (RuntimeException failure) {
            run.recordFailure(context, failure);
            throw failure;
        }
    }

    private static RealServer startServer(Path projectDirectory, Path runDirectory, Class<?> testClass, Duration startup,
                                          int probeTimeoutSeconds, Path paperCacheDirectory) {
        var options = AnnotationSupport.findAnnotation(testClass, UltiToolsServerTest.class);
        // Reject an unusable seed before anything is downloaded.
        var seed = ServerSeed.resolve(projectDirectory, runDirectory, options.map(UltiToolsServerTest::seed).orElse(""));
        var kind = options.map(UltiToolsServerTest::projectKind).orElse(UltiToolsServerTest.ProjectKind.MODULE);
        var artifacts = ServerArtifacts.resolve(testClass.getClassLoader(), projectDirectory,
                System.getProperty(ServerArtifacts.MODULE_JAR_PROPERTY), kind,
                options.map(annotation -> List.of(annotation.alsoInstall())).orElseGet(List::of));
        var allowedErrors = options.map(annotation -> List.of(annotation.allowedErrors())).orElseGet(List::of);
        Path paper = PaperDownload.defaults(paperCacheDirectory).resolve(ServerChoice.fromProperty(projectDirectory));
        return RealServer.start(runDirectory, artifacts, paper, startup, allowedErrors, probeTimeoutSeconds, seed);
    }

    @Override
    public void afterAll(ExtensionContext context) {
        ServerRun run = ownRun(context);
        if (run != null && run.server() != null) {
            try {
                run.close();
                run.lifecycle(context, "stopped", null);
                run.requireTestResultsWritten();
                context.publishReportEntry("Paper shutdown", run.shutdownMillis() + " ms; " + run.directory());
            } catch (RuntimeException failure) {
                run.recordFailure(context, failure);
                throw failure;
            }
        }
    }

    @Override
    public boolean supportsParameter(ParameterContext parameter, ExtensionContext context) {
        return parameter.getDeclaringExecutable() instanceof Method && parameter.getParameter().getType() == RealServer.class;
    }

    @Override
    public Object resolveParameter(ParameterContext parameter, ExtensionContext context) {
        ServerRun run = enclosingRun(context);
        if (run == null || run.server() == null) {
            throw ServerDiagnostic.CONFIGURATION.failure("A RealServer parameter requires a running @UltiToolsServerTest class.");
        }
        return run.server();
    }

    @Override
    public void testSuccessful(ExtensionContext context) {
        recordTest(context, "passed", null);
    }

    @Override
    public void testFailed(ExtensionContext context, Throwable cause) {
        recordTest(context, "failed", cause.toString());
    }

    @Override
    public void testAborted(ExtensionContext context, Throwable cause) {
        recordTest(context, "skipped", cause.toString());
    }

    @Override
    public void testDisabled(ExtensionContext context, Optional<String> reason) {
        recordTest(context, "skipped", reason.orElse("Disabled by JUnit"));
    }

    @Override
    public void interceptDynamicTest(Invocation<Void> invocation, DynamicTestInvocationContext dynamicTest,
                                     ExtensionContext context) throws Throwable {
        // TestWatcher does not receive the tests generated by a @TestFactory.
        try {
            invocation.proceed();
        } catch (TestAbortedException skipped) {
            testAborted(context, skipped);
            throw skipped;
        } catch (Throwable failure) {
            testFailed(context, failure);
            throw failure;
        }
        testSuccessful(context);
    }

    private static void recordTest(ExtensionContext context, String status, String message) {
        ServerRun run = enclosingRun(context);
        if (run != null) {
            run.recordTest(context, status, message);
        }
    }

    private static ServerRun enclosingRun(ExtensionContext context) {
        for (var current = Optional.of(context); current.isPresent(); current = current.get().getParent()) {
            ServerRun run = ownRun(current.get());
            if (run != null) {
                return run;
            }
        }
        return null;
    }

    private static ServerRun ownRun(ExtensionContext context) {
        return context.getStore(namespace(context)).get(ServerRun.class, ServerRun.class);
    }

    private static ExtensionContext.Namespace namespace(ExtensionContext context) {
        return ExtensionContext.Namespace.create(UltiToolsServerExtension.class, context.getUniqueId());
    }

    @FunctionalInterface
    interface Starter {
        RealServer start(Path projectDirectory, Path runDirectory, Class<?> testClass, Duration startup,
                         int probeTimeoutSeconds, Path paperCacheDirectory);
    }
}
