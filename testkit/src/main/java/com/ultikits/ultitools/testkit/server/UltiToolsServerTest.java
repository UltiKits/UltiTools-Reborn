package com.ultikits.ultitools.testkit.server;

import org.jetbrains.annotations.ApiStatus;
import org.junit.jupiter.api.extension.ExtendWith;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Runs a class against one headless Paper instance. Request {@link RealServer} as a JUnit method parameter.
 * Use Maven Failsafe ({@code *IT}, {@code mvn verify}) so the project's packaged module JAR is on the test
 * classpath. If the build uses a nonstandard artifact location, set {@code ultitools.test.moduleJar} to
 * the exact built file. The kit uses the project's resolved UltiTools-API JAR, not a separately downloaded copy.
 *
 * <p>Tests are skipped unless you explicitly accept the <a href="https://aka.ms/MinecraftEULA">Mojang EULA</a>
 * with {@code ultitools.test.acceptMojangEula=true} or {@code ULTITOOLS_ACCEPT_MOJANG_EULA=true}.
 * Set {@code ultitools.test.skipServerTests=true} to opt out even if you previously accepted it.
 * Each execution uses a fresh run directory inside {@code target/ultitools-server/<class>/}.
 * The directory contains {@code console.log} and {@code results.jsonl} in addition to the normal Failsafe report.
 */
@Documented
@Inherited
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@ExtendWith(UltiToolsServerExtension.class)
@ApiStatus.Experimental
public @interface UltiToolsServerTest {
    /** Maximum time to wait for the Paper readiness line, not including the Paper download. */
    int startupTimeoutSeconds() default 180;

    /** Maximum time to wait after sending Paper its {@code stop} command. */
    int shutdownTimeoutSeconds() default 30;
}
