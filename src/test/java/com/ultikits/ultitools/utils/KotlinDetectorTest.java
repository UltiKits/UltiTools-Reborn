package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.ultikits.testfixtures.kotlin.constructors.KotlinDependency;
import com.ultikits.testfixtures.kotlin.constructors.KotlinPartialDefaultsComponent;
import com.ultikits.testfixtures.kotlin.detect.KotlinDelegatedProperty;
import com.ultikits.testfixtures.kotlin.detect.KotlinDetectedClass;
import com.ultikits.testfixtures.kotlin.detect.KotlinDetectedEnum;
import com.ultikits.testfixtures.kotlin.detect.KotlinDetectedObject;
import com.ultikits.testfixtures.kotlin.detect.KotlinSuspendFunction;
import com.ultikits.testfixtures.kotlin.entities.KotlinValidEntity;
import com.ultikits.testfixtures.kotlin.entities.KotlinValEntity;

@DisplayName("KotlinDetector: dependency-free Kotlin detection")
class KotlinDetectorTest {

    @Test
    void detectsKotlinClassesFromTheirClassFile() {
        assertThat(KotlinDetector.isKotlinClass(KotlinDetectedClass.class)).isTrue();
        assertThat(KotlinDetector.isKotlinClass(KotlinDetectedObject.class)).isTrue();
        assertThat(KotlinDetector.isKotlinClass(KotlinDetectedEnum.class)).isTrue();
        assertThat(KotlinDetector.isKotlinClass(KotlinSuspendFunction.class)).isTrue();
    }

    @Test
    void reportsJavaClassesAsJava() {
        assertThat(KotlinDetector.isKotlinClass(String.class)).isFalse();
        assertThat(KotlinDetector.isKotlinClass(KotlinDetectorTest.class)).isFalse();
        assertThat(KotlinDetector.isKotlinClass(null)).isFalse();
    }

    @Test
    void returnsTheObjectDeclarationInstance() {
        Object instance = KotlinDetector.objectInstance(KotlinDetectedObject.class);
        assertThat(instance).isSameAs(KotlinDetectedObject.INSTANCE);
        assertThat(instance).isInstanceOf(KotlinDetectedObject.class);
    }

    @Test
    void returnsNullForClassesWithoutAnInstanceField() {
        assertThat(KotlinDetector.objectInstance(KotlinDetectedClass.class)).isNull();
        assertThat(KotlinDetector.objectInstance(null)).isNull();
    }

    @Test
    void recognisesSuspendFunctionsByTheirTrailingContinuationParameter() throws Exception {
        Method work = Arrays.stream(KotlinSuspendFunction.class.getDeclaredMethods())
                .filter(method -> method.getName().equals("work"))
                .findFirst()
                .orElseThrow();

        assertThat(KotlinDetector.isSuspendMethod(work)).isTrue();
        assertThat(KotlinDetector.isSuspendMethod(String.class.getMethod("toString"))).isFalse();
        assertThat(KotlinDetector.isSuspendMethod(null)).isFalse();
    }

    @Test
    void recognisesDefaultArgumentBridgeConstructors() {
        Constructor<?>[] constructors = KotlinPartialDefaultsComponent.class.getDeclaredConstructors();

        assertThat(Arrays.stream(constructors).anyMatch(KotlinDetector::isKotlinSyntheticConstructor))
                .as("Kotlin must emit at least one synthetic default-argument constructor")
                .isTrue();
        assertThat(Arrays.stream(constructors).anyMatch(KotlinDetector::hasDefaultArgumentMarker))
                .as("the bridge carries DefaultConstructorMarker")
                .isTrue();
        assertThat(Arrays.stream(constructors)
                .filter(constructor -> !KotlinDetector.isKotlinSyntheticConstructor(constructor))
                .count())
                .as("exactly the real two-parameter constructor remains")
                .isEqualTo(1);
    }

    @Test
    void distinguishesFinalValFieldsFromMutableVarFields() throws Exception {
        Field valLabel = KotlinValEntity.class.getDeclaredField("label");
        Field varLabel = KotlinValidEntity.class.getDeclaredField("label");

        assertThat(KotlinDetector.isFinalInstanceField(valLabel)).isTrue();
        assertThat(KotlinDetector.isFinalInstanceField(varLabel)).isFalse();
        assertThat(KotlinDetector.isFinalInstanceField(null)).isFalse();
    }

    @Test
    void recognisesDelegatedPropertyBackingFields() {
        Field delegate = Arrays.stream(KotlinDelegatedProperty.class.getDeclaredFields())
                .filter(field -> field.getName().endsWith("$delegate"))
                .findFirst()
                .orElseThrow();

        assertThat(KotlinDetector.isDelegateField(delegate)).isTrue();
        assertThat(KotlinDetector.isDelegateField(null)).isFalse();
    }

    @Test
    void objectInstanceDoesNotConstructASecondInstance() {
        Object first = KotlinDetector.objectInstance(KotlinDetectedObject.class);
        Object second = KotlinDetector.objectInstance(KotlinDetectedObject.class);

        assertThat(first).isSameAs(second);
    }

    @Test
    void detectsKotlinConstructorsWithoutLoadingKotlinTypes() throws Exception {
        // The framework class loader has no kotlin.* dependency: reading the class file must work
        // even though kotlin.Metadata itself cannot be resolved here.
        assertThat(KotlinDetector.isKotlinClass(KotlinDependency.class)).isTrue();
    }
}
