package com.ultikits.ultitools.aop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.ultikits.testfixtures.kotlin.aop.KotlinFinalMethodTransactionalService;
import com.ultikits.testfixtures.kotlin.aop.KotlinFinalTransactionalService;
import com.ultikits.testfixtures.kotlin.aop.KotlinOpenTransactionalService;
import com.ultikits.testfixtures.kotlin.aop.KotlinSuspendTransactionalService;
import com.ultikits.ultitools.annotations.Transactional;
import com.ultikits.ultitools.exceptions.ContainerException;

@DisplayName("Kotlin-aware AOP diagnostics and suspend fail-fast")
class KotlinAopDiagnosticsTest {

    public static final class JavaFinalService {
        @Transactional
        public String work() {
            return "work";
        }
    }

    private static AopProxyResolver transactionalResolver() {
        AopProxyResolver resolver = new AopProxyResolver();
        resolver.addAdvisor(AopAdvisor.forAnnotation(Transactional.class,
                invocation -> invocation.proceed(), 100));
        return resolver;
    }

    @Test
    @DisplayName("a final Kotlin class is refused with the open class / all-open remedy")
    void finalKotlinClassExplainsKotlin() {
        var problems = AopEligibility.check(KotlinFinalTransactionalService.class, Collections.emptySet());

        assertThat(problems).hasSize(1);
        assertThat(problems.get(0).getKind()).isEqualTo(AopEligibility.Problem.Kind.FINAL_CLASS);
        assertThat(problems.get(0).getRemedy())
                .contains("Kotlin", "open class", "all-open", KotlinFinalTransactionalService.class.getSimpleName());
    }

    @Test
    @DisplayName("a final Java class keeps the Java remedy")
    void finalJavaClassKeepsJavaRemedy() {
        var problems = AopEligibility.check(JavaFinalService.class, Collections.emptySet());

        assertThat(problems).hasSize(1);
        assertThat(problems.get(0).getRemedy())
                .contains("Remove the 'final' keyword", "@Final")
                .doesNotContain("Kotlin");
    }

    @Test
    @DisplayName("a final Kotlin method is told to declare it open")
    void finalKotlinMethodExplainsKotlin() throws Exception {
        Method work = KotlinFinalMethodTransactionalService.class.getDeclaredMethod("work");

        var problems = AopEligibility.check(KotlinFinalMethodTransactionalService.class,
                Collections.singleton(work));

        assertThat(problems).hasSize(1);
        assertThat(problems.get(0).getKind()).isEqualTo(AopEligibility.Problem.Kind.FINAL_METHOD);
        assertThat(problems.get(0).getRemedy()).contains("open fun");
    }

    @Test
    @DisplayName("a suspend function is reported with its own kind")
    void suspendFunctionHasItsOwnKind() throws Exception {
        Method work = suspendWork();

        var problems = AopEligibility.check(KotlinSuspendTransactionalService.class,
                Collections.singleton(work));

        assertThat(problems).hasSize(1);
        assertThat(problems.get(0).getKind()).isEqualTo(AopEligibility.Problem.Kind.SUSPEND_METHOD);
        assertThat(problems.get(0).getRemedy()).contains("Continuation", "non-suspend");
        assertThat(AopEligibility.isProxyable(work, KotlinSuspendTransactionalService.class)).isFalse();
    }

    @Test
    @DisplayName("a suspend @Transactional method fails the module load")
    void suspendTransactionalMethodFailsFast() {
        assertThatThrownBy(() -> transactionalResolver().resolve(KotlinSuspendTransactionalService.class))
                .isInstanceOf(ContainerException.class)
                .hasMessageContaining("SUSPEND_METHOD")
                .hasMessageContaining(KotlinSuspendTransactionalService.class.getName())
                .hasMessageContaining("suspend");
    }

    @Test
    @DisplayName("a final Kotlin class that would proxy nothing warns with the Kotlin remedy")
    void finalKotlinClassWarningExplainsKotlin() {
        List<LogRecord> warnings = new ArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                warnings.add(record);
            }

            @Override
            public void flush() {
                // Nothing buffered.
            }

            @Override
            public void close() {
                // Nothing to release.
            }
        };
        Logger logger = Logger.getLogger(AopProxyResolver.class.getName());
        logger.addHandler(handler);
        try {
            transactionalResolver().resolve(KotlinFinalTransactionalService.class);
        } finally {
            logger.removeHandler(handler);
        }

        assertThat(warnings)
                .extracting(LogRecord::getMessage)
                .anyMatch(message -> message.contains("Kotlin")
                        && message.contains("open class")
                        && message.contains("all-open"));
    }

    @Test
    @DisplayName("an open Kotlin class with an open method is proxied")
    void openKotlinServiceIsProxied() throws Exception {
        Class<?> proxy = transactionalResolver().resolve(KotlinOpenTransactionalService.class);

        assertThat(proxy).isNotSameAs(KotlinOpenTransactionalService.class);
        assertThat(KotlinOpenTransactionalService.class).isAssignableFrom(proxy);
        Object instance = proxy.getDeclaredConstructor().newInstance();
        Method work = proxy.getMethod("work");
        assertThat(work.invoke(instance)).isEqualTo("work");
    }

    private static Method suspendWork() throws Exception {
        return java.util.Arrays.stream(KotlinSuspendTransactionalService.class.getDeclaredMethods())
                .filter(method -> method.getName().equals("work"))
                .findFirst()
                .orElseThrow();
    }
}
