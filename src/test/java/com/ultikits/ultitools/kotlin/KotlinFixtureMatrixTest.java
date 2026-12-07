package com.ultikits.ultitools.kotlin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.ultikits.testfixtures.kotlin.aop.KotlinFinalTransactionalService;
import com.ultikits.testfixtures.kotlin.aop.KotlinSuspendTransactionalService;
import com.ultikits.testfixtures.kotlin.beans.KotlinObjectComponent;
import com.ultikits.testfixtures.kotlin.config.KotlinObjectConfig;
import com.ultikits.testfixtures.kotlin.constructors.KotlinAutowiredConstructorComponent;
import com.ultikits.testfixtures.kotlin.constructors.KotlinPartialDefaultsComponent;
import com.ultikits.testfixtures.kotlin.detect.KotlinDetectedObject;
import com.ultikits.testfixtures.kotlin.entities.KotlinPrimaryConstructorEntity;
import com.ultikits.testfixtures.kotlin.entities.KotlinValidEntity;
import com.ultikits.testfixtures.kotlin.entities.KotlinValEntity;
import com.ultikits.testfixtures.kotlin.injection.KotlinMethodInjectionComponent;
import com.ultikits.ultitools.utils.KotlinDetector;

/**
 * The pass/fail matrix the Kotlin fixture sources exist for.
 * <p>
 * Every fixture under {@code src/test/kotlin} is compiled by kotlin-maven-plugin during the
 * standard {@code mvn verify}, so this build - and therefore CI - exercises real Kotlin bytecode
 * rather than Java classes shaped like it. The other Kotlin tests assert behaviour; this one pins
 * the matrix itself: each fixture is recognised as Kotlin, and each unsupported shape still has
 * the structural feature the production diagnostic relies on.
 */
@DisplayName("Kotlin fixture matrix")
class KotlinFixtureMatrixTest {

    private static final List<Class<?>> FIXTURES = List.of(
            KotlinDetectedObject.class,
            KotlinPartialDefaultsComponent.class,
            KotlinAutowiredConstructorComponent.class,
            KotlinObjectComponent.class,
            KotlinObjectConfig.class,
            KotlinMethodInjectionComponent.class,
            KotlinFinalTransactionalService.class,
            KotlinSuspendTransactionalService.class,
            KotlinValidEntity.class,
            KotlinValEntity.class);

    @Test
    @DisplayName("every fixture is real Kotlin bytecode compiled by this build")
    void everyFixtureIsKotlinBytecode() {
        assertThat(FIXTURES).allSatisfy(fixture ->
                assertThat(KotlinDetector.isKotlinClass(fixture))
                        .as("%s must carry Kotlin metadata", fixture.getName())
                        .isTrue());
    }

    @Test
    @DisplayName("the supported shapes keep the structure the runtime relies on")
    void supportedShapesKeepTheirStructure() throws Exception {
        assertThat(KotlinDetector.objectInstance(KotlinDetectedObject.class)).isNotNull();
        assertThat(KotlinDetector.objectInstance(KotlinObjectComponent.class)).isNotNull();
        assertThat(KotlinDetector.objectInstance(KotlinObjectConfig.class)).isNotNull();
        assertThat(Arrays.stream(KotlinPartialDefaultsComponent.class.getDeclaredConstructors())
                .filter(constructor -> !KotlinDetector.isKotlinSyntheticConstructor(constructor))
                .count()).isEqualTo(1);
    }

    @Test
    @DisplayName("the refused shapes keep the structure the diagnostics detect")
    void refusedShapesKeepTheirStructure() throws Exception {
        Field valLabel = KotlinValEntity.class.getDeclaredField("label");
        assertThat(KotlinDetector.isFinalInstanceField(valLabel)).isTrue();

        assertThatThrownBy(KotlinPrimaryConstructorEntity.class::getDeclaredConstructor)
                .isInstanceOf(NoSuchMethodException.class);

        Method suspendWork = Arrays.stream(KotlinSuspendTransactionalService.class.getDeclaredMethods())
                .filter(method -> method.getName().equals("work"))
                .findFirst()
                .orElseThrow();
        assertThat(KotlinDetector.isSuspendMethod(suspendWork)).isTrue();

        assertThat(KotlinFinalTransactionalService.class.getModifiers() & java.lang.reflect.Modifier.FINAL)
                .as("a Kotlin class is final unless declared open")
                .isNotZero();
    }

    @Test
    @DisplayName("the fixture constructors are all exercised by a lookup")
    void fixtureConstructorsAreReachable() {
        for (Class<?> fixture : FIXTURES) {
            Constructor<?>[] constructors = fixture.getDeclaredConstructors();
            assertThat(constructors).as("%s declares at least one constructor", fixture.getName()).isNotEmpty();
        }
    }
}
